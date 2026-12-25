package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.network.dto.ReceivedInvitation

/** Signaler et bloquer depuis une invitation reçue (#173). */
class InvitationModeration(
    val onReport: (ReceivedInvitation, Boolean) -> Unit,
    val onBlock: (ReceivedInvitation) -> Unit,
)

/** Feuilles « Signaler cette invitation ? » et « Bloquer {prénom} ? » (#173). */
@Composable
internal fun InvitationModerationDialogs(
    invitation: ReceivedInvitation,
    inviter: String,
    moderation: InvitationModeration,
    reporting: Boolean,
    blocking: Boolean,
    onClose: () -> Unit,
) {
    if (reporting) {
        ReportDialog(
            title = stringResource(R.string.mod_report_title_invitation),
            blockName = inviter,
            onReport = { block ->
                onClose()
                moderation.onReport(invitation, block)
            },
            onDismiss = onClose,
        )
    }
    if (blocking) {
        BlockDialog(
            name = inviter,
            onBlock = {
                onClose()
                moderation.onBlock(invitation)
            },
            onDismiss = onClose,
        )
    }
}

/** « ⋮ » de la carte : « Signaler l'invitation », puis « Bloquer {prénom} ». */
@Composable
internal fun InvitationMenu(
    inviter: String,
    busy: Boolean,
    onReport: () -> Unit,
    onBlock: () -> Unit,
) {
    if (busy) {
        CircularProgressIndicator(
            Modifier.padding(TicketDimens.spaceS).size(24.dp),
            color = Ticket.colors.accent,
            strokeWidth = 2.dp,
        )
        return
    }
    val report = stringResource(R.string.mod_report_invitation_menu)
    val block = stringResource(R.string.mod_block_menu, inviter)
    val entries =
        listOf(
            ModerationMenuEntry(report, block = false, tag = TAG_MENU_REPORT, onClick = onReport),
            ModerationMenuEntry(block, block = true, tag = TAG_MENU_BLOCK, onClick = onBlock),
        )
    ModerationMenuButton(stringResource(R.string.mod_more_actions_for, inviter), entries)
}
