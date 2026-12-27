package fr.parcourses.app

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Attente de la vidéo (#385), en temps virtuel. */
@OptIn(ExperimentalCoroutinesApi::class)
class AgentVideoWaitTest {
    @Test
    fun theWaitStopsInTheBackgroundAndStartsAgain() =
        runTest {
            var timeouts = 0
            val states = MutableStateFlow(Lifecycle.State.RESUMED)
            val wait = launch { waitForVideo(states) { timeouts++ } }
            advanceTimeBy(VIDEO_WAIT_MS - 1_000)
            states.value = Lifecycle.State.CREATED
            advanceTimeBy(VIDEO_WAIT_MS * 2)
            assertEquals("en arrière-plan", 0, timeouts)
            states.value = Lifecycle.State.RESUMED
            advanceTimeBy(VIDEO_WAIT_MS - 1_000)
            assertEquals("au retour, reprise du début", 0, timeouts)
            advanceTimeBy(2_000)
            assertEquals("serveur muet", 1, timeouts)
            wait.cancel()
        }

    /** Une fenêtre par-dessus, sans quitter l'écran : l'attente continue. */
    @Test
    fun aPauseDoesNotRestartTheWait() =
        runTest {
            var timeouts = 0
            val states = MutableStateFlow(Lifecycle.State.RESUMED)
            val wait = launch { waitForVideo(states) { timeouts++ } }
            advanceTimeBy(VIDEO_WAIT_MS - 1_000)
            states.value = Lifecycle.State.STARTED
            advanceTimeBy(2_000)
            assertEquals(1, timeouts)
            wait.cancel()
        }
}
