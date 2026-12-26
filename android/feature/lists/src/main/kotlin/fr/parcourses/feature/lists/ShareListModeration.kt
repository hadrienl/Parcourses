package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.network.dto.ListParticipant

// Signaler et bloquer dans « Partager la liste » / « Membres » (#173).

/** « ⋮ » d'un membre (#173) : « Signaler {prénom} », « Bloquer {prénom} ». */
@Composable
internal fun MemberModerationMenu(
    member: ListParticipant,
    onSheet: (ShareSheet) -> Unit,
) {
    val name = memberName(member.displayName)
    val userId = member.userId.toString()
    ModerationMenuButton(
        description = stringResource(R.string.mod_more_actions_for, name),
        entries =
            listOf(
                ModerationMenuEntry(
                    stringResource(R.string.mod_report_member_menu, name),
                    block = false,
                    tag = TAG_MENU_REPORT,
                ) { onSheet(ShareSheet.ConfirmReportMember(userId)) },
                ModerationMenuEntry(
                    stringResource(R.string.mod_block_menu, name),
                    block = true,
                    tag = TAG_MENU_BLOCK,
                ) { onSheet(ShareSheet.ConfirmBlockMember(userId)) },
            ),
        tag = "$TAG_MODERATION_MORE-$userId",
    )
}

/** « Signaler la liste », à côté de « Quitter la liste » (membre non propriétaire). */
@Composable
internal fun ReportListButton(
    busyId: String?,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = busyId == null,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = TicketDimens.spaceL)
                .heightIn(min = TicketDimens.touchMin)
                .testTag(TAG_MENU_REPORT_LIST),
    ) {
        if (busyId == ShareListViewModel.REPORTING_LIST) {
            CircularProgressIndicator(Modifier.size(18.dp), color = Ticket.colors.accent, strokeWidth = 2.dp)
        } else {
            Icon(FlagIcon, contentDescription = null, tint = Ticket.colors.destructive)
        }
        Text(
            stringResource(R.string.mod_report_list_menu),
            color = Ticket.colors.destructive,
            modifier = Modifier.padding(start = TicketDimens.spaceXs),
        )
    }
}
