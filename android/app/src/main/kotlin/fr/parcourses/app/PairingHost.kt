package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/**
 * Connexion d'agent à approuver (#158, lot 2), par-dessus les écrans. Pendant une connexion ou un changement de compte,
 * le dialogue s'efface sans perdre la demande, et revient quand le compte a changé. Jamais de changement automatique.
 */
@Composable
internal fun PairingHost(
    container: AppContainer,
    navigation: AppNavigation,
    accountEmail: String?,
) {
    val secret by container.pendingPairing.collectAsState()
    val request = secret ?: return
    val heldFor by container.pairingHeldFor.collectAsState()
    if (heldFor == accountEmail.orEmpty() || navigation.current is Route.SignIn) return
    val state = remember(request, accountEmail) { PairingState(request, container.gateway) }
    PairingDialog(
        state,
        accountEmail,
        PairingActions(
            signIn = {
                container.pairingHeldFor.value = accountEmail.orEmpty()
                navigation.signIn(container)
            },
            switchAccount = {
                container.pairingHeldFor.value = accountEmail.orEmpty()
                navigation.openAccount()
            },
            close = { container.pendingPairing.value = null },
        ),
    )
}
