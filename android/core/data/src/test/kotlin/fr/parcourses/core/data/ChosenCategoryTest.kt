package fr.parcourses.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.outbox.ItemFields
import fr.parcourses.core.data.outbox.OutboxCoding
import fr.parcourses.core.data.outbox.OutboxQueue
import fr.parcourses.core.data.repository.RoomListRepository
import fr.parcourses.core.data.sync.InMemorySyncCursors
import fr.parcourses.core.data.sync.OutboxReconciliation
import fr.parcourses.core.data.sync.SharedPreferencesSyncCursors
import fr.parcourses.core.data.sync.SyncEngine
import fr.parcourses.core.database.entity.ListItemEntity
import fr.parcourses.core.database.entity.OutboxKind
import fr.parcourses.core.database.entity.ProductEntity
import fr.parcourses.core.database.entity.SyncState
import fr.parcourses.core.network.dto.ListItemFields
import fr.parcourses.core.network.dto.ListItemRow
import fr.parcourses.core.network.dto.ListItemUpsert
import fr.parcourses.core.network.dto.ListRow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

// Rayon choisi à la main pour un article (#186), dépôt et synchronisation. Les règles elles-mêmes sont dans les
// vecteurs `chosen-category`.
@RunWith(AndroidJUnit4::class)
class ChosenCategoryTest : DataTest() {
    private val repository by lazy { RoomListRepository(db) }
    private val analyzer = EntryAnalyzer()

    private suspend fun add(
        listId: String,
        text: String,
        chosen: String? = null,
        at: Instant = now,
    ): ListItemEntity {
        val entry = analyzer.analyze(text)
        return repository.addItem(
            listId,
            entry.label,
            entry.normalizedName,
            entry.quantity,
            null,
            entry.categoryId,
            at,
            chosen,
        )
    }

    private suspend fun list(name: String = "Courses") = repository.createList(name, now).id

    /** Article parti au serveur, sans entrée en attente. */
    private suspend fun markSent(item: ListItemEntity) {
        db.items().upsert(item.copy(syncState = SyncState.SYNCED, isOnServer = true))
        db.outbox().all().forEach { db.outbox().delete(it.id) }
    }

    private suspend fun stored(id: String) = checkNotNull(db.items().get(id))

    private suspend fun edit(
        id: String,
        label: String?,
        chosen: String? = null,
        at: Instant,
    ) = repository.applyEdit(ItemEdit(label, changesQuantity = false, quantity = null, chosen), id, analyzer, at)

    private suspend fun queued(id: String) = db.outbox().pendingFor(id).single()

    private suspend fun sentFields(id: String) = ItemFields.decode(queued(id).changedFields)

    private suspend fun payload(id: String) = OutboxCoding.decode(ListItemUpsert.serializer(), queued(id).payload)

    @Test
    fun aChoiceIsKeptWithItsDateAndSentAlone() =
        runBlocking {
            val item = add(list(), "goupillon")
            assertEquals("other" to null, item.categoryId to item.chosenCategoryId)
            markSent(item)

            edit(item.id, label = null, chosen = "baby", at = now + 5.seconds)

            assertEquals("baby", stored(item.id).categoryId)
            assertEquals("baby", stored(item.id).chosenCategoryId)
            assertEquals(now + 5.seconds, stored(item.id).chosenCategoryAt)
            assertEquals(listOf(ItemFields.CHOSEN_CATEGORY_AT, ItemFields.CHOSEN_CATEGORY_SLUG), sentFields(item.id))
            assertEquals("baby", payload(item.id).chosenCategorySlug)
        }

    /** Le même mot, dans une autre liste : le choix est recopié avec sa date, et part avec l'article. */
    @Test
    fun theSameWordIsFiledInEveryList() =
        runBlocking {
            add(list(), "goupillon", chosen = "baby")
            val again = add(list("Autre"), "2 Goupillons", at = now + 60.seconds)
            assertEquals("baby" to "baby", again.categoryId to again.chosenCategoryId)
            assertEquals(now, again.chosenCategoryAt)
            assertEquals("baby", payload(again.id).chosenCategorySlug)
        }

