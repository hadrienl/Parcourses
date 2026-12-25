package fr.parcourses.core.dictation

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.EntryAnalyzer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.withContext

/**
 * Dictée de l'app (#166, même nom qu'iOS) : un seul moteur, et la réponse à « faut-il un bouton micro ? ». Pas de micro
 * si l'appareil ne sait pas dicter en français (§7.1). La lecture seule est décidée par chaque écran.
 */
@Stable
class DictationCenter(
    private val engine: SpeechTranscription,
    private val timing: DictationTiming = DictationTiming(),
    private val scope: CoroutineScope = MainScope(),
    private val computation: CoroutineDispatcher = Dispatchers.Default,
    private val isTouchExploring: () -> Boolean = { false },
) {
    /** Le micro s'affiche. Faux tant que l'appareil n'a pas répondu. */
    var isAvailable by mutableStateOf(false)
        private set

    private var isChecked = false

    /** Dernière écoute créée : la suivante attend qu'elle ait rendu le moteur. */
    private var last: DictationModel? = null

    /** Une fois par lancement : le français se dicte-t-il ici ? Une question interrompue est reposée. */
    suspend fun refresh() {
        if (isChecked) return
        isAvailable = engine.isSupported()
        isChecked = true
    }

    /**
     * Une écoute, pour une liste : [knownLabels] ne sont jamais coupés et aident la reconnaissance. [resolving] : rayon
     * que l'article aura une fois ajouté (`ListRepository.resolving`, #186), montré à la relecture.
     */
    fun makeModel(
        analyzer: EntryAnalyzer,
        resolving: suspend (AnalyzedEntry) -> AnalyzedEntry = { it },
        knownLabels: suspend () -> List<String>,
    ): DictationModel? {
        if (!isAvailable) return null
        val model =
            DictationModel(
                engine = engine,
                scope = scope,
                predecessor = last,
                timing = timing,
                isTouchExploring = isTouchExploring,
                knownLabels = knownLabels,
                analyze = { text, labels ->
                    withContext(computation) { analyzer.analyzeSpoken(text, labels) }.map { resolving(it) }
                },
                reanalyze = analyzer::analyzeLabel,
                resolving = resolving,
            )
        last = model
        return model
    }

    companion object {
        /** Le moteur de l'appareil. */
        fun live(context: Context): DictationCenter {
            val accessibility = context.getSystemService(AccessibilityManager::class.java)
            return DictationCenter(
                engine = DeviceTranscription(context),
                isTouchExploring = { accessibility?.isTouchExplorationEnabled == true },
            )
        }
    }
}
