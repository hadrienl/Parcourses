package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationFailure
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.core.network.dto.ContentReportResult
import fr.parcourses.feature.lists.MenuModerationTarget
import fr.parcourses.feature.lists.TAG_MODERATION_OUTCOME
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.uuid.Uuid

/** Signaler et bloquer dans l'état des menus (#173, lot 3) : appels, issue, retrait de l'appareil. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusModerationStateTest {
    @get:Rule
    val rule = createComposeRule()

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val mine = """{"id":"mine","name":"Foyer","role":"owner","owner_id":"me"}"""
    private val before =
        json(
            """{"calendars":[{"id":"shared","name":"Menus de Camille","role":"editor","owner_id":"camille"},$mine],
            "entries":[{"id":"e1","calendar_id":"shared","date":"2026-12-26","recipe":{"name":"Gratin"}},
            {"id":"e2","calendar_id":"mine","date":"2026-12-26","recipe":{"name":"Soupe"}}],
            "invitations":[{"id":"inv","name":"Été","owner_id":"camille","owner_name":"Camille"},
            {"id":"other","name":"Noël","owner_id":"bruno","owner_name":"Bruno"}]}""",
        )
    private val gateway = MenusStateTest.MenusGateway(before)
    private val service = Service()

    /** Doublure : appels enregistrés, échec programmable. Rien ne part vers un serveur. */
    private class Service : ModerationService {
        val calls = mutableListOf<String>()
        var failure: ContentReportErrorKind? = null
        var gate: CompletableDeferred<Unit>? = null
        override val reportedProductIds = MutableStateFlow(emptySet<String>())

        private suspend fun enter(call: String) {
            calls += call
            gate?.await()
            failure?.let { throw ModerationFailure(it) }
        }

        override suspend fun reportContent(
            kind: ContentReportKind,
            targetId: String,
            block: Boolean,
            blockedUser: String?,
            leaving: String?,
        ): ContentReportResult {
            enter("report:${kind.wireName}:$targetId:$block:$blockedUser")
            return ContentReportResult(Uuid.random(), notified = true)
        }

        override suspend fun blockUser(
            userId: String,
            leaving: String?,
        ) = enter("block:$userId")

        override suspend fun invitationSender(invitationId: String) = error("Inutile : l'instantané donne l'expéditeur")
    }

    private fun preferences() =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getSharedPreferences("menus-moderation", Context.MODE_PRIVATE)

    private fun state() =
        MenusState(
            gateway,
            preferences(),
            {},
            moderation = service,
        )

    private fun loaded() = state().also { runBlocking { it.reload() } }

    private fun MenusState.calendar() =
        requireNotNull(MenuModerationTarget.of(menus.calendars.first { it.id == "shared" }, ownerName))

    private fun MenusState.invitation() = MenuModerationTarget.of(menus.invitations.first { it.id == "inv" })

    @Test
    fun theOwnerNameIsReadOnceForASharedCalendar() =
        runBlocking {
            gateway.answers["sharing"] = json("""{"members":[],"owner_id":"camille","owner_name":"Camille"}""")
            val state = loaded()
            assertNull(state.ownerName)
            state.loadOwnerName()
            state.loadOwnerName()
            assertEquals("Camille", state.ownerName)
            assertEquals(1, gateway.done.count { it == "sharing" })
            state.choose("mine")
            state.loadOwnerName()
            assertNull(state.ownerName)
            assertEquals(1, gateway.done.count { it == "sharing" })
        }

    @Test
    fun aReportKeepsTheCalendar() =
        runBlocking {
            val state = loaded()
            state.report(state.calendar(), block = false)
            assertEquals(listOf("report:calendar:shared:false:null"), service.calls)
            assertEquals(ModerationOutcome.Reported, state.moderationOutcome)
            assertEquals(2, state.calendars.size)
            assertFalse(state.busy)
        }

    /** Hors ligne juste après : ses calendriers, leurs plats et ses invitations partent quand même. */
    @Test
    fun blockingTheOwnerRemovesTheirCalendarsAtOnce() =
        runBlocking {
            val state = loaded()
            assertEquals("shared", state.selectedId)
            val target = state.calendar().copy(name = "Camille")
            gateway.isOffline = true
            state.block(target)
            assertEquals(listOf("block:camille"), service.calls)
            assertEquals(ModerationOutcome.Blocked("Camille", "Menus de Camille"), state.moderationOutcome)
            assertEquals(listOf("mine"), state.menus.calendars.map { it.id })
            assertEquals(listOf("other"), state.menus.invitations.map { it.id })
            assertEquals(listOf("e2"), state.entries.map { it.id })
            assertEquals("mine", state.selectedId)
        }

    @Test
    fun reportingAndBlockingFromAnInvitation() =
        runBlocking {
            val state = loaded()
            val target = state.invitation()
            gateway.isOffline = true
            state.report(target, block = true)
            assertEquals(listOf("report:invitation:inv:true:camille"), service.calls)
            assertEquals(ModerationOutcome.ReportedAndBlocked("Camille"), state.moderationOutcome)
            assertEquals(listOf("other"), state.menus.invitations.map { it.id })
        }

    @Test
    fun aMissingInvitationIsRemoved() =
        runBlocking {
            service.failure = ContentReportErrorKind.NotFound
            val state = loaded()
            val target = state.invitation()
            gateway.isOffline = true
            state.report(target, block = false)
            assertEquals(ModerationOutcome.Gone, state.moderationOutcome)
            assertEquals(listOf("other"), state.menus.invitations.map { it.id })
            // Rien n'a été bloqué : son calendrier reste.
            assertEquals(2, state.calendars.size)
        }

    @Test
    fun aFailureKeepsEverything() =
        runBlocking {
            service.failure = ContentReportErrorKind.Offline
            val state = loaded()
            state.block(state.calendar())
            assertEquals(
                ModerationOutcome.Failed(ContentReportErrorKind.Offline, block = true),
                state.moderationOutcome,
            )
            assertEquals(2, state.calendars.size)
            assertFalse(state.busy)
        }

    /** Écran recréé pendant l'envoi : l'issue est gardée. */
    @Test
    fun theOutcomeSurvivesACancelledScreen() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            service.gate = gate
            val state = loaded()
            val target = state.calendar()
            val sending = launch { state.block(target) }
            while (service.calls.isEmpty()) yield()
            assertTrue(state.busy)
            launch { gate.complete(Unit) }
            sending.cancelAndJoin()
            assertTrue(state.moderationOutcome is ModerationOutcome.Blocked)
            assertEquals(listOf("mine"), state.menus.calendars.map { it.id })
            assertFalse(state.busy)
        }

    /** Déconnexion pendant l'envoi : les menus effacés ne reviennent pas sur l'appareil, et rien ne s'affiche. */
    @Test
    fun aPurgeDuringTheRequestIsNotUndone() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            service.gate = gate
            val state = loaded()
            val sending = launch { state.block(state.calendar()) }
            while (service.calls.isEmpty()) yield()
            preferences().edit().clear().commit()
            gate.complete(Unit)
            sending.join()
            assertNull(preferences().getString(gateway.account.toString(), null))
            assertNull(state.moderationOutcome)
            assertFalse(state.busy)
        }

    /** Feuille fermée avant la réponse : l'écran dit l'issue. */
    @Test
    fun aMemberOutcomeGoesToTheScreenOnceTheDialogIsClosed() =
        runBlocking {
            service.failure = ContentReportErrorKind.Offline
            val state = loaded()
            state.dialog = null
            state.block(MenuModerationTarget.member("leo", "Léo"))
            assertNull(state.memberOutcome)
            assertEquals(
                ModerationOutcome.Failed(ContentReportErrorKind.Offline, block = true),
                state.moderationOutcome,
            )
        }

    /** Bloquer retire le calendrier choisi entre-temps : la feuille garde le sien, pas celui de l'écran (#369). */
    @Test
    fun blockingKeepsTheCalendarOfTheOpenSheet() =
        runBlocking {
            gateway.answers["sharing"] =
                json("""{"members":[{"user_id":"camille","role":"editor","name":"Camille"}]}""")
            val state = loaded()
            state.choose("mine")
            state.show("share")
            state.choose("shared")
            state.block(MenuModerationTarget.member("camille", "Camille"))
            assertEquals("share", state.dialog)
            assertEquals("mine", state.dialogCalendar)
            assertEquals("mine", state.selectedId)
            assertTrue(state.members.isEmpty())
            assertEquals(ModerationOutcome.Blocked("Camille"), state.memberOutcome)
            assertNull(state.moderationOutcome)
        }

    /** La feuille reste ouverte, le membre bloqué en disparaît et l'issue s'y lit. */
    @Test
    fun aMemberIsBlockedFromTheSharingDialog() {
        gateway.answers["sharing"] =
            json(
                """{"members":[{"user_id":"camille","role":"editor","name":"Camille"},
                {"user_id":"leo","role":"viewer","name":"Léo"}]}""",
            )
        val state = loaded()
        state.choose("mine")
        runBlocking { state.show("share") }
        rule.setContent { MenuDialogs(state, LocalDate.of(2026, 12, 21)) {} }
        rule.onNodeWithContentDescription("Plus d’actions pour Camille").performClick()
        rule.onNodeWithText("Bloquer Camille").performClick()
        rule.onNodeWithText("Bloquer").performClick()
        rule.waitUntil(5_000) { state.memberOutcome != null && !state.busy }
        rule.waitForIdle()
        assertEquals(listOf("block:camille"), service.calls)
        assertEquals("share", state.dialog)
        assertNull(state.moderationOutcome)
        rule.onNodeWithTag(TAG_MODERATION_OUTCOME).assertExists()
        rule.onNodeWithText("Vous avez bloqué Camille.").assertExists()
        rule.onNodeWithText("Camille · Éditeur").assertDoesNotExist()
        rule.onNodeWithText("Léo · Lecteur").assertExists()
    }
}
