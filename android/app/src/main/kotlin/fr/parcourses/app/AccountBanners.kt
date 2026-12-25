package fr.parcourses.app

import android.content.Context
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.feature.lists.ContinueWithoutAccountDialog

/**
 * Bandeau en tête de la vue Compte et de ses pages (#336) : un problème et ce qu'il faut faire. Titre et texte sont
 * lus ensemble, et annoncés à l'apparition. [actions] : ses boutons ([BannerButton]), qui agissent directement.
 */
@Composable
internal fun AccountBanner(
    icon: ImageVector,
    title: String,
    tag: String,
    body: String? = null,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = Ticket.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = TicketDimens.spaceM)
                .border(1.dp, colors.paperEdge, RoundedCornerShape(TicketDimens.radius))
                .padding(TicketDimens.spaceS)
                .testTag(tag),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isLargeText()) Icon(icon, contentDescription = null, tint = colors.ink)
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.ink,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        }
        actions()
    }
}

/** Bouton d'un bandeau : plein pour l'action attendue, cerné sinon. */
@Composable
internal fun BannerButton(
    text: String,
    onClick: () -> Unit,
    tag: String,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val modifier = Modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin).testTag(tag)
    if (primary) {
        val colors = Ticket.colors
        Button(
            onClick = onClick,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            modifier = modifier,
        ) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text) }
    }
}

/** Suites d'une session perdue. [unsentChanges] : pas encore envoyées, « Continuer sans compte » les perdrait. */
data class SessionLostActions(
    val unsentChanges: Int = 0,
    val onReconnect: () -> Unit = {},
    val onContinueWithoutAccount: () -> Unit = {},
)

/**
 * Session perdue d'un compte e-mail, dans Compte, Connexion utilisateur et Connexion agents. Compte suspendu : jamais
 * « Se reconnecter », qui ne peut pas aboutir.
 */
@Composable
internal fun SessionLostBanner(
    account: AccountState,
    actions: SessionLostActions,
) {
    when {
        account.suspended -> {
            SuspendedBanner(actions)
        }

        // Rien ne se synchronise tant qu'on ne se reconnecte pas (vecteur `009`).
        account.needsSignIn -> {
            AccountBanner(
                Icons.Outlined.Lock,
                stringResource(R.string.account_session_lost),
                TAG_ACCOUNT_SESSION_LOST,
            ) {
                BannerButton(stringResource(R.string.account_reconnect), actions.onReconnect, TAG_ACCOUNT_RECONNECT)
            }
        }
    }
}

@Composable
private fun SuspendedBanner(actions: SessionLostActions) {
    val context = LocalContext.current
    var noMailApp by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    AccountBanner(
        Icons.Outlined.Lock,
        stringResource(R.string.account_suspended_title),
        TAG_ACCOUNT_SUSPENDED,
        stringResource(R.string.account_suspended_body),
    ) {
        if (noMailApp) PurgeSupportAddress(TAG_ACCOUNT_SUSPENDED_ADDRESS)
        BannerButton(
            stringResource(R.string.purge_contact),
            onClick = { if (!openSuspensionSupport(context)) noMailApp = true },
            tag = TAG_ACCOUNT_SUSPENDED_CONTACT,
        )
        BannerButton(
            stringResource(fr.parcourses.feature.lists.R.string.lists_session_anonymous),
            onClick = { confirming = true },
            tag = TAG_ACCOUNT_SUSPENDED_ANONYMOUS,
            primary = false,
        )
    }
    if (confirming) {
        ContinueWithoutAccountDialog(
            unsentChanges = actions.unsentChanges,
            onConfirm = {
                confirming = false
                actions.onContinueWithoutAccount()
            },
            onDismiss = { confirming = false },
        )
    }
}

/** Objet seul, sans donnée personnelle : la personne écrit depuis l'adresse de son compte. */
private fun openSuspensionSupport(context: Context): Boolean =
    openSupport(
        context,
        "mailto:parcourses@hadrien.eu?subject=Parcourses%20%3A%20compte%20suspendu",
        SUSPENSION_SUBJECT,
    )

private const val SUSPENSION_SUBJECT = "Parcourses : compte suspendu"

internal const val TAG_ACCOUNT_SESSION_LOST = "account-session-lost"
internal const val TAG_ACCOUNT_RECONNECT = "account-reconnect"
internal const val TAG_ACCOUNT_SUSPENDED = "account-suspended"
internal const val TAG_ACCOUNT_SUSPENDED_CONTACT = "account-suspended-contact"
internal const val TAG_ACCOUNT_SUSPENDED_ADDRESS = "account-suspended-address"
internal const val TAG_ACCOUNT_SUSPENDED_ANONYMOUS = "account-suspended-anonymous"
