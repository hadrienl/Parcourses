package fr.parcourses.feature.lists

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import fr.parcourses.core.model.MenuFavorite
import kotlinx.coroutines.flow.drop

/** Carte du carnet : une recette des menus, ou une copie favorite (#235). */
internal sealed interface RecipeBookCell {
    val id: String

    data class Dish(
        val item: RecipeBookItem,
    ) : RecipeBookCell {
        override val id get() = "dish.${item.id}"
    }

    data class Favorite(
        val favorite: MenuFavorite,
    ) : RecipeBookCell {
        override val id get() = "favorite.${favorite.id}"
    }
}

/** Ligne de la grille : le titre d'un groupe de résultats, ou une rangée de cartes. */
internal data class RecipeBookRow(
    val title: String? = null,
    val cells: List<RecipeBookCell> = emptyList(),
) {
    val key get() = title?.let { "title.$it" } ?: "row.${cells.first().id}"
}

/**
 * Lignes de la grille : [favorites] puis [dishes]. Des favoris trouvés par une recherche ([titled]) portent leur titre,
 * et celui des recettes des menus s'il y en a aussi.
 */
internal fun recipeBookRows(
    favorites: List<MenuFavorite>,
    dishes: List<RecipeBookItem>,
    columns: Int,
    titled: Boolean,
): List<RecipeBookRow> {
    val titles = titled && favorites.isNotEmpty()
    return buildList {
        if (titles) add(RecipeBookRow(title = "Favoris"))
        favorites.map(RecipeBookCell::Favorite).chunked(columns).forEach { add(RecipeBookRow(cells = it)) }
        if (titles && dishes.isNotEmpty()) add(RecipeBookRow(title = "Recettes des menus"))
        dishes.map(RecipeBookCell::Dish).chunked(columns).forEach { add(RecipeBookRow(cells = it)) }
    }
}

/**
 * Garde la première recette visible du carnet quand le nombre de colonnes change (rotation, fenêtre élargie). La liste
 * ne retient que le numéro de sa rangée, qui contient alors d'autres recettes. La première ligne suit l'en-tête.
 */
@Composable
internal fun KeepFirstRecipe(
    rows: List<RecipeBookRow>,
    columns: Int,
    list: LazyListState,
) {
    var recipe by rememberSaveable { mutableStateOf<String?>(null) }
    var laidOut by rememberSaveable { mutableIntStateOf(columns) }
    val shown by rememberUpdatedState(rows)
    LaunchedEffect(columns, list) {
        if (laidOut != columns) {
            val index = shown.indexOfFirst { row -> row.cells.any { it.id == recipe } }
            if (index >= 0) list.scrollToItem(1 + index)
            laidOut = columns
        }
        snapshotFlow {
            shown
                .getOrNull(list.firstVisibleItemIndex - 1)
                ?.cells
                .orEmpty()
                .map { it.id }
        }
            // Place de départ : en fin de liste, bornée, elle peut montrer une autre rangée. Seul un défilement compte.
            .drop(1)
            // Déjà dans la première rangée : gardée, pour retrouver la même place en revenant à l'autre largeur.
            .collect { row -> if (recipe !in row) recipe = row.firstOrNull() }
    }
}
