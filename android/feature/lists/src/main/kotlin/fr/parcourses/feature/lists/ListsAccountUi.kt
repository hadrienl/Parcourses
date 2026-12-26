package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.MemberAvatar
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens

/**
 * Compte, vu des onglets (#87, #108, #226) : la pastille, toujours visible, ouvre la vue Compte ; elle porte l'initiale
 * d'un compte e-mail, une silhouette sinon ([entry]). Bandeau « Reconnectez-vous pour
 * synchroniser » quand un compte e-mail a perdu sa session ([needsSignIn]).
 */
@Immutable
data class ListsAccountUi(
    /** Compte de la pastille ; `null` sans serveur (rien à quoi se connecter). */
    val entry: AccountEntry? = null,
    /** Prénom lu avec la pastille : « Compte, Hadrien ». */
    val displayName: String? = null,
    /** Faux pendant une déconnexion inachevée : on ne se connecte pas (seul « Réessayer » est proposé). */
    val entryEnabled: Boolean = true,
    val needsSignIn: Boolean = false,
    /** Session perdue d'un compte suspendu (#336) : le bandeau le dit et ne propose pas de se reconnecter. */
    val suspended: Boolean = false,
    /** La vue Compte propose une action (session illisible, #51) : un point sur la pastille. */
    val needsAttention: Boolean = false,
    /** Modifications pas encore envoyées : « Continuer sans compte » prévient qu'elles seront perdues. */
    val unsentChanges: Int = 0,
    val onSignIn: () -> Unit = {},
    /** Pastille : la vue Compte. */
    val onAccount: () -> Unit = {},
    /** Après confirmation : l'appareil est purgé, puis un compte anonyme vide est créé. */
    val onContinueWithoutAccount: () -> Unit = {},
) {
    /** Compte anonyme, rien en cours : explication des invitations dans l’état vide. */
    val canSignIn: Boolean get() = entry == AccountEntry.SignIn && entryEnabled
}

/**
 * Compte e-mail sans session (#87, vecteur `009`) : rien ne se synchronise tant qu'on ne se reconnecte pas.
 * [onReconnect] : `null` pour un compte suspendu, que le serveur refuserait.
 */
@Composable
internal fun SessionLostBanner(
    onReconnect: (() -> Unit)?,
    onAnonymous: () -> Unit,
) {
    val colors = Ticket.colors
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceS)
                .border(1.dp, colors.paperEdge, RoundedCornerShape(TicketDimens.radius))
                .padding(TicketDimens.spaceS)
                .testTag(TAG_SESSION_BANNER),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.ink)
            Text(
                stringResource(
                    if (onReconnect == null) {
                        R.string.lists_session_suspended
                    } else {
                        R.string.lists_session_lost
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink,
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(start = TicketDimens.spaceXs)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (onReconnect != null) {
            Button(
                onClick = onReconnect,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                modifier = Modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin).testTag(TAG_SESSION_RECONNECT),
            ) { Text(stringResource(R.string.lists_session_reconnect)) }
        }
        TextButton(
            onClick = onAnonymous,
            modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_SESSION_ANONYMOUS),
        ) { Text(stringResource(R.string.lists_session_anonymous), color = colors.ink) }
    }
}

