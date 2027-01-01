package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenChip
import fr.parcourses.core.designsystem.KitchenChipKind
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite

/** Largeur visée d'une carte : deux colonnes sur téléphone, plus sur un écran large. */
private val CARD_WIDTH = 220.dp
private const val MIN_COLUMNS = 2
private val EMPTY_WIDTH = 120.dp

/** Rangées fixes, sans défilement horizontal qui cacherait la dernière puce (comme iOS). */
private val filterRows =
    listOf(
        listOf(RecipeBookFilter.Favorites, RecipeBookFilter.All),
        listOf(RecipeBookFilter.ThisWeek, RecipeBookFilter.Ready),
        listOf(RecipeBookFilter.Cooked),
    )

/**
 * Carnet de recettes (#202, lot 3 ; Android #226) : les recettes des menus du calendrier choisi, réunies par nom, et
 * les recettes favorites du compte (#235), choisies d'office.
 * Recherche par recette ou par ingrédient, filtres, grille de cartes (une seule colonne en grand texte). Un appui
 * ouvre la recette en cuisine sur son dernier jour prévu, ou la copie favorite. Même nom qu'iOS.
 */
@Composable
fun RecipeBook(
    menus: MenusUi,
    onOpen: (MenuEntry) -> Unit,
    chrome: RootChrome = RootChrome(),
    onOpenFavorite: (MenuFavorite) -> Unit = {},
    importRecipe: (@Composable (onSaved: () -> Unit) -> Unit)? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<RecipeBookFilter?>(null) }
    // Sans choix : « Favoris », même vide : l'état vide mène à « Toutes ».
    val filter = chosen ?: RecipeBookFilter.Favorites
    // Une recherche porte sur tout le carnet : une recette prévue dans trois semaines doit se trouver même si le filtre
    // choisi est « Cette semaine ».
    val searching = RecipeBookIndex.key(query).isNotEmpty()
    val contents = rememberBookContents(menus, query, filter, searching)
    val list = rememberLazyListState()
    // Nouveau filtre ou nouvelle recherche : les résultats se lisent du début.
    val onQuery = { text: String ->
        query = text
        list.requestScrollToItem(0)
    }
    val onFilter = { option: RecipeBookFilter ->
        chosen = option
        list.requestScrollToItem(0)
    }
    KitchenTheme {
        val page = rememberScrollState()
        val waitsForCooked = filter == RecipeBookFilter.Cooked && !searching && !menus.cookedReady
        val showsGrid = !menus.signedOut && menus.hasSnapshot && !waitsForCooked
        FloatingBarsScaffold(
            color = Kitchen.colors.canvas,
            scroll = if (showsGrid) list else page,
            topBar = {
                Column {
                    RecipeBookTopBar(chrome)
                    RootChromeBanner(chrome.account)
                    // Hors de la liste : défilée, la recherche reste sous la main.
                    if (!menus.signedOut) {
                        RecipeSearchField(query, onQuery)
                        importRecipe?.invoke {
                            onQuery("")
                            onFilter(RecipeBookFilter.Favorites)
                        }
                    }
                }
            },
            // Au-dessus du clavier : les derniers résultats d'une recherche restent lisibles.
            bottomBar = { Spacer(Modifier.windowInsetsBottomHeight(floatingBarInsets.union(WindowInsets.ime))) },
        ) { padding ->
            val header = @Composable { BookHeader(menus, searching, filter, contents.thisWeek, onFilter) }
            val rows = { columns: Int ->
                recipeBookRows(contents.favorites, contents.dishes, columns, titled = searching)
            }
            if (showsGrid) {
                RecipeGrid(rows, menus, list, padding, RecipeOpening(onOpen, onOpenFavorite), header) {
                    if (filter == RecipeBookFilter.Favorites && !searching) {
                        FavoritesEmpty { onFilter(RecipeBookFilter.All) }
                    } else {
                        EmptyBook(all = contents.isEmpty && !searching)
                    }
                }
            } else {
                // Menus relus après une rotation : mesurée vide, la grille perdrait sa position.
                Column(Modifier.verticalScroll(page).padding(padding.withMargins(TicketDimens.spaceM))) {
                    WaitingBook(menus, chrome, header)
                }
            }
        }
    }
}

/** Ce qu'ouvre une carte : le plat du calendrier ou la copie favorite. */
private class RecipeOpening(
    val dish: (MenuEntry) -> Unit,
    val favorite: (MenuFavorite) -> Unit,
)