    /** Le choix le plus récent gagne ; une coche ne le rajeunit pas ; une liste supprimée ne compte plus. */
    @Test
    fun theLatestChoiceWinsAndLeavesWithItsList() =
        runBlocking {
            val old = add(list(), "goupillon", chosen = "baby")
            val other = list("Autre")
            add(other, "goupillon", chosen = "household", at = now + 10.seconds)
            repository.setChecked(old.id, now + 20.seconds, now + 20.seconds)
            assertEquals("household", repository.rememberedChoice("goupillon")?.categoryId)
            repository.deleteList(other, now + 30.seconds)
            assertEquals("baby", repository.rememberedChoice("goupillon")?.categoryId)
            repository.deleteItem(old.id, now)
            assertNull(repository.rememberedChoice("goupillon"))
        }

    @Test
    fun theCatalogFilesAWordTheClassifierIgnores() =
        runBlocking {
            db.products().upsertAll(
                listOf(
                    ProductEntity(id(), "Goupillons", "goupillons", "household"),
                    ProductEntity(id(), "Nigelle", "nigelle", "other"),
                ),
            )
            val listId = list()
            val brush = add(listId, "goupillons")
            assertEquals("household" to null, brush.categoryId to brush.chosenCategoryId)
            // « Autres » au catalogue ne dit rien.
            assertEquals("other", add(listId, "nigelle").categoryId)
        }

    @Test
    fun renamingFollowsTheWord() =
        runBlocking {
            val listId = list()
            add(listId, "nigelle", chosen = "world-food", at = now + 1.seconds)
            val item = add(listId, "goupillon", chosen = "baby", at = now + 2.seconds)
            markSent(item)

            // Même mot : le choix reste, seul le libellé part.
            edit(item.id, "Goupillons", at = now + 10.seconds)
            assertEquals("baby" to now + 2.seconds, stored(item.id).let { it.categoryId to it.chosenCategoryAt })
            assertEquals(listOf(ItemFields.LABEL), sentFields(item.id))
            // Autre mot, déjà rangé : son choix, avec sa date.
            edit(item.id, "nigelle", at = now + 20.seconds)
            assertEquals("world-food" to now + 1.seconds, stored(item.id).let { it.categoryId to it.chosenCategoryAt })
            // Autre mot, reconnu : plus de choix, et la colonne vidée part.
            edit(item.id, "lait", at = now + 30.seconds)
            assertEquals("dairy" to null, stored(item.id).let { it.categoryId to it.chosenCategoryId })
            assertNull(stored(item.id).chosenCategoryAt)
            assertTrue(ItemFields.CHOSEN_CATEGORY_SLUG in sentFields(item.id))
            assertNull(payload(item.id).chosenCategorySlug)
            // Libellé et rayon changés ensemble : le rayon choisi vaut pour le nouveau mot.
            edit(item.id, "terreau", chosen = "household", at = now + 40.seconds)
            assertEquals("household" to now + 40.seconds, stored(item.id).let { it.categoryId to it.chosenCategoryAt })
        }

    @Test
    fun theSameChoiceIsNotWrittenTwice() {
        val same = checkNotNull(ItemEdit.of("goupillon", null, "goupillon", "", "baby", "baby"))
        assertTrue(same.isEmpty)
        assertEquals("pets", ItemEdit.of("goupillon", null, "goupillon", "", "baby", "pets")?.chosenCategoryId)
        // Même rayon, autre mot : il vaut pour le nouveau.
        assertEquals("baby", ItemEdit.of("goupillon", null, "terreau", "", "baby", "baby")?.chosenCategoryId)
    }

    @Test
    fun theSheetShowsTheAisleOfTheWordBeingTyped() =
        runBlocking {
            add(list(), "goupillon", chosen = "baby")
            val shown: suspend (String) -> String = { label ->
                categoryOfLabel(label, "Lait", "frozen", analyzer::analyzeLabel) { repository.resolving(it) }
            }
            assertEquals("frozen", shown("laits"))
            assertEquals("frozen", shown(" "))
            assertEquals("baby", shown("goupillons"))
            assertEquals("produce", shown("pommes"))
        }

    /**
     * Entrée de file d'avant la version 2, sans champs : elle ne dit rien du rayon choisi (il effacerait celui d'un
     * autre membre), sauf si la personne en choisit un ensuite.
     */
    @Test
    fun anEntryWithoutFieldsSendsOnlyANewChoice() =
        runBlocking {
            val item = add(list(), "goupillon")
            val pending = queued(item.id)
            db.outbox().replacePending(id(), OutboxKind.UpsertItem, item.id, pending.payload, now)
            repository.setChecked(item.id, now, now)
            assertNull(queued(item.id).changedFields)
            OutboxQueue(db.outbox()).enqueueUpsert(
                stored(item.id).copy(chosenCategoryId = "baby", chosenCategoryAt = now),
                now,
                listOf(ItemFields.CHOSEN_CATEGORY_AT, ItemFields.CHOSEN_CATEGORY_SLUG),
            )
            assertEquals(ListItemFields.ALL, sentFields(item.id))
        }

