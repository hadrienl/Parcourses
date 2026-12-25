package fr.parcourses.core.dictation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.EntryAnalyzer

/** Dictée d'un écran (liste ou courses) : l'écoute ou la relecture en cours, gardée pendant une rotation. */
@Stable
class ScreenDictation(
    private val center: DictationCenter,
    private val analyzer: EntryAnalyzer,
    private val resolving: suspend (AnalyzedEntry) -> AnalyzedEntry = { it },
    private val knownLabels: suspend () -> List<String>,
) : ViewModel() {
    var model by mutableStateOf<DictationModel?>(null)
        private set

    /** « Ouvrir le clavier » : le champ de saisie prend le focus, puis appelle [keyboardOpened]. */
    var wantsKeyboard by mutableStateOf(false)
        private set

    val isAvailable: Boolean get() = center.isAvailable

    /** Ouvre l'écoute ; touché à nouveau pendant l'écoute, il l'arrête (§7.2). */
    fun dictate() {
        val current = model?.takeUnless { it.isClosed }
        if (current != null) {
            // Panneau pas encore là : un double toucher n'arrête pas l'écoute qu'il vient d'ouvrir.
            if (current.isPresented) current.finishListening()
            return
        }
        model = center.makeModel(analyzer, resolving, knownLabels)?.also { it.start() }
    }

    fun cancel() {
        model?.cancel()
    }

    fun openKeyboard() {
        cancel()
        wantsKeyboard = true
    }

    fun keyboardOpened() {
        wantsKeyboard = false
    }

    override fun onCleared() = cancel()
}

/** Dictée de l'écran courant ; `null` sans [center] (aperçus, tests). */
@Composable
fun rememberScreenDictation(
    center: DictationCenter?,
    analyzer: EntryAnalyzer,
    knownLabels: suspend () -> List<String>,
    resolving: suspend (AnalyzedEntry) -> AnalyzedEntry = { it },
): ScreenDictation? {
    if (center == null) return null
    LaunchedEffect(center) { center.refresh() }
    return viewModel(
        factory = viewModelFactory { initializer { ScreenDictation(center, analyzer, resolving, knownLabels) } },
    )
}
