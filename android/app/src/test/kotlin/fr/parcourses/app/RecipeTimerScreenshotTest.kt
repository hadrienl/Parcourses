package fr.parcourses.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Boutons des minuteurs d'étape (#229) sur un téléphone étroit, police à 200 % : aucune lettre rognée. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h891dp-xxhdpi", application = Application::class)
class RecipeTimerScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun timerButtonsLarge() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        check(!context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        // Échéance lointaine : le temps affiché, borné par la durée, ne bouge pas.
        val timer = RecipeStepTimer(UUID(0, 1), DURATION_SECONDS, Instant.now() + Duration.ofDays(1))
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ParcoursesTheme {
                    Surface {
                        Column {
                            RecipeTimerNotificationControls(listOf(timer))
                            RecipeStepTimerBar(timer, number = 1, alertsOff = true)
                        }
                    }
                }
            }
        }
        // Chaque bouton seul : sur un écran entier, quelques lettres rognées resteraient sous le seuil de comparaison.
        capture("Ouvrir les réglages des alarmes", "recipe-timer-exact-200")
        capture("Notifications désactivées · Réglages", "recipe-timer-alerts-off-200")
    }

    private fun capture(
        button: String,
        name: String,
    ) = rule
        .onNodeWithText(button)
        .captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.001f))

    private companion object {
        const val DURATION_SECONDS = 2700
    }
}
