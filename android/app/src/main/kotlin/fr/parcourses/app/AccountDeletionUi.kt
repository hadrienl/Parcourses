package fr.parcourses.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.data.account.AccountDeletion
import fr.parcourses.core.data.account.AccountDeletionError
import fr.parcourses.core.data.account.AccountDeletionOutcome
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Où en est « Supprimer mes données » (#68), pour toute l'app : la suppression survit à l'écran qui l'a lancée. */
sealed interface AccountDeletionState {
    data object Idle : AccountDeletionState

    /** Voile « Suppression… », non annulable. */
    data object Running : AccountDeletionState

    /** « Vos données ont été supprimées. », par-dessus l'écran Listes vide. */
    data object Done : AccountDeletionState

    /**
     * Relance sans session locale (C3) : l'appareil est vide, le serveur hors d'atteinte. Compte anonyme : la purge des
     * inactifs le supprimera après 365 jours. [emailAccount] : après 3 ans (#118), ou plus tôt si la personne nous
     * écrit (« Écrire un e-mail », #122).
     */
    data class DoneLocally(
        val emailAccount: Boolean = false,
        /** Annoncé avant la confirmation (compte suspendu ou sans session, #336). */
        val deviceOnly: Boolean = false,
    ) : AccountDeletionState

    /** [retrySoon] : « Annuler » trop tôt après la dernière tentative (C2). */
    data class Failed(
        val error: AccountDeletionError,
        val retrySoon: Boolean = false,
        val deviceOnly: Boolean = false,
    ) : AccountDeletionState
}

/**
 * Porte la suppression ([AccountDeletion]) dans [scope], celui de l'app : quitter la page ne l'interrompt pas.
 * Une seule à la fois : un double appui ne lance rien de plus. Le type du compte supprimé vient de l'issue, qui le
 * tient du drapeau de suppression (#122) : la purge a déjà effacé `account.kind`.
 */
class AccountDeletionController(
    private val deletion: AccountDeletion,
    private val scope: CoroutineScope,
) {
    private val current = MutableStateFlow<AccountDeletionState>(AccountDeletionState.Idle)
    val state: StateFlow<AccountDeletionState> = current.asStateFlow()

    /** Après confirmation, ou « Réessayer ». `false` si une suppression tourne déjà. */
    fun start(deviceOnly: Boolean = false): Boolean = launch(deviceOnly) { deletion.run(deviceOnly) }

    /**
     * Au lancement, si le drapeau existe : la suppression interrompue reprend, voile affiché. `true` dès que le
     * drapeau existe, même si une suppression tourne déjà : le lancement ne doit alors rien démarrer d'autre. Lit le
     * disque : jamais sur le fil principal.
     */
    fun resumeAtLaunch(): Boolean {
        if (!deletion.isPending) return false
        launch { deletion.resumePending() ?: AccountDeletionOutcome.Cancelled }
        return true
    }

    /** « Annuler », quand la suppression n'est pas confirmée. */
    fun cancel(): Boolean = launch { deletion.cancel() }

    /** Message lu et fermé. Le doute, lui, ne se ferme que par « Réessayer » ou « Annuler » (C5). */
    fun acknowledge() {
        current.update { if (it == AccountDeletionState.Running) it else AccountDeletionState.Idle }
    }

    /** [deviceOnly] : portée demandée, gardée dans l'échec pour que « Réessayer » ne vise pas le serveur. */
    private fun launch(
        deviceOnly: Boolean = false,
        work: suspend () -> AccountDeletionOutcome,
    ): Boolean {
        // Prise atomique du voile : de deux appels simultanés, un seul lance la suppression.
        while (true) {
            val seen = current.value
            if (seen == AccountDeletionState.Running) return false
            if (current.compareAndSet(seen, AccountDeletionState.Running)) break
        }
        scope.launch {
            // Le voile ne doit jamais rester, même sur une erreur que rien ne rattrape.
            val failure = AccountDeletionState.Failed(AccountDeletionError.Unknown, deviceOnly = deviceOnly)
            var result: AccountDeletionState = failure
            try {
                result = outcome(failure, work)
            } finally {
                current.value = result
            }
        }
        return true
    }

    @Suppress("TooGenericExceptionCaught") // Le voile ne doit jamais rester : toute panne devient un doute.
    private suspend fun outcome(
        failure: AccountDeletionState,
        work: suspend () -> AccountDeletionOutcome,
    ): AccountDeletionState =
        try {
            when (val result = work()) {
                AccountDeletionOutcome.Deleted -> {
                    AccountDeletionState.Done
                }

                is AccountDeletionOutcome.DeletedLocally -> {
                    AccountDeletionState.DoneLocally(result.emailAccount, result.deviceOnly)
                }

                AccountDeletionOutcome.Cancelled -> {
                    AccountDeletionState.Idle
                }

                is AccountDeletionOutcome.Failed -> {
                    AccountDeletionState.Failed(result.error, result.retrySoon, result.deviceOnly)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Suppression interrompue : ${e.javaClass.simpleName}")
            failure
        }

    private companion object {
        const val TAG = "AccountDeletion"
    }
}

/** Section « Vos données ». [localOnly] : build sans Supabase, l'appareil seul est purgé (§5.7). */
data class AccountDeletionUiState(
    val confirming: Boolean = false,
    /** Une visite est ouverte : la confirmation prévient que les courses seront interrompues. */
    val visitOpen: Boolean = false,
    val running: Boolean = false,
    val localOnly: Boolean = false,
    /** Compte e-mail suspendu ou sans session (#336) : l'appareil seul, le compte reste sur le serveur. */
    val deviceOnly: Boolean = false,
)

data class AccountDeletionActions(
    val onRequest: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/**
 * Compte e-mail que le serveur ne peut pas supprimer d'ici (#336) : suspendu, ou sans session enregistrée. Un refus
 * passager, session présente (`needsSignIn` seul), garde le chemin ordinaire ; un stockage illisible aussi.
 */
internal suspend fun deletesDeviceOnly(
    account: AccountState,
    gateway: RemoteGateway?,
): Boolean =
    when {
        gateway == null || account.kind != AccountKind.Email -> {
            false
        }

        account.suspended -> {
            true
        }

        else -> {
            try {
                gateway.storedSessionAccount() == null
            } catch (_: RemoteError) {
                false
            }
        }
    }

/** Confirmation, sur Connexion utilisateur. Le déroulé, lui, est porté par [AccountDeletionController]. */
class AccountDeletionViewModel(
    deletion: StateFlow<AccountDeletionState>,
    private val hasOpenVisit: suspend () -> Boolean,
    private val start: (deviceOnly: Boolean) -> Boolean,
    localOnly: Boolean,
    /** Le serveur ne peut pas supprimer le compte ([deletesDeviceOnly]) : relu avant la confirmation, qui l'annonce. */
    private val isDeviceOnly: suspend () -> Boolean = { false },
) : ViewModel() {
    private val deviceOnly = MutableStateFlow(false)
    private val confirming = MutableStateFlow(false)
    private val visitOpen = MutableStateFlow(false)
    private var request: Job? = null

    val state: StateFlow<AccountDeletionUiState> =
        combine(deletion, confirming, visitOpen, deviceOnly) { current, isConfirming, open, device ->
            val running = current == AccountDeletionState.Running
            AccountDeletionUiState(isConfirming && !running, open, running, localOnly, device)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AccountDeletionUiState(localOnly = localOnly))

    val actions = AccountDeletionActions(onRequest = ::request, onConfirm = ::confirm, onDismiss = ::dismiss)

    /** Un double appui n'ouvre qu'une confirmation. */
    private fun request() {
        if (request?.isActive == true || confirming.value || state.value.running) return
        request =
            viewModelScope.launch {
                // Lecture impossible : la confirmation s'ouvre quand même, sans la phrase sur les courses.
                val open = runCatching { hasOpenVisit() }.getOrDefault(false)
                // `runCatching` avale l'annulation : écran quitté pendant la lecture, rien ne s'ouvre au retour.
                ensureActive()
                visitOpen.value = open
                deviceOnly.value = isDeviceOnly()
                confirming.value = true
            }
    }

    /** À l'affichage de la page, et quand l'état du compte change. La confirmation ouverte garde sa portée. */
    suspend fun refreshScope() {
        val device = isDeviceOnly()
        if (!confirming.value) deviceOnly.value = device
    }

    /** Un double appui sur « Supprimer » ne lance qu'une suppression. */
    private fun confirm() {
        if (!confirming.compareAndSet(expect = true, update = false)) return
        // La portée lue dans la confirmation, même si l'état du compte a changé depuis.
        start(deviceOnly.value)
    }

    private fun dismiss() {
        request?.cancel()
        confirming.value = false
    }
}

/**
 * Section « Vos données » de Connexion utilisateur (#336) : « Supprimer mes données… », sa phrase, sa confirmation.
 * [isEmailAccount] : l'adresse et le prénom partent aussi (mêmes textes qu'iOS, `AccountDeletionTexts`). Compte
 * suspendu ou sans session : rien ne partira du serveur ; la page, puis la confirmation, le disent.
 */
@Composable
internal fun AccountDeletionSection(
    state: AccountDeletionUiState,
    actions: AccountDeletionActions,
    isEmailAccount: Boolean = false,
) {
    val deviceOnly = state.deviceOnly
    val intro =
        when {
            deviceOnly -> R.string.about_account_body_device
            state.localOnly -> R.string.about_account_body_local
            isEmailAccount -> R.string.about_account_body_email
            else -> R.string.about_account_body
        }
    InfoSection(stringResource(R.string.about_account_title), footer = stringResource(intro)) {
        ActionRow(
            stringResource(if (deviceOnly) R.string.about_account_action_device else R.string.about_account_action),
            actions.onRequest,
            Modifier.testTag(TAG_ACCOUNT_DELETE),
            icon = rememberVectorPainter(Icons.Filled.Delete),
            color = Ticket.colors.destructive,
            enabled = !state.running,
        )
    }
    if (state.confirming) DeletionConfirmDialog(state, actions, isEmailAccount)
}

/** « Supprimer vos données ? » : le texte dit ce qui part, selon le compte. */
@Composable
private fun DeletionConfirmDialog(
    state: AccountDeletionUiState,
    actions: AccountDeletionActions,
    isEmailAccount: Boolean,
) {
    val destructive = Ticket.colors.destructive
    MarketModal {
        AlertDialog(
            onDismissRequest = actions.onDismiss,
            // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des dialogues (#285).
            containerColor = Ticket.colors.paper,
            title = {
                Text(
                    stringResource(
                        if (state.deviceOnly) {
                            R.string.about_account_confirm_title_device
                        } else {
                            R.string.about_account_confirm_title
                        },
                    ),
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS)) {
                    val body =
                        when {
                            state.deviceOnly -> R.string.about_account_confirm_body_device
                            state.localOnly -> R.string.about_account_confirm_body_local
                            isEmailAccount -> R.string.about_account_confirm_body_email
                            else -> R.string.about_account_confirm_body
                        }
                    Text(stringResource(body))
                    if (state.visitOpen) Text(stringResource(R.string.about_account_confirm_visit))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = actions.onConfirm,
                    colors = ButtonDefaults.textButtonColors(contentColor = destructive),
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_DELETE_CONFIRM),
                ) {
                    Text(
                        stringResource(
                            if (state.deviceOnly) {
                                R.string.about_account_confirm_action_device
                            } else {
                                R.string.about_account_confirm_action
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = actions.onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_DELETE_CANCEL),
                ) { Text(stringResource(R.string.about_account_cancel)) }
            },
        )
    }
}

/** Actions des messages de la suppression, quel que soit l'écran affiché. */
data class AccountDeletionOverlayActions(
    val onAcknowledge: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

/**
 * Par-dessus toute l'app : le voile « Suppression… » (bloquant, ni Retour ni appui à côté), puis le résultat. Le doute
 * ne se ferme que par « Réessayer » ou « Annuler » (C5). [localOnly] : build sans Supabase, rien sur « nos serveurs ».
 */
@Composable
internal fun AccountDeletionOverlay(
    state: AccountDeletionState,
    actions: AccountDeletionOverlayActions,
    localOnly: Boolean = false,
) {
    when (state) {
        AccountDeletionState.Idle -> {
            Unit
        }

        AccountDeletionState.Running -> {
            RunningVeil()
        }

        AccountDeletionState.Done -> {
            Message(null, R.string.about_account_done, actions.onAcknowledge)
        }

        is AccountDeletionState.DoneLocally -> {
            DoneLocally(state, actions.onAcknowledge)
        }

        is AccountDeletionState.Failed -> {
            when (state.error) {
                AccountDeletionError.Offline -> {
                    Message(null, R.string.about_account_offline, actions.onAcknowledge)
                }

                AccountDeletionError.Refused -> {
                    Message(null, R.string.about_account_refused, actions.onAcknowledge)
                }

                AccountDeletionError.Suspended -> {
                    Message(null, R.string.about_account_suspended, actions.onAcknowledge)
                }

                AccountDeletionError.Unknown -> {
                    Unconfirmed(state.retrySoon, localOnly || state.deviceOnly, actions)
                }
            }
        }
    }
}

/** Appareil effacé, compte resté sur le serveur : ce qu'il devient, et comment demander sa suppression. */
@Composable
private fun DoneLocally(
    state: AccountDeletionState.DoneLocally,
    onAcknowledge: () -> Unit,
) {
    val context = LocalContext.current
    Message(
        if (state.deviceOnly) {
            R.string.about_account_done_device_title
        } else {
            R.string.about_account_done_local_title
        },
        when {
            state.deviceOnly -> R.string.about_account_done_device_body
            state.emailAccount -> R.string.about_account_done_local_body_email
            else -> R.string.about_account_done_local_body
        },
        onAcknowledge,
        // Compte e-mail resté sur nos serveurs : la demande écrite, comme sur `/supprimer-mes-donnees/` (#122).
        onWrite =
            if (state.emailAccount) {
                {
                    writeDeletionRequest(context)
                    onAcknowledge()
                }
            } else {
                null
            },
    )
}

@Composable
private fun RunningVeil() {
    MarketModal {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        ) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = Ticket.colors.paper,
                modifier = Modifier.testTag(TAG_ACCOUNT_RUNNING),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
                    modifier = Modifier.padding(TicketDimens.spaceL),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(size = 24.dp), color = Ticket.colors.ink)
                    Text(
                        stringResource(R.string.about_account_running),
                        style = MaterialTheme.typography.bodyLarge,
                        color = Ticket.colors.ink,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }
}

/** [onWrite] : bouton « Écrire un e-mail », à côté de « OK ». */
@Composable
private fun Message(
    @StringRes title: Int?,
    @StringRes text: Int,
    onAcknowledge: () -> Unit,
    onWrite: (() -> Unit)? = null,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = onAcknowledge,
            // Le type attendu (lambda composable) passe dans les branches du `if`.
            title = if (title != null) ({ Text(stringResource(title)) }) else null,
            text = {
                Text(
                    stringResource(text),
                    modifier = Modifier.testTag(TAG_ACCOUNT_MESSAGE).semantics { liveRegion = LiveRegionMode.Polite },
                )
            },
            confirmButton = {
                TextButton(onClick = onAcknowledge, modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_OK)) {
                    Text(stringResource(R.string.about_account_ok))
                }
            },
            dismissButton =
                onWrite?.let { write ->
                    {
                        TextButton(
                            onClick = write,
                            modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_WRITE),
                        ) { Text(stringResource(R.string.about_account_write)) }
                    }
                },
        )
    }
}

