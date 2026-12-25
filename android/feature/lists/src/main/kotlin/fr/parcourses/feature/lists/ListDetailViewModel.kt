package fr.parcourses.feature.lists

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.categorizer.ItemQuantity
import fr.parcourses.core.categorizer.QuantityEntry
import fr.parcourses.core.categorizer.QuantityItem
import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.data.ItemEdit
import fr.parcourses.core.data.applyEdit
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationFailure
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.data.repository.CategoryRepository
import fr.parcourses.core.data.repository.ListRepository
import fr.parcourses.core.data.repository.ProductRepository
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.RoleCapabilities
import fr.parcourses.core.data.sharing.SharingDecisions
import fr.parcourses.core.data.sharing.SharingMember
import fr.parcourses.core.data.sync.IdentifierRemap
import fr.parcourses.core.database.entity.CategoryEntity
import fr.parcourses.core.database.entity.ListItemEntity
import fr.parcourses.core.database.entity.ListParticipantEntity
import fr.parcourses.core.database.entity.ShoppingListEntity
import fr.parcourses.core.designsystem.ItemEditTarget
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.ContentReportKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Un article tel qu'affiché : une valeur, jamais l'entité Room. [authorMark] : initiale du dernier auteur s'il est un
 * autre membre d'une liste partagée (#87, vecteur `008`), [authorName] son prénom pour TalkBack.
 */
@Immutable
data class ItemRow(
    val id: String,
    val label: String,
    val quantity: String?,
    val categoryId: String,
    val normalizedName: String,
    val isChecked: Boolean,
    val authorMark: String? = null,
    val authorName: String? = null,
) {
    /** « Tomates, 2 », suivi par TalkBack de l'état coché ou non. */
    val accessibilityLabel: String get() = listOfNotNull(label, quantity).joinToString(", ")
}

/** Une autre personne de la liste, pour les pastilles : [label] affiché, [name] lu. */
@Immutable
data class MemberChip(
    val userId: String,
    val label: String,
    val name: String?,
    val role: ListRole,
)

/** Dernière modification d'un autre membre : « Modifiée par Léa · il y a 2 min ». */
@Immutable
data class LastChange(
    val authorName: String?,
    val at: Instant,
)

/**
 * Ce que le partage apporte à l'écran Liste (#87, lot 87.6) : personnes de la liste (base locale), réseau, messages
 * d'accès. Par défaut, une liste non partagée en ligne.
 */
class ListSharingSources(
    val participants: (String) -> Flow<List<ListParticipantEntity>> = { flowOf(emptyList()) },
    val isOnline: Flow<Boolean> = flowOf(true),
    val notices: Flow<List<AccessChange>> = flowOf(emptyList()),
    val acknowledge: (AccessChange) -> Unit = {},
)

/** Partage vu par l'écran Liste. */
@Immutable
data class ListSharingUi(
    val role: ListRole = ListRole.Owner,
    /** Les autres personnes (jamais moi), propriétaire d'abord. */
    val others: List<MemberChip> = emptyList(),
    val ownerName: String? = null,
    val lastChange: LastChange? = null,
    val isOffline: Boolean = false,
    /** Message d'accès de cette liste (lecture seule, retrait), à acquitter. */
    val notice: AccessChange? = null,
) {
    val isShared: Boolean get() = others.isNotEmpty()
    val capabilities: RoleCapabilities get() = SharingDecisions.roleCapabilities(role)
}

/** Articles d'un même rayon. */
@Immutable
data class ItemSection(
    val categoryId: String,
    val title: String,
    val items: List<ItemRow>,
)

/** Entrées du partage, lues ensemble. */
private data class SharingInputs(
    val role: ListRole,
    val people: List<ListParticipantEntity>,
    val online: Boolean,
    val notice: AccessChange?,
)

/** Marques d'auteur d'une liste (vecteur `008`) : seulement si elle est partagée, jamais pour moi. */
private class Authors(
    people: List<ListParticipantEntity>,
) {
    private val me = people.firstOrNull { it.isMe }?.userId.orEmpty()
    private val shared = people.any { !it.isMe }
    private val members = people.map { SharingMember(it.userId, it.displayName) }
    private val names = people.associate { it.userId to it.displayName }

    fun mark(updatedBy: String?): String? = SharingDecisions.itemAuthorMark(updatedBy, me, shared, members)

    fun name(updatedBy: String?): String? = updatedBy?.let(names::get)
}

