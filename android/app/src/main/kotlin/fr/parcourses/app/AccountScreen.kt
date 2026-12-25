package fr.parcourses.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.KitchenIcons

/**
 * Vue Compte, ouverte par la pastille en tête des onglets (#233, #336) : quatre lignes, une page chacune, dans le même
 * ordre que sur iOS. Au-dessus, seulement en cas de problème, des bandeaux : changement de compte inachevé (#129),
 * session illisible (#51), compte suspendu ou session perdue.
 */
@Composable
internal fun AccountScreen(
    account: AccountUiState,
    links: AccountLinks,
    onBack: () -> Unit,
    onRetrySwitch: () -> Unit = {},
    sessionLost: SessionLostActions = SessionLostActions(),
    sessionReset: SessionResetUiState = SessionResetUiState(),
    sessionResetActions: SessionResetActions = SessionResetActions(),
) = AccountPage(stringResource(R.string.account_title), onBack) {
    val isEmail = account.account.kind == AccountKind.Email
    // La synchronisation est arrêtée : le plus important d'abord.
    if (isEmail) account.switchBlocked?.let { SwitchBlockedBanner(it, onRetrySwitch) }
    SessionResetBanner(sessionReset, sessionResetActions, isEmail)
    SessionLostBanner(account.account, sessionLost)
    InfoCard {
        LinkRow(
            stringResource(R.string.account_user_connection),
            links.onUserConnection,
            Modifier.testTag(TAG_ACCOUNT_USER),
            value =
                when {
                    !links.server -> null

                    // Clé de session illisible : l'adresse n'est pas connue, la ligne n'en dit rien.
                    isEmail -> account.account.email

                    else -> stringResource(R.string.account_signed_out)
                },
            icon = KitchenIcons.account,
        )
        if (links.server) {
            LinkRow(
                stringResource(R.string.account_agents),
                links.onAgents,
                Modifier.testTag(TAG_ACCOUNT_AGENTS),
                icon = KitchenIcons.agents,
            )
        }
        LinkRow(
            stringResource(R.string.recipe_alarm_settings),
            links.onRecipeTimers,
            Modifier.testTag(TAG_ALARM_SETTINGS),
            icon = KitchenIcons.timer,
        )
        LinkRow(
            stringResource(R.string.about_title),
            links.onAbout,
            Modifier.testTag(TAG_ACCOUNT_ABOUT),
            icon = rememberVectorPainter(Icons.Outlined.Info),
        )
    }
}

internal const val TAG_ACCOUNT_USER = "account-user-connection"
internal const val TAG_ACCOUNT_AGENTS = "account-agents"
internal const val TAG_ACCOUNT_ABOUT = "account-about"
