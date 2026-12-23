package fr.parcourses.core.data.account

import android.util.Log
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.USER_BANNED_CODE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Pourquoi une suppression n'est pas allée au bout. Mêmes noms qu'iOS. */
enum class AccountDeletionError {
    /** La requête n'est jamais partie (pas de réseau, hôte introuvable) : rien n'a été touché. */
    Offline,

    /** Le serveur a refusé pour de bon : rien n'a été effacé, la synchronisation a repris. */
    Refused,

    /**
     * Compte suspendu (#336), découvert après une confirmation qui annonçait aussi le serveur : rien n'a été effacé. La
     * personne peut effacer l'appareil seul, après une confirmation qui le dit.
     */
    Suspended,

    /**
     * Le serveur n'a pas confirmé, ou l'appareil n'a pas fini sa purge : le drapeau reste, la synchronisation reste
     * arrêtée. « Réessayer » ([AccountDeletion.run]) ou « Annuler » ([AccountDeletion.cancel]).
     */
    Unknown,
}

sealed interface AccountDeletionOutcome {
    /** Compte supprimé (ou build sans serveur), appareil purgé, nouveau compte anonyme vide. */
    data object Deleted : AccountDeletionOutcome

    /**
     * Reprise sans session locale (ou avec la session d'un autre compte) : l'appareil est purgé, mais le serveur n'a
     * pas pu être atteint. Compte anonyme : ses données partiront avec la purge des comptes inactifs (365 jours).
     * Compte e-mail ([emailAccount]) : purgé après 3 ans sans utilisation, prévenu par e-mail au moins 30 jours avant
     * (#118), ou plus tôt sur demande écrite (`/supprimer-mes-donnees/`). [emailAccount] vient du drapeau (#122) : la
     * purge a déjà effacé `account.kind`.
     */
    data class DeletedLocally(
        val emailAccount: Boolean,
        /** Demandé ainsi ([AccountDeletion.run]) : le compte reste sur le serveur jusqu'à une demande écrite. */
        val deviceOnly: Boolean = false,
    ) : AccountDeletionOutcome

    /** « Annuler » : le compte existe toujours, ou rien ne prouve le contraire ; la synchronisation a repris. */
    data object Cancelled : AccountDeletionOutcome

    /** [retrySoon] : « Annuler » trop tôt après la dernière tentative, « Réessayez dans un instant. ». */
    data class Failed(
        val error: AccountDeletionError,
        val retrySoon: Boolean = false,
        /** Seule la purge de l'appareil était demandée : le doute ne porte pas sur le serveur. */
        val deviceOnly: Boolean = false,
    ) : AccountDeletionOutcome
}

/** Ce que l'app fait autour de la suppression, hors de la base et du serveur. Chaque étape est rejouable. */
interface AccountDeletionHost {
    /** Étape 1 : travaux WorkManager annulés, moteur arrêté une fois sa passe en cours finie. */
    suspend fun suspendSync()

    /** Étape 2 : Live Update retirée et arrêtée, mode courses fermé **sans** `closeVisit`. Préférences gardées. */
    suspend fun endShopping()

    /**
     * Étape 4, base vidée : notification retirée encore une fois et préférences de la Live Update effacées. Un échec
     * lève : le drapeau reste.
     */
    suspend fun clearLocalState()

    /** Refus, ou « Annuler » : la Live Update et la synchronisation reprennent comme avant. */
    fun resumeSync()

    /** Étape 5, drapeau effacé : état de l'app recréé, navigation sur les listes, synchronisation replanifiée. */
    suspend fun rebuild()
}

/** Délais de la suppression. */
data class AccountDeletionTiming(
    /** Limite de chaque appel au serveur (RPC, vérification, nouveau compte). */
    val timeout: Duration = 15.seconds,
    /** « Annuler » n'est cru qu'après ce délai depuis la dernière tentative : une RPC lente peut encore aboutir. */
    val cancelAfter: Duration = 30.seconds,
    val now: () -> Instant = { Clock.System.now() },
)

