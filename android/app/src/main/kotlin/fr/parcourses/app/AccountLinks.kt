package fr.parcourses.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.TicketDimens

/**
 * Ce que la vue Compte ouvre (#233). [signIn] : un serveur existe, un compte anonyme peut se connecter ;
 * [signInEnabled] faux tant qu'une déconnexion attend sa purge (seul « Réessayer » est proposé).
 * [aboutNeedsAttention] : À propos propose une action (session illisible, #51).
 */
data class AccountLinks(
    val signIn: Boolean = false,
    val signInEnabled: Boolean = true,
    val aboutNeedsAttention: Boolean = false,
    val onAbout: () -> Unit = {},
)

/** « Se connecter », pour un compte anonyme. */
@Composable
internal fun SignInRow(
    enabled: Boolean,
    onClick: () -> Unit,
) = LinkRow(stringResource(R.string.account_sign_in), Modifier.testTag(TAG_ACCOUNT_SIGN_IN), enabled, onClick) {
    Icon(KitchenIcons.account, contentDescription = null, tint = Kitchen.colors.accent)
}

/** « À propos », avec un point quand une action y est proposée. */
@Composable
internal fun AboutRow(
    needsAttention: Boolean,
    onClick: () -> Unit,
) {
    val title = stringResource(R.string.about_title)
    val spoken = if (needsAttention) stringResource(R.string.needs_attention, title) else title
    LinkRow(title, Modifier.semantics { contentDescription = spoken }.testTag(TAG_ACCOUNT_ABOUT), true, onClick) {
        BadgedBox(badge = { if (needsAttention) Badge(Modifier.testTag(TAG_ACCOUNT_ABOUT_BADGE)) }) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = Kitchen.colors.accent)
        }
    }
}

/** « Minuteurs de recette » (#308) : sonnerie et autorisations. */
@Composable
internal fun RecipeAlarmSettingsRow() {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.recipe_alarm_settings)
    LinkRow(title, Modifier.testTag(TAG_ALARM_SETTINGS), true, { open = true }) {
        Icon(Icons.Outlined.Notifications, contentDescription = null, tint = Kitchen.colors.accent)
    }
    if (open) RecipeAlarmSettingsDialog { open = false }
}

/** Ligne touchable de 56 dp au moins : icône, puis libellé. */
@Composable
private fun LinkRow(
    title: String,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) = Row(
    modifier
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .alpha(if (enabled) 1f else DISABLED_ALPHA)
        .fillMaxWidth()
        .heightIn(min = TicketDimens.rowMin)
        .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    verticalAlignment = Alignment.CenterVertically,
) {
    icon()
    Text(title, style = MaterialTheme.typography.bodyLarge, color = Kitchen.colors.ink)
}

/** Opacité Material d'un élément désactivé. */
private const val DISABLED_ALPHA = 0.38f

internal const val TAG_ACCOUNT_SIGN_IN = "account-sign-in"
internal const val TAG_ACCOUNT_ABOUT = "account-about"
internal const val TAG_ACCOUNT_ABOUT_BADGE = "account-about-badge"
