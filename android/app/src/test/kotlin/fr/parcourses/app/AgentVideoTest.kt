package fr.parcourses.app

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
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
        val seconds =
            AgentClient.Claude.guide.video!!
                .seconds
        rule
            .onNodeWithTag(TAG_AGENTS_VIDEO)
            .assertContentDescriptionEquals(
                "Voir comment ça marche, vidéo de $seconds secondes, sans paroles. Le pas à pas écrit dit la même chose.",
            ).assertHasClickAction()
            .performClick()
        assertEquals(1, opened)
        rule.onNodeWithTag("agentsStep.4").performScrollTo().assertContentDescriptionEquals(
            "Étape 4 sur 7 : Touchez « Ouvrir dans Parcourses ». Sur un ordinateur : scannez le QR code, ou " +
                "saisissez le code dans « Approuver une connexion ».",
        )
        rule.onNodeWithTag("agentsStep.7").assertExists()
    }

    /** Grok : le pas à pas seulement. */
    @Test
    fun grokHasNoVideo() {
        page(AgentClient.Grok)
        rule.onNodeWithTag(TAG_AGENTS_VIDEO).assertDoesNotExist()
        rule.onNodeWithTag("agentsStep.8").assertExists()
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
        rule.onNodeWithTag("agentsStep.9").assertExists()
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
        content: @Composable (ready: (Boolean) -> Unit, failed: () -> Unit) -> Unit,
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
        player({ failures++ }) { ready, _ -> SideEffect { ready(true) } }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS * 2)
        assertEquals(0, failures)
    }

    /** La musique de la vidéo ne se mêle pas à un autre son, et respecte le mode silencieux. */
    @Test
    fun theVideoStartsSilentOverAnotherSoundOrInSilentMode() {
        val audio = ApplicationProvider.getApplicationContext<Application>().getSystemService(AudioManager::class.java)
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        assertFalse(audio.startsSilent)
        shadowOf(audio).setIsMusicActive(true)
        assertTrue(audio.startsSilent)
        shadowOf(audio).setIsMusicActive(false)
        val alarm = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        shadowOf(audio).setActivePlaybackConfigurationsFor(listOf(alarm))
        assertTrue(audio.startsSilent)
        shadowOf(audio).setActivePlaybackConfigurationsFor(emptyList())
        assertFalse(audio.startsSilent)
        for (mode in listOf(AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT)) {
            audio.ringerMode = mode
            assertTrue(audio.startsSilent)
        }
    }

    /** Rechargée au retour d'arrière-plan : l'attente repart, un serveur muet finit par se dire. */
    @Test
    fun aVideoLostAfterBeingReadyWaitsAgain() {
        var failures = 0
        lateinit var ready: (Boolean) -> Unit
        rule.mainClock.autoAdvance = false
        player({ failures++ }) { set, _ -> SideEffect { ready = set } }
        rule.runOnIdle { ready(true) }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS * 2)
        assertEquals(0, failures)
        rule.runOnIdle { ready(false) }
        // L'horloge est arrêtée : laisse l'état changé atteindre la composition avant de compter.
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS + 1_000)
        assertEquals(1, failures)
    }

    /** Une autre app au premier plan : le délai ne court pas, et repart du début au retour. */
    @Test
    fun theWaitStopsInTheBackground() {
        var failures = 0
        val owner = TestLifecycleOwner(Lifecycle.State.RESUMED)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                AgentVideoScreen(
                    AgentClient.Claude,
                    AgentClient.Claude.guide.video!!,
                    {},
                    { failures++ },
                ) { _, _, _, _ -> }
            }
        }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS - 1_000)
        rule.runOnUiThread { owner.currentState = Lifecycle.State.CREATED }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS * 2)
        assertEquals(0, failures)
        rule.runOnUiThread { owner.currentState = Lifecycle.State.RESUMED }
        rule.mainClock.advanceTimeBy(VIDEO_WAIT_MS - 1_000)
        assertEquals(0, failures)
        rule.mainClock.advanceTimeBy(2_000)
        assertEquals(1, failures)
    }
}

/** Cycle de vie commandé par le test. */
private class TestLifecycleOwner(
    initial: Lifecycle.State,
) : LifecycleOwner {
    private val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = initial }
    override val lifecycle: Lifecycle get() = registry
    var currentState: Lifecycle.State by registry::currentState
}
