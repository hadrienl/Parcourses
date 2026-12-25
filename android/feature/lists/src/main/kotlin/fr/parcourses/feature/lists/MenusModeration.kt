package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.network.dto.ContentReportKind

// Signaler et bloquer dans les Menus (#173, lot 3) : invitation à un calendrier, calendrier partagé, membre.

/** Ce que la personne signale ou bloque depuis les Menus. */
@Immutable
data class MenuModerationTarget(
    val kind: ContentReportKind,
    val id: String,
    /** Compte bloqué : propriétaire du calendrier, ou membre ; `null` (cache ancien) : « Bloquer » absent. */
    val userId: String?,
    val name: String?,
    /** Calendrier affiché, quitté si son propriétaire est bloqué. */
    val calendarName: String? = null,
) {
    companion object {
        fun of(invitation: MenuInvitation) =
            MenuModerationTarget(
                ContentReportKind.Invitation,
                invitation.id,
                invitation.ownerId,
                invitation.ownerName,
            )

        /** Calendrier partagé avec moi ; `null` pour le mien, qui ne se signale pas. */
        fun of(
            calendar: MenuCalendar,
            ownerName: String?,
        ) = MenuModerationTarget(
            ContentReportKind.Calendar,
            calendar.id,
            calendar.ownerId,
            ownerName,
            calendar.name,
        ).takeIf { !calendar.isOwner }

        fun member(
            userId: String,
            name: String?,
        ) = MenuModerationTarget(ContentReportKind.Member, userId, userId, name)
    }
}

/** Actions des menus « ⋮ » ; absentes sans serveur. */
@Immutable
class MenuModeration(
    val onReport: (target: MenuModerationTarget, block: Boolean) -> Unit = { _, _ -> },
    val onBlock: (MenuModerationTarget) -> Unit = {},
)

/** Feuille ouverte depuis un menu « ⋮ ». */
internal enum class MenuModerationSheet { Report, Block }

/** Nom montré : « Quelqu’un » invite, « Un autre membre » partage, quand le serveur n’a pas de prénom. */
@Composable
private fun MenuModerationTarget.shownName(): String =
    if (kind == ContentReportKind.Invitation) {
        name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.inv_someone)
    } else {
        memberName(name)
    }

/** « Signaler … », puis « Bloquer {prénom} ». */
@Composable
internal fun menuModerationEntries(
    target: MenuModerationTarget,
    onSheet: (MenuModerationSheet) -> Unit,
): List<ModerationMenuEntry> {
    val name = target.shownName()
    val report =
        when (target.kind) {
            ContentReportKind.Invitation -> stringResource(R.string.mod_report_invitation_menu)
            ContentReportKind.Calendar -> stringResource(R.string.mod_report_calendar_menu)
            else -> stringResource(R.string.mod_report_member_menu, name)
        }
    val block = stringResource(R.string.mod_block_menu, name)
    return listOfNotNull(
        ModerationMenuEntry(report, block = false, tag = TAG_MENU_REPORT) { onSheet(MenuModerationSheet.Report) },
        ModerationMenuEntry(block, block = true, tag = TAG_MENU_BLOCK) { onSheet(MenuModerationSheet.Block) }
            .takeIf { target.userId != null },
    )
}

/** Feuilles « Signaler … ? » et « Bloquer {prénom} ? » de [target]. */
@Composable
internal fun MenuModerationDialogs(
    target: MenuModerationTarget,
    sheet: MenuModerationSheet?,
    moderation: MenuModeration,
    onClose: () -> Unit,
) {
    val name = target.shownName()
    when (sheet) {
        MenuModerationSheet.Report -> {
            ReportDialog(
                title =
                    when (target.kind) {
                        ContentReportKind.Invitation -> {
                            stringResource(R.string.mod_report_title_invitation)
                        }

                        ContentReportKind.Calendar -> {
                            stringResource(R.string.mod_report_title_calendar, target.calendarName.orEmpty())
                        }

                        else -> {
                            stringResource(R.string.mod_report_title_member, name)
                        }
                    },
                blockName = name.takeIf { target.userId != null },
                onReport = { block ->
                    onClose()
                    moderation.onReport(target, block)
                },
                onDismiss = onClose,
            )
        }

        MenuModerationSheet.Block -> {
            BlockDialog(
                name = name,
                onBlock = {
                    onClose()
                    moderation.onBlock(target)
                },
                onDismiss = onClose,
            )
        }

        null -> {
            Unit
        }
    }
}

/** Bouton « ⋮ » d'une invitation à un calendrier ou d'un membre, avec ses feuilles. */
@Composable
fun MenuModerationButton(
    target: MenuModerationTarget,
    moderation: MenuModeration,
    enabled: Boolean,
    /** Envoi en cours pour cette cible : un indicateur remplace le menu. */
    busy: Boolean = false,
) {
    if (busy) {
        ModerationProgress()
        return
    }
    var sheet by rememberSaveable(target.id) { mutableStateOf<MenuModerationSheet?>(null) }
    ModerationMenuButton(
        description = stringResource(R.string.mod_more_actions_for, target.shownName()),
        entries = menuModerationEntries(target) { sheet = it },
        tag = "$TAG_MODERATION_MORE-${target.id}",
        enabled = enabled,
    )
    MenuModerationDialogs(target, sheet, moderation, onClose = { sheet = null })
}

/** Signalement ou blocage en cours, à la place du bouton « ⋮ » et de même taille. */
@Composable
internal fun ModerationProgress() =
    CircularProgressIndicator(
        Modifier.size(TicketDimens.touchMin).padding(TicketDimens.spaceS).testTag(TAG_MODERATION_PROGRESS),
        color = Ticket.colors.accent,
        strokeWidth = 2.dp,
    )

/** Issue montrée dans une boîte de dialogue ouverte, qui couvrirait la Snackbar de l'écran. Lue par TalkBack. */
@Composable
fun ModerationOutcomeNotice(outcome: ModerationOutcome) {
    Text(
        moderationOutcomeText(outcome),
        style = MaterialTheme.typography.bodyMedium,
        color = Ticket.colors.ink,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(TAG_MODERATION_OUTCOME)
                .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

internal const val TAG_MODERATION_PROGRESS = "moderation-progress"
const val TAG_MODERATION_OUTCOME = "moderation-outcome"
