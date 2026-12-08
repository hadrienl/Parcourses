package fr.parcourses.feature.lists

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.launch

// Signaler et bloquer (#173, App Review 1.2) : menu « ⋮ », feuille « Signaler » à trois boutons, confirmation
// « Bloquer ». Textes de l'issue §7, identiques sur iOS.

/** Drapeau « Signaler » (Material « flag », absent des icônes de base). */
internal val FlagIcon: ImageVector by lazy { icon("Flag", "M14.4,6L14,4H5v17h2v-7h5.6l0.4,2h7V6z") }

/** Sens interdit « Bloquer » (Material « block »). */
internal val BlockIcon: ImageVector by lazy {
    icon(
        "Block",
        "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM4,12c0,-4.42 3.58,-8 8,-8 " +
            "1.85,0 3.55,0.63 4.9,1.69L5.69,16.9C4.63,15.55 4,13.85 4,12zM12,20c-1.85,0 -3.55,-0.63 -4.9,-1.69" +
            "L18.31,7.1C19.37,8.45 20,10.15 20,12c0,4.42 -3.58,8 -8,8z",
    )
}

private fun icon(
    name: String,
    path: String,
): ImageVector =
    ImageVector
        .Builder(name, ICON_SIZE.dp, ICON_SIZE.dp, ICON_SIZE.toFloat(), ICON_SIZE.toFloat())
        .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
        .build()

/** Règles d'utilisation publiées sur le site (#173 §8). */
const val RULES_URL = "https://parcourses.hadrien.eu/regles/"

@Composable
internal fun moderationOutcomeText(notice: ModerationOutcome): String =
    when (notice) {
        ModerationOutcome.Reported -> {
            stringResource(R.string.mod_reported)
        }

        is ModerationOutcome.Blocked -> {
            blockedText(notice.name, notice.leftList)
        }

        is ModerationOutcome.ReportedAndBlocked -> {
            stringResource(R.string.mod_reported_and_blocked, blockedText(notice.name, notice.leftList))
        }

        is ModerationOutcome.ProductReported -> {
            stringResource(R.string.mod_product_reported, notice.label)
        }

        ModerationOutcome.Gone -> {
            stringResource(R.string.mod_err_gone)
        }

        is ModerationOutcome.Failed -> {
            moderationErrorText(notice.kind, notice.block)
        }
    }

@Composable
private fun blockedText(
    name: String?,
    leftList: String?,
): String =
    if (leftList == null) {
        stringResource(R.string.mod_blocked, memberName(name))
    } else {
        stringResource(R.string.mod_blocked_left, memberName(name), leftList)
    }

@Composable
internal fun moderationErrorText(
    kind: ContentReportErrorKind,
    block: Boolean = false,
): String =
    stringResource(
        when (kind) {
            ContentReportErrorKind.ReportLimit -> {
                R.string.mod_err_limit
            }

            ContentReportErrorKind.Offline -> {
                R.string.mod_err_offline
            }

            ContentReportErrorKind.NotFound -> {
                R.string.mod_err_gone
            }

            ContentReportErrorKind.Unknown -> {
                if (block) R.string.mod_err_block_failed else R.string.mod_err_failed
            }
        },
    )

/** Montre [notice] dans [host] (Snackbar, annoncée par TalkBack), puis l'acquitte. */
@Composable
internal fun ModerationOutcomeEffect(
    host: SnackbarHostState,
    notice: ModerationOutcome?,
    onShown: () -> Unit,
) {
    val text = notice?.let { moderationOutcomeText(it) }
    AcknowledgedSnackbarEffect(host, notice, text, onShown)
}

/**
 * Montre [text] dans [host] et acquitte [key] aussitôt : une rotation ne le remontre pas. Le Snackbar vit dans la
 * portée de l'écran, pas dans celle de l'effet : l'acquittement change la clé et annulerait l'effet, et avec lui le
 * message (relecture de la PR #177).
 */
@Composable
internal fun AcknowledgedSnackbarEffect(
    host: SnackbarHostState,
    key: Any?,
    text: String?,
    onShown: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) {
        if (key == null || text == null) return@LaunchedEffect
        scope.launch { host.showSnackbar(text) }
        onShown()
    }
}

/** Une entrée du menu « ⋮ ». */
internal data class ModerationMenuEntry(
    val label: String,
    val block: Boolean,
    val tag: String,
    val onClick: () -> Unit,
)

