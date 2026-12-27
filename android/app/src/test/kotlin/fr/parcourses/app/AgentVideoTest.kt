package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Pas à pas et vidéo des pages d'agent (#385). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AgentVideoTest {
    @get:Rule
    val rule = createComposeRule()

    private var opened = 0

    private fun page(
        client: AgentClient,
        status: AgentVideoStatus = AgentVideoStatus.Available,
    ) = rule.setContent {
        ParcoursesTheme { AgentStepsScreen(client, "https://mcp.exemple.test/menus", {}, {}, status) { opened++ } }
    }

    @Test
    fun claudeOffersItsVideoAndEveryStep() {
        page(AgentClient.Claude)
        rule
            .onNodeWithTag(TAG_AGENTS_VIDEO)
            .assertContentDescriptionEquals(
                "Voir comment ça marche, vidéo de 53 secondes, sans son. Le pas à pas écrit dit la même chose.",
            ).assertHasClickAction()
            .performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("agentsStep.4").performScrollTo().assertContentDescriptionEquals(
            "Étape 4 sur 6 : Touchez « Ouvrir dans Parcourses ». Sur un ordinateur : scannez le QR code, ou " +
                "saisissez le code dans « Approuver une connexion ».",
        )
        rule.onNodeWithTag("agentsStep.7").assertExists()
    }

    /** Grok : le pas à pas seulement. */
    @Test
    fun grokHasNoVideo() {
        page(AgentClient.Grok)
        rule.onNodeWithTag(TAG_AGENTS_VIDEO).assertDoesNotExist()
        rule.onNodeWithTag("agentsStep.7").assertExists()
    }

    @Test
    fun anotherAgentIsUnchanged() {
        page(AgentClient.Other)
        rule.onNodeWithTag(TAG_AGENTS_VIDEO).assertDoesNotExist()
        rule.onNodeWithTag("agentsStep.1").assertDoesNotExist()
    }

    @Test
    fun offlineTheVideoIsOnlyAnnounced() {
        page(AgentClient.ChatGPT, AgentVideoStatus.Offline)
        rule
            .onNodeWithTag(TAG_AGENTS_VIDEO)
            .assertContentDescriptionEquals("Vidéo indisponible hors connexion. Suivez le pas à pas ci-dessous.")
            .assertHasNoClickAction()
        rule.onNodeWithTag("agentsStep.8").assertExists()
    }

    @Test
    fun aFailedVideoIsSaidAndCanBeRetried() {
        page(AgentClient.Claude, AgentVideoStatus.Failed)
        rule
            .onNodeWithTag(TAG_AGENTS_VIDEO)
            .assertContentDescriptionEquals("La vidéo n’a pas pu s’ouvrir. Suivez le pas à pas ci-dessous.")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
            .performClick()
        assertEquals(1, opened)
    }

    private fun player(
        onFailed: () -> Unit,
        content: @Composable (ready: () -> Unit, failed: () -> Unit) -> Unit,
    ) = rule.setContent {
        ParcoursesTheme {
            AgentVideoScreen(
                AgentClient.Claude,
                AgentClient.Claude.guide.video!!,
                {},
                onFailed,
            ) { _, _, ready, failed ->
                content(ready, failed)
            }
        }
    }

    /** Serveur muet : pas d'écran noir sans fin. */
    @Test
    fun aVideoThatNeverComesFails() {
        var failures = 0
        rule.mainClock.autoAdvance = false
        player({ failures++ }) { _, _ -> }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS - 1_000)
        assertEquals(0, failures)
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(1, failures)
    }

    @Test
    fun aReadyVideoStays() {
        var failures = 0
        rule.mainClock.autoAdvance = false
        player({ failures++ }) { ready, _ -> SideEffect(ready) }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS * 2)
        assertEquals(0, failures)
    }
}
