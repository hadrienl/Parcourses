package fr.parcourses.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** Fenêtre « Autoriser l'alarme ? » au premier minuteur (#308), dans la recette en cuisine. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeAlarmPermissionTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val asked = context.getSharedPreferences("recipe_start", Context.MODE_PRIVATE)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val store =
        RecipeProgressStore(
            context.getSharedPreferences("menus", Context.MODE_PRIVATE),
            { "a" },
            notifications = RecipeStepNotifications(context),
        )
    private val owner =
        object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }

    /** Demande du système : retenue ici jusqu'à [answerSystem]. */
    private var systemRequest: Int? = null
    private val registry =
        object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                systemRequest = requestCode
            }
        }
    private var eve by mutableStateOf(false)

    private val entry =
        Json.parseToJsonElement(
            """
            {"id":"e1","revision":1,"date":"2026-12-10","servings":4,"recipe":{"name":"Gâteau",
            "recipeIngredient":[{"name":"Farine","value":125,"unitCode":"GRM"}],
            "recipeInstructions":[{"text":"Enfourner 45 min."},{"text":"Reposer 10 min."},{"text":"Servir."}]}}
            """.trimIndent(),
        ) as JsonObject

    @Before
    fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() = ShadowAlarmManager.setCanScheduleExactAlarms(false)

    private fun show() {
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        val results =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }
        rule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalActivityResultRegistryOwner provides results,
            ) {
                ParcoursesTheme {
                    // Question de la veille, posée par la racine de l'app.
                    RecipeStartPermissionPrompt(pending = eve)
                    RecipeDetail(entry, RecipeDetailMode.Cooking, store, close = {}, kitchen = RecipeKitchen())
                }
            }
        }
    }

    private fun step(index: Int) {
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(recipeStepTag(index)))
        rule.onNodeWithTag(recipeStepTag(index)).performClick()
    }

    private fun timers() = store.progressFor("e1", 1).stepTimers

    private fun leaveAndReturn(change: () -> Unit) {
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        change()
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.waitForIdle()
    }

    private fun answerSystem(granted: Boolean) {
        val request = checkNotNull(systemRequest)
        if (granted) shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        rule.runOnUiThread { registry.dispatchResult(request, granted) }
        rule.waitForIdle()
    }

    private fun assertWindow(shown: Boolean) {
        val window = rule.onNodeWithTag(TAG_ALARM_PERMISSION)
        if (shown) window.assertIsDisplayed() else window.assertDoesNotExist()
    }

    @Test
    fun theWindowOpensOverATimerAlreadyRunning() {
        show()
        assertWindow(false)
        step(0)
        assertWindow(true)
        assertEquals(setOf(0), timers().keys)
        assertEquals(1, alarms.scheduledAlarms.size)
        rule.onNodeWithText("Sinon, vous pourriez n’être prévenu", substring = true).assertExists()

        rule.onNodeWithText("Autoriser l’alarme").performClick()
        val settings = shadowOf(context).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, settings.action)
        assertEquals("package:${context.packageName}", settings.dataString)
        assertWindow(false)
    }

    /** Refus : minuteur gardé, plus de fenêtre, et le réglage reste proposé dans la recette. */
    @Test
    fun aRefusalKeepsTheTimerAndIsNotAskedAgain() {
        show()
        step(0)
        val timer = timers().getValue(0)
        rule.onNodeWithText("Pas maintenant").performClick()
        assertWindow(false)
        assertNull(shadowOf(context).nextStartedActivity)
        assertEquals(timer, timers().getValue(0))
        assertEquals(1, alarms.scheduledAlarms.size)

        step(1)
        leaveAndReturn {}
        assertWindow(false)
        assertEquals(setOf(0, 1), timers().keys)
        rule.onNodeWithText("Ouvrir les réglages des alarmes", useUnmergedTree = true).performClick()
        assertEquals(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            shadowOf(context).nextStartedActivity.action,
        )
    }

    @Test
    fun comingBackWithTheAccessIsConfirmed() {
        show()
        step(0)
        rule.onNodeWithText("Autoriser l’alarme").performClick()
        leaveAndReturn { ShadowAlarmManager.setCanScheduleExactAlarms(true) }
        rule.onNodeWithText("Alarme autorisée. Vos minuteurs en cours sonneront à l’heure.").assertExists()
        rule.onNodeWithText("Ouvrir les réglages des alarmes", useUnmergedTree = true).assertDoesNotExist()
        assertWindow(false)
    }

    /** Revenir sans rien activer vaut « Pas maintenant » : ni fenêtre, ni confirmation. */
    @Test
    fun comingBackWithoutTheAccessStaysQuiet() {
        show()
        step(0)
        rule.onNodeWithText("Autoriser l’alarme").performClick()
        leaveAndReturn {}
        assertWindow(false)
        rule.onNodeWithText("Alarme autorisée", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Ouvrir les réglages des alarmes", useUnmergedTree = true).assertExists()
    }

    @Test
    fun nothingIsAskedWithTheAccess() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        show()
        step(0)
        assertWindow(false)
        assertFalse(asked.contains(ALARM_ASKED))
    }

    /** Avant Android 12, l'accès n'existe pas. */
    @Test
    @Config(sdk = [28])
    fun nothingIsAskedBeforeAndroid12() {
        show()
        step(0)
        assertWindow(false)
        assertNotNull(alarms.scheduledAlarms.single().alarmClockInfo)
    }

    /** Les notifications d'abord ; la fenêtre attend la réponse à la demande du système. */
    @Test
    fun theWindowWaitsForTheSystemNotificationRequest() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        show()
        step(0)
        rule.onNodeWithText("Être prévenu à la fin ?").assertIsDisplayed()
        assertWindow(false)
        rule.onNodeWithText("Autoriser").performClick()
        rule.onNodeWithText("Être prévenu à la fin ?").assertDoesNotExist()
        assertNotNull(systemRequest)
        assertWindow(false)
        answerSystem(granted = true)
        assertWindow(true)
    }

    /** Notifications refusées aussi : la fenêtre dit que rien ne signalera la fin. */
    @Test
    fun withoutNotificationsTheWindowSaysNothingWillTell() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        show()
        step(0)
        rule.onNodeWithText("Pas maintenant").performClick()
        assertWindow(true)
        rule.onNodeWithText("Sinon, rien ne signalera la fin du minuteur.", substring = true).assertExists()
    }

    /** Question de la veille arrivée pendant la fenêtre de l'alarme : elle attend son tour. */
    @Test
    fun theEveQuestionWaitsForTheWindow() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        asked.edit().putBoolean(TIMER_ASKED, true).commit()
        show()
        step(0)
        assertWindow(true)
        eve = true
        rule.waitForIdle()
        rule.onNodeWithText("Être prévenu la veille ?").assertDoesNotExist()
        rule.onNodeWithText("Pas maintenant").performClick()
        assertWindow(false)
        rule.onNodeWithText("Être prévenu la veille ?").assertIsDisplayed()
        assertTrue(asked.getBoolean(ALARM_ASKED, false))
    }
}
