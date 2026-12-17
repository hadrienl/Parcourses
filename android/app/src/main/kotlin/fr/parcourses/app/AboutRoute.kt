package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import fr.parcourses.core.data.sync.AccountKind
import kotlinx.coroutines.flow.StateFlow

/** « À propos », dans la pile de l'onglet Compte. [sessionStuck] : clé de session illisible (#51). */
@Composable
internal fun AboutRoute(
    container: AppContainer,
    navigation: AppNavigation,
    sessionStuck: StateFlow<Boolean>,
) {
    val reset: SessionResetViewModel =
        viewModel(
            factory = viewModelFactory { initializer { SessionResetViewModel(sessionStuck, container::resetSession) } },
        )
    val resetState by reset.state.collectAsState()
    val deletion = accountDeletionViewModel(container)
    val deletionState by deletion.state.collectAsState()
    val kind by container.accountKind.kind.collectAsState()
    OnLeave(navigation, Route.About) {
        deletion.actions.onDismiss()
        reset.actions.onDismiss()
    }
    AboutScreen(
        version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        onBack = { if (navigation.current == Route.About) navigation.back() },
        sessionReset = resetState,
        sessionResetActions = reset.actions,
        accountDeletion = deletionState,
        accountDeletionActions = deletion.actions,
        // Compte e-mail : « Vos données » est dans l'écran Compte (#108). Sans serveur, pas d'écran Compte : la
        // suppression reste ici, quel que soit le drapeau `account.kind`.
        isEmailAccount = container.gateway != null && kind == AccountKind.Email,
    )
}

/**
 * [action] quand l'écran de [route] est quitté (autre onglet, lien, notification) alors qu'il reste dans sa pile avec
 * son modèle : aucune confirmation ne doit attendre le retour. Pas à la rotation : l'écran est encore le dernier
 * ouvert.
 */
@Composable
internal fun OnLeave(
    navigation: AppNavigation,
    route: NavKey,
    action: () -> Unit,
) {
    val current by rememberUpdatedState(action)
    DisposableEffect(navigation, route) {
        onDispose { if (navigation.current != route) current() }
    }
}
