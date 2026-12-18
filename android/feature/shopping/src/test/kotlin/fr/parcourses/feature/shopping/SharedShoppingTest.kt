package fr.parcourses.feature.shopping

import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.repository.RoomCategoryRepository
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.database.entity.ListParticipantEntity
import fr.parcourses.core.model.ListRole
import fr.parcourses.feature.shopping.live.RecordingSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Mode courses à deux (#87 §7) : un article coché par un autre membre arrive par la descente et glisse au panier avec
 * son initiale, sans coche dans ma visite ; une liste retirée pendant les courses les arrête.
 */
@RunWith(AndroidJUnit4::class)
class SharedShoppingTest : ShoppingTest() {
    private val notices = MutableStateFlow<List<AccessChange>>(emptyList())
    private val live = RecordingSink()

    /** Lectures des participants par le modèle. */
    private var participantReads = 0

    private fun sharedModel(listId: String) =
        tracked {
            ShoppingViewModel(
                listId = listId,
                storeId = storeId,
                deps =
                    ShoppingDependencies(
                        lists = lists,
                        visits = visits,
                        stores = stores,
                        categories = RoomCategoryRepository(db),
                        analyzer = analyzer,
                        cache = GraphSnapshotCache(graphs, gateway, clock),
                        participants = { id ->
                            participantReads++
                            listOf(
                                ListParticipantEntity(id, OWNER, "Hadrien", ListRole.Owner, isMe = true),
                                ListParticipantEntity(id, LEA, "Léa", ListRole.Editor, isMe = false),
                            )
                        },
                        accessNotices = notices,
                        liveUpdates = live,
                    ),
                now = clock,
                computation = main,
            )
        }

    @Test
    fun anItemCheckedByAnotherMemberGoesToTheBasketWithoutAVisitCheck() =
        runTest(main) {
            val (listId, items) = newList(Triple("lait", "dairy", null), Triple("pain", "bakery", null))
            val model = sharedModel(listId)
            started(model)
            val milk = items.first()

            // La descente apporte la coche de Léa.
            db.items().upsert(checkNotNull(db.items().get(milk.id)).copy(checkedAt = clock(), updatedBy = LEA))
            runCurrent()
            after(SETTLE_MS)

            val state = model.uiState.value
            val basket = state.basket.single()
            assertEquals("lait", basket.label)
            assertEquals("L", basket.checkedBy)
            assertEquals("Léa", basket.checkedByName)
            assertEquals(listOf("pain"), state.labels())
            // Aucune coche dans ma visite : elle reste celle de Léa.
            assertTrue(db.checks().getAll().isEmpty())
            assertNull(state.undo)
        }

    /** Écart 10 : la coche et la remise de Léa sont annoncées, comme sur iOS ; les miennes ne le sont pas. */
    @Test
    fun whatAnotherMemberTookOrGaveBackIsAnnounced() =
        runTest(main) {
            val (listId, items) = newList(Triple("lait", "dairy", null), Triple("pain", "bakery", null))
            val model = sharedModel(listId)
            started(model)
            val (milk, bread) = items

            db.items().upsert(checkNotNull(db.items().get(milk.id)).copy(checkedAt = clock(), updatedBy = LEA))
            runCurrent()
            assertEquals(
                RemoteAnnouncement(1, listOf("Léa" to "lait"), emptyList(), remaining = 1),
                model.uiState.value.remote
                    ?.copy(seq = 1),
            )
            after(SETTLE_MS)

            db.items().upsert(checkNotNull(db.items().get(milk.id)).copy(checkedAt = null, updatedBy = LEA))
            runCurrent()
            assertEquals(
                listOf("Léa" to "lait"),
                model.uiState.value.remote
                    ?.returned,
            )
            assertEquals(
                emptyList<Pair<String, String>>(),
                model.uiState.value.remote
                    ?.checked,
            )
            val seq = checkNotNull(model.uiState.value.remote).seq
            model.announcementShown(seq)
            assertNull(model.uiState.value.remote)
            after(SETTLE_MS)

            // Ma propre coche venue d'un autre appareil : rien à annoncer.
            db.items().upsert(checkNotNull(db.items().get(bread.id)).copy(checkedAt = clock(), updatedBy = OWNER))
            runCurrent()
            assertNull(model.uiState.value.remote)
        }

    @Test
    fun myOwnCheckCarriesNoInitial() =
        runTest(main) {
            val (listId, _) = newList(Triple("lait", "dairy", null))
            val model = sharedModel(listId)
            val state = started(model)
            model.toggle(state.row("lait"))
            runCurrent()
            after(SETTLE_MS)
            assertNull(
                model.uiState.value.basket
                    .single()
                    .checkedBy,
            )
            assertEquals(1, db.checks().getAll().size)
        }

    @Test
    fun aListNoLongerSharedStopsTheShopping() =
        runTest(main) {
            val (listId, _) = newList(Triple("lait", "dairy", null))
            val model = sharedModel(listId)
            started(model)
            assertFalse(model.uiState.value.accessLost)

            notices.value = listOf(AccessChange.Removed("autre", "Autre"))
            runCurrent()
            assertFalse(model.uiState.value.accessLost)

            notices.value = listOf(AccessChange.Removed(listId, "Courses"))
            runCurrent()
            assertEquals(AccessEnd.Removed, model.uiState.value.accessEnd)
        }

    /** Accès déjà perdu : une liste qui change encore ne fait plus relire les participants (relecture de #278). */
    @Test
    fun aListChangedAfterTheAccessIsLostIsNotReadAgain() =
        runTest(main) {
            val (listId, _) = newList(Triple("lait", "dairy", null))
            val model = sharedModel(listId)
            started(model)
            db.lists().setRole(listId, ListRole.Viewer)
            runCurrent()
            assertEquals(AccessEnd.ReadOnly("Hadrien"), model.uiState.value.accessEnd)
            val reads = participantReads
            db.lists().rename(listId, "Courses du samedi", clock())
            runCurrent()
            assertEquals(reads, participantReads)
        }

    @Test
    fun aRoleLoweredDuringTheShoppingStopsItAndRefusesChecks() =
        runTest(main) {
            val (listId, _) = newList(Triple("lait", "dairy", null), Triple("pain", "bakery", null))
            val model = sharedModel(listId)
            val state = started(model)
            assertFalse(state.accessLost)

            // La descente passe mon accès en lecture seule pendant les courses.
            db.lists().setRole(listId, ListRole.Viewer)
            runCurrent()
            // Point 20 : la raison est la lecture seule, avec le prénom du propriétaire, comme sur iOS.
            assertEquals(AccessEnd.ReadOnly("Hadrien"), model.uiState.value.accessEnd)
            // La Live Update part tout de suite, et rien ne la republie.
            val visitId =
                checkNotNull(
                    db
                        .visits()
                        .getAll()
                        .single()
                        .id,
                )
            assertEquals(listOf(visitId), live.ended)
            val published = live.published.size

            // Une coche partie quand même (double appui, écran en retard) est refusée par le dépôt.
            model.toggle(state.row("lait"))
            runCurrent()
            assertTrue(db.checks().getAll().isEmpty())
            assertNull(
                db
                    .items()
                    .getByList(listId)
                    .first { it.label == "lait" }
                    .checkedAt,
            )
            assertEquals(published, live.published.size)

            // « Terminer » clôt la visite.
            model.finish(true)
            runCurrent()
            assertTrue(db.visits().getAll().all { it.endedAt != null })
        }

    private companion object {
        const val OWNER = "11111111-1111-4111-8111-111111111111"
        const val LEA = "22222222-2222-4222-8222-222222222222"
        const val SETTLE_MS = 2_000L
    }
}
