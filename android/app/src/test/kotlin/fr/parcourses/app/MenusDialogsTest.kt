package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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

    @Test
    fun generatedListOpensOnceAfterTheResponse() {
        val gate = CompletableDeferred<Unit>()
        server.gates["shopping_generate"] = gate
        server.answers["shopping_generate"] = buildJsonObject { put("list_id", "generated") }
        val state = state().also { it.dialog = "period" }
        val opened = mutableListOf<String>()
        rule.setContent { MenuDialogs(state, week, openList = { opened += it }) }
        rule.onNodeWithTag(TAG_PERIOD_CREATE).performClick()
        rule.onNodeWithTag(TAG_PERIOD_CREATE).assertIsNotEnabled()
        rule.onNodeWithText("Annuler").assertIsNotEnabled()
        gate.complete(Unit)
        rule.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(listOf("generated"), opened)
        assertEquals(1, server.requests.count { it.first == "shopping_generate" })
        assertEquals(null, state.dialog)
    }

    @Test
    fun missingGeneratedListKeepsTheDialogAndShowsAnError() {
        val state = state().also { it.dialog = "period" }
        val opened = mutableListOf<String>()
        rule.setContent { MenuDialogs(state, week, openList = { opened += it }) }
        rule.onNodeWithTag(TAG_PERIOD_CREATE).performClick()
        rule.waitUntil(5_000) { state.error != null }
        rule.onNodeWithText(state.error!!).assertExists()
        assertEquals("period", state.dialog)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun retryAfterListPreparationFailureReusesTheRequest() {
        server.answers["shopping_generate"] = buildJsonObject { put("list_id", "generated") }
        var attempts = 0
        val state =
            MenusState(
                server,
                ApplicationProvider
                    .getApplicationContext<Application>()
                    .getSharedPreferences("menus-dialogs", Context.MODE_PRIVATE),
                { if (++attempts == 1) error("Synchronisation indisponible") },
            ).also { it.dialog = "period" }
        val opened = mutableListOf<String>()
        rule.setContent { MenuDialogs(state, week, openList = { opened += it }) }
        rule.onNodeWithTag(TAG_PERIOD_CREATE).performClick()
        rule.waitUntil(5_000) { state.error != null }
        val requestId = sent("shopping_generate").text("request_id")
        rule.onNodeWithTag(TAG_PERIOD_CREATE).performClick()
        rule.waitUntil(5_000) { opened.isNotEmpty() }
        assertEquals(requestId, sent("shopping_generate").text("request_id"))
        assertEquals(listOf("generated"), opened)
    }

    @Test
    fun retryAfterCancelledSnapshotReusesTheRequest() =
        runBlocking {
            server.answers["shopping_generate"] = buildJsonObject { put("list_id", "generated") }
            val state = state()
            state.reload()
            state.dialog = "period"
            server.gates["snapshot"] = CompletableDeferred()
            val from = week.toString()
            val until = week.plusDays(MENU_WEEK_DAYS).toString()
            val opened = mutableListOf<String>()
            val first = launch { state.generateList(from, until) { opened += it } }
            withTimeout(5_000) {
                while (server.requests.count { it.first == "snapshot" } < 2) yield()
            }
            val requestId = sent("shopping_generate").text("request_id")
            first.cancelAndJoin()
            assertEquals("period", state.dialog)
            assertTrue(opened.isEmpty())
            server.gates.remove("snapshot")
            state.generateList(from, until) { opened += it }
            assertEquals(requestId, sent("shopping_generate").text("request_id"))
            assertEquals(listOf("generated"), opened)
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
}
