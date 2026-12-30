package fr.parcourses.app

import android.app.Application
import android.content.Context
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Premier calendrier créé pendant l'approbation d'un agent, ou d'un jeton (#396). Mêmes cas que `FirstCalendarTests`. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FirstCalendarTest {
    @get:Rule
    val rule = createComposeRule()

    private val server =
        MenusServer().apply {
            snapshotCalendars = emptyList()
            answers["calendars_list"] = calendars()
            answers["calendar_create"] = Json.parseToJsonElement("""{"calendar_id":"new"}""").jsonObject
        }
    private val io = HeldIo()
    private val menus =
        MenusState(
            server,
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSharedPreferences("first", Context.MODE_PRIVATE),
            {},
            io = io,
        )
    private var state by mutableStateOf(PairingState(PairingSecret(null, "7K3M9QXZ"), server))
    private var rotations by mutableIntStateOf(0)

    private fun calendars(vararg names: String): JsonObject =
        Json
            .parseToJsonElement(
                names
                    .mapIndexed { i, name -> """{"id":"c$i","name":"$name","role":"owner"}""" }
                    .joinToString(prefix = """{"calendars":[""", postfix = "]}"),
            ).jsonObject

    private fun creations() = server.requests.filter { it.first == "calendar_create" }.map { it.second }

    private fun decisions() = server.pairingRequests.filter { it["action"] == JsonPrimitive("decide") }

    private fun JsonObject.shared() = getValue("calendars").toString()

    private suspend fun approve() = state.approve(menus::createFirstCalendar)

    private fun show() {
        rule.setContent {
            key(rotations) {
                PairingDialog(
                    state,
                    "moi@exemple.fr",
                    PairingActions(
                        {},
                        {},
                        {},
                        createCalendar = menus::createFirstCalendar,
                        settled = menus::settled,
                    ),
                )
            }
        }
        rule.waitForIdle()
    }

    /** Nom, « Autoriser » : le calendrier est créé, partagé, et la connexion approuvée. */
    @Test
    fun theFirstCalendarIsNamedCreatedAndShared() {
        show()
        rule.onNodeWithText("Créez d’abord un calendrier.").assertDoesNotExist()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).performScrollTo().assertTextContains(DEFAULT_CALENDAR_NAME)
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().assertIsOn()
        rule.onNodeWithTag("pairingApprove").assertIsNotEnabled()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        rule.onNodeWithTag("pairingApprove").assertIsEnabled()
        // Champ vide : bouton inactif, et la raison à côté.
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).performScrollTo().performTextClearance()
        rule.onNodeWithTag("pairingApprove").assertIsNotEnabled()
        rule.onNodeWithText(FirstCalendar.NAME_NEEDED, useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).performTextReplacement("  Repas de Léa ")
        rule.onNodeWithTag("pairingApprove").assertIsEnabled().performClick()
        rule.waitUntil(5_000) { state.phase == PairingPhase.Approved }
        assertEquals(
            "Repas de Léa",
            creations()
                .single()
                .getValue("name")
                .jsonPrimitive.content,
        )
        assertEquals("""[{"id":"new","writable":true}]""", decisions().single().shared())
    }

    /** Accord perdu après la création : le calendrier est coché, le nouvel essai n'envoie que l'accord. */
    @Test
    fun aFailedApprovalNeverCreatesASecondCalendar() {
        show()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().performClick()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        server.pairingDecision = null
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { state.message != null }
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithTag("pairingCalendar").performScrollTo().assertIsOn()
        // Décochée avant l'envoi, elle le reste.
        rule.onNodeWithTag("pairingWrite").performScrollTo().assertIsOff()
        server.pairingDecision = "approved"
        rule.onNodeWithTag("pairingApprove").assertIsEnabled().performClick()
        rule.waitUntil(5_000) { state.phase == PairingPhase.Approved }
        assertEquals(1, creations().size)
        assertEquals(listOf("""[{"id":"new","writable":false}]"""), decisions().map { it.shared() }.distinct())
        assertEquals(2, decisions().size)
    }

    /** Calendrier existant, même nommé comme le premier : proposé en lecture seule, comme avant. */
    @Test
    fun anExistingCalendarStaysReadOnly() =
        runBlocking {
            server.answers["calendars_list"] = calendars(DEFAULT_CALENDAR_NAME)
            state.claim()
            assertEquals(mapOf("c0" to false), state.rights.toMap())
            state.readCalendars()
            assertEquals(mapOf("c0" to false), state.rights.toMap())
            state.rights.clear()
            state.readCalendars()
            assertEquals(mapOf("c0" to false), state.rights.toMap())
        }

    @Test
    fun aDoubleTapCreatesOnce() =
        runBlocking {
            state.claim()
            val gate = CompletableDeferred<Unit>()
            server.gates["calendar_create"] = gate
            val first = launch { approve() }
            while (creations().isEmpty()) yield()
            approve()
            gate.complete(Unit)
            first.join()
            assertEquals(1, creations().size)
            assertEquals(1, decisions().size)
            assertEquals(PairingPhase.Approved, state.phase)
        }

    @Test
    fun refusingCreatesNothing() =
        runBlocking {
            state.claim()
            server.pairingDecision = "denied"
            state.decide(approve = false)
            assertEquals(PairingPhase.Denied, state.phase)
            assertTrue(creations().isEmpty())
        }

    /** Création sans réponse, liste relue vide : dit ici, et non dans Menus ; le nom reste. */
    @Test
    fun aFailedCreationIsSaidHere() =
        runBlocking {
            state.claim()
            state.first.name = "Maison"
            state.first.writable = false
            server.offlineActions += "calendar_create"
            approve()
            assertEquals(FirstCalendar.FAILURE, state.message)
            assertNull(menus.error)
            assertTrue(state.needsCalendar)
            assertEquals("Maison", state.first.name)
            assertFalse(state.first.writable)
            assertTrue(decisions().isEmpty())
            server.offlineActions.clear()
            approve()
            assertEquals(PairingPhase.Approved, state.phase)
            assertEquals("""[{"id":"new","writable":false}]""", decisions().single().shared())
            // Même demande renvoyée : le serveur ne la rejouerait pas.
            assertEquals(1, creations().map { it["request_id"] }.distinct().size)
        }

    /** Créé, mais la réponse s'est perdue : la liste relue le montre, l'accord part sans second calendrier. */
    @Test
    fun aCreationWhoseAnswerIsLostIsFoundAgain() =
        runBlocking {
            state.claim()
            state.first.name = "Maison"
            server.offlineActions += "calendar_create"
            server.answers["calendars_list"] = calendars("Maison")
            approve()
            assertEquals(PairingPhase.Approved, state.phase)
            assertEquals("""[{"id":"c0","writable":true}]""", decisions().single().shared())
            assertEquals(1, creations().size)
        }

    /** Un autre calendrier est apparu : il n'est jamais partagé sans un nouvel appui. */
    @Test
    fun anUnexpectedCalendarIsNotSharedSilently() =
        runBlocking {
            state.claim()
            server.offlineActions += "calendar_create"
            server.answers["calendars_list"] = calendars("Chalet")
            approve()
            assertEquals(PairingPhase.Ready, state.phase)
            assertEquals(FirstCalendar.CHANGED, state.message)
            assertEquals(mapOf("c0" to false), state.rights.toMap())
            assertTrue(decisions().isEmpty())
        }

    /** Calendrier d'un proche, du même nom : il n'est pas pris pour celui créé ici. */
    @Test
    fun aSharedCalendarWithTheSameNameIsNotShared() =
        runBlocking {
            state.claim()
            state.first.writable = true
            server.offlineActions += "calendar_create"
            val shared = """{"calendars":[{"id":"c9","name":"$DEFAULT_CALENDAR_NAME","role":"editor"}]}"""
            server.answers["calendars_list"] = Json.parseToJsonElement(shared).jsonObject
            approve()
            assertEquals(PairingPhase.Ready, state.phase)
            assertEquals(FirstCalendar.CHANGED, state.message)
            assertEquals(mapOf("c9" to false), state.rights.toMap())
            assertTrue(decisions().isEmpty())
        }

    /** Demande fermée pendant la création, puis rouverte : la liste n'est lue qu'une fois la création finie. */
    @Test
    fun aReopenedRequestWaitsForTheCreation() {
        show()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        val gate = CompletableDeferred<Unit>()
        server.gates["calendar_create"] = gate
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { creations().isNotEmpty() }
        state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
        rotations++
        rule.waitForIdle()
        assertEquals(PairingPhase.Loading, state.phase)
        server.answers["calendars_list"] = calendars(DEFAULT_CALENDAR_NAME)
        gate.complete(Unit)
        rule.waitUntil(5_000) { state.phase == PairingPhase.Ready }
        assertFalse(state.needsCalendar)
        assertEquals(1, creations().size)
        assertTrue(decisions().isEmpty())
    }

    /** Liste illisible après l'échec : aucun champ, « Réessayer » relit. */
    @Test
    fun anUnreadListNeverAsksForAName() {
        show()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        server.offlineActions += setOf("calendar_create", "calendars_list")
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { state.reading == CalendarsReading.Failed && !state.busy }
        assertEquals(FirstCalendar.UNSURE, state.message)
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithTag("pairingApprove").assertIsNotEnabled()
        server.offlineActions.clear()
        rule.onNodeWithTag(TAG_AGENTS_CALENDARS_RETRY).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertExists()
        assertNull(state.message)
    }

    /** Créé sans réponse, puis liste illisible : « Réessayer » le retrouve, avec l'écriture choisie. */
    @Test
    fun aCalendarFoundLaterKeepsItsWriting() =
        runBlocking {
            state.claim()
            state.first.writable = true
            server.offlineActions += setOf("calendar_create", "calendars_list")
            approve()
            server.offlineActions.clear()
            server.answers["calendars_list"] = calendars(DEFAULT_CALENDAR_NAME)
            state.readCalendars()
            assertEquals(mapOf("c0" to true), state.rights.toMap())
            assertNull(state.message)
        }

    /** Fermé pendant une relecture : la demande est rendue. */
    @Test
    fun closingDuringAReadReleasesTheRequest() =
        runBlocking {
            state.claim()
            val gate = CompletableDeferred<Unit>()
            server.gates["calendars_list"] = gate
            val reading = launch { state.readCalendars() }
            while (!state.busy) yield()
            state.release()
            gate.complete(Unit)
            reading.join()
            assertTrue(server.pairingRequests.any { it["action"] == JsonPrimitive("release") })
        }

    /** Le clavier rétrécit la boîte, aussi après la lecture de la demande et après un envoi. */
    @Test
    fun theKeyboardNeverHidesTheButtons() {
        show()
        assertEquals(PairingPhase.Ready, state.phase)
        assertResizes()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        server.pairingDecision = null
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { state.message != null && !state.busy }
        rule.waitForIdle()
        assertResizes()
    }

    private fun assertResizes() {
        val mode = checkNotNull(ShadowDialog.getLatestDialog().window).attributes.softInputMode
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            mode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }

    /** Rotation pendant la création : la liste est relue, le calendrier créé est trouvé, rien n'est approuvé seul. */
    @Test
    fun aRotationDuringTheCreationFindsTheCalendar() {
        show()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().performClick()
        rotations++
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().assertIsOff()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        val gate = CompletableDeferred<Unit>()
        server.gates["calendar_create"] = gate
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { creations().isNotEmpty() }
        rotations++
        rule.waitForIdle()
        server.answers["calendars_list"] = calendars(DEFAULT_CALENDAR_NAME)
        gate.complete(Unit)
        rule.waitUntil(5_000) { state.reading == CalendarsReading.Done && !state.busy }
        rule.onNodeWithTag("pairingCalendar").performScrollTo().assertIsOn()
        rule.onNodeWithTag("pairingWrite").performScrollTo().assertIsOff()
        assertTrue(decisions().isEmpty())
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitUntil(5_000) { state.phase == PairingPhase.Approved }
        assertEquals(1, creations().size)
    }

    /** Fermé pendant la création : la demande est rendue, rien n'est approuvé. */
    @Test
    fun closingDuringTheCreationApprovesNothing() =
        runBlocking {
            state.claim()
            val gate = CompletableDeferred<Unit>()
            server.gates["calendar_create"] = gate
            val approval = launch { approve() }
            while (creations().isEmpty()) yield()
            state.release()
            gate.complete(Unit)
            approval.join()
            assertTrue(decisions().isEmpty())
            assertTrue(server.pairingRequests.any { it["action"] == JsonPrimitive("release") })
        }

    @Test
    fun theNameFollowsTheServerRules() {
        val first = FirstCalendar()
        assertNull(first.problem)
        first.name = "   "
        assertEquals(FirstCalendar.NAME_NEEDED, first.problem)
        first.name = " " + "🍲".repeat(FirstCalendar.NAME_LIMIT) + " "
        assertNull(first.problem)
        first.name += "x"
        assertEquals(FirstCalendar.NAME_TOO_LONG, first.problem)
    }

    // Jeton personnel

    private val restoration by lazy { StateRestorationTester(rule) }

    private fun showToken(expected: String = FirstCalendar.PROMPT) {
        restoration.setContent {
            ParcoursesTheme {
                AgentTokenScreen(
                    AgentClient.Other,
                    "https://mcp.exemple.test/menus",
                    menus,
                    onBack = {},
                )
            }
        }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Même blocage pour un jeton : premier calendrier créé, puis jeton ; un nouvel essai ne crée que le jeton. */
    @Test
    fun aTokenCreatesTheFirstCalendarOnce() {
        val token = "pcs_" + "a".repeat(43)
        server.answers["token_create"] = JsonObject(mapOf("token" to JsonPrimitive(token)))
        server.offlineActions += "token_create"
        showToken()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).performScrollTo().performTextClearance()
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).performScrollTo().performTextReplacement("Maison")
        rule
            .onNodeWithTag("agentsTokenSubmit")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Impossible de créer le jeton", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithText("Maison").assertIsOn()
        server.offlineActions.clear()
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText(token).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, creations().size)
        val sent = server.requests.last { it.first == "token_create" }.second
        assertEquals("""[{"id":"new","writable":true}]""", sent.shared())
        assertFalse(menus.busy)
    }

    /** Rotation pendant la création : aucun nom redemandé avant sa fin, puis le calendrier créé est coché. */
    @Test
    fun aRotationNeverCreatesASecondCalendarForAToken() {
        showToken()
        val gate = CompletableDeferred<Unit>()
        server.gates["calendar_create"] = gate
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { creations().isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithTag("agentsTokenSubmit").assertIsNotEnabled()
        server.snapshotCalendars = listOf(Triple("new", DEFAULT_CALENDAR_NAME, null))
        gate.complete(Unit)
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(DEFAULT_CALENDAR_NAME).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithText(DEFAULT_CALENDAR_NAME).assertIsOn()
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOn()
        assertEquals(1, creations().size)
        assertTrue(server.requests.none { it.first == "token_create" })
    }

    /** Le calendrier créé est lu, mais la relecture n'est pas finie (#402) : il ne se montre pas encore décoché. */
    @Test
    fun aCreatedCalendarNeverShowsUncheckedAfterARotation() {
        showToken()
        val gate = CompletableDeferred<Unit>()
        server.gates["calendar_create"] = gate
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { creations().isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        server.snapshotCalendars = listOf(Triple("new", DEFAULT_CALENDAR_NAME, null))
        io.holds = { menus.calendars.isNotEmpty() }
        gate.complete(Unit)
        rule.waitUntil(5_000) { io.held.isNotEmpty() }
        rule.onNodeWithText(DEFAULT_CALENDAR_NAME).assertDoesNotExist()
        rule.onNodeWithText("Chargement…").assertExists()
        rule.onNodeWithTag("agentsTokenSubmit").assertIsNotEnabled()
        io.release()
        assertCreatedCalendarIsWritable()
    }

    /** Menus relus par un autre écran pendant la création (#402) : le calendrier créé est coché quand même. */
    @Test
    fun aCalendarReadElsewhereDuringTheCreationIsStillChecked() {
        showToken()
        val gate = CompletableDeferred<Unit>()
        server.gates["calendar_create"] = gate
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { creations().isNotEmpty() }
        restoration.emulateSavedInstanceStateRestore()
        server.snapshotCalendars = listOf(Triple("new", DEFAULT_CALENDAR_NAME, null))
        runBlocking { menus.reload() }
        rule.onNodeWithText(DEFAULT_CALENDAR_NAME).assertDoesNotExist()
        gate.complete(Unit)
        assertCreatedCalendarIsWritable()
    }

    private fun assertCreatedCalendarIsWritable() {
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(DEFAULT_CALENDAR_NAME).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(DEFAULT_CALENDAR_NAME).assertIsOn()
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOn()
        assertEquals(1, creations().size)
    }

    /** Écriture décochée : elle le reste après une rotation, avant puis après la création. */
    @Test
    fun aTokenKeepsTheWritingTurnedOff() {
        server.offlineActions += "token_create"
        showToken()
        rule
            .onNodeWithTag(TAG_FIRST_CALENDAR_WRITE)
            .performScrollTo()
            .assertIsOn()
            .performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().assertIsOff()
        server.snapshotCalendars = listOf(Triple("new", DEFAULT_CALENDAR_NAME, null))
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "token_create" } && !menus.busy }
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOff()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOff()
        val sent = server.requests.last { it.first == "token_create" }.second
        assertEquals("""[{"id":"new","writable":false}]""", sent.shared())
        assertEquals(1, creations().size)
    }

    /** Création sans réponse, écriture décochée : le calendrier retrouvé reste en lecture seule. */
    @Test
    fun aTokenWhoseCreationIsLostKeepsTheWritingTurnedOff() {
        showToken()
        rule.onNodeWithTag(TAG_FIRST_CALENDAR_WRITE).performScrollTo().performClick()
        server.offlineActions += setOf("calendar_create", "snapshot")
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText(FirstCalendar.UNSURE).fetchSemanticsNodes().isNotEmpty()
        }
        server.offlineActions.clear()
        server.snapshotCalendars = listOf(Triple("new", DEFAULT_CALENDAR_NAME, null))
        // Action directe : le défilement du test laisse le bouton sous la barre du haut, qui recevrait l'appui.
        rule.onNodeWithTag(TAG_AGENTS_CALENDARS_RETRY).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(5_000) { rule.onAllNodesWithText(WRITE).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText(DEFAULT_CALENDAR_NAME).assertIsOn()
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOff()
        assertTrue(server.requests.none { it.first == "token_create" })
    }

    /** Autre compte au retour sur la page : les calendriers de l'ancien ne restent pas cochés sans se voir. */
    @Test
    fun aTokenForgetsTheCalendarsOfAnotherAccount() {
        server.snapshotCalendars = listOf(Triple("a", "Maison", null))
        server.answers["token_create"] = JsonObject(emptyMap())
        showToken("Maison")
        rule.onNodeWithText(WRITE).performScrollTo().performClick()
        server.snapshotCalendars = listOf(Triple("b", "Chalet", null))
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Chalet").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Chalet").assertIsOn()
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOff()
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "token_create" } }
        val sent = server.requests.last { it.first == "token_create" }.second
        assertEquals("""[{"id":"b","writable":false}]""", sent.shared())
    }

    /** Calendrier existant : jeton en lecture seule au départ, comme avant. */
    @Test
    fun aTokenForAnExistingCalendarStaysReadOnly() {
        server.snapshotCalendars = listOf(Triple("c0", DEFAULT_CALENDAR_NAME, null))
        showToken(DEFAULT_CALENDAR_NAME)
        rule.onNodeWithText(WRITE).performScrollTo().assertIsOff()
    }

    @Test
    @Config(fontScale = 2f)
    fun theTokenPageWithoutACalendarIsAccessible() {
        showToken()
        rule.auditAccessibility()
    }

    private companion object {
        const val WRITE = "Autoriser l’écriture"
    }
}

/** Lectures sur disque des menus, retenues tant que [holds] est vrai : fige une relecture entre deux étapes. */
private class HeldIo : CoroutineDispatcher() {
    @Volatile
    var holds: () -> Boolean = { false }
    val held = CopyOnWriteArrayList<Runnable>()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        if (holds()) held += block else Dispatchers.IO.dispatch(context, block)
    }

    fun release() {
        holds = { false }
        held.forEach { Dispatchers.IO.dispatch(EmptyCoroutineContext, it) }
        held.clear()
    }
}
