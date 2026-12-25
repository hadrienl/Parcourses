package fr.parcourses.core.dictation

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.ItemEdit
import fr.parcourses.core.designsystem.ItemEditSheet
import fr.parcourses.core.designsystem.ItemEditTarget
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.isLargeText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Panneau d'écoute puis de relecture (#166, maquette #262), en bas de l'écran, sans voile. Glisser l'en-tête vers le
 * bas ferme sans rien ajouter, comme « Annuler ». Mi-hauteur, ou presque tout l'écran en très grand texte et sur un
 * écran bas ; le contenu défile, l'action reste visible.
 */
@Composable
internal fun DictationPanel(
    model: DictationModel,
    screenHeight: Dp,
    onAdd: () -> Unit,
    onKeyboard: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = panelTitle(model)
    val share = if (isLargeText() || screenHeight < SHORT_SCREEN) TALL_SHARE else HALF_SHARE
    // Article ouvert dans le panneau « Article », par-dessus la relecture.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    DismissibleSurface(
        onDismiss = model::cancel,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(max = screenHeight * share)
                .testTag(TAG_PANEL)
                // Volet : TalkBack annonce « À l'écoute », puis « 3 articles proposés », et le lit avant la liste.
                .semantics {
                    paneTitle = title
                    isTraversalGroup = true
                    traversalIndex = -1f
                },
    ) { handle ->
        PanelHeader(title.takeIf { model.isListening || model.phase == DictationModel.Phase.Review }, handle)
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            when (model.phase) {
                DictationModel.Phase.Starting, DictationModel.Phase.Listening -> ListeningContent(model)
                DictationModel.Phase.Review -> ReviewContent(model, onEdit = { editingId = it })
                else -> MessageContent(model)
            }
        }
        PanelButtons(
            primary = primaryAction(model, PanelActions(onAdd, onKeyboard, onSettings)),
            onCancel = model::cancel,
        )
    }
    model.entries.firstOrNull { it.id == editingId }?.let { dictated ->
        val entry = dictated.entry
        val target =
            ItemEditTarget(dictated.id, entry.label, entry.quantity, entry.categoryId, entry.chosenCategoryId)
        ItemEditSheet(
            target,
            onSave = { label, quantity, picked ->
                ItemEdit
                    .of(target.label, target.quantity, label, quantity, target.chosenCategoryId, picked)
                    ?.let { model.apply(it, target.id) }
            },
            onDismiss = { editingId = null },
            categoryOf = { model.categoryOf(entry, it) },
        )
    }
}

/** Titre du volet : celui de l'en-tête, ou celui du message. */
@Composable
private fun panelTitle(model: DictationModel): String =
    when (model.phase) {
        DictationModel.Phase.Starting,
        DictationModel.Phase.Listening,
        DictationModel.Phase.SystemDialog,
        -> {
            stringResource(R.string.dictation_listening)
        }

        DictationModel.Phase.Review -> {
            pluralStringResource(R.plurals.dictation_proposed, model.entries.size, model.entries.size)
        }

        else -> {
            message(model)?.let { stringResource(it.title) }.orEmpty()
        }
    }

/** Surface qui suit le doigt vers le bas ; [content] reçoit le geste à poser sur l'en-tête. */
@Composable
private fun DismissibleSurface(
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.(handle: Modifier) -> Unit,
) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var height by remember { mutableStateOf(0) }
    val drag =
        rememberDraggableState { delta ->
            scope.launch { offset.snapTo((offset.value + delta).coerceAtLeast(0f)) }
        }
    val handle =
        Modifier.draggable(
            state = drag,
            orientation = Orientation.Vertical,
            onDragStopped = { velocity ->
                if (offset.value > height * DISMISS_SHARE || velocity > DISMISS_VELOCITY) {
                    onDismiss()
                } else {
                    offset.animateTo(0f)
                }
            },
        )
    Surface(
        modifier = modifier.offset { IntOffset(0, offset.value.roundToInt()) }.onSizeChanged { height = it.height },
        shape = RoundedCornerShape(topStart = PANEL_RADIUS, topEnd = PANEL_RADIUS),
        color = Ticket.colors.paper,
        contentColor = Ticket.colors.ink,
        shadowElevation = 12.dp,
        // Sans voile : le bord se voit aussi en sombre, où l'ombre disparaît.
        border = BorderStroke(1.dp, Ticket.colors.inkMuted.copy(alpha = EDGE_ALPHA)),
    ) {
        Column(Modifier.windowInsetsPadding(floatingBarInsets)) { content(handle) }
    }
}

@Composable
private fun PanelHeader(
    title: String?,
    handle: Modifier,
) {
    Column(
        handle.fillMaxWidth().padding(top = TicketDimens.spaceS, bottom = TicketDimens.spaceXs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.size(width = 32.dp, height = 4.dp).background(Ticket.colors.inkMuted, CircleShape))
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = Ticket.colors.ink,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = TicketDimens.spaceM)
                        .padding(top = TicketDimens.spaceS)
                        .semantics { heading() }
                        .testTag(TAG_TITLE),
            )
        }
    }
}