/**
 * Bouton « ⋮ » (48 dp) et son `DropdownMenu`. [description] : « Plus d'actions pour Camille », lu par TalkBack.
 * Sans entrée, rien n'est affiché.
 */
@Composable
internal fun ModerationMenuButton(
    description: String,
    entries: List<ModerationMenuEntry>,
    modifier: Modifier = Modifier,
    tag: String = TAG_MODERATION_MORE,
) {
    if (entries.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(tag)) {
            Icon(Icons.Default.MoreVert, contentDescription = description, tint = Ticket.colors.inkMuted)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = Ticket.colors.paper) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(entry.label, color = Ticket.colors.destructive) },
                    leadingIcon = {
                        Icon(
                            if (entry.block) BlockIcon else FlagIcon,
                            contentDescription = null,
                            tint = Ticket.colors.destructive,
                        )
                    },
                    onClick = {
                        open = false
                        entry.onClick()
                    },
                    modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(entry.tag),
                )
            }
        }
    }
}

/**
 * Feuille « Signaler » : titre, « L'équipe Parcourses examine chaque signalement sous 24 h. », puis « Signaler »,
 * « Signaler et bloquer {prénom} » ([blockName] `null` : absent) et « Annuler », empilés (lisibles en texte agrandi).
 */
@Composable
internal fun ReportDialog(
    title: String,
    blockName: String?,
    onReport: (block: Boolean) -> Unit,
    onDismiss: () -> Unit,
    message: String = stringResource(R.string.mod_report_message),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Ticket.colors.paper,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Top) {
                DialogButton(stringResource(R.string.mod_report), TAG_REPORT_CONFIRM, destructive = true) {
                    onReport(false)
                }
                if (blockName != null) {
                    DialogButton(
                        stringResource(R.string.mod_report_and_block, blockName),
                        TAG_REPORT_AND_BLOCK,
                        destructive = true,
                    ) { onReport(true) }
                }
                DialogButton(stringResource(R.string.common_cancel), TAG_REPORT_CANCEL, onClick = onDismiss)
            }
        },
    )
}

/** Confirmation « Bloquer {prénom} ? », action destructive à droite. */
@Composable
internal fun BlockDialog(
    name: String,
    onBlock: () -> Unit,
    onDismiss: () -> Unit,
) {
    ConfirmDialog(
        title = stringResource(R.string.mod_block_title, name),
        body = stringResource(R.string.mod_block_message, name),
        confirm = stringResource(R.string.mod_block),
        dismiss = stringResource(R.string.common_cancel),
        onConfirm = onBlock,
        onDismiss = onDismiss,
    )
}

@Composable
private fun DialogButton(
    text: String,
    tag: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(tag)) {
        Text(text, color = if (destructive) Ticket.colors.destructive else Ticket.colors.accent)
    }
}

/**
 * « En partageant, vous acceptez les règles d'utilisation. », sous « Inviter » et « Accepter » (#173 §7). Toute la
 * ligne ouvre la page des règles (cible de 48 dp).
 */
@Composable
internal fun RulesNote(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val note = stringResource(R.string.mod_rules_note)
    val link = stringResource(R.string.mod_rules_link)
    val start = note.indexOf(link)
    Text(
        buildAnnotatedString {
            if (start < 0) {
                append(note)
            } else {
                append(note.substring(0, start))
                withLink(LinkAnnotation.Url(RULES_URL)) { append(link) }
                append(note.substring(start + link.length))
            }
        },
        style = MaterialTheme.typography.bodySmall,
        color = Ticket.colors.inkMuted,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .clickable(onClickLabel = stringResource(R.string.mod_rules_action)) { uriHandler.openUri(RULES_URL) }
                .wrapContentHeight(Alignment.CenterVertically)
                .testTag(TAG_RULES_NOTE),
    )
}

/** Grille des icônes Material : 24 × 24. */
private const val ICON_SIZE = 24

internal const val TAG_MODERATION_MORE = "moderation-more"
internal const val TAG_MENU_REPORT = "moderation-menu-report"
internal const val TAG_MENU_BLOCK = "moderation-menu-block"
internal const val TAG_MENU_REPORT_LIST = "moderation-menu-report-list"
internal const val TAG_REPORT_CONFIRM = "moderation-report"
internal const val TAG_REPORT_AND_BLOCK = "moderation-report-block"
internal const val TAG_REPORT_CANCEL = "moderation-report-cancel"
internal const val TAG_RULES_NOTE = "moderation-rules"
