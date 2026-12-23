package fr.parcourses.app

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Instant
import java.util.UUID

/** Page « Minuteries » et alarme en plein écran (#308). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeAlarmSettingsUiTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun choosingAndListeningAreSeparate() {
        val chosen = mutableListOf<RecipeAlarmSound>()
        val played = mutableListOf<RecipeAlarmSound>()
        rule.setContent {
            ParcoursesTheme {
                RecipeAlarmSettingsScreen(
                    RecipeAlarmSettingsState(sound = RecipeAlarmSound.Triangle),
                    RecipeAlarmSettingsActions(onSound = chosen::add, onPlay = played::add),
                )
            }
        }
        rule.onNodeWithTag("recipe_sound_Triangle").assertIsSelected()
        rule.onNodeWithTag("recipe_sound_play_Verres").performScrollTo().performClick()
        assertTrue(chosen.isEmpty())
        rule.onNodeWithTag("recipe_sound_Verres").performClick()
        assertEquals(listOf(RecipeAlarmSound.Verres), chosen)
        assertEquals(listOf(RecipeAlarmSound.Verres), played)
    }

    /** Réglage de l'appareil (#235), rangé ici (#336) : actif par défaut, gardé. */
    @Test
    fun theRecipeReminderIsSetHere() {
        val context = RuntimeEnvironment.getApplication()
        rule.setContent {
            ParcoursesTheme { RecipeAlarmSettingsScreen(RecipeAlarmSettingsState(), RecipeAlarmSettingsActions()) }
        }
        rule.onNodeWithText("Minuteries").assertExists()
        rule.onNodeWithText("Vaut aussi pour les minuteurs en cours. Sur cet appareil.").assertExists()
        rule
            .onNodeWithTag(TAG_REMINDER_SETTING)
            .performScrollTo()
            .assertIsOn()
            .performClick()
            .assertIsOff()
        assertFalse(RecipeFavoriteReminders.isEnabled(context))
        rule.onNodeWithTag(TAG_REMINDER_SETTING).performClick()
        assertTrue(RecipeFavoriteReminders.isEnabled(context))
    }

    @Test
    fun refusedPermissionsAreExplained() {
        var fullScreen = false
        rule.setContent {
            ParcoursesTheme {
                RecipeAlarmSettingsScreen(
                    RecipeAlarmSettingsState(
                        exactAllowed = false,
                        alertsEnabled = false,
                        fullScreen = true,
                        fullScreenAllowed = false,
                    ),
                    RecipeAlarmSettingsActions(onAllowFullScreen = { fullScreen = true }),
                )
            }
        }
        rule.onNodeWithText("Alarmes non autorisées").assertExists()
        rule.onNodeWithText("Notifications non autorisées").assertExists()
        // Rien ne sonne ni ne s'affiche : aucun des deux textes ne le promet.
        rule.onNodeWithText("Rien ne signale la fin d’un minuteur. Avec cet accès, il sonne.").assertExists()
        rule.onNodeWithText("Un minuteur sonne, mais il faut ouvrir Parcourses pour l’arrêter.").assertDoesNotExist()
        rule.onNodeWithText("Autoriser le plein écran dans les réglages").performScrollTo().performClick()
        assertTrue(fullScreen)
    }

    /** Notifications accordées depuis la recette : le texte ne dit plus que rien ne signale la fin. */
    @Test
    fun theRecipeNoticeFollowsTheNotificationPermission() {
        val app = shadowOf(RuntimeEnvironment.getApplication())
        app.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val owner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val timer = RecipeStepTimer(UUID(0, 1), 600, Instant.now().plusSeconds(600))
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ParcoursesTheme { RecipeTimerNotificationControls(listOf(timer)) }
            }
        }
        val silent = "Sans accès aux alarmes ni notifications, rien ne signale la fin d’un minuteur."
        rule.onNodeWithText(silent, substring = true, useUnmergedTree = true).assertExists()
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        app.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.onNodeWithText(silent, substring = true, useUnmergedTree = true).assertDoesNotExist()
        rule
            .onNodeWithText("n’envoie qu’une notification", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    /** Contenus sensibles masqués : ni plat, ni étape, à l'écran comme pour TalkBack. */
    @Test
    fun hiddenDetailsAreNeitherShownNorSpoken() {
        val destination = RecipeDestination("a", null, "m", null, 1, "step_timer", 0)
        val timer = RingingTimer(UUID.randomUUID(), "Gâteau", "Étape 1 · Repos", Instant.now(), destination)
        var hides by mutableStateOf(true)
        var stopped = false
        rule.setContent {
            ParcoursesTheme { RecipeAlarmScreen(listOf(timer), hides, onStop = { stopped = true }, onOpen = {}) }
        }

        fun mentions(text: String) =
            rule
                .onAllNodes(
                    hasText(text, substring = true) or hasContentDescription(text, substring = true),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .size
        rule.onNodeWithText("Minuteur terminé").assertExists()
        listOf("Gâteau", "Étape", "Repos", "Terminé à").forEach { assertEquals(it, 0, mentions(it)) }
        rule.onNodeWithContentDescription("Arrêter la sonnerie").performClick()
        assertTrue(stopped)

        // Déverrouillé : le détail revient.
        hides = false
        rule.onNodeWithText("Gâteau").assertExists()
        rule.onNodeWithContentDescription("Arrêter la sonnerie, Gâteau").assertExists()
    }

    @Test
    fun fullScreenAlarmStopsOneTimerAtATime() {
        val destination = RecipeDestination("a", null, "m", null, 1, "step_timer", 0)
        val timers =
            listOf("Gâteau", "Riz").map { RingingTimer(UUID.randomUUID(), it, "Étape 1", Instant.now(), destination) }
        val stopped = mutableListOf<String>()
        rule.setContent {
            ParcoursesTheme {
                RecipeAlarmScreen(timers, hidesDetails = false, onStop = { stopped += it.title }, onOpen = {})
            }
        }
        rule.onNodeWithText("2 minuteurs terminés").assertExists()
        assertFalse("Riz" in stopped)
        rule.onNodeWithText("Riz").assertExists()
        rule.onNodeWithContentDescription("Arrêter la sonnerie, Riz").performScrollTo().performClick()
        assertEquals(listOf("Riz"), stopped)
    }
}
