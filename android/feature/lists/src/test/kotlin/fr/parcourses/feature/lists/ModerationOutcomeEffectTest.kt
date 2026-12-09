package fr.parcourses.feature.lists

import android.content.Context
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Confirmation d'un signalement (#173) : acquittée aussitôt, elle reste pourtant à l'écran (relecture de la PR #177).
@RunWith(AndroidJUnit4::class)
class ModerationOutcomeEffectTest {
    @get:Rule
    val rule = createComposeRule()

    private val reported =
        ApplicationProvider.getApplicationContext<Context>().getString(R.string.mod_reported)

    @Test
    fun theMessageStaysOnScreenOnceAcknowledged() {
        var notice by mutableStateOf<ModerationOutcome?>(ModerationOutcome.Reported)
        var acknowledged = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ParcoursesTheme {
                val host = remember { SnackbarHostState() }
                SnackbarHost(host)
                ModerationOutcomeEffect(host, notice) {
                    acknowledged++
                    notice = null
                }
            }
        }

        rule.mainClock.advanceTimeBy(SHOWN_FOR)

        // Acquittée une seule fois (une rotation ne la remontre pas), et toujours lisible une seconde plus tard.
        assertNull(notice)
        assertEquals(1, acknowledged)
        rule.onNodeWithText(reported).assertIsDisplayed()
    }

    private companion object {
        const val SHOWN_FOR = 1_000L
    }
}