/** Libellés des pastilles : initiale, deux lettres quand deux personnes ont la même. */
internal fun avatarLabelsOf(names: List<String?>): List<String> =
    fr.parcourses.core.designsystem
        .avatarLabels(names, SharingDecisions::memberInitial)

@Immutable
data class ListDetailUiState(
    val name: String = "",
    val sections: List<ItemSection> = emptyList(),
    val suggestions: List<ItemSuggestion> = emptyList(),
    /** Faux jusqu'à la première lecture : évite d'afficher « Liste vide » avant qu'elle soit faite. */
    val isLoaded: Boolean = false,
    /** Liste inconnue ou supprimée. */
    val isMissing: Boolean = false,
    val errorDetail: String? = null,
    val sharing: ListSharingUi = ListSharingUi(),
    /** Article ouvert dans le panneau de l'article (#110), `null` : panneau fermé. */
    val editing: ItemEditTarget? = null,
    /** Astuce « Maintiens un article pour changer sa quantité » (#110), au-dessus des articles. */
    val showsQuantityTip: Boolean = false,
    /** Message bref après le signalement d'une suggestion (#173). */
    val notice: ModerationOutcome? = null,
) {
    val isEmpty: Boolean get() = sections.isEmpty()
}

/** Entrées de la recherche des suggestions. */
private data class SuggestionQuery(
    val index: ItemSuggestionIndex,
    val text: String,
    val pending: Set<String>,
    val reported: Set<String>,
)

/** Ce que l'écran montre en plus des articles : erreur, panneau de l'article, astuce. */
private data class Overlays(
    val error: String?,
    val editing: ItemEditTarget?,
    val tipEligible: Boolean,
    val notice: ModerationOutcome?,
)

