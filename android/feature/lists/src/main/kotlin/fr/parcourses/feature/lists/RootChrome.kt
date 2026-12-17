package fr.parcourses.feature.lists

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource

/**
 * Compte et À propos, en tête de la racine de chaque onglet (#212). Même nom qu'iOS. [onAbout] `null` : aperçus et
 * tests. [aboutNeedsAttention] : À propos propose une action (session illisible, #51).
 */
@Immutable
data class RootChrome(
    val account: ListsAccountUi = ListsAccountUi(),
    val onAbout: (() -> Unit)? = null,
    val aboutNeedsAttention: Boolean = false,
)

/** Boutons de la barre du haut : compte, toujours visible avec un serveur (#108), puis À propos. */
@Composable
internal fun RootChromeActions(chrome: RootChrome) {
    AccountButton(chrome.account)
    val onAbout = chrome.onAbout ?: return
    IconButton(onClick = onAbout, modifier = Modifier.testTag(TAG_ABOUT)) {
        val attention = chrome.aboutNeedsAttention
        val label = stringResource(if (attention) R.string.lists_about_attention else R.string.lists_about)
        BadgedBox(badge = { if (attention) Badge(Modifier.testTag(TAG_ABOUT_BADGE)) }) {
            Icon(Icons.Outlined.Info, contentDescription = label)
        }
    }
}

/** Session perdue : bandeau sous la barre, et confirmation de « Continuer sans compte ». */
@Composable
internal fun RootChromeBanner(account: ListsAccountUi) {
    if (!account.needsSignIn) return
    var confirming by rememberSaveable { mutableStateOf(false) }
    SessionLostBanner(onReconnect = account.onSignIn, onAnonymous = { confirming = true })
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
