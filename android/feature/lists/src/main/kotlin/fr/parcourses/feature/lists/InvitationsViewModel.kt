package fr.parcourses.feature.lists

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationFailure
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.data.sharing.AcceptOutcome
import fr.parcourses.core.data.sharing.InvitationCardState
import fr.parcourses.core.data.sharing.InviteErrorKind
import fr.parcourses.core.data.sharing.SharingDecisions
import fr.parcourses.core.data.sharing.SharingFailure
import fr.parcourses.core.data.sharing.SharingService
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ReceivedInvitation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Ce qu'une carte d'invitation montre, qu'elle vienne de `my_invitations` ou d'un lien. */
data class InvitationCardContent(
    val inviterName: String?,
    /** `null` : nom de la liste caché (autre adresse). */
    val listName: String?,
    val role: ListRole?,
    val expiresAt: Instant?,
)

/** Erreur d'une acceptation, montrée sous la carte ; les boutons restent actifs. */
enum class InvitationError { Offline, Failed }

@Immutable
data class InvitationsUiState(
    val invitations: List<ReceivedInvitation> = emptyList(),
    /** Relecture en cours. */
    val loading: Boolean = false,
    /** Relecture demandée par la personne (tirer, « Réessayer »). */
    val refreshing: Boolean = false,
    /** Faux tant qu'aucune lecture n'a abouti : une liste vide ne veut encore rien dire. */
    val isLoaded: Boolean = false,
    /** Dernière relecture demandée (ou la première) en échec : l'écran le dit. */
    val readFailed: Boolean = false,
    /** Invitation en cours d'acceptation : ses boutons laissent place à « Ouverture de la liste… ». */
    val accepting: String? = null,
    /** Refus en cours d'envoi : le bouton « Refuser » le montre. */
    val declining: String? = null,
    val error: Pair<String, InvitationError>? = null,
    /** Message bref après une acceptation sans liste à ouvrir (expirée, déjà utilisée). */
    val outcome: AcceptOutcome? = null,
    /** Liste à ouvrir, consommée par la navigation. */
    val openList: String? = null,
    /** Message bref après un signalement ou un blocage (#173), consommé par l'écran. */
    val notice: ModerationOutcome? = null,
    /** Invitation dont le signalement ou le blocage est en cours. */
    val moderating: String? = null,
) {
    /** Une réponse est en cours d'envoi : les boutons de toutes les cartes attendent. */
    val isAnswering: Boolean get() = accepting != null || declining != null

    /** Relecture montrée par l'indicateur. */
    val isReading: Boolean get() = refreshing || (loading && !isLoaded)
}

/** Relectures des invitations d'un compte, numérotées dans l'ordre de départ. */
private class InvitationReads {
    /** En cours ; vrai : demandée par la personne. */
    private val running = mutableMapOf<Int, Boolean>()
    private var last = 0
    private var shown = 0

    /** Invitations traitées ici, et dernière relecture partie avant : sa réponse les contient peut-être encore. */
    private val settled = mutableMapOf<Uuid, Int>()

    val isRunning: Boolean get() = running.isNotEmpty()
    val isAsked: Boolean get() = running.containsValue(true)

    fun start(byUser: Boolean): Int = (++last).also { running[it] = byUser }

    /** Ce qu'il faut montrer ; `null` : échec, ou réponse plus ancienne que celle déjà montrée. */
    fun finish(
        number: Int,
        received: List<ReceivedInvitation>?,
    ): List<ReceivedInvitation>? {
        running.remove(number)
        if (received == null || number < shown) return null
        shown = number
        return received.filterNot { number <= (settled[it.id] ?: 0) }
    }

    fun settle(id: Uuid) {
        settled[id] = last
    }
}

/**
 * Invitations reçues (#87 §1.2, maquette §5) : `my_invitations()` à l'ouverture de « Mes listes », après une connexion
 * et sur un signal `invitations`. Compte e-mail seulement : un anonyme n'en a pas. Accepter = descente de la liste,
 * puis elle s'ouvre. [accountIds] : compte e-mail connecté ; un autre compte repart de zéro.
 */
