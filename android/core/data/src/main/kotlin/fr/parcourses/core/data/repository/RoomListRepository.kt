package fr.parcourses.core.data.repository

import androidx.room3.withWriteTransaction
import fr.parcourses.core.categorizer.CategoryChoice
import fr.parcourses.core.categorizer.ChosenCategory
import fr.parcourses.core.data.outbox.ItemFields
import fr.parcourses.core.data.outbox.OutboxQueue
import fr.parcourses.core.database.ParcoursesDatabase
import fr.parcourses.core.database.entity.ListItemEntity
import fr.parcourses.core.database.entity.ShoppingListEntity
import fr.parcourses.core.model.ListRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Implémentation Room. [onEnqueue] est appelé après chaque transaction qui allonge la file (il réveille la
 * synchronisation) ; [newId] fournit les identifiants (UUID minuscules).
 */
@Suppress("TooManyFunctions")
class RoomListRepository(
    private val db: ParcoursesDatabase,
    private val queue: OutboxQueue = OutboxQueue(db.outbox()),
    private val onEnqueue: () -> Unit = {},
    private val newId: () -> String = { Uuid.random().toString() },
) : ListRepository {
    override fun observeSummaries(): Flow<List<ListSummary>> =
        combine(
            db.lists().observeActive(),
            db.items().observeCounts(),
            db.items().observeUpcoming(ListSummary.UPCOMING_LIMIT),
            db.participants().observeAll(),
        ) { lists, counts, upcoming, participants ->
            val byList = counts.associateBy { it.listId }
            val next = upcoming.groupBy({ it.listId }, { it.label })
            val people = participants.groupBy { it.listId }
            lists.map { list ->
                val count = byList[list.id]
                ListSummary(
                    list.id,
                    list.name,
                    remaining = count?.remaining ?: 0,
                    total = count?.total ?: 0,
                    role = list.role,
                    sharedWith = people[list.id].orEmpty().filterNot { it.isMe }.map { it.displayName },
                    lastActivity = count?.lastActivity?.let { maxOf(it, list.updatedAt) } ?: list.updatedAt,
                    upcoming = next[list.id].orEmpty(),
                )
            }
        }

    override fun observeList(id: String): Flow<ShoppingListEntity?> =
        db.lists().observe(id).map {
            it?.takeIf { l ->
                l.deletedAt ==
                    null
            }
        }

    override fun observeItems(listId: String): Flow<List<ListItemEntity>> =
        combine(observeList(listId), db.items().observeByList(listId)) { list, items ->
            if (list ==
                null
            ) {
                emptyList()
            } else {
                items
            }
        }

    override fun observeItemHistory(): Flow<List<ListItemEntity>> = db.items().observeHistory()

    override suspend fun lists(): List<ShoppingListEntity> =
        db
            .lists()
            .getAll()
            .filter {
                it.deletedAt == null
            }.sortedByDescending { it.updatedAt }

    override suspend fun list(id: String): ShoppingListEntity? = db.lists().get(id)?.takeIf { it.deletedAt == null }

    override suspend fun items(listId: String): List<ListItemEntity> =
        if (list(listId) ==
            null
        ) {
            emptyList()
        } else {
            db.items().getByList(listId)
        }

    override suspend fun item(id: String): ListItemEntity? =
        db.items().get(id)?.takeIf { item -> db.lists().get(item.listId)?.deletedAt == null }

    override suspend fun createList(
        name: String,
        at: Instant,
    ): ShoppingListEntity {
        val list = ShoppingListEntity(id = newId(), name = name, createdAt = at, updatedAt = at)
        db.withWriteTransaction {
            db.lists().upsert(list)
            queue.enqueueUpsert(list, at)
        }
        onEnqueue()
        return list
    }

    override suspend fun renameList(
        id: String,
        name: String,
        at: Instant,
    ) {
        // Les vérifications sont dans la transaction : un renvoi ou une reprise de compte ne s'intercale pas.
        db.withWriteTransaction {
            requireActiveList(id)
            db.lists().rename(id, name, at)
            queue.enqueueUpsert(requireActiveList(id), at)
        }
        onEnqueue()
    }

    override suspend fun deleteList(
        id: String,
        at: Instant,
    ) {
        db.withWriteTransaction {
            requireActiveList(id)
            db.lists().markDeleted(id, at)
            queue.enqueueDeletion(id, at)
        }
        onEnqueue()
    }

    override suspend fun addItem(
        listId: String,
        label: String,
        normalizedName: String,
        quantity: String?,
        productId: String?,
        categoryId: String,
        at: Instant,
        chosenCategoryId: String?,
    ): ListItemEntity {
        val item =
            db.withWriteTransaction {
                requireEditableList(listId)
                // Le choix retenu est recopié avec sa date : il suit l'article vers les autres membres et appareils.
                val choice =
                    chosenCategoryId?.let { CategoryChoice(it, at) } ?: db.rememberedChoice(normalizedName)
                val item =
                    ListItemEntity(
                        id = newId(),
                        listId = listId,
                        label = label,
                        normalizedName = normalizedName,
                        quantity = quantity,
                        productId = productId,
                        categoryId = categoryId,
                        position = db.items().nextPosition(listId),
                        updatedAt = at,
                        chosenCategoryId = choice?.categoryId,
                        chosenCategoryAt = choice?.chosenAt,
                    )
                val created = item.copy(categoryId = db.resolvedCategoryId(item, null, categoryId))
                db.items().upsert(created)
                queue.enqueueUpsert(created, at)
                created
            }
        onEnqueue()
        return item
    }

    override suspend fun setChecked(
        itemId: String,
        checkedAt: Instant?,
        at: Instant,
    ) {
        db.withWriteTransaction {
            requireWritableItem(itemId)
            db.items().setChecked(itemId, checkedAt, at)
            queue.enqueueUpsert(requireNotNull(db.items().get(itemId)), at, listOf(ItemFields.CHECKED_AT))
        }
        onEnqueue()
    }

    @Suppress("CyclomaticComplexMethod") // Un cas par champ : libellé, produit, quantité, rayon choisi.
    override suspend fun updateItem(
        itemId: String,
        label: String,
        normalizedName: String,
        categoryId: String,
        quantity: String?,
        at: Instant,
        chosenCategoryId: String?,
    ) {
        val written =
            db.withWriteTransaction {
                val item = requireWritableItem(itemId)
                val relabeled = item.label != label
                // Le produit correspondait à l'ancien libellé : oublié si la forme normalisée change (la résolution
                // de produit repassera), gardé pour un simple changement de casse. `product_id` part alors même nul
                // ici : le serveur peut en avoir un pas encore descendu.
                val forgetsProduct = relabeled && normalizedName != item.normalizedName
                val remembered = if (relabeled) db.rememberedChoice(normalizedName) else null
                val picked = chosenCategoryId?.let { CategoryChoice(it, at) }
                val choice =
                    ChosenCategory.choiceAfterEdit(
                        current = item.chosenCategoryId?.let { CategoryChoice(it, item.chosenCategoryAt) },
                        picked = picked,
                        sameForm = !forgetsProduct,
                        remembered = remembered,
                    )
                val fields =
                    buildList {
                        if (relabeled) add(ItemFields.LABEL)
                        if (forgetsProduct) add(ItemFields.PRODUCT_ID)
                        if (item.quantity != quantity) add(ItemFields.QUANTITY)
                        // Comme le produit : le choix de l'ancien mot part même nul, le serveur pouvant en avoir un
                        // que la descente n'a pas encore apporté.
                        if (picked != null || forgetsProduct) {
                            add(ItemFields.CHOSEN_CATEGORY_SLUG)
                            add(ItemFields.CHOSEN_CATEGORY_AT)
                        }
                    }.sorted()
                if (fields.isEmpty()) return@withWriteTransaction false
                val edited =
                    item.copy(
                        label = label,
                        normalizedName = if (relabeled) normalizedName else item.normalizedName,
                        productId = item.productId.takeUnless { forgetsProduct },
                        quantity = quantity,
                        chosenCategoryId = choice?.categoryId,
                        chosenCategoryAt = choice?.chosenAt,
                    )
                val updated =
                    if (relabeled || picked != null) {
                        edited.copy(categoryId = db.resolvedCategoryId(edited, remembered?.categoryId, categoryId))
                    } else {
                        edited
                    }
                db.items().updateContent(
                    id = itemId,
                    label = updated.label,
                    normalizedName = updated.normalizedName,
                    categoryId = updated.categoryId,
                    productId = updated.productId,
                    quantity = updated.quantity,
                    chosenCategoryId = updated.chosenCategoryId,
                    chosenCategoryAt = updated.chosenCategoryAt,
                    at = at,
                )
                queue.enqueueUpsert(requireNotNull(db.items().get(itemId)), at, fields)
                true
            }
        if (written) onEnqueue()
    }

    override suspend fun setNotFound(
        itemId: String,
        notFoundAt: Instant?,
    ) {
        // Champ local, jamais envoyé : permis au lecteur, dont « Terminer » remet les introuvables à acheter.
        requireLocalItem(itemId)
        db.items().setNotFound(itemId, notFoundAt)
    }

    override suspend fun deleteItem(
        id: String,
        at: Instant,
    ) {
        db.withWriteTransaction {
            val item = requireWritableItem(id)
            queue.enqueueDeletion(ofItem = id, listId = item.listId, at = at, isOnServer = item.isOnServer)
            db.items().delete(id)
        }
        onEnqueue()
    }

    override suspend fun itemHistory(): List<ListItemEntity> = db.items().itemHistory()

    override suspend fun rememberedChoice(normalizedName: String): CategoryChoice? = db.rememberedChoice(normalizedName)

    override suspend fun automaticCategoryId(
        label: String,
        normalizedName: String,
        productId: String?,
        classified: String,
    ): String = db.automaticCategoryId(label, normalizedName, productId, classified)

    private suspend fun requireActiveList(id: String): ShoppingListEntity {
        val list = db.lists().get(id) ?: throw RepositoryException.NotFound(id)
        if (list.deletedAt != null) throw RepositoryException.ListDeleted(id)
        return list
    }

    /** Liste où je peux écrire des articles : active, et pas en lecture seule. */
    private suspend fun requireEditableList(id: String): ShoppingListEntity {
        val list = requireActiveList(id)
        if (list.role == ListRole.Viewer) throw RepositoryException.ReadOnly(id)
        return list
    }

    private suspend fun requireLocalItem(id: String): ListItemEntity {
        val item = db.items().get(id) ?: throw RepositoryException.NotFound(id)
        if (db.lists().get(item.listId)?.deletedAt != null) throw RepositoryException.ListDeleted(item.listId)
        return item
    }

    /** Article d'une liste où j'écris : comme [requireLocalItem], et pas en lecture seule. */
    private suspend fun requireWritableItem(id: String): ListItemEntity {
        val item = requireLocalItem(id)
        if (db.lists().get(item.listId)?.role == ListRole.Viewer) throw RepositoryException.ReadOnly(item.listId)
        return item
    }
}
