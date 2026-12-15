package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
            "recipeIngredient":[{"name":"Bœuf"},{"name":"Carottes"}]}}]}""",
        )

    /** Passerelle réduite aux menus : tout autre appel échoue. */
    private class MenusGateway(
        private val snapshot: JsonObject,
    ) : RemoteGateway by unused {
        var account = Uuid.random()

        override suspend fun currentAccountId(): Uuid = account

        override suspend fun menusRequest(
            action: String,
            arguments: JsonObject,
        ): JsonObject = snapshot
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
        state.detail = snapshot
        state.completing = snapshot
        state.dialog = "period"
        state.error = "Erreur"
        state.openOn(tomorrow)
        assertEquals(tomorrow, state.day)
        assertNull(state.detail)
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