@Suppress("TooManyFunctions") // réponses, relectures et modération d'une même liste de cartes
class InvitationsViewModel(
    private val service: SharingService?,
    isEmailAccount: Flow<Boolean> = flowOf(false),
    reloads: Flow<Unit> = emptyFlow(),
    accountIds: Flow<String?> = emptyFlow(),
    /** Signaler et bloquer (#173) ; `null` sans Supabase. */
    private val moderation: ModerationService? = null,
) : ViewModel() {
    private val state = MutableStateFlow(InvitationsUiState())
    val uiState: StateFlow<InvitationsUiState> = state.asStateFlow()

    private var email = false

    /** Compte en cours : une réponse partie sous un autre (déconnexion, changement de compte) est ignorée. */
    private var session = 0

    private var reads = InvitationReads()

    init {
        viewModelScope.launch {
            isEmailAccount.distinctUntilChanged().collect { isEmail ->
                restart(isEmail)
                if (isEmail) reload()
            }
        }
        viewModelScope.launch {
            var known: String? = null
            accountIds.filterNotNull().collect { id ->
                val other = known != null && known != id
                known = id
                if (other && email) {
                    restart(isEmail = true)
                    reload()
                }
            }
        }
        viewModelScope.launch { reloads.collect { reload() } }
    }

    private fun restart(isEmail: Boolean) {
        email = isEmail
        session++
        reads = InvitationReads()
        state.value = InvitationsUiState()
    }

    /** Relecture silencieuse : hors ligne, la liste affichée reste. */
    fun reload() = read(byUser = false)

    /** Relecture demandée par la personne : l'indicateur le montre. */
    fun refresh() = read(byUser = true)

    private fun read(byUser: Boolean) {
        val remote = service ?: return
        if (!email) return
        val at = session
        val number = reads.start(byUser)
        showReading()
        viewModelScope.launch {
            val received =
                try {
                    remote.myInvitations()
                } catch (_: SharingFailure) {
                    null
                }
            if (at != session) return@launch
            val left = reads.finish(number, received)
            state.update {
                when {
                    left != null -> it.copy(invitations = left, isLoaded = true, readFailed = false)

                    // Silencieuse, une relecture en échec ne dit rien : la liste affichée garde son dernier état, échec
                    // compris (sinon, hors ligne, « Aucune invitation » remplacerait « Invitations non relues »).
                    received == null -> it.copy(readFailed = byUser || !it.isLoaded || it.readFailed)

                    else -> it
                }
            }
            showReading()
        }
    }

    private fun showReading() = state.update { it.copy(loading = reads.isRunning, refreshing = reads.isAsked) }

    fun accept(invitation: ReceivedInvitation) {
        val remote = service ?: return
        if (state.value.isAnswering) return
        val id = invitation.id.toString()
        val at = session
        state.update { it.copy(accepting = id, error = null) }
        viewModelScope.launch {
            try {
                val acceptance = remote.acceptInvitation(invitation.id)
                if (at != session) return@launch
                val outcome = SharingDecisions.acceptOutcome(acceptance.status)
                settle(invitation.id)
                state.update { current ->
                    current.copy(
                        accepting = null,
                        openList = acceptance.listId?.toString()?.takeIf { outcome.opensList },
                        outcome = outcome.takeUnless { it.opensList },
                    )
                }
            } catch (e: SharingFailure) {
                if (at == session) state.update { it.copy(accepting = null, error = id to errorOf(e)) }
            }
        }
    }

    /** Refus confirmé : définitif côté serveur, la carte disparaît. */
    fun decline(invitation: ReceivedInvitation) {
        val remote = service ?: return
        if (state.value.isAnswering) return
        val id = invitation.id.toString()
        val at = session
        state.update { it.copy(declining = id, error = null) }
        viewModelScope.launch {
            try {
                remote.declineInvitation(invitation.id)
                if (at != session) return@launch
                settle(invitation.id)
                state.update { it.copy(declining = null) }
            } catch (e: SharingFailure) {
                if (at == session) state.update { it.copy(declining = null, error = id to errorOf(e)) }
            }
        }
    }

    /** Refusée depuis son lien : sa carte part aussitôt, sans attendre une relecture. */
    fun invitationDeclined(id: Uuid) = settle(id)

    private fun settle(id: Uuid) {
        reads.settle(id)
        state.update { current -> current.copy(invitations = current.invitations.filterNot { it.id == id }) }
    }

    fun listOpened() = state.update { it.copy(openList = null) }

    fun outcomeShown() = state.update { it.copy(outcome = null) }

    /**
     * « Signaler » (#173) ; [block] : « Signaler et bloquer », l'expéditeur est bloqué et l'invitation refusée par le
     * serveur (elle disparaît). Un simple signalement laisse l'invitation : la personne peut encore la refuser.
     */
    fun report(
        invitation: ReceivedInvitation,
        block: Boolean,
    ) = moderate(invitation, failedBlock = false) { remote ->
        remote.reportContent(ContentReportKind.Invitation, invitation.id.toString(), block)
        if (block) ModerationOutcome.ReportedAndBlocked(invitation.inviterName) else ModerationOutcome.Reported
    }

    /**
     * « Bloquer {prénom} » : l'invitation en attente est refusée par le serveur, elle disparaît. `my_invitations` ne
     * donne pas l'expéditeur : la RPC `invitation_sender` le résout d'abord.
     */
    fun block(invitation: ReceivedInvitation) =
        moderate(invitation, failedBlock = true) { remote ->
            val inviter = invitation.inviterId?.toString() ?: remote.invitationSender(invitation.id.toString())
            remote.blockUser(inviter)
            ModerationOutcome.Blocked(invitation.inviterName)
        }

    fun noticeShown() = state.update { it.copy(notice = null) }

    /** Actions du menu « ⋮ » des cartes ; `null` sans service de modération (pas de menu). */
    val moderationActions: InvitationModeration? =
        moderation?.let { InvitationModeration(onReport = ::report, onBlock = ::block) }

    private fun moderate(
        invitation: ReceivedInvitation,
        failedBlock: Boolean,
        action: suspend (ModerationService) -> ModerationOutcome,
    ) {
        val remote = moderation ?: return
        if (state.value.moderating != null) return
        val at = session
        state.update { it.copy(moderating = invitation.id.toString()) }
        viewModelScope.launch {
            val notice =
                try {
                    action(remote)
                } catch (e: ModerationFailure) {
                    // Invitation révoquée, expirée ou acceptée ailleurs : réessayer échouerait toujours.
                    if (e.kind == ContentReportErrorKind.NotFound) {
                        ModerationOutcome.Gone
                    } else {
                        ModerationOutcome.Failed(e.kind, failedBlock)
                    }
                }
            // Compte changé entre-temps : cette réponse ne concerne plus l'écran.
            if (at != session) return@launch
            val leaves = notice != ModerationOutcome.Reported && notice !is ModerationOutcome.Failed
            if (leaves) settle(invitation.id)
            state.update { it.copy(moderating = null, notice = notice) }
            // Les autres invitations du compte bloqué sont refusées aussi : la relecture montre l'état réel.
            if (leaves) reload()
        }
    }
}

