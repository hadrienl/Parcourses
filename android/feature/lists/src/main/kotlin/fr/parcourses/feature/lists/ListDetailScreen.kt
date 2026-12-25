package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.designsystem.AisleLine
import fr.parcourses.core.designsystem.AisleOption
import fr.parcourses.core.designsystem.AisleSheet
import fr.parcourses.core.designsystem.AisleTarget
import fr.parcourses.core.designsystem.Bead
import fr.parcourses.core.designsystem.DockPill
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.ItemEditSheet
import fr.parcourses.core.designsystem.ItemEditTarget
import fr.parcourses.core.designsystem.ItemLine
import fr.parcourses.core.designsystem.ItemPhoto
import fr.parcourses.core.designsystem.ListSurface
import fr.parcourses.core.designsystem.LocalThreadTrack
import fr.parcourses.core.designsystem.RowLane
import fr.parcourses.core.designsystem.SwipeLane
import fr.parcourses.core.designsystem.SwipeLanes
import fr.parcourses.core.designsystem.ThreadBead
import fr.parcourses.core.designsystem.ThreadGutter
import fr.parcourses.core.designsystem.ThreadLayout
import fr.parcourses.core.designsystem.ThreadPath
import fr.parcourses.core.designsystem.ThreadStyle
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketCheckBox
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.TicketHeader
import fr.parcourses.core.designsystem.categoryIcon
import fr.parcourses.core.designsystem.dockFieldColors
import fr.parcourses.core.designsystem.dockFieldTextStyle
import fr.parcourses.core.designsystem.firstLineCenter
import fr.parcourses.core.designsystem.firstLineText
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.laneIndication
import fr.parcourses.core.designsystem.onThreadMarker
import fr.parcourses.core.designsystem.pressScale
import fr.parcourses.core.designsystem.rememberAnnouncer
import fr.parcourses.core.designsystem.rememberSwipeLanes
import fr.parcourses.core.designsystem.rememberThreadTrackState
import fr.parcourses.core.designsystem.threadMarker
import fr.parcourses.core.designsystem.threadMarkerLane
import fr.parcourses.core.designsystem.threadTrack
import fr.parcourses.core.designsystem.type
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.dictation.DictateButton
import fr.parcourses.core.dictation.DictationCenter
import fr.parcourses.core.dictation.DictationHost
import fr.parcourses.core.dictation.OpenKeyboardEffect
import fr.parcourses.core.dictation.ScreenDictation
import fr.parcourses.core.dictation.rememberScreenDictation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import fr.parcourses.core.designsystem.R as DesignR

/** Écran Liste branché sur son [ListDetailViewModel]. */
@Composable
fun ListDetailRoute(
    viewModel: ListDetailViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onStartShopping: ((listId: String) -> Unit)? = null,
    onShare: ((listId: String) -> Unit)? = null,
    dictationCenter: DictationCenter? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Écran quitté (courses, partage, retour) : la pastille « Ranger… » ne l'attend pas.
    DisposableEffect(viewModel) { onDispose { viewModel.dismissAisleOffer() } }
    ListDetailScreen(
        state = state,
        input = viewModel.input,
        onSubmit = viewModel::submit,
        onSuggestion = viewModel::add,
        onToggle = viewModel::toggle,
        onDelete = viewModel::delete,
        onBack = onBack,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
        onStartShopping = onStartShopping?.let { start -> { start(viewModel.listId.value) } },
        onShare = onShare?.let { share -> { share(viewModel.listId.value) } },
        onAcknowledge = viewModel::acknowledge,
        dictation =
            rememberScreenDictation(
                dictationCenter,
                viewModel.analyzer,
                viewModel::knownLabels,
                viewModel::resolving,
            ),
        onDictated = { viewModel.submit(it).await() },
        itemEditing =
            remember(viewModel) {
                ItemEditing(
                    onEdit = viewModel::openItemEditor,
                    onSave = viewModel::saveItem,
                    onClose = viewModel::closeItemEditor,
                    onDismissTip = viewModel::dismissQuantityTip,
                    categoryOf = viewModel::categoryOf,
                )
            },
        aisleChoice =
            remember(viewModel) {
                AisleChoice(
                    onOffer = viewModel::openAislePicker,
                    onRow = viewModel::openAislePicker,
                    onPick = viewModel::chooseAisle,
                    onClose = viewModel::closeAislePicker,
                )
            },
    )
}

