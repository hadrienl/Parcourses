package fr.parcourses.core.designsystem

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.parcourses.core.categorizer.ItemQuantity
import fr.parcourses.core.categorizer.QuantityUnit
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Panneau de l'article (#110) : libellé modifiable, − / + sur le nombre, champ libre de quantité,
 * raccourcis g / kg / l, « Effacer la quantité » et rayon (#186). Partagé par l'écran Liste, le mode courses et la
 * dictée.
 *
 * Rien n'est écrit avant « Enregistrer », qui rend le texte des deux champs et le rayon choisi (`null` : aucun) à
 * [onSave] (l'appelant nettoie le texte et reclasse le libellé) ; [categoryOf] donne le rayon qu'aura le libellé en
 * cours de saisie ; fermer la feuille autrement (glisser, toucher à côté, Retour, « Annuler ») appelle seulement
 * [onDismiss]. Le brouillon survit à la rotation.
 */
@Composable
fun ItemEditSheet(
    target: ItemEditTarget,
    onSave: (label: String, quantityText: String, pickedCategoryId: String?) -> Unit,
    onDismiss: () -> Unit,
    categoryOf: suspend (label: String) -> String = { target.categoryId },
) {
    // Un autre article ouvert à la place repart de ses propres valeurs.
    key(target.id) { ItemEditSheetContent(target, onSave, onDismiss, categoryOf) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemEditSheetContent(
    target: ItemEditTarget,
    onSave: (label: String, quantityText: String, pickedCategoryId: String?) -> Unit,
    onDismiss: () -> Unit,
    categoryOf: suspend (label: String) -> String,
) {
    // Ouvert en entier : à mi-hauteur, la ligne « Rayon » (#186) repousserait « Enregistrer » hors de l'écran.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val label = rememberTextFieldState(target.label)
    val quantity = rememberTextFieldState(target.quantity.orEmpty())
    // Rayon choisi ici, pas encore enregistré, et rayon qu'aura l'article sans choix : il suit le libellé.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var automatic by rememberSaveable { mutableStateOf(target.categoryId) }
    var choosesAisle by rememberSaveable { mutableStateOf(false) }
    // Au retour des rayons : même défilement, et TalkBack sur la ligne « Rayon ».
    val scroll = rememberScrollState()
    var returnsFromAisles by remember { mutableStateOf(false) }
    val currentCategoryOf by rememberUpdatedState(categoryOf)
    LaunchedEffect(label) {
        snapshotFlow { label.text.toString() }.collectLatest { automatic = currentCategoryOf(it) }
    }
    // La feuille se range avant de disparaître : l'animation de sortie n'est pas coupée.
    val close = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } }
    MarketModal {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = Ticket.colors.paper,
            modifier = Modifier.testTag(TAG_ITEM_EDIT_SHEET),
        ) {
            if (choosesAisle) {
                AisleStep(
                    label =
                        label.text
                            .trim()
                            .toString()
                            .ifEmpty { target.label },
                    selected = picked ?: automatic,
                    onPick = {
                        picked = it
                        returnsFromAisles = true
                        choosesAisle = false
                    },
                    onBack = {
                        returnsFromAisles = true
                        choosesAisle = false
                    },
                )
            } else {
                ItemStep(
                    label = label,
                    quantity = quantity,
                    categoryId = picked ?: automatic,
                    scroll = scroll,
                    focusesAisle = returnsFromAisles,
                    onChooseAisle = { choosesAisle = true },
                    onCancel = { close() },
                    onSave = {
                        onSave(label.text.toString(), quantity.text.toString(), picked)
                        close()
                    },
                )
            }
        }
    }
}

/** Les champs de l'article, puis « Annuler » et « Enregistrer ». */
@Suppress("LongParameterList") // Les champs, puis les actions.
@Composable
private fun ItemStep(
    label: TextFieldState,
    quantity: TextFieldState,
    categoryId: String,
    scroll: ScrollState,
    focusesAisle: Boolean,
    onChooseAisle: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Column(
        Modifier
            .verticalScroll(scroll)
            .padding(horizontal = TicketDimens.spaceM)
            .padding(bottom = TicketDimens.spaceL),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Text(
            stringResource(R.string.item_edit_title),
            style = MaterialTheme.typography.titleLarge,
            color = Ticket.colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        LabelField(label)
        QuantityRow(quantity)
        UnitShortcuts(quantity)
        TextButton(
            onClick = { quantity.clearText() },
            enabled = quantity.text.isNotEmpty(),
            modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_ITEM_EDIT_CLEAR),
        ) { Text(stringResource(R.string.item_edit_clear), fontFamily = FontFamily.Default) }
        AisleField(categoryId, focusesAisle, onChooseAisle)
        SheetButtons(canSave = label.text.isNotBlank(), onCancel = onCancel, onSave = onSave)
    }
}

/** « Choisir un rayon », dans la feuille : le choix, comme Retour, ramène à l'article. */
@Composable
private fun AisleStep(
    label: String,
    selected: String,
    onPick: (categoryId: String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Row(
        Modifier.padding(end = TicketDimens.spaceM, bottom = TicketDimens.spaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.sizeIn(minWidth = TicketDimens.touchMin, minHeight = TicketDimens.touchMin),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.aisle_picker_back),
                tint = Ticket.colors.ink,
            )
        }
        Text(
            stringResource(R.string.aisle_picker_title),
            style = MaterialTheme.typography.titleLarge,
            color = Ticket.colors.ink,
            modifier = Modifier.semantics { heading() },
        )
    }
    AislePicker(label, selected, onPick)
}

