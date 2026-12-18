package fr.parcourses.app

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Ouverture de la base locale : rien ne la lit, ni écran ni travail de fond, avant [Ready]. */
sealed interface StorageState {
    data object Opening : StorageState

    data object Ready : StorageState

    /** Base illisible, ou écrite par une version plus récente de l'app. Le fichier reste tel quel. */
    data class Failed(
        val isRetrying: Boolean = false,
        /** Un nouvel essai a échoué à son tour : l'écran le dit, sinon l'appui semblerait sans effet. */
        val hasRetried: Boolean = false,
    ) : StorageState
}

/**
 * Équivalent de `AppModel.environment` (iOS), avec un nouvel essai en plus. La base n'est jamais effacée ni recréée :
 * elle peut contenir des écritures pas encore envoyées.
 */
class LocalStorage(
    /** Temps d'affichage de « Ouverture… » : un échec est immédiat, l'appui n'aurait aucun effet visible. */
    private val retryDelay: Duration = 400.milliseconds,
    private val openDatabase: suspend () -> Unit,
) {
    private val mutex = Mutex()
    private val states = MutableStateFlow<StorageState>(StorageState.Opening)
    val state: StateFlow<StorageState> = states.asStateFlow()

    val isReady: Boolean get() = states.value == StorageState.Ready

    /** Au lancement du processus. */
    suspend fun open() = mutex.withLock { if (!isReady) attempt(hasRetried = false) }

    /** « Réessayer » : sans effet si la base est ouverte ou si un essai est déjà en cours. */
    suspend fun retry() {
        val failed = states.value as? StorageState.Failed
        if (failed == null || !mutex.tryLock()) return
        try {
            states.value = failed.copy(isRetrying = true)
            delay(retryDelay)
            attempt(hasRetried = true)
        } finally {
            (states.value as? StorageState.Failed)?.let { states.value = it.copy(isRetrying = false) }
            mutex.unlock()
        }
    }

    /** Suspend jusqu'à ce que la base soit ouverte, au besoin après un « Réessayer ». */
    suspend fun awaitReady() {
        states.first { it == StorageState.Ready }
    }

    /** Issue du premier essai : `false` si la base ne s'ouvre pas. */
    suspend fun awaitOpened(): Boolean = states.first { it != StorageState.Opening } == StorageState.Ready

    @Suppress("TooGenericExceptionCaught") // Room et SQLite n'ont pas de type commun ; tout échec mène à l'écran.
    private suspend fun attempt(hasRetried: Boolean) {
        states.value =
            try {
                openDatabase()
                StorageState.Ready
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Base locale impossible à ouvrir", e)
                StorageState.Failed(hasRetried = hasRetried)
            }
    }

    private companion object {
        const val TAG = "LocalStorage"
    }
}