/**
 * Panneau de l'article (#110) : [onEdit] l'ouvre (appui long, action TalkBack), [onSave] reçoit le texte des deux
 * champs et le rayon choisi, [categoryOf] donne celui du libellé en cours de saisie (#186), [onClose] le referme sans
 * rien écrire. [onDismissTip] ferme l'astuce pour toujours.
 */
class ItemEditing(
    val onEdit: (ItemRow) -> Unit = {},
    val onSave: (label: String, quantityText: String, pickedCategoryId: String?) -> Unit = { _, _, _ -> },
    val onClose: () -> Unit = {},
    val onDismissTip: () -> Unit = {},
    val categoryOf: suspend (target: ItemEditTarget, label: String) -> String = { target, _ -> target.categoryId },
)

/**
 * Choix du rayon d'un article (#186) : [onOffer] ouvre la feuille depuis la pastille, [onRow] depuis l'action TalkBack
 * d'une ligne ; [onPick] range l'article, [onClose] referme sans rien écrire.
 */
class AisleChoice(
    val onOffer: () -> Unit = {},
    val onRow: (ItemRow) -> Unit = {},
    val onPick: (categoryId: String) -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * Écran Liste (#6, B3) : un ticket, articles groupés par rayon le long du fil, saisie rapide dans la barre flottante en
 * bas. « Faire mes courses » est le bouton d'action à côté, à portée du pouce ; il n'apparaît que si
 * [onStartShopping] est fourni et que la liste a des articles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListDetailScreen(
    state: ListDetailUiState,
    input: TextFieldState,
    onSubmit: () -> Unit,
    onSuggestion: (ItemSuggestion) -> Unit,
    onToggle: (ItemRow) -> Unit,
    onDelete: (ItemRow) -> Unit,
    onBack: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    onStartShopping: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onAcknowledge: (AccessChange) -> Unit = {},
    itemEditing: ItemEditing = ItemEditing(),
    aisleChoice: AisleChoice = AisleChoice(),
    dictation: ScreenDictation? = null,
    onDictated: suspend (List<AnalyzedEntry>) -> Int = { 0 },
) {
    ListSurface {
        val colors = Ticket.colors
        val sharing = state.sharing
        val capabilities = sharing.capabilities
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        // « Lecture seule : cette liste ne se modifie pas ici. » une seule fois par ouverture.
        var readOnlyHinted by rememberSaveable { mutableStateOf(false) }
        val readOnlyText = stringResource(R.string.ro_tap)
        val onReadOnlyTap = {
            if (!readOnlyHinted) {
                readOnlyHinted = true
                scope.launch { snackbar.showSnackbar(readOnlyText) }
            }
        }
        val upgrade = sharing.notice as? AccessChange.Upgraded
        val upgradeText = upgrade?.let { stringResource(R.string.ro_upgrade, ownerName(it.ownerName)) }
        LaunchedEffect(upgrade) {
            if (upgrade != null && upgradeText != null) {
                onAcknowledge(upgrade)
                snackbar.showSnackbar(upgradeText)
            }
        }
        val removed = (sharing.notice as? AccessChange.Removed)?.takeIf { state.isMissing }
        val scroll = rememberLazyListState()
        FloatingBarsScaffold(
            color = colors.desk,
            scroll = scroll,
            modifier = modifier,
            // La note d'un lecteur est un texte sans fond ; la saisie et « Courses » ont le leur.
            bottomFloats = capabilities.canEditItems,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                DetailTopBar(state, onBack, onShare.takeIf { !state.isMissing })
            },
            bottomBar = {
                DetailBottomBar(state, input, onSubmit, onSuggestion, aisleChoice.onOffer, onStartShopping, dictation)
            },
        ) { padding ->
            // Même papier que le fond : le ticket va de bord à bord, sans coins qui couperaient la liste sous la barre.
            Box(Modifier.fillMaxSize().padding(horizontal = TicketDimens.ticketMargin)) {
                val actions =
                    ItemActions(
                        readOnly = !capabilities.canEditItems,
                        onToggle = onToggle,
                        onDelete = onDelete,
                        onReadOnlyTap = onReadOnlyTap,
                        onEdit = itemEditing.onEdit,
                        onChooseAisle = aisleChoice.onRow,
                    )
                DetailContent(state, removed, actions, onAcknowledge, onBack, itemEditing.onDismissTip, scroll, padding)
            }
        }
        // Panneau de dictée (#166), non modal ; une autre feuille, une erreur ou la lecture seule le ferme.
        dictation?.let {
            val sheet = state.editing != null || state.choosingAisle != null
            val blocked = sheet || state.errorDetail != null || state.isMissing || !capabilities.canEditItems
            DictationHost(it, blocked, onDictated)
        }
        state.editing?.let { target ->
            ItemEditSheet(
                target,
                onSave = itemEditing.onSave,
                onDismiss = itemEditing.onClose,
                categoryOf = { itemEditing.categoryOf(target, it) },
            )
        }
        AisleChoiceSheet(state.choosingAisle, aisleChoice)
        state.errorDetail?.let { ErrorDialog(it, onDismissError) }
    }
}

/** Feuille « Choisir un rayon » (#186) ; le choix est annoncé une fois la feuille partie : « X, rayon Y ». */
@Composable
private fun AisleChoiceSheet(
    target: AisleTarget?,
    actions: AisleChoice,
) {
    var filed by remember { mutableStateOf<AisleTarget?>(null) }
    val announcer = rememberAnnouncer()
    val announcement =
        filed?.let { stringResource(R.string.detail_aisle_filed, it.label, AisleOption.label(it.categoryId)) }
    target?.let {
        AisleSheet(
            it,
            onPick = { categoryId ->
                actions.onPick(categoryId)
                filed = it.copy(categoryId = categoryId)
            },
            onDismiss = actions.onClose,
        )
    }
    // Région polie, seule voie d'annonce à partir de l'API 36 ; vide, TalkBack ne s'y arrête pas.
    if (announcer == null) {
        Box(
            Modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                announcement?.let { contentDescription = it }
            },
        )
    }
    LaunchedEffect(announcement) {
        if (announcement == null) return@LaunchedEffect
        announcer?.invoke(announcement)
        delay(ANNOUNCEMENT_MS)
        filed = null
    }
}

