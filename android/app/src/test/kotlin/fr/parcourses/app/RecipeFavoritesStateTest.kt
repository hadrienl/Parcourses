package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.uuid.Uuid

/** Recettes favorites (#235) : lecture, ajout et retrait, rappels, compte quitté. Mêmes cas qu'iOS. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeFavoritesStateTest {
    @get:Rule
    val rule = createComposeRule()

    private val prefs =
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val server = Server()
    private val reminders = Reminders()

    private fun state() = MenusState(server, prefs, {}, favoriteReminders = reminders)

    @Before
    fun setUp() {
        prefs.edit().clear().commit()
    }

    /** Serveur des menus : deux plats de même recette, un autre, et leurs favoris. */
    private class Server : RemoteGateway by unused {
        val account = Uuid.random()
        var favorites = listOf<String>()
        var meals = true
        val requests = mutableListOf<Pair<String, JsonObject>>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        var refusal: RemoteError? = null
        var offline = false

        /** Actions sans réseau, seules. */
        val unreachable = mutableSetOf<String>()

        override suspend fun currentAccountId() = account

        override suspend fun storedSessionAccount() = null

        override suspend fun menusRequest(
            action: String,
            arguments: JsonObject,
        ): JsonObject {
            requests += action to arguments
            // État du serveur à l'arrivée de la demande ; [gates] retient seulement sa réponse.
            val answer =
                when (action) {
                    "snapshot" -> snapshot()
                    "favorite_add" -> """{"favorite_id":"f1"}"""
                    "favorite_import" -> """{"favorite_id":"f1"}"""
                    else -> "{}"
                }
            gates[action]?.await()
            if (offline || action in unreachable) throw RemoteError.Network()
            if (action != "snapshot") refusal?.let { throw it }
            when (action) {
                "favorite_add", "favorite_import" -> favorites = listOf("f1")
                "favorite_remove" -> favorites = emptyList()
            }
            return Json.parseToJsonElement(answer).jsonObject
        }

        private fun snapshot(): String {
            val soup = """{"name":"Soupe","recipeInstructions":[{"text":"Cuire"}]}"""
            val favorite = if (favorites.isEmpty()) "" else ""","favorite_id":"${favorites.first()}""""

            fun entry(
                id: String,
                recipe: String,
                more: String = "",
            ) =
                """{"id":"$id","calendar_id":"cal","date":"2026-12-22","servings":4,"revision":3,"recipe":$recipe$more}"""
            val entries =
                listOf(entry("e1", soup, favorite), entry("e2", soup, favorite), entry("e3", """{"name":"Riz"}"""))
            return """{"calendars":[{"id":"cal","name":"Menus","role":"viewer"}],
                "entries":[${if (meals) entries.joinToString() else ""}],
                "favorites":[${favorites.joinToString {
                """{"id":"$it","servings":4,"created_at":"2026-12-20T10:00:00Z","recipe":$soup}"""
            }}]}"""
        }
    }

    private class Reminders : RecipeFavoriteReminding {
        override var enabled = true
        val log = mutableListOf<String>()

        override fun schedule(
            destination: RecipeDestination,
            recipe: String,
        ) {
            log += "+${destination.entryId} $recipe ${destination.source} ${destination.revision}"
        }

        override fun cancel(entryIds: Set<String>) {
            if (entryIds.isNotEmpty()) log += "-" + entryIds.sorted().joinToString(",")
        }
    }

    @Test
    fun aFavoriteIsReadAsACopyWithoutCalendar() =
        runBlocking {
            server.favorites = listOf("f1")
            val state = state()
            state.reload()
            val favorite = state.menus.favorites.single()
            assertEquals("Soupe", favorite.recipe.name)
            assertEquals(4.0, favorite.servings!!, 0.0)
            assertEquals("f1", state.entries.first().favoriteId)
            assertNull(state.entries.last().favoriteId)
            val copy = RecipeView(state.entryJson("f1")!!)
            assertEquals(0L, copy.revision)
            assertNull("ni jour", copy.date)
            assertEquals(listOf("Cuire"), copy.steps)
            assertTrue(state.isFavoriteCopy("f1"))
            assertFalse(state.isFavoriteCopy("e1"))
        }

    /** Copie retirée des favoris, puis plat retiré du calendrier : chaque arrêt nomme le bon endroit (#325). */
    @Test
    fun aStoppedTimerSaysWhereItsRecipeWasRemovedFrom() =
        runBlocking {
            server.favorites = listOf("f1")
            val state = state()
            state.reload()
            listOf("f1" to 0L, "e1" to 3L).forEach { (id, revision) ->
                state.progress.toggleStep(id, revision, 0, 2700, "Soupe", "Étape 1", "Cuire")
            }
            rule.setContent { StoppedTimersBanner(state) }
            val fromFavorites = "Soupe, étape 1 : cette recette n’est plus dans vos favoris."
            val fromMenu = "Soupe, étape 1 : ce plat n’est plus au menu."

            assertEquals(RecipeFavoriteOutcome.Done, state.toggleFavorite("f1"))
            rule.onNodeWithText(fromFavorites).assertIsDisplayed()
            rule.onNodeWithText(fromMenu).assertDoesNotExist()
            rule.onNodeWithText("OK").performClick()

            server.meals = false
            state.reload()
            rule.onNodeWithText(fromMenu).assertIsDisplayed()
            rule.onNodeWithText(fromFavorites).assertDoesNotExist()
        }

    /** Cache d'une version antérieure à #235 : aucun favori, aucune erreur. */
    @Test
    fun anOldCacheHasNoFavorite() {
        assertEquals(0, JsonObject(emptyMap()).toMenuSnapshot().favorites.size)
    }

    @Test
    fun addingFillsTheHeartOfTheSameRecipeAndRemovingEmptiesIt() =
        runBlocking {
            val state = state()
            state.reload()
            assertEquals(RecipeFavoriteOutcome.Done, state.toggleFavorite("e1"))
            val sent = server.requests.last { it.first == "favorite_add" }.second
            assertEquals("e1", sent.text("entry_id"))
            assertEquals("3", sent.text("expected_revision"))
            assertEquals(listOf(true, true, false), listOf("e1", "e2", "e3").map(state::isFavorite))
            assertEquals("-e1", reminders.log.first())

            assertEquals(RecipeFavoriteOutcome.Done, state.toggleFavorite("e2"))
            assertEquals(
                "f1",
                server.requests
                    .last { it.first == "favorite_remove" }
                    .second
                    .text("favorite_id"),
            )
            assertFalse(state.isFavorite("e1"))
            assertNull(state.entryJson("f1"))
        }

    /** Recette lue sur une photo (#423) : favori sans plat ; son retrait efface aussi la photo gardée sur l'appareil. */
    @Test
    fun anImportedRecipeBecomesAFavoriteAndItsRemovalDropsThePhoto() =
        runBlocking {
            val dropped = mutableListOf<String>()
            val state = MenusState(server, prefs, {}, removeRecipePhoto = { dropped += it })
            state.reload()
            val payload =
                Json.parseToJsonElement("""{"servings":4,"recipe":{"name":"Gratin"}}""").jsonObject

            server.unreachable += "favorite_import"
            assertEquals(RecipeImportOutcome.Failed, state.importFavorite(payload))
            server.unreachable.clear()
            // Serveur sans `favorite_import` (migration absente) : il répond, la connexion n'est pas en cause.
            server.refusal = RemoteError.Constraint("unknown_action")
            assertEquals(RecipeImportOutcome.Refused, state.importFavorite(payload))
            server.refusal = null
            assertEquals(RecipeImportOutcome.Saved("f1"), state.importFavorite(payload))
            val sent = server.requests.filter { it.first == "favorite_import" }.map { it.second }
            assertEquals("Gratin", sent.last()["recipe"]!!.jsonObject.text("name"))
            assertEquals("même demande rejouée", sent.first().text("request_id"), sent.last().text("request_id"))
            assertTrue(state.isFavoriteCopy("f1"))

            server.unreachable += "favorite_remove"
            assertEquals(RecipeFavoriteOutcome.RemoveFailed, state.toggleFavorite("f1"))
            assertEquals("retrait refusé : photo gardée", emptyList<String>(), dropped)
            server.unreachable.clear()
            assertEquals(RecipeFavoriteOutcome.Done, state.toggleFavorite("f1"))
            assertEquals(listOf("f1"), dropped)
        }

    /** Relecture impossible après l'ajout : l'écran et le cache suivent quand même la réponse du serveur. */
    @Test
    fun aConfirmedFavoriteStaysWithoutNetwork() =
        runBlocking {
            val state = state()
            state.reload()
            val gate = CompletableDeferred<Unit>()
            server.gates["snapshot"] = gate
            val adding = async { state.toggleFavorite("e1") }
            while (server.requests.count { it.first == "snapshot" } < 2) yield()
            server.offline = true
            gate.complete(Unit)
            assertEquals(RecipeFavoriteOutcome.Done, adding.await())
            assertTrue(state.isFavorite("e2"))
            assertTrue(state.entryJson("f1") != null)
            assertEquals(
                listOf("f1"),
                Json
                    .parseToJsonElement(prefs.getString(server.account.toString(), null)!!)
                    .jsonObject
                    .toMenuSnapshot()
                    .favorites
                    .map { it.id },
            )
        }

    /** Écran recréé pendant l'envoi : le cœur reste occupé jusqu'à la réponse, et son échec se dit encore. */
    @Test
    fun aRotationWhileSendingKeepsTheFailure() =
        runBlocking {
            val state = state()
            state.reload()
            val gate = CompletableDeferred<Unit>()
            server.gates["favorite_add"] = gate
            server.refusal = RemoteError.Constraint("favorite_limit")
            val adding = launch { state.toggleFavorite("e1") }
            while (server.requests.none { it.first == "favorite_add" }) yield()
            adding.cancel()
            yield()
            assertTrue(state.favoriteBusy)
            gate.complete(Unit)
            adding.join()
            assertEquals(RecipeFavoriteOutcome.LimitReached, state.favoriteFailure)
            assertFalse(state.favoriteBusy)
        }

    /** Lecture partie avant l'ajout, arrivée après : elle est refaite, le cœur ne se vide pas un instant. */
    @Test
    fun aReadStartedBeforeTheAdditionDoesNotUndoIt() =
        runBlocking {
            val state = state()
            state.reload()
            val gate = CompletableDeferred<Unit>()
            server.gates["snapshot"] = gate
            val reading = launch { state.reload() }
            while (server.requests.count { it.first == "snapshot" } < 2) yield()
            val adding = async { state.toggleFavorite("e1") }
            while (!state.isFavorite("e1")) yield()
            gate.complete(Unit)
            reading.join()
            assertTrue(state.isFavorite("e1"))
            adding.await()
            assertTrue(state.isFavorite("e1"))
        }

    /** La limite vient de la réponse du serveur ; tout échec est dit par le cœur, jamais par le bandeau des menus. */
    @Test
    fun failuresAreNamedAndLeaveTheMenusAlone() =
        runBlocking {
            val state = state()
            state.reload()
            server.refusal = RemoteError.Constraint("favorite_limit")
            assertEquals(RecipeFavoriteOutcome.LimitReached, state.toggleFavorite("e1"))
            server.refusal = RemoteError.Network()
            assertEquals(RecipeFavoriteOutcome.AddFailed, state.toggleFavorite("e1"))
            assertFalse(state.isFavorite("e1"))
            server.refusal = null
            state.toggleFavorite("e1")
            server.refusal = RemoteError.Forbidden()
            assertEquals(RecipeFavoriteOutcome.RemoveFailed, state.toggleFavorite("e1"))
            assertTrue(state.isFavorite("e1"))
            assertNull(state.error)
            assertFalse(state.busy)
        }

    @Test
    fun theChecksOfACopySurviveTheNextRead() =
        runBlocking {
            server.favorites = listOf("f1")
            val state = state()
            state.reload()
            state.progress.toggleStep("f1", 0, 0)
            state.reload()
            assertEquals(listOf(0), state.progress.progressFor("f1", 0).checkedSteps)
            server.favorites = emptyList()
            state.reload()
            assertEquals(emptyList<Int>(), state.progress.progressFor("f1", 0).checkedSteps)
        }

    @Test
    fun aFinishedDishIsRemindedUnlessItIsAlreadyAFavorite() =
        runBlocking {
            val state = state()
            state.reload()
            state.recipeFinished("e1", finished = true)
            state.recipeFinished("e1", finished = false)
            assertEquals(listOf("+e1 Soupe favorite_reminder 3", "-e1"), reminders.log)
            reminders.log.clear()
            // Mis en favori ailleurs : retiré une fois, pas à chaque relecture.
            server.favorites = listOf("f1")
            repeat(2) { state.reload() }
            assertEquals(listOf("-e1,e2"), reminders.log)
            state.recipeFinished("e2", finished = true)
            state.recipeFinished("f1", finished = true)
            assertEquals(1, reminders.log.size)
            assertFalse(state.remindsFavorite("e1"))
            assertTrue(state.remindsFavorite("e3"))
        }

    /** Déconnexion pendant une lecture ou un ajout : la réponse n'est ni montrée ni gardée. */
    @Test
    fun anAnswerAfterSigningOutIsDropped() =
        runBlocking {
            val state = state()
            state.reload()
            for (action in listOf("snapshot", "favorite_add")) {
                val gate = CompletableDeferred<Unit>()
                server.gates[action] = gate
                val before = server.requests.size
                val waiting = launch { if (action == "snapshot") state.reload() else state.toggleFavorite("e1") }
                while (server.requests.size == before) yield()
                prefs.edit().clear().commit()
                // L'ajout, lui, a réussi sur le serveur : c'est sa réponse qui doit être écartée.
                if (action == "favorite_add") server.unreachable += "snapshot"
                server.gates.remove(action)
                gate.complete(Unit)
                waiting.join()
                assertNull(action, prefs.getString(server.account.toString(), null))
            }
            assertEquals("réussi sur le serveur", listOf("f1"), server.favorites)
            assertFalse(state.isFavorite("e1"))
            assertTrue(state.menus.favorites.isEmpty())
        }

    private companion object {
        val unused =
            java.lang.reflect.Proxy.newProxyInstance(
                RemoteGateway::class.java.classLoader,
                arrayOf(RemoteGateway::class.java),
            ) { _, method, _ -> error("inattendu : ${method.name}") } as RemoteGateway
    }
}
