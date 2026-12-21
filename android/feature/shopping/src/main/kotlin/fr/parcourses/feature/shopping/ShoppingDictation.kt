package fr.parcourses.feature.shopping

import androidx.compose.runtime.Composable
import fr.parcourses.core.dictation.DictationHost
import fr.parcourses.core.dictation.ScreenDictation

/** Panneau de dictée (#166), non modal ; une autre feuille, une erreur ou la fin des courses le ferme. */
@Composable
internal fun ShoppingDictation(
    dictation: ScreenDictation,
    state: ShoppingUiState,
    showsRemaining: Boolean,
    actions: ShoppingActions,
) {
    val sheet = showsRemaining || state.editing != null || state.recipeSheet != null
    val stopped = state.errorMessage != null || state.expired || state.accessEnd != null
    DictationHost(dictation, blocked = sheet || stopped, actions.onDictated)
}