/** Bas de l'écran : la saisie et « Courses », ou la note d'un lecteur ; rien pour une liste disparue. */
@Suppress("LongParameterList") // L'état, puis les actions de la barre.
@Composable
private fun DetailBottomBar(
    state: ListDetailUiState,
    input: TextFieldState,
    onSubmit: () -> Unit,
    onSuggestion: (ItemSuggestion) -> Unit,
    onAisleOffer: () -> Unit,
    onStartShopping: (() -> Unit)?,
    dictation: ScreenDictation?,
) {
    val capabilities = state.sharing.capabilities
    when {
        state.isMissing -> {
            Unit
        }

        !capabilities.canEditItems -> {
            ReadOnlyNote(state.sharing.ownerName, Modifier.windowInsetsPadding(floatingBarInsets))
        }

        else -> {
            Dock(
                above = {
                    state.aisleOffer?.let { AisleOffer(it, isChoosing = state.choosingAisle != null, onAisleOffer) }
                    if (state.suggestions.isNotEmpty()) Suggestions(state.suggestions, onSuggestion)
                },
                input = input,
                onSubmit = onSubmit,
                focusOnStart = state.isLoaded && state.isEmpty,
                onStartShopping = onStartShopping.takeIf { !state.isEmpty && capabilities.canShop },
                dictation = dictation,
            )
        }
    }
}

/** Le ticket : liste retirée, introuvable, vide, ou ses rayons sous les bandeaux du partage. */
@Composable
private fun DetailContent(
    state: ListDetailUiState,
    removed: AccessChange.Removed?,
    actions: ItemActions,
    onAcknowledge: (AccessChange) -> Unit,
    onBack: () -> Unit,
    onDismissTip: () -> Unit,
    scroll: LazyListState,
    bars: PaddingValues,
) {
    when {
        removed != null -> {
            Box(Modifier.padding(bars)) {
                RemovedState(removed) {
                    onAcknowledge(removed)
                    onBack()
                }
            }
        }

        state.isMissing -> {
            Placeholder(R.string.detail_missing_title, R.string.detail_missing_body, Modifier.padding(bars))
        }

        else -> {
            val notices: @Composable () -> Unit = {
                Column {
                    SharingBanners(state.sharing, onAcknowledge)
                    if (state.showsQuantityTip) QuantityTip(onDismissTip)
                }
            }
            if (state.isLoaded && state.isEmpty) {
                Column(Modifier.fillMaxSize().padding(bars)) {
                    notices()
                    Placeholder(R.string.detail_empty_title, R.string.detail_empty_body)
                }
            } else {
                Sections(state.sections, actions, state.sharing.lastChange, scroll, bars, notices)
            }
        }
    }
}

