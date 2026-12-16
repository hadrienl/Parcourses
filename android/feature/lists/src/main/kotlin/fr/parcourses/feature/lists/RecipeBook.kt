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
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.DishThumbnail
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenChip
import fr.parcourses.core.designsystem.KitchenChipKind
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuEntry

/** Largeur visée d'une carte : deux colonnes sur téléphone, plus sur un écran large. */
private val CARD_WIDTH = 220.dp
private const val MIN_COLUMNS = 2
private val EMPTY_WIDTH = 120.dp

/** Deux rangées fixes, sans défilement horizontal qui cacherait la dernière puce (comme iOS). */
private val filterRows =
    listOf(
        listOf(RecipeBookFilter.ThisWeek, RecipeBookFilter.All),
        listOf(RecipeBookFilter.Ready, RecipeBookFilter.Cooked),
    )

/**
 * Carnet de recettes (#202, lot 3 ; Android #226) : les recettes des menus du calendrier choisi, réunies par nom.
 * Recherche par recette ou par ingrédient, filtres, grille de cartes (une seule colonne en grand texte). Un appui
 * ouvre la recette en cuisine sur son dernier jour prévu. Même nom qu'iOS.
 */
@Composable
fun RecipeBook(
    menus: MenusUi,
    onBack: () -> Unit,
    onOpen: (MenuEntry) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var chosen by rememberSaveable { mutableStateOf<RecipeBookFilter?>(null) }
    val all =
        remember(menus.snapshot, menus.calendarId, menus.cooked, menus.today) {
            val entries = menus.snapshot.entries.filter { it.calendarId == menus.calendarId }
            RecipeBookIndex.items(entries, menus.cooked, menus.today)
        }
    val thisWeek = remember(all) { RecipeBookIndex.filter(all, RecipeBookFilter.ThisWeek, menus.today).size }
    // Sans choix : « Cette semaine » s'il y a des recettes cette semaine, sinon « Toutes ».
    val filter = chosen ?: if (thisWeek == 0) RecipeBookFilter.All else RecipeBookFilter.ThisWeek
    // Une recherche porte sur tout le carnet : une recette prévue dans trois semaines doit se trouver même si le filtre
    // choisi est « Cette semaine ».
    val searching = RecipeBookIndex.key(query).isNotEmpty()
    val shown =
        remember(all, query, filter) {
            if (searching) RecipeBookIndex.search(all, query) else RecipeBookIndex.filter(all, filter, menus.today)
        }
    val list = rememberLazyListState()
    // Nouveau filtre ou nouvelle recherche : les résultats se lisent du début.
    LaunchedEffect(filter, query) { list.scrollToItem(0) }
    KitchenTheme {
        Scaffold(containerColor = Kitchen.colors.canvas, topBar = { RecipeBookTopBar(onBack) }) { padding ->
            // Au-dessus du clavier : les derniers résultats d'une recherche restent lisibles.
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .imePadding(),
            ) {
                // Hors de la liste : défilée, la recherche reste sous la main.
                SearchField(query, onQuery = { query = it })
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val columns =
                        if (isLargeText()) 1 else (maxWidth / CARD_WIDTH).toInt().coerceAtLeast(MIN_COLUMNS)
                    val room = maxWidth - TicketDimens.spaceM * 2 - TicketDimens.spaceXs * (columns - 1)
                    val photo =
                        if (columns == 1) Kitchen.Metrics.dishCardMax else room / columns - TicketDimens.spaceXs * 2
                    LazyColumn(
                        Modifier.fillMaxSize().testTag(TAG_RECIPE_BOOK),
                        state = list,
                        contentPadding =
                            PaddingValues(
                                start = TicketDimens.spaceM,
                                end = TicketDimens.spaceM,
                                bottom = TicketDimens.spaceM,
                            ),
                        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
                    ) {
                        item(key = "filters") {
                            BookHeader(menus, searching, filter, thisWeek, onFilter = { chosen = it })
                        }
                        when {
                            !menus.hasSnapshot -> item(key = "loading") { if (menus.error == null) MenusLoading() }
                            shown.isEmpty() -> item(key = "empty") { EmptyBook(all = all.isEmpty()) }
                            else -> cards(shown, columns, photo, menus, onOpen)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecipeBookTopBar(onBack: () -> Unit) {
    TopAppBar(
        colors = kitchenBarColors(),
        title = { Text("Recettes", style = Kitchen.Type.dishName, modifier = Modifier.semantics { heading() }) },
        navigationIcon = { BackButton(onBack) },
    )
}

@Composable
private fun SearchField(
    query: String,
    onQuery: (String) -> Unit,
) {
    val colors = Kitchen.colors
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = TicketDimens.spaceM)
                .padding(bottom = TicketDimens.spaceXs)
                .testTag(TAG_RECIPE_BOOK_SEARCH),
        placeholder = { Text("Recette ou ingrédient", style = Kitchen.Type.meta) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon =
            if (query.isEmpty()) {
                null
            } else {
                {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Filled.Clear, contentDescription = "Effacer la recherche")
                    }
                }
            },
        singleLine = true,
        shape = CircleShape,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.ink,
                unfocusedTextColor = colors.ink,
                focusedContainerColor = colors.card,
                unfocusedContainerColor = colors.card,
                focusedBorderColor = colors.accent,
                unfocusedBorderColor = colors.outline,
                cursorColor = colors.accent,
                focusedPlaceholderColor = colors.inkMuted,
                unfocusedPlaceholderColor = colors.inkMuted,
                focusedLeadingIconColor = colors.inkMuted,
                unfocusedLeadingIconColor = colors.inkMuted,
                focusedTrailingIconColor = colors.ink,
                unfocusedTrailingIconColor = colors.ink,
            ),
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
        if (calendar != null && menus.snapshot.calendars.size > 1) BookNote("Calendrier « ${calendar.name} »")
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
                                count = thisWeek.takeIf { option == RecipeBookFilter.ThisWeek },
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
    shown: List<RecipeBookItem>,
    columns: Int,
    photo: Dp,
    menus: MenusUi,
    onOpen: (MenuEntry) -> Unit,
) {
    items(shown.chunked(columns), key = { "row.${it.first().id}" }, contentType = { "row" }) { row ->
        // Cartes d'une rangée à la même hauteur.
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
        ) {
            row.forEach { item ->
                RecipeCard(
                    item,
                    RecipeBookIndex.tag(item, menus.today),
                    photo,
                    menus.photosReady,
                    onOpen = { onOpen(item.entry) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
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
        DishThumbnail(photos, photo, Modifier.padding(bottom = 4.dp))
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
