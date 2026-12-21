package fr.parcourses.feature.shopping

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import fr.parcourses.core.designsystem.Bead
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.ListSurface
import fr.parcourses.core.designsystem.LocalThreadTrack
import fr.parcourses.core.designsystem.OsmAttribution
import fr.parcourses.core.designsystem.ThreadPath
import fr.parcourses.core.designsystem.ThreadStyle
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.TicketMotion
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.rememberAnnouncer
import fr.parcourses.core.designsystem.rememberSwipeLanes
import fr.parcourses.core.designsystem.rememberThreadTrackState
import fr.parcourses.core.designsystem.threadTrack
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.dictation.DictationHost
import fr.parcourses.core.dictation.ScreenDictation
import fr.parcourses.feature.shopping.recipes.RecipeMenu
import fr.parcourses.feature.shopping.recipes.recipeMenu
import kotlinx.coroutines.delay

/**
 * Mode courses. Avec un résumé, l'écran de fin prend la place le temps que la navigation le remplace par sa
 * propre entrée (`ShoppingSummaryRoute`). Les animations suivent l'échelle d'animation du système : « Supprimer les
 * animations » les rend instantanées.
 * [announce] : annonce polie à TalkBack (voir [rememberAnnouncer]) ; `null` : région polie sur le titre.
 */
@Composable
fun ShoppingScreen(
    state: ShoppingUiState,
    input: TextFieldState,
    actions: ShoppingActions,
    modifier: Modifier = Modifier,
    announce: ((String) -> Unit)? = rememberAnnouncer(),
    dictation: ScreenDictation? = null,
) {
    ListSurface {
        val summary = state.summary
        if (summary != null) {
            // Repli le temps que la navigation affiche l'entrée du résumé : c'est elle qui s'annonce, pas ce repli.
            ShoppingSummaryScreen(summary, actions.onClose, modifier, announcesPane = false)
        } else {
            // Une seule ligne ouverte par le balayage dans tout l'écran.
            CompositionLocalProvider(LocalShoppingLanes provides rememberSwipeLanes()) {
                ShoppingContent(state, input, actions, announce, modifier, dictation)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShoppingContent(
    state: ShoppingUiState,
    input: TextFieldState,
    actions: ShoppingActions,
    announce: ((String) -> Unit)?,
    modifier: Modifier,
    dictation: ScreenDictation? = null,
) {
    var showsRemaining by rememberSaveable { mutableStateOf(false) }
    val reorderText = state.reorder?.let { stringResource(R.string.shopping_reordered, it.next) }
    ReorderAnnouncer(state.reorder?.seq, reorderText, announce, actions.onAnnouncementShown)
    val remoteText = state.remote?.let { remoteAnnouncementText(it) }
    ReorderAnnouncer(state.remote?.seq, remoteText, announce, actions.onAnnouncementShown)
    // Région polie (API 36+) : seulement pendant l'annonce, sinon chaque changement du titre serait relu.
    val liveTitle = (remoteText ?: reorderText).takeIf { announce == null }
    val colors = Ticket.colors
    val list = rememberLazyListState()
    FloatingBarsScaffold(
        color = colors.desk,
        scroll = list,
        modifier = modifier,
        // « Tout est pris » est un texte sans fond ; la saisie et « Terminer » ont le leur. En très grand texte, ils
        // sont empilés : des bouts de lignes se liraient entre eux.
        bottomFloats = !state.isEverythingChecked && !isLargeText(),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = {
                    Text(
                        state.name,
                        modifier =
                            Modifier.testTag(TAG_TITLE).semantics {
                                if (liveTitle != null) {
                                    liveRegion = LiveRegionMode.Polite
                                    stateDescription = liveTitle
                                }
                            },
                    )
                },
                navigationIcon = {
                    IconButton(onClick = actions.onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.shopping_back),
                        )
                    }
                },
            )
        },
        bottomBar = {
            Dock(
                state = state,
                input = input,
                actions = actions,
                onFinish = { onFinishTapped(state, askRemaining = { showsRemaining = true }, actions.onFinish) },
                dictation = dictation,
            )
        },
    ) { padding ->
        // Même papier que le fond : le ticket va de bord à bord, sans coins qui couperaient la liste sous la barre.
        Box(Modifier.fillMaxSize().padding(horizontal = TicketDimens.ticketMargin)) {
            ShoppingList(state, actions, list, padding)
        }
    }
    // Panneau de dictée (#166), non modal ; une autre feuille, une erreur ou la fin des courses le ferme.
    dictation?.let {
        val blocked =
            showsRemaining || state.editing != null || state.recipeSheet != null || state.errorMessage != null ||
                state.expired || state.accessEnd != null
        DictationHost(it, blocked, actions.onDictated)
    }
    ShoppingOverlays(state, actions, showsRemaining, onCancelRemaining = { showsRemaining = false })
}