/**
 * « Supprimer mes données » (#68 §5.3), même déroulé et mêmes règles qu'iOS :
 * 1. drapeau `account.deletion` écrit tout de suite, puis complété du compte de la session ; synchronisation arrêtée ;
 * 2. Live Update et mode courses fermés ([AccountDeletionHost.endShopping]) ;
 * 3. suppression sur le serveur ([RemoteGateway.deleteAccount]), l'heure de la tentative écrite **avant** l'envoi ;
 * 4. purge de l'appareil ([LocalDataPurge], [AccountDeletionHost.clearLocalState]), puis
 *    [RemoteGateway.signOutLocally] ;
 * 5. drapeau effacé **en dernier**, puis `ensureSession` : marqueurs vides, le nouveau compte est adopté sans
 *    reprise de compte, donc sans renvoi des données effacées.
 *
 * Un stockage de session bloqué ([isSessionStorageStuck], #51) compte comme une session absente : l'appareil seul.
 *
 * Compte e-mail suspendu ou sans session (#336) : la confirmation annonce l'appareil seul ([run], `deviceOnly`), et le
 * serveur n'est jamais appelé. Une suspension découverte en route n'efface rien ([AccountDeletionError.Suspended]).
 *
 * Seuls les codes GoTrue de [DELETION_PROOFS] prouvent que le compte n'existe plus. Un refus ou une requête jamais
 * partie n'effacent le drapeau qu'à la **première** tentative ; ensuite, il faut que la vérification trouve le
 * compte. Tout le reste est un doute : le drapeau reste.
 *
 * Tant que le drapeau existe, ni synchronisation ni création de compte ([DeletionGuardedGateway],
 * `SyncDependencies.isAccountDeletionPending`). Le processus peut mourir à toute étape : [resumePending] reprend au
 * lancement. Sans [gateway] (build sans Supabase), seul l'appareil est purgé (§5.7).
 */