/**
 * Ce qu'une ligne d'article peut faire : en lecture seule, un appui rappelle seulement que rien ne se modifie. [onEdit]
 * ouvre le panneau de l'article (appui long, action TalkBack), jamais pour un lecteur ; [onChooseAisle], action
 * TalkBack « Choisir le rayon » (#186).
 */
private class ItemActions(
    val readOnly: Boolean,
    val onToggle: (ItemRow) -> Unit,
    val onDelete: (ItemRow) -> Unit,
    val onReadOnlyTap: () -> Unit,
    val onEdit: (ItemRow) -> Unit,
    val onChooseAisle: (ItemRow) -> Unit,
)

@Composable
private fun Placeholder(
    title: Int,
    body: Int,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(body),
            style = MaterialTheme.typography.bodyMedium,
            color = Ticket.colors.inkMuted,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Les rayons et leurs articles le long du fil, encore à parcourir : la liste se prépare, rien n'est parcouru. Les
 * bandeaux ([notices]) défilent avec elle, comme sur iOS.
 */
@Composable
private fun Sections(
    sections: List<ItemSection>,
    actions: ItemActions,
    lastChange: LastChange?,
    listState: LazyListState,
    bars: PaddingValues,
    notices: @Composable () -> Unit,
) {
    val total = sections.sumOf { it.items.size }
    val count = pluralStringResource(R.plurals.detail_item_count, total, total)
    val track = rememberThreadTrackState()
    val lanes = rememberSwipeLanes()
    // Les arrêts du fil suivent les bandeaux, l'en-tête du ticket et, s'il y en a une, la ligne du dernier changement.
    val path =
        ThreadPath(
            keys = sections.flatMap { section -> listOf(section.threadKey) + section.items.map(ItemRow::id) },
            startIndex = if (lastChange != null) 3 else 2,
            next = 0,
            style = ThreadStyle.Solid,
        )
    // Le trait est dessiné une fois, derrière les lignes ; chaque ligne ne porte que sa perle (#115).
    CompositionLocalProvider(LocalThreadTrack provides track) {
        LazyColumn(
            // L'écran Liste n'anime pas ses lignes : le trait change dans la même image qu'elles.
            Modifier.fillMaxSize().threadTrack(track, listState, path, animated = false).testTag(TAG_ITEMS),
            state = listState,
            contentPadding = bars.withMargins(bottom = TicketDimens.spaceL),
        ) {
            item(key = "notices", contentType = "notices") { notices() }
            item(key = "header", contentType = "header") {
                TicketHeader(
                    title = null,
                    meta = emptyList(),
                    totalLabel = stringResource(R.string.detail_total_label),
                    total = total,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = count },
                )
            }
            if (lastChange != null) {
                item(key = "last-change", contentType = "meta") { LastChangeLine(lastChange) }
            }
            sections.forEach { section ->
                item(key = section.threadKey, contentType = "aisle") { SectionHeader(section) }
                section.items.forEach { row ->
                    item(key = row.id, contentType = "item") {
                        val bead = if (row.isChecked) Bead.Checked else Bead.Idle
                        if (actions.readOnly) {
                            ReadOnlyItemRow(row, bead, onTap = actions.onReadOnlyTap)
                        } else {
                            val haptics = LocalHapticFeedback.current
                            ItemRowView(
                                row,
                                bead,
                                lanes,
                                onToggle = {
                                    // Une coche se sent, comme le `.success` d'iOS ; une décoche, non.
                                    if (!row.isChecked) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                    actions.onToggle(row)
                                },
                                onDelete = { actions.onDelete(row) },
                                onEdit = { actions.onEdit(row) },
                                onChooseAisle = { actions.onChooseAisle(row) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Clé `LazyColumn` du titre d'un rayon, arrêt du fil. */
private val ItemSection.threadKey: String get() = "header-$categoryId"

@Composable
private fun SectionHeader(section: ItemSection) {
    val count = section.items.size
    val announcement = pluralStringResource(R.plurals.detail_section_count, count, section.title, count)
    AisleLine(
        categoryId = section.categoryId,
        title = section.title,
        threadKey = section.threadKey,
        modifier =
            Modifier.clearAndSetSemantics {
                heading()
                contentDescription = announcement
                text = AnnotatedString(section.title)
            },
    )
}

/**
 * Une ligne : tout le rang est la zone de coche (cible d'au moins 48 dp), l'état se lit sans la couleur (case et
 * texte barré). Balayer vers le début de ligne révèle « Supprimer », aussi action TalkBack et touche Suppr. Un appui
 * long ouvre le panneau de l'article (#110) : la case et le texte s'enfoncent pendant l'appui, une vibration marque le
 * déclenchement ; TalkBack l'offre aussi en action « Modifier la quantité ». La gouttière (perle) ne bouge jamais :
 * l'ondulation et l'enfoncement restent dans le couloir (#115).
 */
@Suppress("LongMethod", "LongParameterList") // Une ligne : gestes, sémantique TalkBack et contenu se lisent ensemble.
@Composable
private fun ItemRowView(
    row: ItemRow,
    bead: Bead,
    lanes: SwipeLanes,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onChooseAisle: () -> Unit,
) {
    val colors = Ticket.colors
    val checkedText = stringResource(R.string.detail_item_checked)
    val uncheckedText = stringResource(R.string.detail_item_unchecked)
    val deleteLabel = stringResource(R.string.detail_delete_item)
    val editLabel = stringResource(DesignR.string.item_edit_action)
    val aisleLabel = stringResource(R.string.detail_choose_aisle)
    val label = spokenLabel(row)
    val interaction = remember { MutableInteractionSource() }
    val scale = pressScale(interaction)
    val pressOrigin = if (LocalLayoutDirection.current == LayoutDirection.Ltr) PRESS_ORIGIN else PRESS_ORIGIN_RTL
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                // Avant la cible de focus : la touche arrive à la ligne qui a le focus.
                .onKeyEvent { event -> event.isDeleteKey().also { if (it) onDelete() } }
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Checkbox,
                    onLongClickLabel = editLabel,
                    onLongClick = {
                        lanes.close()
                        onEdit()
                    },
                    hapticFeedbackEnabled = true,
                    // Une ligne ouverte se referme d'abord, comme sur iOS.
                    onClick = { if (!lanes.close()) onToggle() },
                ).semantics(mergeDescendants = true) {
                    contentDescription = label
                    toggleableState = ToggleableState(row.isChecked)
                    stateDescription = if (row.isChecked) checkedText else uncheckedText
                    // « Modifier la quantité » est l'appui long libellé ci-dessus : pas d'action en double.
                    customActions =
                        listOf(
                            CustomAccessibilityAction(deleteLabel) { onDelete().let { true } },
                            CustomAccessibilityAction(aisleLabel) { onChooseAisle().let { true } },
                        )
                }.padding(start = ThreadLayout.start),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThreadGutter(row.id, onThreadMarker()) { ThreadBead(bead) }
        RowLane(threadMarkerLane()) {
            SwipeLane(row.id, lanes, listOf(deleteAction(deleteLabel, onDelete))) {
                // Contenu centré dans le couloir ; dedans, case, vignette et marque d'auteur se centrent sur la
                // première ligne du libellé, comme iOS. Un `alignBy` place ses enfants en haut : il ne doit pas porter
                // la hauteur minimale.
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(colors.paper)
                            .laneIndication(interaction)
                            .heightIn(min = TicketDimens.rowMin)
                            .padding(start = TicketDimens.spaceXs),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(Modifier.fillMaxWidth()) {
                        // Seuls la case et le texte s'enfoncent pendant l'appui (#110), depuis leur bord de début,
                        // comme la marque d'auteur reste en place. Le texte donne à ce bloc sa première ligne de
                        // base.
                        Row(
                            modifier =
                                firstLineText()
                                    .weight(1f)
                                    .graphicsLayer {
                                        scaleX = scale.value
                                        scaleY = scale.value
                                        transformOrigin = pressOrigin
                                    }.testTag(TAG_ITEM_CONTENT),
                        ) {
                            TicketCheckBox(row.isChecked, firstLineCenter(Ticket.type.item).threadMarker())
                            ItemPhoto(
                                row.label,
                                row.categoryId,
                                row.isChecked,
                                firstLineCenter(Ticket.type.item).padding(start = TicketDimens.spaceS),
                            )
                            ItemLine(
                                name = row.label,
                                quantity = row.quantity,
                                style = Ticket.type.item,
                                color = if (row.isChecked) colors.checked else colors.ink,
                                decoration = if (row.isChecked) TextDecoration.LineThrough else null,
                                modifier =
                                    firstLineText()
                                        .weight(1f)
                                        .padding(start = TicketDimens.spaceS, top = 6.dp, bottom = 6.dp),
                            )
                        }
                        AuthorMark(row.authorMark, firstLineCenter(Ticket.type.item))
                    }
                }
            }
        }
    }
}

/**
 * Bas de l'écran : propositions ou pastille « Ranger… » au-dessus ([above]), barre flottante de saisie (qui reste ouverte
 * pour enchaîner les articles) et bouton « Faire mes courses ». Empilés quand le texte est très agrandi.
 */
@Composable
private fun Dock(
    above: @Composable () -> Unit,
    input: TextFieldState,
    onSubmit: () -> Unit,
    focusOnStart: Boolean,
    onStartShopping: (() -> Unit)?,
    dictation: ScreenDictation?,
) {
    val focus = remember { FocusRequester() }
    dictation?.let { OpenKeyboardEffect(it, focus) }
    // Gardé quand on change d'onglet : au retour, le clavier ne cache pas la barre.
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(focusOnStart) {
        if (focusOnStart && !focused) {
            focus.requestFocus()
            focused = true
        }
    }
    val stacked = isLargeText()
    Column(
        Modifier
            .windowInsetsPadding(floatingBarInsets.union(WindowInsets.ime))
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        above()
        val field: @Composable (
            Modifier,
        ) -> Unit = { modifier -> EntryField(input, onSubmit, focus, dictation, modifier) }
        // Libellé court à l'écran (« Courses », comme la maquette) ; le nom complet le contient (WCAG 2.5.3).
        val shopLabel = stringResource(R.string.detail_start_shopping)
        val shop: @Composable (Modifier) -> Unit = { modifier ->
            if (onStartShopping != null) {
                ExtendedFloatingActionButton(
                    onClick = onStartShopping,
                    icon = { Icon(Icons.Default.ShoppingCart, contentDescription = null) },
                    text = { Text(stringResource(R.string.detail_start_shopping_short)) },
                    containerColor = Ticket.colors.accent,
                    contentColor = Ticket.colors.onAccent,
                    modifier =
                        modifier
                            .heightIn(min = TicketDimens.primaryAction)
                            .semantics { contentDescription = shopLabel }
                            .testTag(TAG_SHOP),
                )
            }
        }
        if (stacked) {
            field(Modifier.fillMaxWidth())
            shop(Modifier.fillMaxWidth())
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            ) {
                field(Modifier.weight(1f))
                shop(Modifier)
            }
        }
    }
}

/**
 * Article non reconnu (#186), à la place des propositions : « Ranger « attrape-mouches » ». Il est déjà dans la liste,
 * on peut l'ignorer. Trois lignes au plus ; TalkBack lit le nom entier. Le clavier ouvert revient après la feuille.
 */
@Composable
private fun AisleOffer(
    offer: AisleTarget,
    isChoosing: Boolean,
    onClick: () -> Unit,
) {
    val description = stringResource(R.string.detail_aisle_offer_description, offer.label)
    val keyboard = LocalSoftwareKeyboardController.current
    val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // La pastille disparaît avec le choix : le clavier est rouvert à ce moment-là, ou à la fermeture de la feuille.
    var reopensKeyboard by remember { mutableStateOf(false) }
    DisposableEffect(isChoosing) {
        onDispose {
            if (isChoosing && reopensKeyboard) {
                keyboard?.show()
                reopensKeyboard = false
            }
        }
    }
    AssistChip(
        onClick = {
            reopensKeyboard = isKeyboardOpen
            onClick()
        },
        label = {
            Text(
                stringResource(R.string.detail_aisle_offer, offer.label),
                maxLines = AISLE_OFFER_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = TicketDimens.spaceXs),
            )
        },
        leadingIcon =
            if (isLargeText()) {
                null
            } else {
                {
                    Icon(
                        painterResource(categoryIcon(offer.categoryId)),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
        colors =
            AssistChipDefaults.assistChipColors(
                containerColor = Ticket.colors.paper,
                labelColor = Ticket.colors.ink,
                leadingIconContentColor = Ticket.colors.accent,
            ),
        modifier =
            Modifier
                .sizeIn(minHeight = TicketDimens.touchMin)
                .semantics { contentDescription = description }
                .testTag(TAG_AISLE_OFFER),
    )
}

/** Propositions d'articles, au-dessus de la barre de saisie. */
@Composable
private fun Suggestions(
    suggestions: List<ItemSuggestion>,
    onSuggestion: (ItemSuggestion) -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        modifier = Modifier.testTag(TAG_SUGGESTIONS),
    ) {
        items(suggestions, key = { it.id }, contentType = { "suggestion" }) { suggestion ->
            val label = stringResource(R.string.detail_add_suggestion, suggestion.label)
            AssistChip(
                onClick = { onSuggestion(suggestion) },
                label = { Text(suggestion.label) },
                colors = AssistChipDefaults.assistChipColors(containerColor = Ticket.colors.paper),
                modifier = Modifier.sizeIn(minHeight = 48.dp).semantics { contentDescription = label },
            )
        }
    }
}

/** Saisie rapide : le champ dans la barre flottante, et « Ajouter », ou le micro sur un champ vide (#166). */
@Composable
private fun EntryField(
    input: TextFieldState,
    onSubmit: () -> Unit,
    focus: FocusRequester,
    dictation: ScreenDictation?,
    modifier: Modifier,
) {
    val focusManager = LocalFocusManager.current
    // Lu à travers `derivedStateOf` : seul le passage vide ↔ non vide recompose le bouton, pas chaque frappe (#54).
    val canSubmit by remember(input) { derivedStateOf { input.text.isNotBlank() } }
    DockPill(modifier) {
        TextField(
            state = input,
            // Invite (#110) : « Ajouter un article », puis l'exemple « ex. : 2 lait » dans le champ dès qu'il a le
            // focus. Le texte complet ne tient pas sur une ligne à côté du bouton « Courses ».
            label = { Text(stringResource(R.string.detail_input_label), fontFamily = FontFamily.Default) },
            placeholder = { Text(stringResource(R.string.detail_input_example), fontFamily = FontFamily.Default) },
            textStyle = dockFieldTextStyle(),
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = KeyboardActionHandler { onSubmit() },
            colors = dockFieldColors(),
            modifier = Modifier.weight(1f).focusRequester(focus).testTag(TAG_QUICK_ENTRY),
        )
        if (dictation?.isAvailable == true && !canSubmit) {
            DictateButton(
                onClick = {
                    // Le clavier se ferme : il cacherait le panneau.
                    focusManager.clearFocus()
                    dictation.dictate()
                },
            )
        } else {
            IconButton(
                onClick = onSubmit,
                enabled = canSubmit,
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(TAG_ADD),
            ) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.detail_add))
            }
        }
    }
}

internal const val TAG_ITEMS = "items"
internal const val TAG_SUGGESTIONS = "suggestions"
internal const val TAG_AISLE_OFFER = "aisleOffer"

private const val AISLE_OFFER_MAX_LINES = 3

/** Le temps que TalkBack lise l'annonce du rayon. */
private const val ANNOUNCEMENT_MS = 4_000L
internal const val TAG_QUICK_ENTRY = "quickEntry"
internal const val TAG_ITEM_CONTENT = "itemContent"

internal const val TAG_ADD = "add"
internal const val TAG_SHOP = "startShopping"
internal const val TAG_QUANTITY_TIP = "quantityTip"
internal const val TAG_QUANTITY_TIP_CLOSE = "quantityTipClose"

/** Origine de l'enfoncement de la case et du texte : leur bord de début, à mi-hauteur, côté fil. */
private val PRESS_ORIGIN = TransformOrigin(0f, 0.5f)
private val PRESS_ORIGIN_RTL = TransformOrigin(1f, 0.5f)