/**
 * « Terminer » : la question « garder ou retirer » s'il reste des articles, sinon la fin. Rien avant la fin du
 * chargement : rien n'est encore compté, la question ne serait pas posée (#54).
 */
private fun onFinishTapped(
    state: ShoppingUiState,
    askRemaining: () -> Unit,
    finish: (keepRemaining: Boolean) -> Unit,
) {
    when {
        !state.isLoaded -> Unit
        state.remainingCount > 0 -> askRemaining()
        else -> finish(true)
    }
}

/** Annonce le réordonnancement une fois, puis l'oublie après [ANNOUNCEMENT_MS]. */
@Composable
internal fun ReorderAnnouncer(
    announcementSeq: Int?,
    text: String?,
    announce: ((String) -> Unit)?,
    onShown: (Int) -> Unit,
) {
    val seq = announcementSeq ?: return
    val currentAnnounce by rememberUpdatedState(announce)
    val currentShown by rememberUpdatedState(onShown)
    LaunchedEffect(seq) {
        text?.let { currentAnnounce?.invoke(it) }
        delay(ANNOUNCEMENT_MS)
        currentShown(seq)
    }
}

/** Un élément de la partie « à prendre » du ticket : un titre de rayon ou un article, dans l'ordre du fil. */
private sealed interface Stop {
    /** Clé `LazyColumn` de l'arrêt, que sa gouttière publie vers le trait. */
    val key: String

    data class Aisle(
        val section: ShoppingSection,
    ) : Stop {
        override val key get() = "aisle-${section.id}"
    }

    data class Item(
        val row: ShoppingRow,
    ) : Stop {
        override val key get() = row.id
    }
}

/** Arrêts du fil : un titre par section puis ses articles ; sans section, les articles seuls. */
private fun stops(state: ShoppingUiState): List<Stop> =
    if (state.sections.isEmpty()) {
        state.toBuy.map(Stop::Item)
    } else {
        state.sections.flatMap { section -> listOf(Stop.Aisle(section)) + section.rows.map(Stop::Item) }
    }

/** Ce qu'il faut pour dessiner le fil le long de la partie « à prendre ». */
private class ThreadView(
    val stops: List<Stop>,
    val style: ThreadStyle,
    val risen: Set<String>,
    val reduced: Boolean,
) {
    /** Position de l'article suivant, le premier non coché ; la fin quand tout est pris. */
    val next: Int = stops.indexOfFirst { it is Stop.Item && !it.row.isChecked }.let { if (it < 0) stops.size else it }

    /** Le fil dans la `LazyColumn` : ses arrêts suivent l'en-tête du ticket (index 0). */
    val path = ThreadPath(keys = stops.map(Stop::key), startIndex = 1, next = next, style = style)

    fun bead(
        index: Int,
        row: ShoppingRow,
    ): Bead =
        when {
            row.isChecked -> Bead.Checked
            index == next -> Bead.Next
            else -> Bead.Idle
        }
}

