package fr.parcourses.app

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * Place dans une recette ouverte, gardée hors de la feuille, dont la fenêtre ne se sauvegarde pas avec l'écran.
 * [stepShown] : l'étape en cours était entière à l'écran. Après une rotation, elle y revient ; sinon la personne lisait
 * ailleurs et [list] garde sa première ligne.
 */
internal class RecipePlace(
    val list: LazyListState = LazyListState(),
    var stepShown: Boolean = false,
) {
    /** Étape à ramener : une seule fois, à la recréation. Une recette modifiée ensuite ne fait pas défiler. */
    private var returning by mutableStateOf(stepShown)

    /**
     * Ramène l'étape en cours [step] (index de ligne, `null` sans étape) si elle était à l'écran avant la recréation.
     * Une étape qui remplit déjà l'écran ne bouge pas : la personne en lisait peut-être le milieu (#259).
     * Un geste pendant ce temps l'interrompt : la personne garde la main.
     */
    suspend fun bringBack(step: Int?) {
        if (!returning) return
        try {
            step?.let { list.bringIntoView(it, reducedMotion = true, keepsFilling = true) }
        } finally {
            returning = false
        }
    }

    /** Note si l'étape en cours [step] est à l'écran, une fois le retour fini ou interrompu. */
    suspend fun follow(step: () -> Int?) {
        snapshotFlow { if (returning) null else list.showsWhole(step()) }.filterNotNull().collect { stepShown = it }
    }

    companion object {
        val Saver =
            listSaver<RecipePlace, Any>(
                save = { listOf(it.list.firstVisibleItemIndex, it.list.firstVisibleItemScrollOffset, it.stepShown) },
                restore = { (index, offset, shown) ->
                    RecipePlace(LazyListState(index as Int, offset as Int), shown as Boolean)
                },
            )
    }
}

/** La ligne [index] est entière à l'écran ; plus haute que lui, elle le remplit. */
private fun LazyListState.showsWhole(index: Int?): Boolean {
    val info = layoutInfo
    val row = info.visibleItemsInfo.find { it.index == index } ?: return false
    val end = info.viewportEndOffset - info.afterContentPadding
    val start = info.viewportStartOffset + info.beforeContentPadding
    val top = row.offset >= start
    val bottom = row.offset + row.size <= end
    return (top && bottom) || (row.offset <= start && row.offset + row.size >= end)
}
