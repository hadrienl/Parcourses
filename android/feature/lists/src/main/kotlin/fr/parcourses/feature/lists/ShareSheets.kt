package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.sharing.SharingDecisions
import fr.parcourses.core.designsystem.AvatarSize
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.MemberAvatar
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.type
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.ListParticipant
import fr.parcourses.core.network.dto.PendingInvitation
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** Feuilles et confirmations de « Partager la liste » (maquette §2 et §3) : bottom sheet modale, AlertDialog M3. */
@Composable
internal fun ShareSheets(
    state: ShareListUiState,
    sheet: ShareSheet?,
    actions: ShareListActions,
    onSheet: (ShareSheet?) -> Unit,
) {
    val close = { onSheet(null) }
    when (sheet) {
        is ShareSheet.Member -> {
            state.members.firstOrNull { it.userId.toString() == sheet.userId }?.let { member ->
                MemberSheet(
                    member = member,
                    onRole = { role ->
                        close()
                        actions.onSetRole(member, role)
                    },
                    onRemove = { onSheet(ShareSheet.ConfirmRemove(sheet.userId)) },
                    onDismiss = close,
                    onReport = { onSheet(ShareSheet.ConfirmReportMember(sheet.userId)) }.takeIf { actions.canModerate },
                    onBlock = { onSheet(ShareSheet.ConfirmBlockMember(sheet.userId)) }.takeIf { actions.canModerate },
                )
            }
        }

        is ShareSheet.Pending -> {
            state.invitations.firstOrNull { it.id.toString() == sheet.id }?.let { invitation ->
                PendingSheet(invitation, actions, onSheet)
            }
        }

        is ShareSheet.ConfirmRemove, is ShareSheet.ConfirmRevoke, ShareSheet.ConfirmLeave -> {
            ShareConfirmation(state, sheet, actions, close)
        }

        is ShareSheet.ConfirmReportMember, is ShareSheet.ConfirmBlockMember, ShareSheet.ConfirmReportList -> {
            ModerationConfirmation(state, sheet, actions, close)
        }

        null -> {
            Unit
        }
    }
}

/** Confirmations destructives de la feuille : retirer un membre, annuler une invitation, quitter la liste. */
@Composable
private fun ShareConfirmation(
    state: ShareListUiState,
    sheet: ShareSheet,
    actions: ShareListActions,
    close: () -> Unit,
) {
    val member =
        (sheet as? ShareSheet.ConfirmRemove)?.let { s ->
            state.members.firstOrNull { it.userId.toString() == s.userId }
        }
    val invitation =
        (sheet as? ShareSheet.ConfirmRevoke)?.let { s -> state.invitations.firstOrNull { it.id.toString() == s.id } }
    when {
        member != null -> {
            val name = memberName(member.displayName)
            ConfirmDialog(
                title = stringResource(R.string.remove_title, name),
                body = stringResource(R.string.remove_body, name, state.listName),
                confirm = stringResource(R.string.remove_btn),
                dismiss = stringResource(R.string.common_cancel),
                onConfirm = {
                    close()
                    actions.onRemove(member)
                },
                onDismiss = close,
            )
        }

        invitation != null -> {
            ConfirmDialog(
                title = stringResource(R.string.revoke_title),
                body = stringResource(R.string.revoke_body, invitation.email),
                confirm = stringResource(R.string.pending_revoke),
                dismiss = stringResource(R.string.revoke_keep),
                onConfirm = {
                    close()
                    actions.onRevoke(invitation)
                },
                onDismiss = close,
            )
        }

        sheet == ShareSheet.ConfirmLeave -> {
            ConfirmDialog(
                title = stringResource(R.string.leave_title, state.listName),
                body = stringResource(R.string.leave_body, ownerName(state.sharing?.owner?.displayName)),
                confirm = stringResource(R.string.leave_btn),
                dismiss = stringResource(R.string.common_cancel),
                onConfirm = {
                    close()
                    actions.onLeave()
                },
                onDismiss = close,
            )
        }
    }
}

