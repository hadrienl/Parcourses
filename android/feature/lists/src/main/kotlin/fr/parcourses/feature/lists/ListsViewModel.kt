package fr.parcourses.feature.lists

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.data.repository.ListRepository
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.data.sharing.SharingFailure
import fr.parcourses.core.data.sharing.SharingService
import fr.parcourses.core.data.sync.IdentifierRemap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Instant

/** État de l'écran Listes. [isLoaded] évite d'afficher « Aucune liste » avant la première lecture. */
@Immutable
data class ListsUiState(
    val lists: List<ListSummary> = emptyList(),
    val isLoaded: Boolean = false,
    /** Détail de la dernière erreur d'écriture, à afficher puis à acquitter. */
    val errorDetail: String? = null,
)

/** Modèle de l'écran Listes : les listes viennent de Room, les écritures passent par le repository. */
class ListsViewModel(
    private val repository: ListRepository,
    remaps: Flow<IdentifierRemap> = emptyFlow(),
    /** Partage (#87) : « Quitter la liste ». `null` sans Supabase. */
    private val sharing: SharingService? = null,
    /** Texte d'un échec du partage (hors ligne…), traduit par l'écran. */
    private val sharingError: (SharingFailure) -> String = { it.kind.wireName },
    private val now: () -> Instant = { Clock.System.now() },
) : ViewModel() {
    private val errorDetail = MutableStateFlow<String?>(null)

    /** Correspondance courante après reprise de compte : un dialogue ouvert avant elle vise l'ancien identifiant. */
    @Volatile
    private var identifiers = IdentifierRemap(emptyMap())

    init {
        viewModelScope.launch { remaps.collect { identifiers = it } }
    }

    val uiState: StateFlow<ListsUiState> =
        combine(repository.observeSummaries(), errorDetail) { lists, error ->
            ListsUiState(lists = lists, isLoaded = true, errorDetail = error)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ListsUiState())

    /** Crée une liste et la rend à [onCreated]. Sans effet si le nom est vide. */
    fun create(
        name: String,
        onCreated: (String) -> Unit,
    ) {
        val cleaned = cleaned(name) ?: return
        viewModelScope.launch {
            perform { repository.createList(cleaned, now()) }?.let { onCreated(it.id) }
        }
    }

    fun rename(
        id: String,
        name: String,
    ) {
        val cleaned = cleaned(name) ?: return
        viewModelScope.launch { perform { repository.renameList(identifiers[id], cleaned, now()) } }
    }

    /** [onRemoved] : liste supprimée, ses écrans ouverts ailleurs se ferment. */
    fun delete(
        id: String,
        onRemoved: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            val current = identifiers[id]
            perform { repository.deleteList(current, now()) }?.let { onRemoved(current) }
        }
    }

    /** « Quitter la liste » (membre) : la liste disparaît de l'appareil. Réseau exigé, rien en file. */
    fun leave(
        id: String,
        onRemoved: (String) -> Unit = {},
    ) {
        val remote = sharing ?: return
        viewModelScope.launch {
            try {
                val current = identifiers[id]
                remote.leaveList(current)
                onRemoved(current)
            } catch (e: SharingFailure) {
                errorDetail.value = sharingError(e)
            }
        }
    }

    fun dismissError() = errorDetail.update { null }

    // Toute erreur d'écriture est montrée à l'utilisateur ; l'annulation est relancée.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> perform(work: suspend () -> T): T? =
        try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorDetail.value = e.message ?: e.javaClass.simpleName
            null
        }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L

        /** Vrai si le nom saisi peut être enregistré. */
        fun isValid(name: String): Boolean = cleaned(name) != null

        fun cleaned(name: String): String? = name.trim().takeIf { it.isNotEmpty() }
    }
}