private fun errorOf(failure: SharingFailure) =
    if (failure.kind == InviteErrorKind.Offline) InvitationError.Offline else InvitationError.Failed

/** Carte d'une invitation ouverte par son lien (`preview_invitation`). */
@Immutable
data class InvitationLinkUiState(
    val loading: Boolean = true,
    val preview: InvitationPreview? = null,
    val card: InvitationCardState? = null,
    /** Adresse du compte connecté, pour l'avertissement « autre adresse ». */
    val accountEmail: String? = null,
    val accepting: Boolean = false,
    val error: InvitationError? = null,
    val outcome: AcceptOutcome? = null,
    val openList: String? = null,
    /** Refus en cours d'envoi. */
    val declining: Boolean = false,
    /** Invitation refusée : l'écran se ferme. */
    val declined: Uuid? = null,
    /** Jeton plus en mémoire (processus relancé) : le lien est à rouvrir. */
    val missing: Boolean = false,
) {
    val isAnswering: Boolean get() = accepting || declining

    /** Refus possible : seulement une invitation à mon adresse (`decline_invitation` l'exige). Même règle qu'iOS. */
    val canDecline: Boolean get() = card == InvitationCardState.Acceptable && preview?.invitationId != null
}

/**
 * Invitation ouverte par `parcourses://invitation#<jeton>` (#87 §1.3) : le jeton reste en mémoire, jamais écrit sur le
 * disque. Compte e-mail seulement : un anonyme passe d'abord par la connexion.
 */
