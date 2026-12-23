package fr.parcourses.feature.lists

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** Compte, en tête de la racine de chaque onglet (#212). Même nom qu'iOS. */
@Immutable
data class RootChrome(
    val account: ListsAccountUi = ListsAccountUi(),
)

/** Session perdue : bandeau sous la barre, et confirmation de « Continuer sans compte ». */
@Composable
internal fun RootChromeBanner(account: ListsAccountUi) {
    if (!account.needsSignIn) return
    var confirming by rememberSaveable { mutableStateOf(false) }
    SessionLostBanner(
        onReconnect = account.onSignIn.takeUnless { account.suspended },
        onAnonymous = { confirming = true },
    )
    if (confirming) {
        ContinueWithoutAccountDialog(
            unsentChanges = account.unsentChanges,
            onConfirm = {
                confirming = false
                account.onContinueWithoutAccount()
            },
            onDismiss = { confirming = false },
        )
    }
}