/**
 * La liste du ticket. Le fil relie les rayons et les articles dans l'ordre du trajet ; il est parcouru jusqu'à la perle
 * de l'article suivant (le premier non coché). Trajet appris : fil plein ; sinon, la partie à venir est pointillée.
 * En mouvement réduit, rien ne glisse : les lignes changent de place d'un coup.
 */
@Composable
internal fun ShoppingList(
    state: ShoppingUiState,
    actions: ShoppingActions,
    listState: LazyListState = rememberLazyListState(),
    bars: PaddingValues = PaddingValues(),
) {
    var basketExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(listState) { snapshotFlow { listState.isScrollInProgress }.collect(actions.onScrolling) }
    // L'ordre réellement affiché fait foi (un instantané refusé retombe dans l'ordre générique), pas la confiance.
    val learned = !state.groupsByAisle
    val view =
        ThreadView(
            stops = stops(state),
            style = if (learned) ThreadStyle.Solid else ThreadStyle.Dashed,
            risen = rememberRisenRuns(state.sections, learned),
            reduced = Ticket.accessibility.reducedMotion,
        )
    val track = rememberThreadTrackState()
    // Le trait est dessiné une fois, derrière les lignes ; chaque ligne ne porte que sa perle (#115).
    CompositionLocalProvider(LocalThreadTrack provides track) {
        LazyColumn(
            Modifier.fillMaxSize().threadTrack(track, listState, view.path).testTag(TAG_ITEMS),
            state = listState,
            contentPadding = bars.withMargins(bottom = TicketDimens.spaceL),
        ) {
            item(key = "header", contentType = "header") { Header(state) }
            if (state.showsRecipeTip) {
                item(key = "recipe-tip", contentType = "tip") { RecipeTip(actions.onDismissRecipeTip) }
            }
            val recipes = RowRecipes(state)
            toBuy(view, state.highlightedItemIds, actions, recipes)
            notFound(state.notFound, view.reduced, actions, recipes)
            if (state.basket.isNotEmpty()) {
                item(key = "basket-header", contentType = "basket") {
                    BasketHeader(state.basket.size, basketExpanded) { basketExpanded = !basketExpanded }
                }
                if (basketExpanded) basket(state.basket, view, actions, recipes)
            }
            // Magasins d'OpenStreetMap (ODbL) : mention en pied de ticket, sans gêner la lecture de la liste.
            if (state.storeName != null) {
                item(key = "attribution", contentType = "attribution") {
                    OsmAttribution(Modifier.padding(top = TicketDimens.spaceL))
                }
            }
        }
    }
}

/** Recettes de chaque article (#181), calculées à partir du cache de la liste. */
private class RowRecipes(
    state: ShoppingUiState,
) {
    private val listRecipes = state.listRecipes
    private val fromBatch = state.listFromBatch

    fun of(row: ShoppingRow): RecipeMenu = recipeMenu(listRecipes, row.id, fromBatch)
}

private fun LazyListScope.toBuy(
    view: ThreadView,
    highlightedItemIds: Set<String>,
    actions: ShoppingActions,
    recipes: RowRecipes,
) {
    view.stops.forEachIndexed { index, stop ->
        when (stop) {
            is Stop.Aisle -> {
                item(key = stop.key, contentType = "aisle") {
                    AisleHeader(
                        section = stop.section,
                        threadKey = stop.key,
                        risen = stop.section.id in view.risen,
                        modifier = Modifier.ticketMotion(this, view.reduced),
                    )
                }
            }

            is Stop.Item -> {
                val row = stop.row
                val look =
                    RowLook(
                        bead = view.bead(index, row),
                        threadKey = stop.key,
                        isNext = index == view.next,
                        highlighted = row.id in highlightedItemIds,
                    )
                item(key = stop.key, contentType = "row") {
                    ItemRow(row, look, actions, Modifier.ticketMotion(this, view.reduced), recipes.of(row))
                }
            }
        }
    }
}

