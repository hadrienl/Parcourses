package fr.parcourses.app

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ViewFlipper
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Executor

/** Widget des minuteurs (#308) : ce qu'il montre, dans quel ordre, et quand il change sans l'app. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeTimersWidgetTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val alerts = RecipeStepNotifications(context)
    private val manager = AppWidgetManager.getInstance(context)
    private val prefs = context.getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val account = UUID.randomUUID().toString()
    private val meal = UUID.randomUUID().toString()
    private val now = Instant.now()
    private lateinit var worker: Executor

    @Before
    fun runImmediately() {
        worker = RecipeTimersWidget.worker
        RecipeTimersWidget.worker = Executor { it.run() }
    }

    @After
    fun restoreWorker() {
        RecipeTimersWidget.worker = worker
    }

    private fun startTimer(
        index: Int,
        endsIn: Long,
    ): RecipeStepTimer {
        val clock = Clock.fixed(now.plusSeconds(endsIn - 60), ZoneOffset.UTC)
        return RecipeProgressStore(prefs, { account }, clock)
            .toggleStep(meal, 1, index, 60, "Gâteau $index", "", "Repos $index")
            .stepTimers
            .getValue(index)
    }

    private fun shown() = alerts.widgetTimers(now).map { it.recipe }

    private fun widget(
        width: Int,
        height: Int,
    ): View {
        val id = shadowOf(manager).createWidget(RecipeTimersWidget::class.java, R.layout.widget_timers_empty)
        shadowOf(manager).bindAppWidgetId(id, ComponentName(context, RecipeTimersWidget::class.java))
        manager.updateAppWidgetOptions(
            id,
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
            },
        )
        RecipeTimersWidget.update(context, now)
        return shadowOf(manager).getViewFor(id)
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()

    @Test
    fun nearestEndFirstAndFinishedTimersLeave() {
        startTimer(0, 900)
        startTimer(1, 60)
        val finished = startTimer(2, -60)
        startTimer(3, -601)
        assertEquals(listOf("Gâteau 2", "Gâteau 1", "Gâteau 0"), shown())
        alerts.acknowledge(finished.id)
        assertEquals(listOf("Gâteau 1", "Gâteau 0"), shown())
    }

    /** Ouvrir la recette d'un minuteur en cours ne le fait pas oublier une fois fini. */
    @Test
    fun openingARunningTimerKeepsIt() {
        val running = startTimer(0, 900)
        alerts.acknowledge(running.id)
        val later = now.plusSeconds(901)
        assertEquals(listOf(running.id), alerts.widgetTimers(later).map { it.id })
    }

    @Test
    fun emptyThenOneThenSeveral() {
        assertEquals("Aucun minuteur", title(widget(250, 120)))
        startTimer(0, 600)
        val single = widget(250, 120)
        assertEquals(1, single.findViewById<ViewFlipper>(R.id.widget_flipper).childCount)
        assertNull(single.findViewById<View>(R.id.widget_next))
        assertEquals("Étape 1 · Repos 0", single.text(R.id.widget_step))
        assertEquals("Étape 1", widget(120, 120).text(R.id.widget_step))

        startTimer(1, -30)
        // Peu de hauteur : l'étape laisse sa ligne à « Suivant ».
        assertEquals(View.GONE, widget(250, 120).findViewById<View>(R.id.widget_step).visibility)
        val several = widget(250, 220)
        val flipper = several.findViewById<ViewFlipper>(R.id.widget_flipper)
        assertEquals(2, flipper.childCount)
        assertTrue(flipper.isAutoStart)
        assertNotNull(several.findViewById<View>(R.id.widget_next))
        assertEquals("1 sur 2", flipper.getChildAt(0).text(R.id.widget_position))
        assertEquals(View.VISIBLE, flipper.getChildAt(0).findViewById<View>(R.id.widget_finished).visibility)
        assertEquals(View.GONE, flipper.getChildAt(1).findViewById<View>(R.id.widget_finished).visibility)
        assertNotNull(widget(250, 300).findViewById<View>(R.id.widget_list))
    }

    /** Déconnexion : plus rien de l'ancien compte sur l'écran d'accueil. */
    @Test
    fun signingOutEmptiesTheWidget() {
        startTimer(0, 600)
        val shown = widget(250, 120)
        assertEquals("Gâteau 0", shown.text(R.id.widget_recipe))
        val id = manager.getAppWidgetIds(ComponentName(context, RecipeTimersWidget::class.java)).last()
        alerts.clearMenus()
        assertEquals("Aucun minuteur", title(shadowOf(manager).getViewFor(id)))
    }

    private fun title(empty: View) = ((empty as ViewGroup).getChildAt(0) as TextView).text.toString()

    @Test
    fun theNextChangeIsPlannedWithoutWakingThePhone() {
        startTimer(0, 600)
        widget(250, 120)
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertEquals(AlarmManager.RTC, alarm.type)
        assertEquals(now.plusSeconds(600).toEpochMilli() + 1, alarm.triggerAtMs)
    }

    @Test
    @Config(sdk = [28])
    fun beforeAndroid12TheListIsShort() {
        repeat(6) { startTimer(it, 600L + it) }
        val list = widget(250, 300)
        assertEquals(4, list.findViewById<ViewGroup>(R.id.widget_column).childCount)
        assertEquals("et 2 autres", list.text(R.id.widget_more))
    }

    private fun assertColorsMatchTheKitchen() {
        var colors = emptyList<Int>()
        rule.setContent {
            ParcoursesTheme {
                KitchenTheme { colors = Kitchen.colors.run { listOf(ink, inkMuted, accent) }.map { it.toArgb() } }
            }
        }
        rule.waitForIdle()
        val ids = listOf(R.color.widget_ink, R.color.widget_ink_muted, R.color.widget_accent)
        assertEquals(colors, ids.map(context::getColor))
    }

    @Test
    @Config(qualifiers = "notnight")
    fun lightColorsMatch() = assertColorsMatchTheKitchen()

    @Test
    @Config(qualifiers = "night")
    fun darkColorsMatch() = assertColorsMatchTheKitchen()
}
