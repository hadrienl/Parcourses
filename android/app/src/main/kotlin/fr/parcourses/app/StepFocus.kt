package fr.parcourses.app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity

// Focus du champ principal d'une étape de « Se connecter », comme sur iOS.

/** Focus pris une fois, à l'arrivée sur l'étape : une rotation ne le reprend pas au champ suivant. */
@Composable
internal fun rememberInitialFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    var requested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!requested) requester.requestFocus()
        requested = true
    }
    return requester
}

/**
 * Champ qui reçoit [requester] et reste au-dessus du clavier. Compose ne remonte pas un champ qui dépassait déjà de
 * l'écran avant l'ouverture du clavier (petit écran, grands textes).
 */
@Composable
internal fun Modifier.stepFocus(requester: FocusRequester): Modifier {
    val view = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, keyboard) {
        if (!focused || keyboard == 0) return@LaunchedEffect
        // La place prise par le clavier n'est mesurée qu'à l'image suivante.
        withFrameNanos {}
        view.bringIntoView()
    }
    return bringIntoViewRequester(view).focusRequester(requester).onFocusChanged { focused = it.isFocused }
}