    /**
     * Article en attente sans entrée de file, juste après la mise à jour : sans rayon choisi ici, celui qu'un autre
     * membre a pu choisir n'est pas effacé ; choisi ici, il part.
     */
    @Test
    fun aRequeuedItemOnlySendsAChoiceItKnows() =
        runBlocking {
            val listId = list()
            val plain = add(listId, "goupillon")
            val filed = add(listId, "terreau", chosen = "household")
            db.outbox().all().forEach { db.outbox().delete(it.id) }
            OutboxReconciliation(db).run(now)
            assertEquals(ListItemFields.LEGACY, sentFields(plain.id))
            assertEquals(ListItemFields.ALL, sentFields(filed.id))
        }

    // region Descente

    private val gateway = fakeGateway()
    private val cursors = InMemorySyncCursors()
    private val remoteList = Uuid.random()

    private fun row(
        label: String,
        id: Uuid = Uuid.random(),
        chosen: String? = null,
        updatedAt: Instant = now,
    ) = ListItemRow(
        id,
        remoteList,
        null,
        label,
        null,
        null,
        now,
        updatedAt,
        chosenCategorySlug = chosen,
        chosenCategoryAt = chosen?.let { updatedAt },
    )

    private suspend fun pull(vararg rows: ListItemRow) {
        gateway.remoteLists = listOf(ListRow(remoteList, gateway.account, "Serveur", now, now))
        gateway.remoteItems = rows.toList()
        SyncEngine(gateway, db, cursors, classify, dependencies).drain(pull = true)
    }

    /** Le choix d'un mot, sur une ligne suivante du même lot, range aussi l'article reçu avant ; rien ne repart. */
    @Test
    fun aReceivedChoiceFilesTheWholeBatch() =
        runBlocking {
            val plain = Uuid.random()
            val future = Uuid.random()
            pull(
                row("goupillon", plain),
                row("goupillon", chosen = "baby"),
                row("nigelle", future, chosen = "rayon-futur"),
            )
            assertEquals("baby" to null, stored("$plain").let { it.categoryId to it.chosenCategoryId })
            // Rayon inconnu de cette version : ignoré à l'affichage, gardé.
            assertEquals("other" to "rayon-futur", stored("$future").let { it.categoryId to it.chosenCategoryId })
            assertTrue(db.outbox().all().isEmpty())
        }

    /** Entrée d'avant la version 2 : seules les colonnes d'alors partent, le rayon choisi ailleurs n'est pas effacé. */
    @Test
    fun anOldEntryNeverSendsTheChoice() =
        runBlocking {
            val item = add(list(), "goupillon")
            val pending = queued(item.id)
            db.outbox().replacePending(id(), OutboxKind.UpsertItem, item.id, pending.payload, now)
            SyncEngine(gateway, db, cursors, classify, dependencies).drain()
            assertEquals(ListItemFields.LEGACY, gateway.patches.single().columns)
        }

    /** Choix changé par un autre membre, libellé inchangé : l'article change de rayon. */
    @Test
    fun aChoiceChangedElsewhereMovesTheItem() =
        runBlocking {
            val id = Uuid.random()
            pull(row("goupillon", id))
            assertEquals("other", stored("$id").categoryId)
            pull(row("goupillon", id, chosen = "household", updatedAt = now + 10.seconds))
            assertEquals("household", stored("$id").categoryId)
            assertEquals(now + 10.seconds, stored("$id").chosenCategoryAt)
        }

    /** Mise à jour de l'app : l'ancien curseur des articles est ignoré, tout est relu une fois. */
    @Test
    fun theOldItemsCursorIsForgottenOnce() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context
            .getSharedPreferences("sync_cursors", Context.MODE_PRIVATE)
            .edit()
            .putString("sync.cursor.items", now.toString())
            .commit()
        val stored = SharedPreferencesSyncCursors(context)
        assertNull(stored.items)
        stored.items = now
        assertEquals(now, SharedPreferencesSyncCursors(context).items)
        stored.clear()
        assertNull(stored.items)
    }

    // endregion
}