/** Rayon de l'article, reconnu ou non : ouvre « Choisir un rayon ». */
@Composable
private fun AisleField(
    categoryId: String,
    takesFocus: Boolean,
    onClick: () -> Unit,
) {
    // Avec TalkBack seulement : au doigt, la ligne resterait surlignée pour rien.
    val context = LocalContext.current
    val exploring =
        remember(context) {
            context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled ==
                true
        }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (takesFocus && exploring) runCatching { focus.requestFocus() } }
    val colors = Ticket.colors
    val shape = MaterialTheme.shapes.extraSmall
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.inkMuted, shape)
            .focusRequester(focus)
            // Un bouton refuse le focus au toucher ; TalkBack en a besoin.
            .focusProperties { if (exploring) canFocus = true }
            .clickable(
                onClickLabel = stringResource(R.string.item_edit_aisle_action),
                role = Role.Button,
                onClick = onClick,
            ).heightIn(min = TicketDimens.touchMin)
            .padding(horizontal = TicketDimens.spaceS, vertical = TicketDimens.spaceXs)
            .testTag(TAG_ITEM_EDIT_AISLE),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        if (!isLargeText()) AisleNode(categoryId)
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.item_edit_aisle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkMuted,
            )
            Text(AisleOption.label(categoryId), style = Ticket.type.item, color = colors.ink)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.inkMuted)
    }
}

/** Longueur maximale du libellé (`list_items.label`), en points de code. */
private const val MAX_LABEL_LENGTH = 200
private const val LABEL_MAX_LINES = 4

/**
 * Limite de saisie en points de code (`char_length` de Postgres), même règle qu'iOS (`ItemEdit.limited`). Seule une
 * modification qui fait grandir un texte au-delà de la limite est annulée : un texte déjà trop long (venu d'ailleurs)
 * se raccourcit et se corrige normalement, il ne se fige jamais. `maxLength` compterait en unités UTF-16 (un emoji en
 * vaut deux).
 */
private class MaxCodePoints(
    private val max: Int,
) : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val after = Character.codePointCount(asCharSequence(), 0, length)
        val before = Character.codePointCount(originalText, 0, originalText.length)
        if (after > max && after > before) revertAllChanges()
    }
}

/**
 * Libellé sur une seule ligne logique, affiché sur plusieurs (même règle qu'iOS, `ItemEdit.labelInput`) : un texte
 * collé voit chaque suite de retours devenir une espace ; un retour tapé seul (clavier physique) ne fait rien.
 */
internal object LabelNewlines : InputTransformation {
    private val newlines = Regex("[\\r\\n]+")

    override fun TextFieldBuffer.transformInput() {
        val text = asCharSequence().toString()
        if (!newlines.containsMatchIn(text)) return
        if (isOneTypedNewline(
                originalText.toString(),
                text,
            )
        ) {
            revertAllChanges()
        } else {
            replace(0, length, text.replace(newlines, " "))
        }
    }

    /** Un seul retour ajouté à un texte qui n'en avait pas : Entrée d'un clavier physique. */
    private fun isOneTypedNewline(
        before: String,
        after: String,
    ): Boolean =
        !newlines.containsMatchIn(before) && after.length == before.length + 1 && after.replace(newlines, "") == before
}

@Composable
private fun LabelField(state: TextFieldState) {
    OutlinedTextField(
        state = state,
        label = { Text(stringResource(R.string.item_edit_label), fontFamily = FontFamily.Default) },
        inputTransformation = LabelNewlines.then(MaxCodePoints(MAX_LABEL_LENGTH)),
        // Sur plusieurs lignes : un long libellé reste lisible en entier aux grandes tailles de texte (comme iOS).
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 1, maxHeightInLines = LABEL_MAX_LINES),
        textStyle = dockFieldTextStyle(),
        keyboardOptions =
            KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth().testTag(TAG_ITEM_EDIT_LABEL),
    )
}

