package fr.parcourses.app

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.withFrameNanos

// Défilement de la recette en cuisine vers la nouvelle étape en cours.

/** Lignes de la LazyColumn avant les étapes, hors ingrédients : en-tête et deux titres de section. */
private const val ROWS_BEFORE_STEPS = 3

internal fun RecipeView.stepItemIndex(step: Int) = ingredients.size + ROWS_BEFORE_STEPS + step

internal fun RecipeView.finishItemIndex() = stepItemIndex(steps.size)

/**
 * Fait apparaître la ligne [target], nouvelle étape en cours ou fin de recette ; saut direct en mouvement réduit.
 * Mesurée une fois la coche affichée : le minuteur qui s'ouvre sous l'étape cochée (#229) la pousse vers le bas. Une
 * ligne en partie visible ne défile que du nécessaire, pour garder ce minuteur à l'écran. Plus haute que l'écran, elle
 * montre son début ; avec [keepsFilling], elle ne bouge pas tant qu'elle le remplit.
 */
internal suspend fun LazyListState.bringIntoView(
    target: Int,
    reducedMotion: Boolean,
    keepsFilling: Boolean = false,
) {
    repeat(FRAMES_TO_LAYOUT) { withFrameNanos {} }
    val row = layoutInfo.visibleItemsInfo.find { it.index == target }
    if (row == null) {
        val offset = offsetFromBottom(target)
        if (reducedMotion) scrollToItem(target, offset) else animateScrollToItem(target, offset)
        return
    }
    val above = row.offset - (layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding)
    val below = row.offset + row.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
    val delta =
        when {
            keepsFilling && above <= 0 && below >= 0 -> 0

            // Ligne plus haute que l'écran : son début d'abord.
            above < 0 -> above

            else -> below.coerceIn(0, above)
        }
    if (delta == 0) return
    if (reducedMotion) scrollBy(delta.toFloat()) else animateScrollBy(delta.toFloat())
}

/**
 * Décalage qui pose la ligne [target], hors de l'écran, au bas de celui-ci : le minuteur qui vient de s'ouvrir juste
 * au-dessus reste visible. Zéro (en haut) si elle est plus haut dans la liste. Sa taille n'est connue qu'affichée : la
 * liste y va et en revient dans la même image, sans rien dessiner. La fin de recette, dernière ligne, se cale seule.
 */
private suspend fun LazyListState.offsetFromBottom(target: Int): Int {
    if (target < firstVisibleItemIndex || target == layoutInfo.totalItemsCount - 1) return 0
    val index = firstVisibleItemIndex
    val offset = firstVisibleItemScrollOffset
    scrollToItem(target)
    val size = layoutInfo.visibleItemsInfo.find { it.index == target }?.size ?: 0
    val start = layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding
    val room = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding - start
    scrollToItem(index, offset)
    return (size - room).coerceAtMost(0)
}

/** La première image recompose et mesure la liste, la seconde la lit. */
private const val FRAMES_TO_LAYOUT = 2
