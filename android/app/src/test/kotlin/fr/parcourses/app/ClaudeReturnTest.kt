package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** « Ajouter à Claude » (#407) : compte à utiliser, puis aide au retour du navigateur sans connexion. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ClaudeReturnTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private val server = MenusServer()
    private val owner =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
    private var connected by mutableStateOf(true)
    private var pairing by mutableStateOf(false)

    private fun answer(vararg names: String) {
        val grants = names.joinToString { """{"client_id":"$it","client_name":"$it","kind":"oauth"}""" }
        server.answers["agent_grants"] = Json.parseToJsonElement("""{"grants":[$grants]}""").jsonObject
    }

    private fun show() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val menus = MenusState(server, app.getSharedPreferences("claude", Context.MODE_PRIVATE), {})
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        restoration.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ParcoursesTheme {
                    val claude = rememberClaudeReturn(menus, connected, pairing)
                    AgentStepsScreen(AgentClient.Claude, "https://mcp.exemple.test/menus", {}, {}, claude = claude)
                }
            }
        }
    }

    private fun open() = rule.onNodeWithTag(TAG_AGENTS_CLAUDE_OPEN).performScrollTo().performClick()

    private fun move(state: Lifecycle.State) {
        rule.runOnUiThread { owner.lifecycle.currentState = state }
        rule.waitForIdle()
    }

    private fun comeBack() {
        move(Lifecycle.State.CREATED)
        move(Lifecycle.State.RESUMED)
    }

    private fun reads() = server.requests.count { it.first == "agent_grants" }

    private fun awaitRead() {
        rule.waitUntil(5_000) { reads() > 0 }
        rule.waitForIdle()
    }

    private fun awaitHelp() =
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag(TAG_AGENTS_UNCONNECTED).fetchSemanticsNodes().isNotEmpty()
        }

    private fun assertNoHelp() = rule.onNodeWithTag(TAG_AGENTS_UNCONNECTED).assertDoesNotExist()

    @Test
    fun theHelpFollowsAReturnWithoutConnection() {
        answer("ChatGPT")
        show()
        val account = AgentClient.Claude.guide.account!!
        rule.onNodeWithTag(TAG_AGENTS_ACCOUNT_NOTICE).assertTextContains(account.title)
        // Un simple passage par une autre app ne dit rien.
        comeBack()
        assertNoHelp()
        assertEquals(0, reads())
        open()
        assertNoHelp()
        comeBack()
        awaitHelp()
        rule.onNodeWithTag(TAG_AGENTS_UNCONNECTED).assertTextContains(
            AgentClient.Claude.guide.unconnected!!
                .text,
        )
        rule.onNodeWithTag(TAG_AGENTS_ACCOUNT_NOTICE).assertExists()
        // Nouvel essai : l'aide s'efface aussitôt.
        open()
        rule.waitForIdle()
        assertNoHelp()
    }

    @Test
    fun aConnectedClaudeNeedsNoHelp() {
        answer("ChatGPT", "Claude")
        show()
        open()
        comeBack()
        awaitRead()
        assertNoHelp()
    }

    /** Demande arrivée entre-temps, acceptée ou refusée : le compte Claude convient. */
    @Test
    fun anApprovalRequestNeedsNoHelp() {
        answer()
        show()
        open()
        move(Lifecycle.State.CREATED)
        pairing = true
        move(Lifecycle.State.RESUMED)
        pairing = false
        rule.waitForIdle()
        comeBack()
        assertNoHelp()
    }

    /** Demande arrivée pendant la lecture des agents. */
    @Test
    fun aRequestDuringTheReadingNeedsNoHelp() {
        answer()
        val gate = CompletableDeferred<Unit>()
        server.gates["agent_grants"] = gate
        show()
        open()
        comeBack()
        rule.waitUntil(5_000) { reads() > 0 }
        pairing = true
        rule.waitForIdle()
        gate.complete(Unit)
        pairing = false
        rule.waitForIdle()
        assertNoHelp()
    }

    @Test
    fun anUnreadableListSaysNothing() {
        server.offlineActions += "agent_grants"
        show()
        open()
        comeBack()
        awaitRead()
        assertNoHelp()
    }

    /** Premier retour trop tôt, puis connexion finie dans le navigateur : l'aide s'efface au retour suivant. */
    @Test
    fun aConnectionFinishedLaterClearsTheHelp() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        answer("Claude")
        comeBack()
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag(TAG_AGENTS_UNCONNECTED).fetchSemanticsNodes().isEmpty()
        }
        assertEquals(2, reads())
        // Essai fini : plus rien à relire.
        comeBack()
        assertEquals(2, reads())
    }

    /** Hors connexion au premier retour : l'aide vient au suivant. */
    @Test
    fun aFailedReadingIsTriedAgainOnTheNextReturn() {
        server.offlineActions += "agent_grants"
        show()
        open()
        comeBack()
        awaitRead()
        assertNoHelp()
        server.offlineActions.clear()
        answer()
        comeBack()
        awaitHelp()
    }

    /** Second retour pendant la première lecture : les agents sont relus. */
    @Test
    fun aReturnDuringTheReadingReadsAgain() {
        answer("Claude")
        val gate = CompletableDeferred<Unit>()
        server.gates["agent_grants"] = gate
        show()
        open()
        comeBack()
        rule.waitUntil(5_000) { reads() == 1 }
        comeBack()
        rule.waitUntil(5_000) { reads() == 2 }
        gate.complete(Unit)
        rule.waitForIdle()
        assertNoHelp()
    }

    /** Liste déjà lue, puis réseau coupé : l'ancienne liste ne sert pas à conclure. */
    @Test
    fun aFailureAfterAReadingClearsTheHelp() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        server.offlineActions += "agent_grants"
        comeBack()
        rule.waitUntil(5_000) { reads() == 2 }
        rule.waitForIdle()
        assertNoHelp()
    }

    @Test
    fun aRequestClearsTheHelp() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        pairing = true
        rule.waitForIdle()
        assertNoHelp()
    }

    private fun scrollBy(distance: Dp) {
        rule.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) {
            it(0f, with(rule.density) { distance.toPx() })
        }
        rule.waitForIdle()
    }

    private fun helpBounds() = rule.onNodeWithTag(TAG_AGENTS_UNCONNECTED).getUnclippedBoundsInRoot()

    private fun barBottom() = rule.onNodeWithTag(TAG_ACCOUNT_BACK).getUnclippedBoundsInRoot().bottom

    private fun screenBottom() =
        rule
            .onAllNodes(isRoot())
            .onFirst()
            .getUnclippedBoundsInRoot()
            .bottom

    /** Second essai, le bouton juste sous la barre du haut, comme après un défilement à la main. */
    private fun tryAgainFromBelow() {
        rule.onNodeWithTag("$TAG_AGENTS_STEP.${AgentClient.Claude.guide.steps.size}").performScrollTo()
        rule.onNodeWithTag(TAG_AGENTS_CLAUDE_OPEN).performScrollTo()
        scrollBy(-72.dp)
        rule.onNodeWithTag(TAG_AGENTS_CLAUDE_OPEN).performClick()
        comeBack()
        awaitHelp()
        rule.waitForIdle()
    }

    /** L'aide s'insère au-dessus du bouton, et doit se voir à chaque nouvel essai (#418). */
    @Test
    @Config(qualifiers = "w411dp-h891dp", fontScale = 1.5f)
    fun theHelpIsBroughtIntoViewOnEveryAttempt() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        tryAgainFromBelow()
        val help = helpBounds()
        assertTrue("aide à ${help.top}, barre jusqu'à ${barBottom()}", help.top >= barBottom())
        assertTrue("aide jusqu'à ${help.bottom}, écran jusqu'à ${screenBottom()}", help.bottom <= screenBottom())
    }

    /** Plus haute que la place entre les barres (téléphone couché, très grand texte), l'aide montre son début. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE) // Vraies largeurs de texte : sans elles, rien ne passe à la ligne.
    @Config(qualifiers = "w640dp-h240dp", fontScale = 2f)
    fun aHelpTallerThanTheScreenShowsItsBeginning() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        tryAgainFromBelow()
        val help = helpBounds()
        assertTrue("aide de ${help.top} à ${help.bottom}", help.bottom - help.top > screenBottom() - barBottom())
        assertTrue("aide à ${help.top}, barre jusqu'à ${barBottom()}", help.top >= barBottom())
        assertTrue("aide à ${help.top}, écran jusqu'à ${screenBottom()}", help.top < screenBottom() - 48.dp)
    }

    /** Aide déjà vue, puis page défilée : une rotation ne ramène pas à l'aide. */
    @Test
    @Config(qualifiers = "w411dp-h891dp", fontScale = 1.5f)
    fun aRecreationKeepsThePlaceInThePage() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        rule.waitForIdle()
        rule.onNodeWithTag("$TAG_AGENTS_STEP.${AgentClient.Claude.guide.steps.size}").performScrollTo()
        rule.waitForIdle()
        val before = helpBounds().top
        assertTrue("aide à $before", before < 0.dp)
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        assertEquals(before.value, helpBounds().top.value, 1f)
    }

    /** App fermée par Android pendant que le navigateur est devant. */
    @Test
    fun theReturnSurvivesARecreation() {
        answer()
        show()
        open()
        move(Lifecycle.State.CREATED)
        restoration.emulateSavedInstanceStateRestore()
        move(Lifecycle.State.RESUMED)
        awaitHelp()
    }

    @Test
    fun withoutAnAccountNothingIsReadOrSaid() {
        connected = false
        answer()
        show()
        open()
        comeBack()
        assertNoHelp()
        assertTrue(reads() == 0)
    }

    /** Aide affichée puis jeton choisi : elle ne revient pas avec la page. */
    @Test
    fun choosingATokenClearsTheHelp() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        rule.onNodeWithTag(TAG_AGENTS_CREATE_TOKEN).performScrollTo().performClick()
        rule.waitForIdle()
        assertNoHelp()
    }

    @Test
    @Config(fontScale = 2f)
    fun theHelpPassesTheAccessibilityAuditAtTheLargestFont() {
        answer()
        show()
        open()
        comeBack()
        awaitHelp()
        rule.auditAccessibility()
    }
}