/** − , champ libre, + : les boutons n'agissent que sur un nombre en tête, inactifs sinon. */
@Composable
private fun QuantityRow(state: TextFieldState) {
    val current = ItemQuantity.quantityInput(state.text.toString())
    val decreased = ItemQuantity.stepQuantity(current, -1)
    val increased = ItemQuantity.stepQuantity(current, 1)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        StepButton(
            glyph = MINUS,
            description = stringResource(R.string.item_edit_decrease),
            result = decreased,
            state = state,
            modifier = Modifier.testTag(TAG_ITEM_EDIT_DECREASE),
        )
        OutlinedTextField(
            state = state,
            label = { Text(stringResource(R.string.item_edit_quantity), fontFamily = FontFamily.Default) },
            placeholder = { Text(stringResource(R.string.item_edit_quantity_hint), fontFamily = FontFamily.Default) },
            inputTransformation = MaxCodePoints(ItemQuantity.MAX_QUANTITY_LENGTH),
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = dockFieldTextStyle(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
            modifier = Modifier.weight(1f).testTag(TAG_ITEM_EDIT_QUANTITY),
        )
        StepButton(
            glyph = PLUS,
            description = stringResource(R.string.item_edit_increase),
            result = increased,
            state = state,
            modifier = Modifier.testTag(TAG_ITEM_EDIT_INCREASE),
        )
    }
}

/** Bouton − ou + : [result] est la quantité après l'appui, `null` quand le bouton est inactif. */
@Composable
private fun StepButton(
    glyph: String,
    description: String,
    result: String?,
    state: TextFieldState,
    modifier: Modifier,
) {
    FilledTonalIconButton(
        onClick = { result?.let(state::setTextAndPlaceCursorAtEnd) },
        enabled = result != null,
        colors =
            IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Ticket.colors.accentFill,
                contentColor = Ticket.colors.ink,
            ),
        modifier =
            modifier
                .sizeIn(minWidth = TicketDimens.touchMin, minHeight = TicketDimens.touchMin)
                .semantics { contentDescription = description },
    ) {
        Text(glyph, style = Ticket.type.itemNext, modifier = Modifier.clearAndSetSemantics { })
    }
}

/** Raccourcis g / kg / l : puces à bascule, la sélectionnée est l'unité de la quantité. */
@Composable
private fun UnitShortcuts(state: TextFieldState) {
    val current = ItemQuantity.quantityInput(state.text.toString())
    val selected = ItemQuantity.quantityUnit(current)
    Row(horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
        QuantityUnit.entries.forEach { unit ->
            val result = ItemQuantity.setQuantityUnit(current, unit)
            val description = stringResource(unitDescription(unit))
            FilterChip(
                selected = selected == unit,
                onClick = { result?.let(state::setTextAndPlaceCursorAtEnd) },
                enabled = result != null,
                label = { Text(unit.symbol, style = Ticket.type.item) },
                colors =
                    FilterChipDefaults.filterChipColors(
                        containerColor = Ticket.colors.paper,
                        labelColor = Ticket.colors.ink,
                        selectedContainerColor = Ticket.colors.accentFill,
                        selectedLabelColor = Ticket.colors.ink,
                    ),
                modifier =
                    Modifier
                        .heightIn(min = TicketDimens.touchMin)
                        .semantics { contentDescription = description }
                        .testTag("$TAG_ITEM_EDIT_UNIT-${unit.symbol}"),
            )
        }
    }
}

private fun unitDescription(unit: QuantityUnit): Int =
    when (unit) {
        QuantityUnit.Gram -> R.string.item_edit_unit_g
        QuantityUnit.Kilogram -> R.string.item_edit_unit_kg
        QuantityUnit.Liter -> R.string.item_edit_unit_l
    }

/** « Annuler » puis « Enregistrer », à portée du pouce ; empilés quand le texte est très agrandi. */
@Composable
private fun SheetButtons(
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val cancel: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(onClick = onCancel, modifier = modifier.heightIn(min = TicketDimens.touchMin)) {
            Text(stringResource(R.string.item_edit_cancel), color = Ticket.colors.accent)
        }
    }
    val save: @Composable (Modifier) -> Unit = { modifier ->
        Button(
            onClick = onSave,
            enabled = canSave,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = Ticket.colors.accent,
                    contentColor = Ticket.colors.onAccent,
                ),
            modifier = modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_ITEM_EDIT_SAVE),
        ) { Text(stringResource(R.string.item_edit_save)) }
    }
    if (isLargeText()) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
            save(Modifier.fillMaxWidth())
            cancel(Modifier.fillMaxWidth())
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cancel(Modifier)
            save(Modifier)
        }
    }
}

/** Signe moins typographique (U+2212) et plus : lus par leur description, pas par le glyphe. */
private const val MINUS = "−"
private const val PLUS = "+"

const val TAG_ITEM_EDIT_SHEET = "item-edit-sheet"
const val TAG_ITEM_EDIT_LABEL = "item-edit-label"
const val TAG_ITEM_EDIT_QUANTITY = "item-edit-quantity"
const val TAG_ITEM_EDIT_DECREASE = "item-edit-decrease"
const val TAG_ITEM_EDIT_INCREASE = "item-edit-increase"
const val TAG_ITEM_EDIT_UNIT = "item-edit-unit"
const val TAG_ITEM_EDIT_CLEAR = "item-edit-clear"
const val TAG_ITEM_EDIT_AISLE = "item-edit-aisle"
const val TAG_ITEM_EDIT_SAVE = "item-edit-save"
