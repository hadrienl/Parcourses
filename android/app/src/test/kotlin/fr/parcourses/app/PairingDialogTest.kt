package fr.parcourses.app

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