private class PanelActions(
    val onAdd: () -> Unit,
    val onKeyboard: () -> Unit,
    val onSettings: () -> Unit,
)

private class PrimaryAction(
    val title: String,
    val tag: String,
    val perform: () -> Unit,
)

/** L'action de l'état ; aucune pendant un téléchargement sans dictée du système. */
@Composable
private fun primaryAction(
    model: DictationModel,
    actions: PanelActions,
): PrimaryAction? =
    when (model.phase) {
        DictationModel.Phase.Starting, DictationModel.Phase.Listening, DictationModel.Phase.SystemDialog -> {
            PrimaryAction(stringResource(R.string.dictation_done), TAG_DONE, model::finishListening)
        }

        DictationModel.Phase.Review -> {
            val count = model.entries.size
            PrimaryAction(pluralStringResource(R.plurals.dictation_add, count, count), TAG_ADD, actions.onAdd)
        }

        DictationModel.Phase.NothingHeard -> {
            PrimaryAction(stringResource(R.string.dictation_retry), TAG_RETRY, model::start)
        }

        DictationModel.Phase.Explaining -> {
            PrimaryAction(stringResource(R.string.dictation_allow), TAG_ALLOW, model::acceptExplanation)
        }

        DictationModel.Phase.Denied -> {
            PrimaryAction(stringResource(R.string.dictation_open_settings), TAG_SETTINGS, actions.onSettings)
        }

        DictationModel.Phase.Offline -> {
            useSystemAction(model)
                ?: PrimaryAction(stringResource(R.string.dictation_open_keyboard), TAG_KEYBOARD, actions.onKeyboard)
        }

        DictationModel.Phase.Preparing -> {
            useSystemAction(model)
        }
    }

/** « Dicter maintenant » ; `null` si aucune app du système ne dicte. */
@Composable
private fun useSystemAction(model: DictationModel): PrimaryAction? =
    PrimaryAction(stringResource(R.string.dictation_use_system), TAG_USE_SYSTEM, model::startWithSystemDialog)
        .takeIf { model.canUseSystemDialog }

/** « Annuler » et l'action, à portée du pouce ; empilés quand le texte est très agrandi. */
@Composable
private fun PanelButtons(
    primary: PrimaryAction?,
    onCancel: () -> Unit,
) {
    val cancel: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(
            onClick = onCancel,
            modifier = modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_CANCEL),
        ) { Text(stringResource(R.string.dictation_cancel), color = Ticket.colors.accent) }
    }
    val action: @Composable (Modifier) -> Unit = { modifier ->
        if (primary != null) {
            // « Ajouter » prend la place de « Terminé » : un appui commencé sur l'un, ou doublé, ne valide pas l'autre.
            key(primary.tag) {
                var isArmed by remember { mutableStateOf(primary.tag != TAG_ADD) }
                LaunchedEffect(Unit) {
                    delay(ARMING_MS)
                    isArmed = true
                }
                Button(
                    onClick = { if (isArmed) primary.perform() },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = Ticket.colors.accent,
                            contentColor = Ticket.colors.onAccent,
                        ),
                    modifier = modifier.heightIn(min = TicketDimens.primaryAction).testTag(primary.tag),
                ) { Text(primary.title, textAlign = TextAlign.Center) }
            }
        }
    }
    val margins =
        Modifier.fillMaxWidth().padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
    if (isLargeText()) {
        Column(margins, verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            action(Modifier.fillMaxWidth())
            cancel(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            margins,
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cancel(Modifier)
            action(Modifier.weight(1f))
        }
    }
}

/** Temps laissé à la relecture avant que « Ajouter » réponde. */
private const val ARMING_MS = 500L

private val PANEL_RADIUS = 28.dp

/** Écran trop bas (paysage) pour une demi-hauteur utile. */
private val SHORT_SCREEN = 480.dp
private const val EDGE_ALPHA = 0.35f
private const val HALF_SHARE = 0.55f
private const val TALL_SHARE = 0.92f

/** Glissement qui ferme : le quart du panneau, ou un geste vif (px/s). */
private const val DISMISS_SHARE = 0.25f
private const val DISMISS_VELOCITY = 1_500f

const val TAG_PANEL = "dictationSheet"
const val TAG_TITLE = "dictationTitle"
const val TAG_DONE = "dictationDone"
const val TAG_ADD = "dictationAdd"
const val TAG_RETRY = "dictationRetry"
const val TAG_ALLOW = "dictationAllow"
const val TAG_SETTINGS = "dictationSettings"
const val TAG_KEYBOARD = "dictationKeyboard"
const val TAG_USE_SYSTEM = "dictationUseSystem"
const val TAG_CANCEL = "cancelDictation"
