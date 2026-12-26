package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation3.runtime.NavKey
import fr.parcourses.core.data.sync.AccountKind

/** « À propos », posé sur la vue Compte. */
@Composable
internal fun AboutRoute(
    container: AppContainer,
    navigation: AppNavigation,
) {
    val kind by container.accountKind.kind.collectAsState()
    val monthlyColors by container.monthlyColors.enabled.collectAsState()
    AboutScreen(
        version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        onBack = { if (navigation.current == Route.About) navigation.back() },
        localOnly = container.isLocalOnly,
        // Sans serveur, pas de compte à décrire, quel que soit le drapeau `account.kind`.
        isEmailAccount = container.gateway != null && kind == AccountKind.Email,
        appearance = AppearanceSetting(monthlyColors, container.monthlyColors::setEnabled),
    )
}

/**
 * [action] quand l'écran de [route] est quitté ou recouvert (lien d'invitation) alors qu'il reste dans sa pile avec son
 * modèle : aucune confirmation ne doit attendre le retour. Pas à la rotation : l'écran est encore le dernier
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