/**
 * Ouvre la messagerie sur la demande de suppression (#122), adresse et objet remplis. Sans app de messagerie, rien ne
 * s'ouvre : l'adresse reste écrite dans le message, que l'appui referme comme « OK ».
 */
internal fun writeDeletionRequest(context: Context) {
    val intent =
        Intent(Intent.ACTION_SENDTO, DELETION_REQUEST_URI.toUri())
            .putExtra(Intent.EXTRA_SUBJECT, DELETION_REQUEST_SUBJECT)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Log.i("AccountDeletion", "Aucune messagerie pour la demande de suppression")
    } catch (_: SecurityException) {
        // Messagerie dont l'écran n'est pas ouvert aux autres apps : même repli.
        Log.i("AccountDeletion", "Messagerie inaccessible pour la demande de suppression")
    }
}

/** Doute (C5, C6) : ni Retour ni appui à côté ; « Réessayer » ou « Annuler », rien d'autre. */
@Composable
private fun Unconfirmed(
    retrySoon: Boolean,
    localOnly: Boolean,
    actions: AccountDeletionOverlayActions,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.about_account_unconfirmed_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
                    modifier = Modifier.testTag(TAG_ACCOUNT_MESSAGE).semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    val body =
                        if (localOnly) {
                            R.string.about_account_unconfirmed_body_local
                        } else {
                            R.string.about_account_unconfirmed_body
                        }
                    Text(stringResource(body))
                    if (retrySoon) Text(stringResource(R.string.about_account_retry_soon))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = actions.onRetry,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_RETRY),
                ) { Text(stringResource(R.string.about_account_retry)) }
            },
            dismissButton = {
                TextButton(
                    onClick = actions.onCancel,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(TAG_ACCOUNT_UNCONFIRMED_CANCEL),
                ) { Text(stringResource(R.string.about_account_cancel)) }
            },
        )
    }
}

internal const val TAG_ACCOUNT_DELETE = "account-delete"
internal const val TAG_ACCOUNT_DELETE_CONFIRM = "account-delete-confirm"
internal const val TAG_ACCOUNT_DELETE_CANCEL = "account-delete-cancel"
internal const val TAG_ACCOUNT_RUNNING = "account-deletion-running"
internal const val TAG_ACCOUNT_MESSAGE = "account-deletion-message"
internal const val TAG_ACCOUNT_OK = "account-deletion-ok"
internal const val TAG_ACCOUNT_WRITE = "account-deletion-write"
internal const val TAG_ACCOUNT_RETRY = "account-deletion-retry"
internal const val TAG_ACCOUNT_UNCONFIRMED_CANCEL = "account-deletion-unconfirmed-cancel"
