package fr.parcourses.app

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshotFlow

/**
 * Place dans une recette ouverte, gardée hors de la feuille, dont la fenêtre ne se sauvegarde pas avec l'écran.
 * [stepShown] : l'étape en cours était entière à l'écran. Après une rotation, elle y revient ; sinon la personne lisait
 * ailleurs et [list] garde sa première ligne.
 */
internal class RecipePlace(
    val list: LazyListState = LazyListState(),
    var stepShown: Boolean = false,
) {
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

/** Ramène l'étape en cours [step] (index de ligne, `null` sans étape) si elle était à l'écran, puis la suit. */
internal suspend fun RecipePlace.follow(step: () -> Int?) {
    if (stepShown) step()?.let { list.bringIntoView(it, reducedMotion = true) }
    snapshotFlow { list.showsWhole(step()) }.collect { stepShown = it }
}

/** La ligne [index] est entière à l'écran ; plus haute que lui, elle le remplit. */
private fun LazyListState.showsWhole(index: Int?): Boolean {
    val info = layoutInfo
    val row = info.visibleItemsInfo.find { it.index == index } ?: return false
    val end = info.viewportEndOffset - info.afterContentPadding
    val top = row.offset >= info.viewportStartOffset
    val bottom = row.offset + row.size <= end
    return (top && bottom) || (row.offset <= info.viewportStartOffset && row.offset + row.size >= end)
}