/** Cartes du carnet sous leur en-tête, ou [empty] : une colonne en grand texte, deux au moins sinon. */
@Composable
private fun RecipeGrid(
    rowsFor: (Int) -> List<RecipeBookRow>,
    menus: MenusUi,
    list: LazyListState,
    bars: PaddingValues,
    open: RecipeOpening,
    header: @Composable () -> Unit,
    empty: @Composable () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val columns = if (isLargeText()) 1 else (maxWidth / CARD_WIDTH).toInt().coerceAtLeast(MIN_COLUMNS)
    val room = maxWidth - TicketDimens.spaceM * 2 - TicketDimens.spaceXs * (columns - 1)
    val photo = if (columns == 1) Kitchen.Metrics.dishCardMax else room / columns - TicketDimens.spaceXs * 2
    val rows = remember(rowsFor, columns) { rowsFor(columns) }
    KeepFirstRecipe(rows, columns, list)
    LazyColumn(
        Modifier.fillMaxSize().testTag(TAG_RECIPE_BOOK),
        state = list,
        contentPadding = bars.withMargins(horizontal = TicketDimens.spaceM, bottom = TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        item(key = "filters") { header() }
        if (rows.isEmpty()) item(key = "empty") { empty() } else cards(rows, columns, photo, menus, open)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecipeBookTopBar(chrome: RootChrome) {
    TopAppBar(
        colors = kitchenBarColors(),
        title = { Text("Recettes", style = Kitchen.Type.dishName, modifier = Modifier.semantics { heading() }) },
        actions = { AccountButton(chrome.account) },
    )
}

/** Avis, calendrier affiché s'il y en a plusieurs, puis les filtres ; pendant une recherche, sa portée. */
@Composable
private fun BookHeader(
    menus: MenusUi,
    searching: Boolean,
    filter: RecipeBookFilter,
    thisWeek: Int,
    onFilter: (RecipeBookFilter) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        if (menus.offline && menus.hasSnapshot) Notice("Hors connexion · dernière version reçue")
        menus.error?.let { Notice(it) }
        val calendar = menus.calendar
        // Les favoris viennent de tous les calendriers.
        val named = menus.snapshot.calendars.size > 1 && (searching || filter != RecipeBookFilter.Favorites)
        if (calendar != null && named) BookNote("Calendrier « ${calendar.name} »")
        if (searching) {
            BookNote("Recherche dans toutes les recettes")
        } else {
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                filterRows.forEach { row ->
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { option ->
                            FilterChip(
                                option,
                                selected = option == filter,
                                count =
                                    when (option) {
                                        RecipeBookFilter.Favorites -> menus.snapshot.favorites.size
                                        RecipeBookFilter.ThisWeek -> thisWeek
                                        else -> null
                                    },
                                onClick = { onFilter(option) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookNote(text: String) {
    Text(text, style = Kitchen.Type.meta, color = Kitchen.colors.inkMuted)
}

/** Puce de filtre : `ink` pleine et texte `canvas` quand elle est choisie, contour `outline` sinon. */
@Composable
private fun FilterChip(
    option: RecipeBookFilter,
    selected: Boolean,
    count: Int?,
    onClick: () -> Unit,
) {
    val colors = Kitchen.colors
    // Arrondie sans s'étirer quand le libellé passe à la ligne.
    val shape = RoundedCornerShape(TicketDimens.touchMin / 2)
    Box(
        Modifier
            .clip(shape)
            .background(if (selected) colors.ink else Color.Transparent)
            .border(1.dp, if (selected) Color.Transparent else colors.outline, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = TicketDimens.touchMin)
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .testTag("$TAG_RECIPE_BOOK_FILTER.${option.name}")
            .semantics {
                if (count != null) contentDescription = "${option.title}, ${recipeCount(count)}"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            // Espaces insécables : le compte ne passe pas seul à la ligne.
            if (count == null) option.title else "${option.title}\u00A0·\u00A0$count",
            style = Kitchen.Type.meta.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) colors.canvas else colors.ink,
        )
    }
}

private fun recipeCount(count: Int) = "$count recette${if (count > 1) "s" else ""}"

private fun LazyListScope.cards(
    rows: List<RecipeBookRow>,
    columns: Int,
    photo: Dp,
    menus: MenusUi,
    open: RecipeOpening,
) {
    items(rows, key = { it.key }, contentType = { if (it.title == null) "row" else "title" }) { row ->
        if (row.title != null) {
            Text(
                row.title,
                style = Kitchen.Type.sectionTitle,
                color = Kitchen.colors.ink,
                modifier = Modifier.padding(top = TicketDimens.spaceXs).semantics { heading() },
            )
            return@items
        }
        // Cartes d'une rangée à la même hauteur.
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            val card = Modifier.weight(1f).fillMaxHeight()
            row.cells.forEach { cell ->
                when (cell) {
                    is RecipeBookCell.Dish -> {
                        val item = cell.item
                        val tag = RecipeBookIndex.tag(item, menus.today)
                        RecipeCard(item, tag, photo, menus.photosReady, { open.dish(item.entry) }, card)
                    }

                    is RecipeBookCell.Favorite -> {
                        val favorite = cell.favorite
                        RecipeFavoriteCard(favorite, photo, menus.photosReady, { open.favorite(favorite) }, card)
                    }
                }
            }
            repeat(columns - row.cells.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/**
 * Carte d'une recette du carnet : vignette carrée de côté [photo], nom, durée et parts, pastille de jour, « Cuisiné ».
 * Même nom qu'iOS.
 */
@Composable
internal fun RecipeCard(
    item: RecipeBookItem,
    tag: RecipeBookTag?,
    photo: Dp,
    photosReady: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    val entry = item.entry
    val photos = remember(entry, photosReady) { homePhotos(entry, photosReady) }
    Column(
        modifier
            .kitchenCard()
            .clickable(onClick = onOpen)
            .padding(TicketDimens.spaceXs)
            .testTag("$TAG_RECIPE_CARD.${item.id}")
            .clearAndSetSemantics {
                contentDescription = RecipeBookIndex.spoken(item, tag, photos)
                role = Role.Button
                onClick("Ouvrir la recette") {
                    onOpen()
                    true
                }
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DishThumbnail(photos, photo, Modifier.padding(bottom = 4.dp), image = entry.recipe.image)
        Text(entry.recipe.name, style = Kitchen.Type.dishName, color = colors.ink)
        Text(DishMeta.compact(entry), style = Kitchen.Type.meta, color = colors.inkMuted)
        if (tag != null || item.cooked) {
            FlowRow(
                Modifier.padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tag?.let { RecipeBookTagView(it) }
                if (item.cooked) KitchenChip(KitchenChipKind.Cooked)
            }
        }
    }
}

/** Pastille de jour : `herbContainer` si les courses sont faites, `saffronContainer` sinon ; sans fond si passée. */
@Composable
private fun RecipeBookTagView(tag: RecipeBookTag) {
    val colors = Kitchen.colors
    val (foreground, background) =
        when (tag.kind) {
            RecipeBookTag.Kind.Ready -> colors.onHerbContainer to colors.herbContainer
            RecipeBookTag.Kind.ToBuy -> colors.onSaffronContainer to colors.saffronContainer
            RecipeBookTag.Kind.Past -> colors.inkMuted to Color.Transparent
        }
    Text(
        tag.text,
        style = Kitchen.Type.chip,
        color = foreground,
        modifier =
            Modifier
                .clip(CircleShape)
                .background(background)
                .padding(horizontal = if (tag.kind == RecipeBookTag.Kind.Past) 0.dp else 10.dp, vertical = 4.dp),
    )
}

/** [all] : le carnet entier est vide ; sinon, c'est le filtre ou la recherche. */
@Composable
private fun EmptyBook(all: Boolean) {
    val colors = Kitchen.colors
    Column(
        Modifier.fillMaxWidth().padding(top = TicketDimens.spaceL).testTag(TAG_RECIPE_BOOK_EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        KitchenIllustration(KitchenIllustrations.NoPhoto, Modifier.width(EMPTY_WIDTH))
        Text(
            if (all) "Pas encore de recette" else "Aucune recette trouvée",
            style = Kitchen.Type.sectionTitle,
            color = colors.ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            if (all) {
                "Les recettes des menus de ce calendrier s'ajoutent ici d'elles-mêmes."
            } else {
                "Essayez un autre filtre ou un autre mot."
            },
            style = Kitchen.Type.meta,
            color = colors.inkMuted,
            textAlign = TextAlign.Center,
        )
    }
}

internal const val TAG_RECIPE_BOOK = "recipeBook"
internal const val TAG_RECIPE_BOOK_SEARCH = "recipeBookSearch"
internal const val TAG_RECIPE_BOOK_FILTER = "recipeBookFilter"
internal const val TAG_RECIPE_BOOK_EMPTY = "recipeBookEmpty"
internal const val TAG_RECIPE_CARD = "recipeCard"
