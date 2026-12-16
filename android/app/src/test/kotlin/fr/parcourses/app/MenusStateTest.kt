package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.LocalDate
import kotlin.uuid.Uuid

/** État des menus partagé par l'accueil et l'écran Menus (#226). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusStateTest {
    @get:Rule
    val rule = createComposeRule()

    private val tomorrow = LocalDate.now().plusDays(1)

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val snapshot =
        json(
            """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[
            {"id":"e1","calendar_id":"cal","date":"$tomorrow","position":2,"servings":4,"revision":3,"ready":true,
            "recipe":{"name":"Bœuf mariné","prepTime":"PT20M","cookTime":"PT15M","totalTime":"PT12H35M",
            "recipeIngredient":[{"name":"Bœuf"},{"name":"Carottes"}],
            "recipeInstructions":[{"text":"Mariner"},{"text":"Cuire"}]}}]}""",
        )

    /** Passerelle réduite aux menus : tout autre appel échoue. */
    private class MenusGateway(
        private val snapshot: JsonObject,
    ) : RemoteGateway by unused {
        var account = Uuid.random()
        var isOffline = false

        /** Actions menées à bien ; [gate] retient leur réponse. */
        val done = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun currentAccountId(): Uuid = account

        override suspend fun menusRequest(
            action: String,
            arguments: JsonObject,
        ): JsonObject {
            if (isOffline) throw RemoteError.Network()
            gate?.await()
            done += action
            return snapshot
        }
    }

    private val gateway = MenusGateway(snapshot)

    private fun preferences() =
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("menus", Context.MODE_PRIVATE)

    @Test
    fun aSnapshotEntryIsTypedForTheHome() {
        val entry = snapshot.menuEntries().single()
        assertEquals("e1", entry.id)
        assertEquals("cal", entry.calendarId)
        assertEquals(tomorrow.toString(), entry.date)
        assertEquals(2, entry.position)
        assertEquals(4.0, entry.servings!!, 0.0)
        assertEquals(3L, entry.revision)
        assertEquals(true, entry.ready)
        assertEquals(false, entry.shoppingOutdated)
        assertEquals("Bœuf mariné", entry.recipe.name)
        assertEquals(listOf("Bœuf", "Carottes"), entry.recipe.ingredients)
        assertEquals(1, entry.recipe.times.startDaysBefore)
    }

    @Test
    fun anEntryWithoutIdentifierOrCalendarIsSkippedAndMissingFieldsAreTolerated() {
        assertNull(json("""{"calendar_id":"cal"}""").toMenuEntry())
        assertNull(json("""{"id":"e"}""").toMenuEntry())
        val bare = json("""{"id":"e","calendar_id":"cal","servings":null}""").toMenuEntry()!!
        assertNull(bare.servings)
        assertEquals(1L, bare.revision)
        assertEquals(emptyList<String>(), bare.recipe.ingredients)
    }

    @Test
    fun openingForgetsThePreviousVisit() {
        val state = MenusState(null, preferences(), {})
        state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13")
        state.dialog = "period"
        state.error = "Erreur"
        state.opened()
        assertNull(state.completing)
        assertNull(state.dialog)
        assertNull(state.error)
    }

    @Test
    fun photosAreReadyBeforeTheDishesAppearAndRemindersFollow() =
        runBlocking {
            var shownWhenPrepared: Int? = null
            val scheduled = mutableListOf<List<RecipeStart.Entry>>()
            lateinit var state: MenusState
            state =
                MenusState(
                    gateway,
                    preferences(),
                    {},
                    scheduleReminders = { scheduled += it },
                    preparePhotos = { if (it.isNotEmpty()) shownWhenPrepared = state.entries.size },
                )
            state.reload()
            assertEquals(0, shownWhenPrepared)
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals("cal", state.selectedId)
            assertEquals(listOf("e1"), scheduled.single().map { it.entryId })
            // Même calendrier : rien n'est reprogrammé.
            state.reload()
            assertEquals(1, scheduled.size)
        }

    /**
     * Démarrage à froid hors ligne : la première lecture est annulée pendant la préparation des photos (l'adresse du
     * compte arrive), la suivante échoue faute de réseau. Les plats du cache restent affichés, avec leurs photos.
     */
    @Test
    fun aReloadCancelledWhilePreparingPhotosKeepsTheCachedDishes() =
        runBlocking {
            MenusState(gateway, preferences(), {}).reload()
            gateway.isOffline = true
            val started = CompletableDeferred<Unit>()
            var hangs = true
            val state =
                MenusState(
                    gateway,
                    preferences(),
                    {},
                    preparePhotos = {
                        started.complete(Unit)
                        if (hangs) awaitCancellation()
                    },
                )
            val first = launch { state.reload() }
            started.await()
            // Déjà affiché, photos en attente.
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertFalse(state.photosReady)
            first.cancelAndJoin()

            hangs = false
            state.reload()
            assertTrue(state.offline)
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals("cal", state.selectedId)
            assertTrue(state.photosReady)
        }

    /** Le cache est lu hors du fil principal : annulée pendant cette lecture, la relecture suivante le retrouve. */
    @Test
    fun aReloadCancelledWhileReadingTheCacheLosesNothing() =
        runBlocking {
            MenusState(gateway, preferences(), {}).reload()
            gateway.isOffline = true
            val io = StandardTestDispatcher()
            val state = MenusState(gateway, preferences(), {}, io = io)
            val first = launch { state.reload() }
            yield()
            assertEquals(emptyList<String>(), state.entries.map { it.id })
            assertFalse(state.hasSnapshot)
            first.cancel()
            io.scheduler.advanceUntilIdle()
            first.join()

            val second = launch { state.reload() }
            while (second.isActive) {
                io.scheduler.advanceUntilIdle()
                yield()
            }
            assertTrue(state.offline)
            assertTrue(state.hasSnapshot)
            assertEquals(listOf("e1"), state.entries.map { it.id })
        }

    /** Deux relectures en même temps : le cache lu par la plus lente ne remplace pas l'instantané du serveur. */
    @Test
    fun theCacheNeverReplacesANewerSnapshot() =
        runBlocking {
            preferences().edit().putString(gateway.account.toString(), """{"calendars":[],"entries":[]}""").commit()
            val state = MenusState(gateway, preferences(), {})
            listOf(launch { state.reload() }, launch { state.reload() }).joinAll()
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals(snapshot.toString(), preferences().getString(gateway.account.toString(), null))
        }

    @Test
    fun cookedDishesFollowTheirCheckedSteps() =
        runBlocking {
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            assertEquals(emptySet<String>(), state.cooked)
            state.progress.toggleStep("e1", 3, 0)
            state.refreshCooked()
            assertEquals(emptySet<String>(), state.cooked)
            state.progress.toggleStep("e1", 3, 1)
            state.refreshCooked()
            assertEquals(setOf("e1"), state.cooked)
            // Recette modifiée : les coches ne valent plus.
            val changed = state.entries.map { it.copy(revision = 4) }
            assertEquals(emptySet<String>(), state.progress.cookedEntryIds(changed))
        }

    @Test
    fun theSnapshotIsTypedForTheMenus() {
        val menus =
            json(
                """{"calendars":[{"id":"c","name":"Foyer","role":"editor","suggested_start":"2026-12-14"}],
                "batches":[{"id":"b","calendar_id":"c","list_id":null,"start_date":"2026-12-07",
                "end_date":"2026-12-13","completed_at":"2026-12-08T10:00:00Z"}],
                "invitations":[{"id":"i","name":"Léa","role":"viewer"}]}""",
            ).toMenuSnapshot()
        assertEquals(listOf(MenuCalendar("c", "Foyer", "editor", "2026-12-14")), menus.calendars)
        assertEquals(true, menus.calendars.single().canWrite)
        assertEquals(false, menus.calendars.single().isOwner)
        assertEquals(
            listOf(MenuBatch("b", "c", null, "2026-12-07", "2026-12-13", "2026-12-08T10:00:00Z")),
            menus.batches,
        )
        assertEquals(listOf(MenuInvitation("i", "Léa")), menus.invitations)
        assertEquals(
            "PT12H35M",
            snapshot
                .toMenuSnapshot()
                .entries
                .single()
                .recipe.totalTime,
        )
    }

    /** Confirmer ferme le dialogue : l'envoi, plus lent, ne doit pas être annulé avec lui. */
    @Test
    fun confirmingTheShoppingOutlivesItsDialog() {
        val gate = CompletableDeferred<Unit>()
        gateway.gate = gate
        val state = MenusState(gateway, preferences(), {})
        state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13")
        rule.setContent { MenuDialogs(state, tomorrow) {} }
        rule.onNodeWithText("Achats terminés").performClick()
        rule.waitForIdle()
        assertNull(state.completing)
        assertEquals(emptyList<String>(), gateway.done)
        gate.complete(Unit)
        rule.waitUntil { "shopping_complete" in gateway.done }
    }

    /** Reconnexion : un état neuf, donc sans les plats d'avant, et des rappels à reprogrammer. */
    @Test
    fun signingOutAndInAgainStartsAFreshState() {
        var email by mutableStateOf(true)
        var recompositions by mutableStateOf(0)
        val seen = mutableListOf<MenusState>()
        rule.setContent {
            recompositions.let { seen += rememberMenusState(gateway, emailAccount = email) {} }
        }
        rule.runOnIdle { recompositions++ }
        rule.waitForIdle()
        assertSame(seen.first(), seen.last())
        val first = seen.last()
        rule.runOnIdle { email = false }
        rule.waitForIdle()
        rule.runOnIdle { email = true }
        rule.waitForIdle()
        assertNotSame(first, seen.last())
        assertEquals(0, seen.last().entries.size)
    }

    private companion object {
        val unused: RemoteGateway =
            Proxy.newProxyInstance(
                RemoteGateway::class.java.classLoader,
                arrayOf(RemoteGateway::class.java),
            ) { _, method, _ ->
                error("Appel inattendu : ${method.name}")
            } as RemoteGateway
    }
}
