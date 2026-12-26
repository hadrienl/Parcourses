package fr.parcourses.app

import android.util.Log
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.network.RemoteError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Étapes de « Réinitialiser la session ». */
enum class SessionResetPhase { Idle, Confirming, Running, Done, Failed }

/**
 * Bandeau « Session illisible » de la vue Compte. [visible] : le stockage chiffré reste illisible, ou une
 * réinitialisation est en cours ou vient de finir (son résultat reste affiché jusqu'au départ de l'écran).
 */
data class SessionResetUiState(
    val visible: Boolean = false,
    val phase: SessionResetPhase = SessionResetPhase.Idle,
)

/** Actions du bandeau « Session illisible ». */
data class SessionResetActions(
    val onRequest: () -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/**
 * Sortie de secours quand la clé de session reste illisible (#51) : la personne confirme, puis [reset] oublie la
 * session et en crée une nouvelle. Les listes de l'appareil sont conservées et réidentifiées pour le nouveau compte.
 */
class SessionResetViewModel(
    isStuck: StateFlow<Boolean>,
    /** `false` si la clé s'ouvre de nouveau : rien n'a été réinitialisé. */
    private val reset: suspend () -> Boolean,
) : ViewModel() {
    private val phase = MutableStateFlow(SessionResetPhase.Idle)

    val state: StateFlow<SessionResetUiState> =
        combine(isStuck, phase) { stuck, current ->
            // Un échec ne garde le bandeau que tant que le stockage reste bloqué.
            val inProgress = current != SessionResetPhase.Idle && current != SessionResetPhase.Failed
            SessionResetUiState(visible = stuck || inProgress, phase = current)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SessionResetUiState())

    val actions =
        SessionResetActions(
            onRequest = {
                phase.update {
                    if (it == SessionResetPhase.Idle ||
                        it == SessionResetPhase.Failed
                    ) {
                        SessionResetPhase.Confirming
                    } else {
                        it
                    }
                }
            },
            onConfirm = ::confirm,
            onDismiss = { phase.compareAndSet(SessionResetPhase.Confirming, SessionResetPhase.Idle) },
        )

    private fun confirm() {
        if (!phase.compareAndSet(SessionResetPhase.Confirming, SessionResetPhase.Running)) return
        viewModelScope.launch {
            phase.value =
                try {
                    if (reset()) SessionResetPhase.Done else SessionResetPhase.Idle
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RemoteError) {
                    // Le code seul : ni jeton ni donnée de l'utilisateur.
                    Log.i(TAG, "Réinitialisation de la session impossible : ${e.message}")
                    SessionResetPhase.Failed
                }
        }
    }

    private companion object {
        const val TAG = "SessionReset"
    }
}

/**
 * Bandeau « Session illisible » de la vue Compte (#51, #336) : explication, bouton, résultat, confirmation.
 * [isEmailAccount] : aucun compte anonyme n'est créé (vecteur `009`), la personne devra se reconnecter ; le bandeau de
 * reconnexion suit alors « Session réinitialisée ».
 */
@Composable
internal fun SessionResetBanner(
    state: SessionResetUiState,
    actions: SessionResetActions,
    isEmailAccount: Boolean = false,
) {
    if (!state.visible) return
    if (state.phase == SessionResetPhase.Done) {
        AccountBanner(
            Icons.Outlined.Info,
            stringResource(R.string.account_session_done_title),
            TAG_SESSION_UNREADABLE,
            stringResource(if (isEmailAccount) R.string.about_session_done_email else R.string.about_session_done),
        )
        return
    }
    val failed = state.phase == SessionResetPhase.Failed
    AccountBanner(
        Icons.Outlined.Warning,
        stringResource(R.string.account_session_unreadable_title),
        TAG_SESSION_UNREADABLE,
        stringResource(if (failed) R.string.about_session_failed else R.string.about_session_body),
    ) {
        BannerButton(
            stringResource(R.string.about_session_action),
            actions.onRequest,
            TAG_SESSION_RESET,
            enabled = state.phase != SessionResetPhase.Running,
        )
    }
    if (state.phase == SessionResetPhase.Confirming) SessionResetConfirmDialog(actions, isEmailAccount)
}

/** Confirmation de la nouvelle session. */
@Composable
private fun SessionResetConfirmDialog(
    actions: SessionResetActions,
    isEmailAccount: Boolean,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = actions.onDismiss,
            // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des dialogues (#285).
            containerColor = Ticket.colors.paper,
            title = { Text(stringResource(R.string.about_session_confirm_title)) },
            text = {
                val body =
                    when {
                        isEmailAccount -> R.string.about_session_confirm_body_email
                        else -> R.string.about_session_confirm_body
                    }
                Text(stringResource(body))
            },
            confirmButton = {
                TextButton(
                    onClick = actions.onConfirm,
                    modifier = Modifier.testTag(TAG_SESSION_RESET_CONFIRM),
                ) { Text(stringResource(R.string.about_session_confirm_action), color = Ticket.colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = actions.onDismiss) { Text(stringResource(R.string.about_session_cancel)) }
            },
        )
    }
}

internal const val TAG_SESSION_UNREADABLE = "account-session-unreadable"
internal const val TAG_SESSION_RESET = "about-session-reset"
internal const val TAG_SESSION_RESET_CONFIRM = "about-session-reset-confirm"