class InvitationLinkViewModel(
    private val token: String?,
    private val service: SharingService?,
    private val accountEmail: suspend () -> String? = { null },
) : ViewModel() {
    private val state = MutableStateFlow(InvitationLinkUiState())
    val uiState: StateFlow<InvitationLinkUiState> = state.asStateFlow()

    init {
        load()
    }

    fun retry() = load()

    private fun load() {
        val remote = service
        if (token == null || remote == null) {
            state.update { it.copy(loading = false, missing = token == null, card = InvitationCardState.Invalid) }
            return
        }
        state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val preview = remote.previewInvitation(token)
                val card = SharingDecisions.invitationCardState(preview.status, preview.emailMatches == true)
                // Adresse du compte, pour l'avertissement seulement : une session illisible (trousseau verrouillé) ne
                // doit pas faire tomber l'écran.
                val email =
                    runCatching { accountEmail() }
                        .onFailure { if (it is CancellationException) throw it }
                        .getOrNull()
                state.update { it.copy(loading = false, preview = preview, card = card, accountEmail = email) }
                // Déjà membre : acceptation idempotente, la liste s'ouvre.
                if (card == InvitationCardState.AlreadyMember) accept()
            } catch (e: SharingFailure) {
                state.update { it.copy(loading = false, error = errorOf(e)) }
            }
        }
    }

    fun accept() {
        val remote = service
        val link = token
        if (remote == null || link == null || state.value.isAnswering) return
        state.update { it.copy(accepting = true, error = null) }
        viewModelScope.launch {
            try {
                val acceptance = remote.acceptInvitation(link)
                val outcome = SharingDecisions.acceptOutcome(acceptance.status)
                val card =
                    when (outcome) {
                        AcceptOutcome.Used -> InvitationCardState.Used
                        AcceptOutcome.Expired -> InvitationCardState.Expired
                        AcceptOutcome.Invalid -> InvitationCardState.Invalid
                        AcceptOutcome.RateLimited -> InvitationCardState.RateLimited
                        AcceptOutcome.Joined, AcceptOutcome.AlreadyMember -> state.value.card
                    }
                state.update {
                    it.copy(
                        accepting = false,
                        card = card,
                        outcome = outcome,
                        openList = acceptance.listId?.toString()?.takeIf { outcome.opensList },
                    )
                }
            } catch (e: SharingFailure) {
                state.update { it.copy(accepting = false, error = errorOf(e)) }
            }
        }
    }

    /** Refus confirmé, définitif côté serveur : l'écran se ferme. */
    fun decline() {
        val remote = service ?: return
        val id =
            state.value
                .takeIf { it.canDecline && !it.isAnswering }
                ?.preview
                ?.invitationId ?: return
        state.update { it.copy(declining = true, error = null) }
        viewModelScope.launch {
            try {
                remote.declineInvitation(id)
                state.update { it.copy(declined = id) }
            } catch (e: SharingFailure) {
                state.update { it.copy(declining = false, error = errorOf(e)) }
            }
        }
    }

    fun listOpened() = state.update { it.copy(openList = null) }
}