/** « Continuer sans compte ? », aussi depuis le bandeau d'un compte suspendu, dans la vue Compte (#336). */
@Composable
fun ContinueWithoutAccountDialog(
    unsentChanges: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = onDismiss,
            // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des dialogues (#285).
            containerColor = Ticket.colors.paper,
            title = { Text(stringResource(R.string.lists_anonymous_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS)) {
                    Text(stringResource(R.string.lists_anonymous_body))
                    if (unsentChanges > 0) Text(stringResource(R.string.lists_anonymous_unsent))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirm,
                    modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_ANONYMOUS_CONFIRM),
                ) { Text(stringResource(R.string.lists_anonymous_action), color = Ticket.colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = TicketDimens.touchMin)) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/**
 * Pastille du compte, en tête de chaque onglet (#108, #226) : elle ouvre la vue Compte, toujours : « À propos »
 * n'est que là. Initiale du prénom (même dessin que celles des membres), ou personne sans prénom ni compte e-mail,
 * dans une cible de 48 dp. Un point quand elle propose une action (session illisible, #51).
 */
@Composable
internal fun AccountButton(account: ListsAccountUi) {
    val label = accountLabel(account)
    Box(Modifier.minimumInteractiveComponentSize(), contentAlignment = Alignment.Center) {
        // Pas d'`IconButton` : il ne prend pas d'indication d'action (« Appuyez deux fois pour ouvrir votre compte »,
        // l'`accessibilityHint` d'iOS). Même cible : 40 dp visibles, 48 dp au toucher.
        Box(
            modifier =
                Modifier
                    .size(ACCOUNT_BUTTON_SIZE)
                    .clip(CircleShape)
                    .clickable(
                        onClickLabel = stringResource(R.string.lists_account_hint),
                        role = Role.Button,
                        onClick = account.onAccount,
                    ).semantics { contentDescription = label }
                    .testTag(TAG_ACCOUNT),
            contentAlignment = Alignment.Center,
        ) {
            val initial = (account.entry as? AccountEntry.Account)?.initial
            if (initial != null) {
                MemberAvatar(initial, Modifier.testTag(TAG_ACCOUNT_INITIAL), size = ACCOUNT_AVATAR_SIZE)
            } else {
                Icon(KitchenIcons.account, null, Modifier.size(ACCOUNT_AVATAR_SIZE), tint = Ticket.colors.accent)
            }
        }
        // Hors du disque touchable, qui le rognerait.
        if (account.needsAttention) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(ATTENTION_INSET)
                    .size(ATTENTION_SIZE)
                    .background(Ticket.colors.destructive, CircleShape)
                    // Liseré du fond : rouge sur orangé, le point se verrait à peine.
                    .border(ATTENTION_RING, Kitchen.colors.canvas, CircleShape)
                    .testTag(TAG_ACCOUNT_ATTENTION),
            )
        }
    }
}

/**
 * « Compte, Hadrien » ou « Compte » ; session illisible ou compte suspendu : « …, action requise » ; session perdue :
 * « … Reconnectez-vous ».
 */
@Composable
private fun accountLabel(account: ListsAccountUi): String {
    val name = account.displayName?.trim()?.takeIf { it.isNotEmpty() }
    val base =
        if (name != null) stringResource(R.string.lists_account_named, name) else stringResource(R.string.lists_account)
    val spoken =
        if (account.needsAttention || account.suspended) {
            stringResource(R.string.lists_account_attention, base)
        } else {
            base
        }
    return if (account.needsSignIn &&
        !account.suspended
    ) {
        stringResource(R.string.lists_account_reconnect, spoken)
    } else {
        spoken
    }
}

/** Pastille du bouton compte : 32 dp dans la cible de 48 dp (iOS : 28 pt dans 44 pt). */
private val ACCOUNT_AVATAR_SIZE = 32.dp

/** Taille visible du bouton, celle d'un `IconButton` ; la cible tactile monte à 48 dp. */
private val ACCOUNT_BUTTON_SIZE = 40.dp

/** Point de 8 dp et son liseré, à cheval sur le bord de la pastille. */
private val ATTENTION_SIZE = 12.dp
private val ATTENTION_RING = 2.dp
private val ATTENTION_INSET = 5.dp

internal const val TAG_ACCOUNT = "lists-account"
internal const val TAG_ACCOUNT_ATTENTION = "lists-account-attention"
internal const val TAG_ACCOUNT_INITIAL = "lists-account-initial"
internal const val TAG_SESSION_BANNER = "lists-session-banner"
internal const val TAG_SESSION_RECONNECT = "lists-session-reconnect"
internal const val TAG_SESSION_ANONYMOUS = "lists-session-anonymous"
internal const val TAG_ANONYMOUS_CONFIRM = "lists-anonymous-confirm"
