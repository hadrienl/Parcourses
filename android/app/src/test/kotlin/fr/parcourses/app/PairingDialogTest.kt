package fr.parcourses.app

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.feature.lists.AGENT_REQUEST
import fr.parcourses.feature.lists.TAG_AGENT_REQUEST_COPIED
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

    /** #385 : connecté avec l'écriture, la demande à faire et le chemin des menus ; l'écriture reste éteinte au départ. */
    @Test
    fun aConnectedAgentThatWritesIsToldWhatToAsk() {
        var menus = 0
        val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
        rule.setContent { PairingDialog(state, "moi@exemple.fr", PairingActions({}, {}, {}, showMenus = { menus++ })) }
        rule.waitForIdle()
        rule.onNodeWithTag("pairingWrite").performScrollTo().assertIsOff()
        rule.onNodeWithText("Nécessaire pour que l’agent ajoute des plats.", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("pairingWrite").performClick()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Claude est connecté.").assertExists()
        rule.onNodeWithTag("pairingCopyRequest").performScrollTo().performClick()
        rule.waitForIdle()
        val clipboard =
            ApplicationProvider.getApplicationContext<Application>().getSystemService(ClipboardManager::class.java)
        assertEquals(
            AGENT_REQUEST,
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        )
        rule.onNodeWithTag(TAG_AGENT_REQUEST_COPIED).assertTextEquals("Demande copiée")
        rule.onNodeWithText("Fermer").assertExists()
        rule.onNodeWithTag("pairingShowMenus").performClick()
        assertEquals(1, menus)
    }

    /** En lecture seule, la demande échouerait : elle n'est pas proposée. */
    @Test
    fun aReadingAgentIsNotGivenARequest() {
        val state = runBlocking { approved() }
        rule.setContent { PairingDialog(state, "moi@exemple.fr", PairingActions({}, {}, {})) }
        rule.waitForIdle()
        rule.onNodeWithText("Claude est connecté.").assertExists()
        rule.onNodeWithText("Claude peut lire vos menus, sans les modifier.").assertExists()
        rule.onNodeWithTag("pairingCopyRequest").assertDoesNotExist()
        rule.onNodeWithTag("pairingShowMenus").assertDoesNotExist()
    }

    /** Accord non confirmé : texte actuel, sans suite. */
    @Test
    fun anUnconfirmedAgentIsNotGivenARequest() {
        server.pairingStatuses = listOf("""{"error":"not_found"}""")
        val state =
            PairingState(PairingSecret(null, "7K3M9QXZ"), server).apply {
                runBlocking {
                    claim()
                    rights["c1"] = true
                    decide(approve = true)
                }
            }
        rule.setContent { PairingDialog(state, "moi@exemple.fr", PairingActions({}, {}, {})) }
        rule.waitForIdle()
        assertEquals(PairingDelivery.Unconfirmed, state.delivery)
        rule.onNodeWithTag("pairingCopyRequest").assertDoesNotExist()
        rule.onNodeWithTag("pairingShowMenus").assertDoesNotExist()
    }

    /** Deux accords différents, le premier sans réponse : rien n'est affirmé sur l'écriture. */
    @Test
    fun aDoubtAboutTheRightsSaysNothing() =
        runBlocking {
            val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)
            state.claim()
            server.pairingDecision = null
            state.rights["c1"] = true
            state.decide(approve = true)
            assertEquals(true, state.grantsWriting)
            server.pairingDecision = "approved"
            state.rights["c1"] = false
            state.decide(approve = true)
            assertEquals(PairingPhase.Approved, state.phase)
            assertEquals(null, state.grantsWriting)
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