/**
 * Modèle de l'écran Liste. Il suit la liste si son identifiant change (reprise de compte, [remaps]) sans perdre la
 * saisie en cours, qui vit dans [input].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("TooManyFunctions") // Un seul modèle d'écran : saisie, coches, panneau de l'article, astuce.
class ListDetailViewModel(
    listId: String,
    private val lists: ListRepository,
    products: ProductRepository,
    categories: CategoryRepository,
    val analyzer: EntryAnalyzer,
    remaps: Flow<IdentifierRemap> = emptyFlow(),
    private val now: () -> Instant = { Clock.System.now() },
    computation: CoroutineDispatcher = Dispatchers.Default,
    private val sharingSources: ListSharingSources = ListSharingSources(),
    private val quantityTip: QuantityTipMemory = InMemoryQuantityTipMemory(),
    /** Signaler une suggestion du catalogue (#173) ; `null` sans Supabase. */
    private val moderation: ModerationService? = null,
) : ViewModel() {
    private val currentListId = MutableStateFlow(listId)
    private val errorDetail = MutableStateFlow<String?>(null)
    private val editing = MutableStateFlow<ItemEditTarget?>(null)

    private val notice = MutableStateFlow<ModerationOutcome?>(null)

    private val overlays: Flow<Overlays> = combine(errorDetail, editing, quantityTip.isEligible, notice, ::Overlays)

    /** Signaler une suggestion du catalogue est proposé (#173). */
    val canReportSuggestions: Boolean get() = moderation != null

    /**
     * Produits dont le signalement attend la réponse du serveur : masqués tout de suite (on ne peut plus les ajouter
     * ni les signaler une seconde fois), sans être retenus ; ils reviennent si le serveur refuse.
     */
    private val reporting = MutableStateFlow<Set<String>>(emptySet())

    /** Produits signalés depuis cet appareil : jamais proposés (#173 §4) ; et ceux en cours de signalement. */
    private val reportedProducts: Flow<Set<String>> =
        combine(moderation?.reportedProductIds ?: flowOf(emptySet()), reporting) { reported, pending ->
            reported + pending
        }

    /** Champ de saisie rapide, hissé ici pour survivre à la recomposition et à la rotation. */
    val input = TextFieldState()

    val listId: StateFlow<String> get() = currentListId

    private val listEntity: Flow<ShoppingListEntity?> = currentListId.flatMapLatest { lists.observeList(it) }

    private val content: Flow<Pair<String, List<ListItemEntity>>?> =
        currentListId.flatMapLatest { id ->
            combine(lists.observeList(id), lists.observeItems(id)) { list, items -> list?.let { it.name to items } }
        }

    private val participants: Flow<List<ListParticipantEntity>> =
        currentListId.flatMapLatest { sharingSources.participants(it) }

    /** Rôle, personnes, réseau et message d'accès de la liste ouverte. */
    private val sharingState: Flow<SharingInputs> =
        combine(
            listEntity,
            participants,
            sharingSources.isOnline,
            sharingSources.notices,
            currentListId,
        ) { list, people, online, notices, id ->
            SharingInputs(list?.role ?: ListRole.Owner, people, online, notices.lastOrNull { it.listId == id })
        }

    private val index: Flow<ItemSuggestionIndex> =
        combine(lists.observeItemHistory(), products.observeProducts()) { history, catalog ->
            ItemSuggestionIndex(history, catalog) { analyzer.analyze(it).normalizedName }
        }.flowOn(computation)

    private val typed: Flow<String> = snapshotFlow { input.text.toString() }

    /** Formes des articles encore à acheter : une coche ne change rien tant qu'elle ne touche pas cet ensemble. */
    private val pendingNames: Flow<Set<String>> =
        content
            .map { content ->
                content
                    ?.second
                    .orEmpty()
                    .filter { it.checkedAt == null }
                    .map { it.normalizedName }
                    .toSet()
            }.distinctUntilChanged()

    /**
     * Recherche à chaque frappe, hors du fil principal (#54) : l'analyse de la saisie et le parcours de l'index ne
     * bloquent jamais la frappe suivante, et une frappe plus récente annule le calcul en cours.
     */
    private val suggestions: Flow<List<ItemSuggestion>> =
        combine(index, typed, pendingNames, reportedProducts) { index, text, pending, reported ->
            SuggestionQuery(index, text, pending, reported)
        }.mapLatest { query ->
            withContext(computation) {
                query.index.suggestions(
                    analyzer.searchForms(analyzer.analyze(query.text).label),
                    query.pending,
                    reported = query.reported,
                )
            }
        }.distinctUntilChanged()

    val uiState: StateFlow<ListDetailUiState> =
        combine(
            content,
            categories.observeCategories(),
            suggestions,
            overlays,
            sharingState,
        ) { content, cats, suggestions, overlays, sharing ->
            val items = content?.second.orEmpty()
            val authors = Authors(sharing.people)
            val sharingUi = sharingUi(sharing, authors, items)
            val canEdit = content != null && sharingUi.capabilities.canEditItems
            val editingTarget = overlays.editing?.takeIf { target -> canEdit && items.any { it.id == target.id } }
            // Article disparu (supprimé ailleurs) ou liste passée en lecture seule : le panneau est oublié, il ne se
            // rouvrirait pas seul plus tard avec un instantané périmé.
            if (overlays.editing != null && editingTarget == null) editing.compareAndSet(overlays.editing, null)
            ListDetailUiState(
                name = content?.first.orEmpty(),
                sections = group(items.map { row(it, authors) }, cats),
                suggestions = suggestions,
                isLoaded = true,
                isMissing = content == null,
                errorDetail = overlays.error,
                sharing = sharingUi,
                editing = editingTarget,
                showsQuantityTip = overlays.tipEligible && canEdit && items.isNotEmpty(),
                notice = overlays.notice,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ListDetailUiState())

    /**
     * « Signaler « libellé » » (#173) : le produit quitte les suggestions dès la confirmation, et pour de bon une fois
     * le signalement enregistré. Hors ligne ou refusé : il revient avec un message, rien n'est mis en file.
     */
    fun reportSuggestion(suggestion: ItemSuggestion) {
        val remote = moderation
        val productId = suggestion.productId?.takeIf { suggestion.isFromCatalog }
        // Double appui : un seul appel (appelé sur le fil principal).
        if (remote == null || productId == null || productId in reporting.value) return
        reporting.update { it + productId }
        viewModelScope.launch {
            notice.value =
                try {
                    remote.reportContent(ContentReportKind.Product, productId)
                    ModerationOutcome.ProductReported(suggestion.label)
                } catch (e: ModerationFailure) {
                    // `not_found` : produit déjà retiré du catalogue (quarantaine, §12). Le dépôt l'a masqué : il ne
                    // sera plus proposé, comme après un signalement.
                    if (e.kind == ContentReportErrorKind.NotFound) {
                        ModerationOutcome.ProductReported(suggestion.label)
                    } else {
                        ModerationOutcome.Failed(e.kind)
                    }
                } finally {
                    reporting.update { it - productId }
                }
        }
    }

    fun noticeShown() = notice.update { null }

    /** Le message d'accès est lu : il ne revient plus. */
    fun acknowledge(notice: AccessChange) = sharingSources.acknowledge(notice)

    init {
        viewModelScope.launch { remaps.collect { remap -> currentListId.update { remap[it] } } }
    }

    /**
     * Les ajouts s'écrivent un par un, dans l'ordre où ils ont été validés. Une saisie validée pendant l'écriture d'une
     * autre n'est pas ignorée (#54) : elle attend son tour. Chaque ajout relit la liste sous ce verrou : un double
     * appui sur une proposition ne l'ajoute qu'une fois, quel que soit le moment du second appui (#113).
     */
    private val writes = Mutex()

    /**
     * Ajoute la saisie en cours. Sans effet si elle est vide (une double Entrée trouve le champ déjà vidé). Une saisie
     * avec quantité sur un article non coché de même forme normalisée met à jour sa quantité au lieu d'ajouter un
     * doublon (#110, vecteur `quantity/005`).
     */
    fun submit() {
        val text = input.text.toString()
        val entry = analyzer.analyze(text)
        if (entry.label.isEmpty()) return
        add(
            text,
            entry.label,
            entry.normalizedName,
            entry.quantity,
            productId = null,
            categoryId = entry.categoryId,
            mergesQuantity = true,
        )
    }

    /**
     * Articles dictés et relus (#166, §6.2) : chacun suit la règle d'une saisie au clavier, mais les saisies d'une même
     * phrase ne fusionnent jamais entre elles, et un article présent avant la phrase ne sert de cible qu'une fois
     * (`entryMergeTargets`, vecteurs `quantity/006`). La saisie en cours au clavier n'est pas touchée. Rend le nombre
     * d'articles écrits ; l'écriture va au bout même si l'écran se ferme entre-temps.
     */
    fun submit(entries: List<AnalyzedEntry>): Deferred<Int> =
        viewModelScope.async(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) { writes.withLock { writeAll(entries) } }
        }

    private suspend fun writeAll(entries: List<AnalyzedEntry>): Int {
        val listId = currentListId.value
        val items =
            perform {
                // Le rôle est relu : la liste a pu passer en lecture seule depuis le début de l'écoute.
                val role = lists.list(listId)?.role
                if (role != null && SharingDecisions.roleCapabilities(role).canEditItems) lists.items(listId) else null
            } ?: return 0
        val targets =
            ItemQuantity.entryMergeTargets(
                entries.map { QuantityEntry(it.label, it.quantity) },
                items.map { QuantityItem(it.id, it.label, it.quantity, it.checkedAt != null) },
                analyzer.normalizer,
            )
        val at = now()
        var added = 0
        var updated = 0
        entries.zip(targets).forEach { (entry, targetId) ->
            val target = items.firstOrNull { it.id == targetId }
            if (target != null) {
                perform {
                    lists.updateItem(
                        target.id,
                        target.label,
                        target.normalizedName,
                        target.categoryId,
                        entry.quantity,
                        at,
                    )
                }?.let { updated++ }
            } else {
                perform {
                    lists.addItem(
                        listId,
                        entry.label,
                        entry.normalizedName,
                        entry.quantity,
                        null,
                        entry.categoryId,
                        at,
                    )
                }?.let { added++ }
            }
        }
        if (added > 0) quantityTip.itemAdded()
        return added + updated
    }

    /** Libellés que la dictée ne coupe jamais sur « et » (#166, §6.1) : ceux de la liste, puis l'historique. */
    suspend fun knownLabels(): List<String> =
        perform { lists.items(currentListId.value) + lists.observeItemHistory().first() }
            .orEmpty()
            .map { it.label }
            .distinct()

    /** Ajoute une proposition en gardant la quantité déjà tapée. */
    fun add(suggestion: ItemSuggestion) {
        val text = input.text.toString()
        val entry = analyzer.analyze(text)
        val categoryId = suggestion.categoryId ?: analyzer.analyze(suggestion.label).categoryId
        add(text, suggestion.label, suggestion.normalizedName, entry.quantity, suggestion.productId, categoryId)
    }

    fun toggle(row: ItemRow) {
        val at = now()
        viewModelScope.launch { perform { lists.setChecked(row.id, if (row.isChecked) null else at, at) } }
    }

    fun delete(row: ItemRow) {
        viewModelScope.launch { perform { lists.deleteItem(row.id, now()) } }
    }

    fun dismissError() = errorDetail.update { null }

    /**
     * Appui long (ou action TalkBack) sur une ligne : ouvre le panneau de l'article (#110). Rien pour un lecteur.
     * L'astuce a servi : elle ne revient plus.
     */
    fun openItemEditor(row: ItemRow) {
        val state = uiState.value
        if (state.isMissing || !state.sharing.capabilities.canEditItems) return
        quantityTip.invalidate()
        editing.value = ItemEditTarget(row.id, row.label, row.quantity)
    }

    /** Panneau fermé sans enregistrer : rien n'est écrit. */
    fun closeItemEditor() = editing.update { null }

    /**
     * « Enregistrer » du panneau : libellé et quantité, reclassement compris (le rayon peut changer). Rien n'est écrit
     * si le libellé est vide ou si rien ne change. L'écriture va au bout même si l'écran se ferme entre-temps. Le
     * panneau se range ensuite de lui-même ([closeItemEditor]) : un second appui n'écrit rien de plus.
     */
    fun saveItem(
        label: String,
        quantityText: String,
    ) {
        val target = editing.value ?: return
        // Seul ce qui a changé depuis l'ouverture est écrit ; rien n'a changé : aucune écriture.
        val edit = ItemEdit.of(target.label, target.quantity, label, quantityText)?.takeUnless { it.isEmpty } ?: return
        val at = now()
        viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                writes.withLock { perform { lists.applyEdit(edit, target.id, analyzer, at) } }
            }
        }
    }

    /** L'astuce est fermée : elle ne revient plus. */
    fun dismissQuantityTip() = quantityTip.invalidate()

    /**
     * La saisie est vidée tout de suite (un second appel ne la retrouve pas) et rendue si rien n'est écrit (échec,
     * ou proposition déjà à acheter), sauf si l'utilisateur a déjà retapé autre chose. La liste est lue au moment
     * d'écrire : une reprise de compte faite pendant l'attente est suivie.
     */
    @Suppress("LongParameterList")
    private fun add(
        text: String,
        label: String,
        normalizedName: String,
        quantity: String?,
        productId: String?,
        categoryId: String,
        mergesQuantity: Boolean = false,
    ) {
        input.clearText()
        val entry = Entry(label, normalizedName, quantity, productId, categoryId, mergesQuantity)
        // Ni annulable ni sautée : le texte a déjà quitté le champ, un Retour juste après ne doit pas perdre l'article.
        viewModelScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) { write(text, entry) }
        }
    }

    /**
     * Saisie à écrire. [mergesQuantity] : une saisie rapide, qui peut mettre à jour un article existant (#110) ; sinon
     * une proposition, qui n'est jamais ajoutée par-dessus un article de même forme encore à acheter.
     */
    private class Entry(
        val label: String,
        val normalizedName: String,
        val quantity: String?,
        val productId: String?,
        val categoryId: String,
        val mergesQuantity: Boolean,
    )

    private suspend fun write(
        text: String,
        entry: Entry,
    ) {
        val written = writes.withLock { perform { addOrMerge(entry) } }
        // Rien d'écrit (échec, ou proposition déjà à acheter) : la saisie revient, sauf si l'utilisateur a retapé.
        if (written != true && input.text.isEmpty()) input.setTextAndPlaceCursorAtEnd(text)
    }

    /**
     * Met à jour la quantité de l'article visé par `entryMergeTarget` (libellé inchangé), sinon ajoute l'article. La
     * liste est lue au moment d'écrire, dans l'ordre de ses positions.
     *
     * Une proposition déjà à acheter n'est pas ajoutée : l'écran ne la montre plus, seul un appui sur une proposition
     * pas encore retirée y mène. Par exemple le second d'un double appui, reçu une fois la première écriture finie
     * mais avant que l'écran ne retire la proposition (#113), ou un appui juste après l'arrivée du même article par la
     * synchronisation. Renvoie faux si rien n'est écrit.
     */
    private suspend fun addOrMerge(entry: Entry): Boolean {
        val listId = currentListId.value
        val items = lists.items(listId)
        if (!entry.mergesQuantity && items.any { it.normalizedName == entry.normalizedName && it.checkedAt == null }) {
            return false
        }
        val target =
            if (entry.mergesQuantity) {
                ItemQuantity
                    .entryMergeTarget(
                        QuantityEntry(entry.label, entry.quantity),
                        items.map { QuantityItem(it.id, it.label, it.quantity, it.checkedAt != null) },
                        analyzer.normalizer,
                    )?.let { id -> items.first { it.id == id } }
            } else {
                null
            }
        if (target != null) {
            lists.updateItem(target.id, target.label, target.normalizedName, target.categoryId, entry.quantity, now())
        } else {
            lists.addItem(
                listId,
                entry.label,
                entry.normalizedName,
                entry.quantity,
                entry.productId,
                entry.categoryId,
                now(),
            )
            quantityTip.itemAdded()
        }
        return true
    }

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

        private fun row(
            item: ListItemEntity,
            authors: Authors,
        ): ItemRow {
            val mark = authors.mark(item.updatedBy)
            return ItemRow(
                item.id,
                item.label,
                item.quantity,
                item.categoryId,
                item.normalizedName,
                item.checkedAt != null,
                authorMark = mark,
                authorName = mark?.let { authors.name(item.updatedBy) },
            )
        }

        private fun sharingUi(
            inputs: SharingInputs,
            authors: Authors,
            items: List<ListItemEntity>,
        ): ListSharingUi {
            val others = inputs.people.filterNot { it.isMe }
            val labels = avatarLabelsOf(others.map { it.displayName })
            // La plus récente modification, si elle vient d'un autre membre ; rien si c'est la mienne (comme iOS).
            val latest = items.maxByOrNull { it.updatedAt }?.takeIf { authors.mark(it.updatedBy) != null }
            return ListSharingUi(
                role = inputs.role,
                others = others.mapIndexed { i, p -> MemberChip(p.userId, labels[i], p.displayName, p.role) },
                ownerName = inputs.people.firstOrNull { it.role == ListRole.Owner }?.displayName,
                lastChange = latest?.let { LastChange(authors.name(it.updatedBy), it.updatedAt) },
                isOffline = others.isNotEmpty() && !inputs.online,
                notice = inputs.notice,
            )
        }

        /** Regroupe par rayon, dans l'ordre générique (`rank`). Un identifiant inconnu rejoint `other`. */
        fun group(
            rows: List<ItemRow>,
            categories: List<CategoryEntity>,
        ): List<ItemSection> {
            val known = categories.map { it.id }.toSet()
            val other = CategoryClassifier.OTHER_CATEGORY_ID
            val byCategory = rows.groupBy { if (it.categoryId in known) it.categoryId else other }
            val ordered =
                categories.map { it.id to it.label } + if (other !in known) listOf(other to "Autres") else emptyList()
            return ordered.mapNotNull { (id, title) -> byCategory[id]?.let { ItemSection(id, title, it) } }
        }
    }
}
