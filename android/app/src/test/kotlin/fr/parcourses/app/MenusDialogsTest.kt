package fr.parcourses.app

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Texte exact d'iOS (`AgentFavoritesText.note`). */
private const val FAVORITES_NOTE =
    "Dans tous les cas, l’agent pourra lire toutes vos recettes favorites, sans les modifier."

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
        rule.onNodeWithText("Connecter un agent").assertExists()
        for (client in AgentClient.entries) rule.onNodeWithTag(client.testTag).assertExists()
        rule.onNodeWithText("Révoquer").assertDoesNotExist()
        rule.onNodeWithText("Aucun agent connecté pour l’instant.").assertDoesNotExist()
        gate.complete(Unit)
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Révoquer").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Aucun agent connecté : la feuille le dit, une fois la liste lue (#158, lot 1). */
    @Test
    fun noConnectedAgentIsSaidOnceRead() {
        server.answers["agent_grants"] = buildJsonObject { putJsonArray("grants") {} }
        val state = state()
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Aucun agent connecté pour l’instant.").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun personalTokenDefaultsToReadOnlyAndNinetyDays() {
        server.snapshotCalendars = listOf(Triple("c1", "Maison", null))
        val state = state()
        runBlocking { state.reload() }
        server.answers["token_create"] = buildJsonObject { put("token", "pcs_" + "a".repeat(43)) }
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        rule.onNodeWithTag(AgentClient.Other.testTag).performScrollTo().performClick()
        rule.onNodeWithTag("agentsCreateToken").performScrollTo().performClick()
        // Annoncé, sans case (#320).
        rule.onNodeWithTag(TAG_AGENTS_FAVORITES_NOTE).performScrollTo().assertTextEquals(FAVORITES_NOTE)
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "token_create" } }
        val args = sent("token_create")
        assertEquals("90", args.text("days"))
        assertEquals(false, args.rows("calendars").single().flag("writable"))
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Copier le jeton").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Authorization: Bearer pcs_" + "a".repeat(43)).assertExists()
        rule.onNodeWithText("Copier l’en-tête").assertExists()
        rule.onNodeWithText("Copier le jeton").performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Copié").fetchSemanticsNodes().isNotEmpty() }
        val clip =
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSystemService(ClipboardManager::class.java)
                .primaryClip
        assertEquals("pcs_" + "a".repeat(43), clip?.getItemAt(0)?.text.toString())
        assertEquals(true, clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE"))
        rule.onNodeWithText("Retour").performClick()
        rule.onNodeWithTag("agentsCreateToken").performScrollTo().performClick()
        rule.onNodeWithText("Copier le jeton").assertDoesNotExist()
    }

    /** Grok (#313) : la marche à suivre et l'adresse, copiée avec une confirmation ; « Retour » ramène à la liste. */
    @Test
    fun theGrokAddressIsShownAndCopied() {
        val state = state()
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        rule.onNodeWithText("Codex").assertDoesNotExist()
        rule.onNodeWithTag(AgentClient.Grok.testTag).performClick()
        rule.onNodeWithText("grok.com/connectors", substring = true).assertExists()
        rule.onNodeWithTag(TAG_AGENTS_ENDPOINT).assertTextContains("https://mcp.exemple.test/menus")
        rule.onNodeWithTag(TAG_AGENTS_COPIED).assertDoesNotExist()
        rule.onNodeWithTag(TAG_AGENTS_ENDPOINT_COPY).performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(TAG_AGENTS_COPIED).fetchSemanticsNodes().isNotEmpty() }
        val clip =
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSystemService(ClipboardManager::class.java)
                .primaryClip
        assertEquals("https://mcp.exemple.test/menus", clip?.getItemAt(0)?.text.toString())
        rule.onNodeWithText("Retour").performClick()
        rule.onNodeWithText("Connecter un agent").assertExists()
        assertEquals("agents", state.dialog)
    }

    /** Agent connecté avant #313 sous le nom Codex : toujours affiché et révocable. */
    @Test
    fun anAlreadyConnectedCodexStaysListed() {
        server.answers["agent_grants"] =
            buildJsonObject {
                putJsonArray("grants") {
                    add(
                        buildJsonObject {
                            put("client_id", "pat:1")
                            put("client_name", "Codex")
                            put("kind", "token")
                            put("hint", "pcs_7Kf2…")
                        },
                    )
                }
            }
        val state = state()
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Codex").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Jeton pcs_7Kf2…").assertExists()
        rule.onNodeWithText("Révoquer").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "agent_revoke" } }
        assertEquals("pat:1", sent("agent_revoke").text("client_id"))
    }

    /** Claude : le lien pré-rempli s'ouvre ; Grok, ChatGPT et « Autre agent » montrent l'adresse à copier. */
    @Test
    fun claudeOpensItsLinkAndOthersShowTheAddress() {
        val state = state()
        rule.setContent { MenuDialogs(state, week) {} }
        runBlocking { state.show("agents") }
        rule.onNodeWithTag(AgentClient.Claude.testTag).performClick()
        rule.onNodeWithTag(TAG_AGENTS_CLAUDE_OPEN).performClick()
        val opened =
            shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(AgentConnection.claudeURL("https://mcp.exemple.test/menus"), opened.dataString)
        assertEquals(Intent.ACTION_VIEW, opened.selector?.action)
        assertEquals("https://example.invalid", opened.selector?.dataString)
        for (client in listOf(AgentClient.Grok, AgentClient.ChatGPT, AgentClient.Other)) {
            state.agentClient = client
            rule.onNodeWithTag(TAG_AGENTS_ENDPOINT).assertTextContains("https://mcp.exemple.test/menus")
            rule.onNodeWithTag(TAG_AGENTS_ENDPOINT_COPY).assertExists()
        }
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

/** Approbation d'une connexion (#158, lot 2) : lecture seule précochée, confirmation exigée. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PairingDialogTest {
    @get:Rule
    val rule = createComposeRule()

    private val server =
        MenusServer().apply {
            answers["calendars_list"] =
                buildJsonObject {
                    putJsonArray("calendars") {
                        add(
                            buildJsonObject {
                                put("id", "c1")
                                put("name", "Maison")
                                put("role", "owner")
                            },
                        )
                    }
                }
        }

    @Test
    fun approvalNeedsTheConfirmation() {
        val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
        rule.setContent { PairingDialog(state, "moi@exemple.fr", PairingActions({}, {}, {})) }
        rule.waitForIdle()
        rule.onNodeWithText("Claude demande un accès").assertExists()
        // Annoncé, sans case (#320).
        rule.onNodeWithTag(TAG_AGENTS_FAVORITES_NOTE).performScrollTo().assertTextEquals(FAVORITES_NOTE)
        rule.onNodeWithTag("pairingApprove").assertIsNotEnabled()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        rule.onNodeWithTag("pairingApprove").assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("pairingResult").assertExists()
        val decision = server.pairingRequests.last { it.getValue("action").jsonPrimitive.content == "decide" }
        assertEquals("approve", decision.getValue("decision").jsonPrimitive.content)
        assertEquals(
            """[{"id":"c1","writable":false}]""",
            decision.getValue("calendars").toString(),
        )
    }

    /** Accord accepté dont la réponse s'est perdue : un refus envoyé ensuite montre l'accord, seul enregistré. */
    @Test
    fun theServerDecisionIsShownAfterALostResponse() =
        runBlocking {
            val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
            state.claim()
            server.pairingDecision = null
            state.decide(approve = true)
            assertEquals(PairingPhase.Ready, state.phase)
            server.pairingDecision = "approved"
            state.decide(approve = false)
            assertEquals(PairingPhase.Approved, state.phase)
        }

    @Test
    fun anUnknownDecisionIsNeverShownAsDone() =
        runBlocking {
            val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
            state.claim()
            server.pairingDecision = "autre"
            state.decide(approve = true)
            assertEquals(PairingPhase.Ready, state.phase)
            assertEquals(PairingState.text(""), state.message)
        }

    @Test
    fun withoutASessionTheDialogOffersToSignIn() =
        runBlocking {
            server.pairingSignedOut = true
            val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
            state.claim()
            assertEquals(PairingPhase.NeedsAccount, state.phase)
        }

    /** Rotation : le dialogue recomposé avec le même état ne reprend pas la demande déjà décidée. */
    @Test
    fun aDecidedRequestIsNotClaimedAgain() {
        val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
        runBlocking {
            state.claim()
            state.decide(approve = true)
        }
        val before = server.pairingRequests.toList()
        rule.setContent { PairingDialog(state, "moi@exemple.fr", PairingActions({}, {}, {})) }
        rule.waitForIdle()
        rule.onNodeWithTag("pairingResult").assertExists()
        // Seule la remise du retour est lue (#335).
        val since = server.pairingRequests.drop(before.size).map { it.getValue("action").jsonPrimitive.content }
        assertEquals(setOf("status"), since.toSet())
    }

    private suspend fun approved(): PairingState =
        PairingState(PairingSecret(null, "7K3M9QXZ"), server).apply {
            claim()
            decide(approve = true)
        }

    /** « Connecté » seulement quand la page de l'agent a reçu son retour (#335). */
    @Test
    fun theAgentIsConnectedOnlyOnceTheReturnIsDelivered() =
        runBlocking {
            server.pairingStatuses =
                listOf(
                    """{"state":"approved"}""",
                    null,
                    """{"error":"rate_limited"}""",
                    """{"state":"delivered"}""",
                )
            val state = approved()
            assertEquals(PairingDelivery.Waiting, state.delivery)
            assertTrue(state.approvedText.startsWith("Accord enregistré"))
            state.followDelivery(intervalMs = 0)
            assertEquals("Claude est connecté.", state.approvedText)
        }

    /** Remise pas confirmée : ni « connecté », ni « échec ». */
    @Test
    fun aReturnNotSeenIsNeitherConnectedNorFailed() =
        runBlocking {
            server.pairingStatuses = listOf("""{"error":"not_found"}""")
            val lost = approved().apply { followDelivery(intervalMs = 0) }
            assertEquals(
                "Accord enregistré, mais Parcourses n’a pas pu confirmer la connexion. Vérifiez dans Claude que " +
                    "Parcourses est connecté ; sinon, recommencez.",
                lost.approvedText,
            )
            // Serveur d'avant cette lecture : l'accord est enregistré, rien de plus.
            server.pairingStatuses = listOf("""{"error":"invalid_request"}""")
            assertEquals(PairingDelivery.Waiting, approved().apply { followDelivery(intervalMs = 0) }.delivery)
            // Échéance passée, toujours sans « remis ».
            server.pairingStatuses = listOf("""{"state":"approved"}""")
            server.pairingExpiresIn = 0
            assertEquals(PairingDelivery.Unconfirmed, approved().apply { followDelivery(intervalMs = 0) }.delivery)
        }

    @Test
    fun aDeniedRequestHasNothingToFollow() =
        runBlocking {
            server.pairingDecision = "denied"
            val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
            state.claim()
            state.decide(approve = false)
            state.followDelivery(intervalMs = 0)
            assertTrue(server.pairingRequests.none { it.getValue("action").jsonPrimitive.content == "status" })
        }

    @Test
    fun onlyASingleCalendarIsPreselected() {
        assertEquals(mapOf("a" to false), PairingState.initialRights(emptyMap(), listOf("a")))
        assertEquals(emptyMap<String, Boolean>(), PairingState.initialRights(emptyMap(), listOf("a", "b")))
        assertEquals(mapOf("b" to true), PairingState.initialRights(mapOf("b" to true, "x" to true), listOf("a", "b")))
    }
}
