package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** « Changer de compte » pendant l'approbation d'une connexion (#340) : décision sans réponse, et boutons en attente. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PairingAccountSwitchTest {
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
    private var switches = 0
    private var closes = 0
    private var rotations by mutableIntStateOf(0)
    private val state = PairingState(PairingSecret(null, "7K3M9QXZ"), server)

    @Before
    fun setUp() {
        rule.setContent {
            // Une rotation recompose le dialogue avec le même état ; ses demandes en cours sont annulées.
            key(rotations) { PairingDialog(state, "moi@exemple.fr", PairingActions({}, { switches++ }, { closes++ })) }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
    }

    private val actions get() = server.pairingRequests.map { it.getValue("action").jsonPrimitive.content }

    private fun switchButton() = rule.onNodeWithText("Changer de compte")

    private fun switchAccount() {
        switchButton().performScrollTo().performClick()
        rule.waitForIdle()
    }

    /** La décision part, sa réponse se perd ; [statuses] : ce que le serveur dira ensuite de la demande. */
    private fun loseTheAnswer(
        button: String = "pairingApprove",
        vararg statuses: String?,
    ) {
        server.pairingDecision = null
        rule.onNodeWithTag(button).performClick()
        rule.waitForIdle()
        server.pairingStatuses = statuses.toList()
    }

    private fun rotate() {
        rule.runOnIdle { rotations++ }
        rule.waitForIdle()
    }

    private fun assertStays(result: String) {
        rule.onNodeWithTag("pairingResult").assertTextEquals(result)
        assertEquals(0, switches)
        assertEquals("rien n'est rendu", 0, actions.count { it == "release" })
    }

    @Test
    fun aRecordedApprovalIsShownInsteadOfSwitching() {
        loseTheAnswer(statuses = arrayOf("""{"state":"approved"}""", """{"state":"delivered"}"""))
        switchAccount()
        assertStays("Claude est connecté.")
    }

    @Test
    fun aRecordedRefusalIsShownInsteadOfSwitching() {
        loseTheAnswer("pairingDeny", """{"state":"denied"}""")
        switchAccount()
        assertStays("Connexion refusée.")
    }

    /** La décision n'est jamais arrivée : la demande est rendue, le compte change. */
    @Test
    fun anUnrecordedDecisionLetsTheAccountSwitch() {
        loseTheAnswer(statuses = arrayOf("""{"state":"claimed"}"""))
        switchAccount()
        assertEquals(1, switches)
        assertEquals(listOf("status", "release"), actions.takeLast(2))
    }

    /** Le doute ne se lève pas : l'app le dit et reste, puis un nouvel essai suffit. */
    @Test
    fun anUnknownDecisionKeepsTheAccountAndSaysSo() {
        loseTheAnswer(statuses = arrayOf(null, """{"state":"deciding"}""", """{"state":"claimed"}"""))
        switchAccount()
        rule.onNodeWithTag("pairingSwitchMessage").assertTextEquals(
            "Votre réponse a peut-être déjà été enregistrée avec ce compte. Vérifiez la connexion, puis réessayez.",
        )
        assertEquals(0, switches)
        rule.onNodeWithTag("pairingApprove").assertIsEnabled()

        switchAccount()
        rule.onNodeWithTag("pairingSwitchMessage").assertTextEquals(PairingState.text("in_progress"))
        assertEquals(0, switches)

        switchAccount()
        assertEquals(1, switches)
    }

    @Test
    fun anExpiredRequestSaysTheApprovalMayHaveBeenRecorded() {
        loseTheAnswer(statuses = arrayOf("""{"error":"not_found"}"""))
        switchAccount()
        assertStays(
            "Cette demande n’est plus valable, mais votre accord a peut-être été enregistré avec ce compte. " +
                "Vérifiez dans Claude que Parcourses est connecté ; sinon, recommencez.",
        )
    }

    /** Aucun accord n'est parti : rien à vérifier chez l'agent. */
    @Test
    fun anExpiredRefusalIsOnlyGone() {
        loseTheAnswer("pairingDeny", """{"error":"not_found"}""")
        switchAccount()
        assertStays(PairingState.GONE)
    }

    @Test
    fun aFailedConnectionSaysSo() {
        loseTheAnswer(statuses = arrayOf("""{"state":"failed"}"""))
        switchAccount()
        assertStays("La connexion n’a pas abouti. Relancez-la depuis votre agent.")
    }

    /** Annulée depuis l'ordinateur, ce qui n'est possible qu'avant toute décision : aucun accord à vérifier. */
    @Test
    fun aRequestCancelledByTheAgentPageIsOnlyGone() {
        loseTheAnswer(statuses = arrayOf("""{"state":"cancelled"}"""))
        switchAccount()
        assertStays(PairingState.GONE)
    }

    /** Rotation pendant l'envoi : la réponse n'est pas lue, donc la décision est relue avant de changer. */
    @Test
    fun aDecisionInterruptedByARotationIsReadAgain() {
        server.pairingGates["decide"] = CompletableDeferred()
        rule.onNodeWithTag("pairingApprove").performClick()
        rotate()
        switchAccount()
        assertStays("Claude est connecté.")
    }

    /** Rotation pendant la remise : les boutons reviennent, et le doute déjà levé ne revient pas. */
    @Test
    fun aSwitchInterruptedByARotationCanBeTriedAgain() {
        loseTheAnswer(statuses = arrayOf("""{"state":"claimed"}""", """{"error":"not_found"}"""))
        server.pairingGates["release"] = CompletableDeferred()
        switchAccount()
        rotate()
        assertEquals(0, switches)
        rule.onNodeWithTag("pairingApprove").assertIsEnabled()

        server.pairingGates.clear()
        switchAccount()
        assertEquals(1, switches)
    }

    /** Fermé pendant la relecture : la demande est quand même rendue, et sa réponse tardive ne change rien. */
    @Test
    fun closingWhileSwitchingStillReleasesTheRequest() {
        loseTheAnswer(statuses = arrayOf("""{"state":"claimed"}"""))
        val gate = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        server.pairingGates["status"] = gate
        server.pairingGates["release"] = release
        switchAccount()
        Espresso.pressBack()
        rule.waitForIdle()
        gate.complete(Unit)
        rule.waitForIdle()
        assertEquals(0, closes)
        release.complete(Unit)
        rule.waitForIdle()
        assertEquals("release", actions.last())
        assertEquals(1, closes)
        assertEquals(0, switches)
    }

    /** Une réponse claire du serveur ne laisse aucun doute : pas de relecture. */
    @Test
    fun aRefusedDecisionLeavesNoDoubt() {
        server.pairingError = "rate_limited"
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitForIdle()
        server.pairingError = null
        switchAccount()
        assertEquals(1, switches)
        assertEquals(0, actions.count { it == "status" })
    }

    @Test
    fun theButtonsWaitWhileTheRequestIsReleased() {
        val gate = CompletableDeferred<Unit>()
        server.pairingGates["release"] = gate
        switchAccount()
        rule.onNodeWithTag("pairingApprove").assertIsNotEnabled()
        rule.onNodeWithTag("pairingDeny").assertIsNotEnabled()
        switchButton().assertIsNotEnabled()
        assertEquals(0, switches)

        gate.complete(Unit)
        rule.waitForIdle()
        assertEquals(1, switches)
        assertEquals(0, actions.count { it == "status" || it == "decide" })
    }

    /** Décision en cours d'envoi : changer de compte la ferait disparaître sans la montrer. */
    @Test
    fun theAccountCannotSwitchWhileADecisionIsSent() {
        val gate = CompletableDeferred<Unit>()
        server.pairingGates["decide"] = gate
        rule.onNodeWithTag("pairingApprove").performClick()
        rule.waitForIdle()
        switchButton().assertIsNotEnabled()

        gate.complete(Unit)
        rule.waitForIdle()
        assertStays("Claude est connecté.")
    }
}
