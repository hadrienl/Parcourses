package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import java.time.LocalDate

/**
 * Connexion d'agent à approuver (#158, lot 2), par-dessus les écrans. Pendant une connexion ou un changement de compte,
 * le dialogue s'efface sans perdre la demande, et revient après une connexion réussie ou un changement de compte.
 * Jamais de changement automatique.
 */
@Composable
internal fun PairingHost(
    container: AppContainer,
    navigation: AppNavigation,
    accountEmail: String?,
    menus: MenusState,
) {
    val secret by container.pendingPairing.collectAsState()
    val request = secret ?: return
    val heldFor by container.pairingHeldFor.collectAsState()
    if (heldFor == accountEmail.orEmpty() || navigation.isSigningIn) return
    val state = remember(request, accountEmail) { container.pairingState(request, accountEmail) }
    PairingDialog(
        state,
        accountEmail,
        PairingActions(
            signIn = {
                container.holdPairing(accountEmail)
                navigation.signIn(container)
            },
            switchAccount = {
                container.holdPairing(accountEmail)
                navigation.openUserConnection(container)
            },
            close = { container.closePairing() },
            showMenus = {
                container.closePairing()
                navigation.showMenus(LocalDate.now())
            },
            createCalendar = menus::createFirstCalendar,
            settled = menus::settled,
        ),
    )
}
