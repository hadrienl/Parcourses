package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Dialogues des menus alignés sur iOS (#226, écarts 6, 8 et 9). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusDialogsTest {
    @get:Rule
    val rule = createComposeRule()

    private val server = MenusServer()

    private fun state() =
        MenusState(
            server,
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSharedPreferences("menus-dialogs", Context.MODE_PRIVATE),
            {},
        )

    private val week = LocalDate.now().plusDays(1)

    private fun sent(action: String) = server.requests.last { it.first == action }.second

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    @Test
    fun theEndOfThePeriodStaysWithinThirtyTwoDays() {
        val from = LocalDate.of(2026, 12, 21)
        assertEquals(from..LocalDate.of(2027, 1, 21), MenuPeriodRules.untilRange(from))
        assertEquals(LocalDate.of(2026, 12, 28), MenuPeriodRules.clampUntil(from, LocalDate.of(2026, 12, 28)))
        assertEquals(LocalDate.of(2027, 1, 21), MenuPeriodRules.clampUntil(from, LocalDate.of(2027, 2, 3)))
        assertEquals(from, MenuPeriodRules.clampUntil(from, LocalDate.of(2026, 12, 14)))
        assertEquals("Lundi 21 décembre 2026", MenuPeriodRules.dayText(from))
    }

    /** Dates choisies au calendrier, et non tapées ; le texte d'iOS dit ce que la liste contiendra. */
    @Test
    fun theShoppingPeriodIsPickedOnACalendar() {
        val state = state().also { it.dialog = "period" }
        rule.setContent { MenuDialogs(state, week) {} }
        val until = week.plusDays(MENU_WEEK_DAYS)
        rule
            .onNodeWithTag(TAG_PERIOD_FROM)
            .assert(hasContentDescription("Du, ${MenuPeriodRules.dayText(week)}"))
        rule
            .onNodeWithTag(TAG_PERIOD_UNTIL)
            .assert(hasContentDescription("Au inclus, ${MenuPeriodRules.dayText(until)}"))
        rule.onNodeWithText("Tous les plats de ces dates seront inclus.", substring = true).assertExists()
        rule.onNodeWithTag(TAG_PERIOD_UNTIL).performClick()
        rule.onNodeWithTag(TAG_PERIOD_PICK).performClick()
        rule.onNodeWithTag(TAG_PERIOD_CREATE).performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "shopping_generate" } }
        assertEquals(week.toString(), sent("shopping_generate").text("start_date"))
        assertEquals(until.toString(), sent("shopping_generate").text("end_date"))
    }

    /** Rôle choisi comme sur iOS : Éditeur ou Lecteur, chaque bouton porte son nom et son état. */
    @Test
    fun theInvitedRoleIsChosenByName() {
        val state = state().also { it.dialog = "share" }
        rule.setContent { MenuDialogs(state, week) {} }
        rule.onNodeWithText("Éditeur").assertIsSelected()
        rule.onNodeWithText("Lecteur").performClick()
        rule.onNodeWithText("Lecteur").assertIsSelected()
        rule.onNodeWithTag(TAG_SHARE_EMAIL).performTextInput("lea@exemple.test")
        rule.onNodeWithText("Inviter").performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "invite" } }
        assertEquals("viewer", sent("invite").text("role"))
        assertEquals("lea@exemple.test", sent("invite").text("email"))
    }

    /** Comme iOS : la feuille des agents s'ouvre sur l'adresse sans attendre la liste des agents autorisés. */
    @Test
    fun theAgentsSheetOpensBeforeTheGrantsArrive() {
        val gate = CompletableDeferred<Unit>()
        server.gates["agent_grants"] = gate
        server.answers["agent_grants"] = claude
        val state = state()
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        assertEquals("agents", state.dialog)
        rule.onNodeWithText("Ajoutez le connecteur MCP Parcourses", substring = true).assertExists()
        rule.onNodeWithTag(TAG_AGENTS_ENDPOINT).assertExists()
        rule.onNodeWithText("Copier ou partager l’adresse MCP").assertExists()
        rule.onNodeWithText("Claude").assertDoesNotExist()
        gate.complete(Unit)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Claude").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Feuille fermée pendant la lecture : elle ne se rouvre pas toute seule, rien n'est gardé. */
    @Test
    fun closingTheAgentsSheetWhileLoadingKeepsItClosed() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            server.gates["agent_grants"] = gate
            server.answers["agent_grants"] = claude
            val state = state()
            state.show("agents")
            val read = launch { state.loadGrants() }
            yield()
            state.dialog = null
            gate.complete(Unit)
            read.join()
            assertEquals(null, state.dialog)
            assertTrue(state.grants.isEmpty())
        }

    /** Début proposé illisible (il vient du serveur) : la période part du jour choisi, sans planter. */
    @Test
    fun anUnreadableSuggestedStartFallsBackToTheShownDay() {
        server.snapshotCalendars = listOf(Triple("c1", "Maison", "pas une date"))
        val state = state()
        runBlocking { state.reload() }
        state.dialog = "period"
        rule.setContent { MenuDialogs(state, week) {} }
        rule
            .onNodeWithTag(TAG_PERIOD_FROM)
            .assert(hasContentDescription("Du, ${MenuPeriodRules.dayText(week)}"))
    }

    private val claude =
        JsonObject(
            mapOf(
                "grants" to
                    JsonArray(
                        listOf(
                            JsonObject(
                                mapOf("client_id" to JsonPrimitive("c"), "client_name" to JsonPrimitive("Claude")),
                            ),
                        ),
                    ),
            ),
        )
}
