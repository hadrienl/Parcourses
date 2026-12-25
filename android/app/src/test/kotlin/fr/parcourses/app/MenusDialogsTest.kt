package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    /** « Foyer », choisi, et « Vacances » ; « Partager » rend Alice pour l'un et l'autre. */
    private fun twoCalendars(): MenusState {
        server.snapshotCalendars = listOf(Triple("home", "Foyer", ""), Triple("holidays", "Vacances", ""))
        server.answers["sharing"] =
            Json.parseToJsonElement("""{"members":[{"user_id":"alice","name":"Alice","role":"editor"}]}""").jsonObject
        return state().also {
            runBlocking { it.reload() }
            assertEquals("home", it.selectedId)
        }
    }

    /** Chargement lent du partage, autre calendrier choisi entre-temps : la réponse tardive est ignorée (#369). */
    @Test
    fun aLateSharingAnswerForAnotherCalendarIsIgnored() =
        runBlocking {
            val state = twoCalendars()
            val gate = CompletableDeferred<Unit>()
            server.gates["sharing"] = gate
            val asked = launch { state.show("share") }
            withTimeout(5_000) { while (server.requests.none { it.first == "sharing" }) yield() }
            state.choose("holidays")
            gate.complete(Unit)
            asked.join()
            assertEquals("home", sent("sharing").text("calendar_id"))
            assertNull(state.dialog)
            assertTrue(state.members.isEmpty())
            assertEquals("holidays", state.selectedId)
        }

    /** Feuille ouverte, puis sélection changée : « Retirer l'accès » et « Inviter » visent toujours son calendrier. */
    @Test
    fun anOpenSharingSheetKeepsItsCalendar() {
        val state = twoCalendars()
        runBlocking { state.show("share") }
        rule.setContent { MenuDialogs(state, week) {} }
        rule.runOnIdle { state.choose("holidays") }
        rule.onNodeWithText("Retirer l’accès").performClick()
        rule.waitUntil(5_000) { state.members.isEmpty() && !state.busy }
        assertEquals("home", sent("member_remove").text("calendar_id"))
        rule.onNodeWithTag(TAG_SHARE_EMAIL).performTextInput("lea@exemple.test")
        rule.onNodeWithText("Inviter").performClick()
        rule.waitUntil(5_000) { state.dialog == null }
        assertEquals("home", sent("invite").text("calendar_id"))
        assertEquals("holidays", state.selectedId)
    }

    /**
     * Adresse saisie, puis app arrêtée par le système : au retour, l'état est neuf et le dialogue fermé. « Partager »
     * ouvert pour un autre calendrier ne reprend pas l'adresse gardée (#369).
     */
    @Test
    fun theTypedAddressNeverMovesToAnotherCalendar() {
        val restoration = StateRestorationTester(rule)
        val restarted = twoCalendars()
        val states = ArrayDeque(listOf(twoCalendars().also { runBlocking { it.show("share") } }, restarted))
        // Comme `retain` après un arrêt : un état neuf, seule la saisie enregistrée revient.
        restoration.setContent { MenuDialogs(remember { states.removeFirst() }, week) {} }
        rule.onNodeWithTag(TAG_SHARE_EMAIL).performTextInput("lea@exemple.test")
        rule.onNodeWithText("lea@exemple.test").assertExists()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_SHARE_EMAIL).assertDoesNotExist()
        restarted.choose("holidays")
        runBlocking { restarted.show("share") }
        rule.onNodeWithTag(TAG_SHARE_EMAIL).assertExists()
        rule.onNodeWithText("lea@exemple.test").assertDoesNotExist()
    }

    /** « Faire les courses » ouvert, puis sélection changée par une relecture : la liste vise son calendrier (#369). */
    @Test
    fun theShoppingPeriodKeepsItsCalendar() =
        runBlocking {
            server.answers["shopping_generate"] = buildJsonObject { put("list_id", "generated") }
            val state = twoCalendars()
            state.show("period")
            server.snapshotCalendars = listOf(Triple("holidays", "Vacances", ""))
            state.reload()
            assertEquals("holidays", state.selectedId)
            state.generateList(week.toString(), week.plusDays(1).toString()) {}
            assertEquals("home", sent("shopping_generate").text("calendar_id"))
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
