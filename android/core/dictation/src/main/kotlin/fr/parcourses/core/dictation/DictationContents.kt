package fr.parcourses.core.dictation

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.ItemLine
import fr.parcourses.core.designsystem.ItemPhoto
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.type

/** Écoute : le texte au fil de l'eau, ou un exemple avant le premier mot, et le niveau sonore. */
@Composable
internal fun ListeningContent(model: DictationModel) {
    val colors = Ticket.colors
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
    ) {
        val hasText = SpeechEvent.joined(model.settled, model.volatile).isNotEmpty()
        Box(Modifier.fillMaxWidth().heightIn(min = 88.dp)) {
            if (hasText) {
                Text(
                    buildAnnotatedString {
                        append(model.settled)
                        if (model.settled.isNotEmpty() && model.volatile.isNotEmpty()) append(" ")
                        // La fin encore incertaine est moins marquée.
                        withStyle(SpanStyle(color = colors.inkMuted)) { append(model.volatile) }
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.ink,
                    modifier = Modifier.testTag(TAG_TRANSCRIPT),
                )
            } else {
                Text(
                    stringResource(R.string.dictation_example),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.inkMuted,
                    modifier = Modifier.testTag(TAG_EXAMPLE),
                )
            }
        }
        LevelBars(model, still = Ticket.accessibility.reducedMotion || model.phase != DictationModel.Phase.Listening)
    }
}

/** Niveau sonore : des barres qui suivent la voix ; en mouvement réduit, une ligne fixe. Décoratif. */
@Composable
private fun LevelBars(
    model: DictationModel,
    still: Boolean,
) {
    val color = Ticket.colors.accent
    val level by animateFloatAsState(if (still) 0f else model.level.coerceIn(MIN_LEVEL, 1f), label = "level")
    Canvas(Modifier.fillMaxWidth().height(BAR_AREA).clearAndSetSemantics { }) {
        val width = 4.dp.toPx()
        val step = width * 2
        val left = (size.width - step * BARS.size + width) / 2
        BARS.forEachIndexed { index, peak ->
            val height = (peak.dp.toPx() * level).coerceAtLeast(width)
            drawRoundRect(
                color,
                topLeft = Offset(left + index * step, (size.height - height) / 2),
                size = Size(width, height),
                cornerRadius = CornerRadius(width / 2),
            )
        }
    }
}

/** Relecture : la phrase entendue, puis une ligne par article proposé. */
@Composable
internal fun ReviewContent(
    model: DictationModel,
    onEdit: (id: String) -> Unit,
) {
    val heard = stringResource(R.string.dictation_heard_spoken, model.heard)
    LazyColumn(Modifier.fillMaxWidth().testTag(TAG_ENTRIES)) {
        item(key = "heard") {
            Text(
                stringResource(R.string.dictation_heard, model.heard),
                style = MaterialTheme.typography.bodyMedium,
                color = Ticket.colors.inkMuted,
                modifier =
                    Modifier
                        .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
                        .semantics { contentDescription = heard },
            )
        }
        items(model.entries, key = DictatedEntry::id) { entry ->
            ReviewRow(entry, onEdit = { onEdit(entry.id) }, onRemove = { model.remove(entry.id) })
        }
    }
}

/** Un article proposé : toucher la ligne ouvre le panneau « Article », la croix retire. */
@Composable
private fun ReviewRow(
    dictated: DictatedEntry,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val entry = dictated.entry
    val editLabel = stringResource(R.string.dictation_edit)
    val editAction = stringResource(R.string.dictation_edit_action)
    val removeLabel = stringResource(R.string.dictation_remove)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onEdit)
                .heightIn(min = TicketDimens.rowMin)
                // Avant la sémantique, qui efface ce qui la suit.
                .testTag(TAG_ENTRY)
                .clearAndSetSemantics {
                    role = Role.Button
                    contentDescription = dictated.accessibilityLabel
                    onClick(label = editAction) { onEdit().let { true } }
                    customActions =
                        listOf(
                            CustomAccessibilityAction(editLabel) { onEdit().let { true } },
                            CustomAccessibilityAction(removeLabel) { onRemove().let { true } },
                        )
                }.padding(start = TicketDimens.spaceM, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) {
            ItemPhoto(entry.label, entry.categoryId, checked = false)
            ItemLine(
                name = entry.label,
                quantity = entry.quantity,
                style = Ticket.type.item,
                color = Ticket.colors.ink,
                modifier = Modifier.weight(1f),
            )
        }
        IconButton(
            onClick = onRemove,
            modifier =
                Modifier
                    .padding(horizontal = 4.dp)
                    .sizeIn(minWidth = TicketDimens.touchMin, minHeight = TicketDimens.touchMin)
                    .testTag(TAG_REMOVE),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource(R.string.dictation_remove_item, entry.label),
                tint = Ticket.colors.inkMuted,
            )
        }
    }
}

/** Titre et texte d'un état sans écoute ni relecture. */
internal class PanelMessage(
    @param:StringRes val title: Int,
    @param:StringRes val body: Int,
)

/** Message de l'état ; `null` pendant l'écoute et la relecture. */
internal fun message(model: DictationModel): PanelMessage? =
    when (model.phase) {
        DictationModel.Phase.Preparing -> {
            PanelMessage(
                R.string.dictation_preparing_title,
                if (model.canUseSystemDialog) {
                    R.string.dictation_preparing_body_system
                } else {
                    R.string.dictation_preparing_body
                },
            )
        }

        DictationModel.Phase.NothingHeard -> {
            PanelMessage(R.string.dictation_nothing_title, R.string.dictation_nothing_body)
        }

        DictationModel.Phase.Explaining -> {
            PanelMessage(R.string.dictation_denied_title, R.string.dictation_explain_body)
        }

        DictationModel.Phase.Denied -> {
            PanelMessage(R.string.dictation_denied_title, R.string.dictation_denied_body)
        }

        DictationModel.Phase.Offline -> {
            PanelMessage(
                R.string.dictation_offline_title,
                if (model.canUseSystemDialog) {
                    R.string.dictation_offline_body_system
                } else {
                    R.string.dictation_offline_body
                },
            )
        }

        else -> {
            null
        }
    }

@Composable
internal fun MessageContent(model: DictationModel) {
    val message = message(model) ?: return
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(
            stringResource(message.title),
            style = MaterialTheme.typography.headlineSmall,
            color = Ticket.colors.ink,
            modifier = Modifier.semantics { heading() }.testTag(TAG_MESSAGE),
        )
        Text(
            stringResource(message.body),
            style = MaterialTheme.typography.bodyLarge,
            color = Ticket.colors.inkMuted,
        )
        if (model.phase == DictationModel.Phase.Preparing) {
            val progress = stringResource(R.string.dictation_preparing_progress)
            LinearProgressIndicator(
                color = Ticket.colors.accent,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = TicketDimens.spaceS)
                        .semantics { contentDescription = progress },
            )
        }
    }
}

/** Hauteurs des barres au niveau maximal, en dp : mêmes valeurs qu'iOS. */
private val BARS = listOf(8, 14, 22, 12, 30, 40, 26, 16, 34, 44, 30, 18, 38, 28, 14, 22, 36, 24, 12, 18, 10)
private val BAR_AREA = 44.dp
private const val MIN_LEVEL = 0.08f

const val TAG_TRANSCRIPT = "dictationTranscript"
const val TAG_EXAMPLE = "dictationHint"
const val TAG_ENTRIES = "dictationEntries"
const val TAG_ENTRY = "dictatedEntry"
const val TAG_REMOVE = "removeDictatedEntry"
const val TAG_MESSAGE = "dictationMessage"
