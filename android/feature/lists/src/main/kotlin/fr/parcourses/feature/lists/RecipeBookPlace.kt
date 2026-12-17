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
import kotlinx.coroutines.flow.drop

/**
 * Garde la première recette visible du carnet quand le nombre de colonnes change (rotation, fenêtre élargie). La liste
 * ne retient que le numéro de sa rangée, qui contient alors d'autres recettes. La première rangée suit l'en-tête.
 */
@Composable
internal fun KeepFirstRecipe(
    shown: List<RecipeBookItem>,
    columns: Int,
    list: LazyListState,
) {
    var recipe by rememberSaveable { mutableStateOf<String?>(null) }
    var laidOut by rememberSaveable { mutableIntStateOf(columns) }
    val items by rememberUpdatedState(shown)
    LaunchedEffect(columns, list) {
        if (laidOut != columns) {
            val index = items.indexOfFirst { it.id == recipe }
            if (index >= 0) list.scrollToItem(1 + index / columns)
            laidOut = columns
        }
        snapshotFlow {
            items
                .chunked(columns)
                .getOrNull(list.firstVisibleItemIndex - 1)
                .orEmpty()
                .map { it.id }
        }
            // Place de départ : en fin de liste, bornée, elle peut montrer une autre rangée. Seul un défilement compte.
            .drop(1)
            // Déjà dans la première rangée : gardée, pour retrouver la même place en revenant à l'autre largeur.
            .collect { row -> if (recipe !in row) recipe = row.firstOrNull() }
    }
}