/** Feuilles « Signaler » et « Bloquer » d'un membre, ou « Signaler » de la liste (#173). */
@Composable
private fun ModerationConfirmation(
    state: ShareListUiState,
    sheet: ShareSheet,
    actions: ShareListActions,
    close: () -> Unit,
) {
    val userId =
        when (sheet) {
            is ShareSheet.ConfirmReportMember -> sheet.userId
            is ShareSheet.ConfirmBlockMember -> sheet.userId
            else -> null
        }
    val member = userId?.let { id -> state.members.firstOrNull { it.userId.toString() == id } }
    when {
        sheet is ShareSheet.ConfirmReportMember && member != null -> {
            val name = memberName(member.displayName)
            ReportDialog(
                title = stringResource(R.string.mod_report_title_member, name),
                blockName = name,
                onReport = { block ->
                    close()
                    actions.onReportMember(member, block)
                },
                onDismiss = close,
            )
        }

        sheet is ShareSheet.ConfirmBlockMember && member != null -> {
            BlockDialog(
                name = memberName(member.displayName),
                onBlock = {
                    close()
                    actions.onBlockMember(member)
                },
                onDismiss = close,
            )
        }

        sheet == ShareSheet.ConfirmReportList -> {
            ReportDialog(
                title = stringResource(R.string.mod_report_title_list, state.listName),
                blockName = memberName(state.sharing?.owner?.displayName),
                onReport = { block ->
                    close()
                    actions.onReportList(block)
                },
                onDismiss = close,
            )
        }
    }
}

/** Feuille ouverte au-dessus de « Partager » : un membre, une invitation, une confirmation. */
internal sealed interface ShareSheet {
    data class ConfirmReportMember(
        val userId: String,
    ) : ShareSheet

    data class ConfirmBlockMember(
        val userId: String,
    ) : ShareSheet

    data object ConfirmReportList : ShareSheet

    data class Member(
        val userId: String,
    ) : ShareSheet

    data class Pending(
        val id: String,
    ) : ShareSheet

    data class ConfirmRemove(
        val userId: String,
    ) : ShareSheet

    data class ConfirmRevoke(
        val id: String,
    ) : ShareSheet

    data object ConfirmLeave : ShareSheet
}

/**
 * Gérer un membre (propriétaire) : son prénom, « Membre depuis le … », l'accès en boutons radio, puis « Retirer de la
 * liste » séparé et rouge. Options de 56 dp ; en texte très agrandi, la feuille s'ouvre en entier.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberSheet(
    member: ListParticipant,
    onRole: (ListRole) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    onReport: (() -> Unit)? = null,
    onBlock: (() -> Unit)? = null,
) {
    val name = memberName(member.displayName)
    MarketModal {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = isLargeText()),
            containerColor = Ticket.colors.paper,
            modifier = Modifier.testTag(TAG_MEMBER_SHEET),
        ) {
            Column(Modifier.padding(horizontal = TicketDimens.spaceM).padding(bottom = TicketDimens.spaceL)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier.semantics(mergeDescendants = true) {
                            heading()
                        },
                ) {
                    MemberAvatar(SharingDecisions.memberInitial(member.displayName), size = AvatarSize.member)
                    Column(Modifier.padding(start = TicketDimens.spaceS)) {
                        val nameStyle = Ticket.type.item.copy(fontWeight = FontWeight.Bold)
                        Text(name, style = nameStyle, color = Ticket.colors.ink)
                        member.joinedAt?.let {
                            Text(
                                stringResource(R.string.member_since, longDate(it)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Ticket.colors.inkMuted,
                            )
                        }
                    }
                }
                Column(Modifier.selectableGroup().padding(vertical = TicketDimens.spaceXs)) {
                    RoleOption(
                        ListRole.Editor,
                        R.string.role_editor_help,
                        member.role == ListRole.Editor,
                    ) { onRole(ListRole.Editor) }
                    RoleOption(
                        ListRole.Viewer,
                        R.string.role_viewer_help,
                        member.role == ListRole.Viewer,
                    ) { onRole(ListRole.Viewer) }
                }
                SheetAction(
                    Icons.AutoMirrored.Filled.ExitToApp,
                    stringResource(R.string.member_remove),
                    Ticket.colors.destructive,
                    onRemove,
                    Modifier.testTag(TAG_MEMBER_REMOVE),
                )
                MemberModerationActions(name, onReport, onBlock)
            }
        }
    }
}

/** « Signaler {prénom} » et « Bloquer {prénom} » dans la feuille d'un membre (propriétaire de la liste, #173). */
@Composable
private fun MemberModerationActions(
    name: String,
    onReport: (() -> Unit)?,
    onBlock: (() -> Unit)?,
) {
    if (onReport != null) {
        SheetAction(
            FlagIcon,
            stringResource(R.string.mod_report_member_menu, name),
            Ticket.colors.destructive,
            onReport,
            Modifier.testTag(TAG_MENU_REPORT),
        )
    }
    if (onBlock != null) {
        SheetAction(
            BlockIcon,
            stringResource(R.string.mod_block_menu, name),
            Ticket.colors.destructive,
            onBlock,
            Modifier.testTag(TAG_MENU_BLOCK),
        )
    }
}