private fun LazyListScope.notFound(
    rows: List<ShoppingRow>,
    reduced: Boolean,
    actions: ShoppingActions,
    recipes: RowRecipes,
) {
    if (rows.isEmpty()) return
    item(key = "not-found-header", contentType = "title") {
        SectionTitle(stringResource(R.string.shopping_not_found_title))
    }
    // Clés préfixées par section : une ligne qui change de section sort puis entre en fondu, au lieu de glisser hors
    // du fil (#115).
    items(rows, key = { "nf-${it.id}" }, contentType = { "not-found" }) { row ->
        NotFoundRow(row, { actions.onRestore(row) }, Modifier.ticketMotion(this, reduced), recipes.of(row), actions)
    }
}

/** Le panier, déplié : des perles pleines, hors du fil. */
private fun LazyListScope.basket(
    rows: List<ShoppingRow>,
    view: ThreadView,
    actions: ShoppingActions,
    recipes: RowRecipes,
) {
    // Perles pleines, hors du fil : elles ne publient pas de marqueur.
    val look = RowLook(bead = Bead.Checked, threadKey = null)
    items(rows, key = { "basket-${it.id}" }, contentType = { "row" }) { row ->
        ItemRow(row, look, actions, Modifier.ticketMotion(this, view.reduced), recipes.of(row))
    }
}

/** Glissement à ressort au réordonnancement (`motion.reorder`) ; ni glissement ni fondu en mouvement réduit. */
private fun Modifier.ticketMotion(
    scope: LazyItemScope,
    reduced: Boolean,
): Modifier =
    with(scope) {
        this@ticketMotion.animateItem(
            fadeInSpec = TicketMotion.fade(reduced),
            placementSpec = TicketMotion.reorder(reduced),
            fadeOutSpec = TicketMotion.fade(reduced),
        )
    }

internal const val ANNOUNCEMENT_MS = 2_000L

internal const val TAG_ITEMS = "shoppingItems"
internal const val TAG_HEADER = "shoppingHeader"
internal const val TAG_BASKET = "basket"
internal const val TAG_ENTRY = "shoppingEntry"
internal const val TAG_FINISH = "finish"
internal const val TAG_UNDO = "undo"
internal const val TAG_UNDO_BANNER = "undoBanner"
internal const val TAG_TITLE = "shoppingTitle"
internal const val TAG_REMAINING_SHEET = "remainingSheet"
internal const val TAG_KEEP = "keepRemaining"
internal const val TAG_DROP = "dropRemaining"
internal const val TAG_CONTINUE = "continueShopping"
internal const val TAG_SUMMARY = "summaryCount"
internal const val TAG_CLOSE = "closeSummary"
internal const val TAG_SUMMARY_HEADLINE = "summaryHeadline"
internal const val TAG_CONTRIBUTION = "contribution"

/** Texte de [RemoteAnnouncement], phrase par phrase comme iOS. */
@Composable
internal fun remoteAnnouncementText(remote: RemoteAnnouncement): String {
    val sentences = mutableListOf<String>()
    val took = remote.checked
    if (took.isNotEmpty()) {
        val rest =
            if (remote.remaining == 1) {
                stringResource(R.string.shopping_remote_remaining_one)
            } else {
                stringResource(R.string.shopping_remote_remaining, remote.remaining)
            }
        val first = took.first()
        sentences +=
            when {
                took.size == 1 -> {
                    stringResource(R.string.shopping_remote_took, first.first, first.second)
                }

                took.map { it.first }.toSet().size == 1 -> {
                    stringResource(R.string.shopping_remote_took_many, first.first, took.size)
                }

                else -> {
                    stringResource(R.string.shopping_remote_took_by_others, took.size)
                }
            } + " " + rest
    }
    remote.returned.forEach { (name, label) ->
        sentences +=
            stringResource(R.string.shopping_remote_returned, name, label)
    }
    return sentences.joinToString(" ")
}