@Suppress("TooManyFunctions")
class AccountDeletion(
    private val gateway: RemoteGateway?,
    private val flag: AccountDeletionFlag,
    private val purge: LocalDataPurge,
    private val host: AccountDeletionHost,
    private val isOnline: () -> Boolean,
    private val timing: AccountDeletionTiming = AccountDeletionTiming(),
    /** Drapeau `account.kind` de l'appareil, noté dans le drapeau de suppression avant que la purge ne l'efface. */
    private val accountKind: () -> AccountKind = { AccountKind.Anonymous },
    /**
     * Stockage de la session « bloqué » : la clé ne s'ouvre plus depuis plusieurs essais (`SessionMaintenance`, #51).
     * La session ne se relira pas : elle compte comme absente (C3), sans quoi le doute ne se lèverait jamais.
     */
    private val isSessionStorageStuck: () -> Boolean = { false },
    /** Compte suspendu d'après le serveur : le SDK a pu effacer sa session avant l'appel (#336). */
    private val isAccountSuspended: () -> Boolean = { false },
) {
    /** Une seule suppression à la fois : un double appui, ou la reprise au lancement pendant une demande. */
    private val lock = Mutex()

    /** Une suppression a commencé et n'est pas finie (drapeau présent). Lit le disque : hors du fil principal. */
    val isPending: Boolean get() = flag.isPending

    /**
     * Nouvelle demande (après confirmation), ou « Réessayer » si une suppression est déjà en cours : elle garde alors
     * sa portée. [deviceOnly] : la confirmation annonçait que le compte reste sur le serveur.
     */
    suspend fun run(deviceOnly: Boolean = false): AccountDeletionOutcome =
        lock.withLock {
            if (flag.read() == null) {
                // Le réseau est exigé (D1) : vérifié avant de toucher à quoi que ce soit.
                if (gateway != null && !deviceOnly && !isOnline()) {
                    return@withLock AccountDeletionOutcome.Failed(AccountDeletionError.Offline)
                }
                // Le drapeau d'abord (C7) : aucun compte ne doit pouvoir naître pendant qu'on lit la session. Le type
                // de compte y est noté tout de suite : la purge efface `account.kind`, une reprise le lira ici (#122).
                val requested = AccountDeletionPhase.Requested
                val marker = AccountDeletionMarker(requested, null, null, accountKind(), deviceOnly)
                flag.write(marker)
                if (!deviceOnly) sessionAccount()?.let { id -> flag.write(marker.copy(accountId = id)) }
            }
            proceed()
        }

    /** Au lancement : reprend une suppression interrompue par la mort du processus. `null` s'il n'y en a pas. */
    suspend fun resumePending(): AccountDeletionOutcome? =
        lock.withLock { if (flag.read() == null) null else proceed() }

    /**
     * « Annuler », proposé quand la suppression n'est pas confirmée (C2). Le drapeau n'est effacé que si la dernière
     * tentative date d'au moins [AccountDeletionTiming.cancelAfter] et qu'une vérification trouve encore le compte,
     * ou s'il n'y a plus de session locale (aucune preuve possible : la personne garde ses données). Une preuve de
     * suppression termine la purge.
     */
    @Suppress("TooGenericExceptionCaught") // Une panne locale garde le drapeau : jamais de reprise à moitié.
    suspend fun cancel(): AccountDeletionOutcome =
        lock.withLock {
            val marker = flag.read() ?: return@withLock AccountDeletionOutcome.Cancelled
            try {
                cancelPending(marker)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Annulation interrompue : ${e.javaClass.simpleName}")
                AccountDeletionOutcome.Failed(AccountDeletionError.Unknown, deviceOnly = marker.deviceOnly)
            }
        }

    @Suppress("ReturnCount") // Une garde par règle de C2.
    private suspend fun cancelPending(marker: AccountDeletionMarker): AccountDeletionOutcome {
        // Build sans serveur : « Annuler » ne relance pas la purge, l'appareil garde ce qui reste.
        val remote = gateway ?: return abandon(AccountDeletionOutcome.Cancelled)
        if (marker.phase == AccountDeletionPhase.ServerDeleted) return finish(AccountDeletionOutcome.Deleted)
        if (marker.deviceOnly) return abandon(AccountDeletionOutcome.Cancelled)
        val last = marker.lastAttemptAt
        if (last != null && timing.now() - last < timing.cancelAfter) {
            return AccountDeletionOutcome.Failed(AccountDeletionError.Unknown, retrySoon = true)
        }
        return when (verify(remote, marker)) {
            ServerState.Gone -> {
                deleted()
            }

            ServerState.Exists, ServerState.NoSession, ServerState.Suspended -> {
                abandon(AccountDeletionOutcome.Cancelled)
            }

            ServerState.Refused, ServerState.NotSent, ServerState.Unreachable -> {
                AccountDeletionOutcome.Failed(AccountDeletionError.Unknown)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught", "ReturnCount") // Toute panne locale garde le drapeau ; gardes d'étapes.
    private suspend fun proceed(): AccountDeletionOutcome {
        try {
            host.suspendSync()
            host.endShopping()
            val marker = flag.read() ?: return AccountDeletionOutcome.Cancelled
            val remote = gateway
            if (remote == null || marker.phase == AccountDeletionPhase.ServerDeleted) {
                return finish(AccountDeletionOutcome.Deleted)
            }
            if (marker.deviceOnly) {
                val email = marker.accountKind == AccountKind.Email
                return finish(AccountDeletionOutcome.DeletedLocally(emailAccount = email, deviceOnly = true))
            }
            return when (deleteOnServer(remote, marker)) {
                ServerState.Gone -> {
                    deleted()
                }

                ServerState.NoSession -> {
                    finishWithoutSession(marker)
                }

                ServerState.Suspended -> {
                    suspended(marker)
                }

                ServerState.Refused -> {
                    abandon(AccountDeletionOutcome.Failed(AccountDeletionError.Refused))
                }

                ServerState.NotSent -> {
                    abandon(AccountDeletionOutcome.Failed(AccountDeletionError.Offline))
                }

                ServerState.Exists, ServerState.Unreachable -> {
                    AccountDeletionOutcome.Failed(AccountDeletionError.Unknown)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Base ou stockage indisponibles : le drapeau reste, la suppression reprendra (« Réessayer », lancement).
            Log.w(TAG, "Suppression interrompue : ${e.javaClass.simpleName}")
            val deviceOnly = runCatching { flag.read()?.deviceOnly }.getOrNull() == true
            return AccountDeletionOutcome.Failed(AccountDeletionError.Unknown, deviceOnly = deviceOnly)
        }
    }

    /**
     * Pas de session pour atteindre le serveur : l'appareil seul (C3). Le type de compte vient du drapeau ; écrit avant
     * #122, il n'y est pas, et `account.kind` le donne encore s'il n'a pas été purgé. Il est alors noté avant la purge,
     * qui efface `account.kind`, pour une nouvelle interruption.
     */
    private suspend fun finishWithoutSession(marker: AccountDeletionMarker): AccountDeletionOutcome {
        val kind = marker.accountKind ?: accountKind()
        flag.read()?.takeIf { it.accountKind == null }?.let { flag.write(it.copy(accountKind = kind)) }
        return finish(AccountDeletionOutcome.DeletedLocally(emailAccount = kind == AccountKind.Email))
    }

    /**
     * Le serveur connaît le compte et refuse sa session : il existe toujours, rien n'a été supprimé. Un compte anonyme
     * n'a pas d'autre choix à proposer : il suit la règle d'une session absente (C3).
     */
    private suspend fun suspended(marker: AccountDeletionMarker): AccountDeletionOutcome =
        if ((marker.accountKind ?: accountKind()) == AccountKind.Email) {
            abandon(AccountDeletionOutcome.Failed(AccountDeletionError.Suspended))
        } else {
            finishWithoutSession(marker)
        }

    /** Le serveur a supprimé : l'étape est retenue, puis l'appareil est purgé. */
    private suspend fun deleted(): AccountDeletionOutcome {
        flag.read()?.let { flag.write(it.copy(phase = AccountDeletionPhase.ServerDeleted)) }
        return finish(AccountDeletionOutcome.Deleted)
    }

    /** Rien n'a été effacé : le drapeau part et tout reprend. */
    private fun abandon(outcome: AccountDeletionOutcome): AccountDeletionOutcome {
        flag.clear()
        host.resumeSync()
        return outcome
    }

    /** Étapes 4 et 5. Rejouable : une base vide et une session absente le restent. */
    private suspend fun finish(outcome: AccountDeletionOutcome): AccountDeletionOutcome {
        purge.run()
        host.clearLocalState()
        gateway?.signOutLocally()
        flag.clear()
        gateway?.let { signIn(it) }
        host.rebuild()
        Log.i(TAG, "Données supprimées")
        return outcome
    }

    private enum class ServerState { Gone, Exists, NoSession, Suspended, Refused, NotSent, Unreachable }

    @Suppress("ReturnCount") // Session, envoi, classement : une issue par cas.
    private suspend fun deleteOnServer(
        remote: RemoteGateway,
        marker: AccountDeletionMarker,
    ): ServerState {
        // Session présente, ou illisible pour l'instant : la RPC dira le reste.
        localSession(remote, marker).conclusion?.let { return it }
        val current = flag.read() ?: marker
        val first = current.lastAttemptAt == null
        // Avant l'envoi : si la réponse se perd ou que le processus meurt, on saura qu'une tentative a eu lieu.
        flag.write(current.copy(lastAttemptAt = timing.now()))
        val error =
            try {
                withTimeoutOrNull(timing.timeout) { remote.deleteAccount() } ?: return verify(remote, current)
                return ServerState.Gone
            } catch (e: RemoteError) {
                e
            }
        Log.i(TAG, "Suppression non confirmée : ${error.message}")
        val refusal =
            when {
                error is RemoteError.Network && error.notSent -> ServerState.NotSent
                isDefinitive(error) -> ServerState.Refused
                else -> return verify(remote, current)
            }
        if (first) return refusal
        // Une tentative précédente a pu supprimer le compte : le refus n'est cru que si le compte existe encore.
        return when (val state = verify(remote, current)) {
            ServerState.Exists -> refusal
            else -> state
        }
    }

    /**
     * Refus définitif : le serveur a rejeté la requête (4xx autre qu'une session absente ou un refus passager). Le
     * reste (réseau, délai, 5xx, `55P03`, `57014`, `42501`, session, stockage illisible) est un doute.
     */
    private fun isDefinitive(error: RemoteError): Boolean =
        when (error) {
            is RemoteError.Rejected, is RemoteError.Constraint, is RemoteError.DependencyMissing -> true
            is RemoteError.Server -> error.isCappedClientFailure
            else -> false
        }

    private enum class LocalSession(
        /** Ce que la session dit à elle seule, sans interroger le serveur ; `null` : il faut le lui demander. */
        val conclusion: ServerState?,
    ) {
        Present(null),
        None(ServerState.NoSession),
        Suspended(ServerState.Suspended),
        Gone(ServerState.Gone),
        Unknown(null),
    }

    /**
     * Session de l'appareil, comparée au compte du drapeau (C7) : celle d'un autre compte ne peut pas supprimer le
     * bon, elle compte comme absente. Un drapeau sans compte adopte celui de la session.
     */
    @Suppress("ReturnCount") // Une issue par cas.
    private suspend fun localSession(
        remote: RemoteGateway,
        marker: AccountDeletionMarker,
    ): LocalSession {
        val id =
            try {
                withTimeoutOrNull(timing.timeout) { remote.sessionAccountId() }?.toString()
                    ?: return LocalSession.Unknown
            } catch (e: RemoteError.Unauthorized) {
                return when {
                    e.authCode in DELETION_PROOFS -> LocalSession.Gone
                    e.isSuspension() -> LocalSession.Suspended
                    e.noLocalSession -> LocalSession.None
                    else -> LocalSession.Unknown
                }
            } catch (_: RemoteError.SecureStorageLocked) {
                // Clé durablement illisible (#51) : la session ne se relira pas, elle compte comme absente.
                return if (isSessionStorageStuck()) LocalSession.None else LocalSession.Unknown
            } catch (_: RemoteError) {
                return LocalSession.Unknown
            }
        val expected = marker.accountId
        if (expected != null && expected != id) return LocalSession.None
        if (expected == null) flag.read()?.let { flag.write(it.copy(accountId = id)) }
        return LocalSession.Present
    }

    /**
     * Lève le doute (C1) : rafraîchissement forcé puis `getUser`. Seuls les codes de [DELETION_PROOFS] prouvent la
     * suppression ; tout autre refus (`bad_jwt`…) ou erreur locale reste un doute.
     */
    @Suppress("ReturnCount") // Session locale d'abord, puis le serveur.
    private suspend fun verify(
        remote: RemoteGateway,
        marker: AccountDeletionMarker,
    ): ServerState {
        val session = localSession(remote, marker)
        session.conclusion?.let { return it }
        if (session == LocalSession.Unknown) return ServerState.Unreachable
        return try {
            withTimeoutOrNull(timing.timeout) { remote.verifySession(refresh = true) }
                ?.let { ServerState.Exists }
                ?: ServerState.Unreachable
        } catch (e: RemoteError.Unauthorized) {
            when {
                e.authCode in DELETION_PROOFS -> ServerState.Gone
                e.isSuspension() -> ServerState.Suspended
                e.noLocalSession -> ServerState.NoSession
                else -> ServerState.Unreachable
            }
        } catch (e: RemoteError) {
            Log.i(TAG, "Vérification impossible : ${e.message}")
            ServerState.Unreachable
        }
    }

    /** Refus d'un compte suspendu, ou session que le SDK vient d'effacer pour cette raison. */
    private fun RemoteError.Unauthorized.isSuspension() =
        authCode == USER_BANNED_CODE || (noLocalSession && isAccountSuspended())

    /** Compte visé, pour le drapeau. `null` sans session lisible. */
    private suspend fun sessionAccount(): String? =
        try {
            gateway?.let { withTimeoutOrNull(timing.timeout) { it.sessionAccountId() } }?.toString()
        } catch (_: RemoteError) {
            null
        }

    /** Nouveau compte anonyme. Un échec n'empêche rien : la synchronisation le créera plus tard. */
    private suspend fun signIn(remote: RemoteGateway) {
        try {
            withTimeoutOrNull(timing.timeout) { remote.ensureSession() }
        } catch (e: RemoteError) {
            Log.i(TAG, "Nouveau compte reporté : ${e.message}")
        }
    }

    companion object {
        private const val TAG = "AccountDeletion"

        /** Codes GoTrue qui prouvent que le compte n'existe plus (contrat 68.1, règle commune C1). */
        val DELETION_PROOFS = setOf("user_not_found", "refresh_token_not_found", "session_not_found")
    }
}