@Composable
private fun RoleOption(
    role: ListRole,
    help: Int,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TicketDimens.primaryAction)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .testTag("$TAG_MEMBER_ROLE-${role.wireName}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = TicketDimens.spaceS, top = 6.dp, bottom = 6.dp)) {
            Text(roleLabel(role), style = MaterialTheme.typography.bodyLarge, color = Ticket.colors.ink)
            Text(stringResource(help), style = MaterialTheme.typography.bodyMedium, color = Ticket.colors.inkMuted)
        }
    }
}

/** Actions d'une invitation en attente : Renvoyer, Copier le lien, Annuler l'invitation (confirmée). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PendingSheet(
    invitation: PendingInvitation,
    actions: ShareListActions,
    onSheet: (ShareSheet?) -> Unit,
) {
    val onDismiss = { onSheet(null) }
    val onResend = {
        onSheet(null)
        actions.onResend(invitation)
    }
    val onCopy = {
        onSheet(null)
        actions.onCopy(invitation)
    }
    val onRevoke = { onSheet(ShareSheet.ConfirmRevoke(invitation.id.toString())) }
    MarketModal {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = isLargeText()),
            containerColor = Ticket.colors.paper,
            modifier = Modifier.testTag(TAG_PENDING_SHEET),
        ) {
            Column(
                Modifier.padding(horizontal = TicketDimens.spaceM).padding(bottom = TicketDimens.spaceL),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "${invitation.email} · ${roleLabel(invitation.role)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ticket.colors.inkMuted,
                    modifier = Modifier.semantics { heading() },
                )
                SheetAction(Icons.Default.Refresh, stringResource(R.string.pending_resend), Ticket.colors.ink, onResend)
                SheetAction(Icons.Default.Share, stringResource(R.string.pending_copy), Ticket.colors.ink, onCopy)
                SheetAction(
                    Icons.Default.Close,
                    stringResource(R.string.pending_revoke),
                    Ticket.colors.destructive,
                    onRevoke,
                    Modifier.testTag(TAG_PENDING_REVOKE),
                )
            }
        }
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = TicketDimens.primaryAction),
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Text(
            label,
            color = color,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(start = TicketDimens.spaceS),
        )
    }
}

/** Confirmation destructive : « Annuler » (ou « Garder ») est le bouton par défaut, l'action en rouge. */
@Composable
internal fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    dismiss: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = Ticket.colors.paper,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(
                    onClick = onConfirm,
                    modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_CONFIRM_SHARING),
                ) { Text(confirm, color = Ticket.colors.destructive) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = TicketDimens.touchMin)) {
                    Text(dismiss, color = Ticket.colors.accent)
                }
            },
        )
    }
}

/** « 12 novembre ». */
internal fun longDate(at: Instant): String =
    DateTimeFormatter
        .ofPattern("d MMMM", Locale.FRENCH)
        .format(at.toJavaInstant().atZone(ZoneId.systemDefault()))

internal const val TAG_MEMBER_SHEET = "member-sheet"
internal const val TAG_MEMBER_ROLE = "member-role"
internal const val TAG_MEMBER_REMOVE = "member-remove"
internal const val TAG_PENDING_SHEET = "pending-sheet"
internal const val TAG_PENDING_REVOKE = "pending-revoke"
internal const val TAG_CONFIRM_SHARING = "sharing-confirm"
