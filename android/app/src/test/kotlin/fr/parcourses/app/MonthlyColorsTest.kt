package fr.parcourses.app

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
import fr.parcourses.core.designsystem.Celebration
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenPalette
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MonthlyLook
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.kitchenColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Couleurs du mois (#285) : réglage gardé, effet immédiat, changement de mois pendant que l'app est ouverte. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "notnight")
class MonthlyColorsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun theSettingIsOnByDefaultAndRemembered() {
        assertTrue(MonthlyColors(context).enabled.value)
        MonthlyColors(context).setEnabled(false)
        assertFalse(MonthlyColors(context).enabled.value)
    }

    /** Sans habillage donné, le thème d'origine : aucun autre test ni capture ne dépend de la date. */
    @Test
    fun theBaseThemeIsTheDefault() {
        var canvas = Color.Unspecified
        rule.setContent { ParcoursesTheme { KitchenTheme { canvas = Kitchen.colors.canvas } } }
        rule.waitForIdle()
        assertEquals(kitchenColors(dark = false).canvas, canvas)
    }

    @Test
    fun midnightAndTimeZoneChangesFollowTheMonthWhileTheAppIsOpen() {
        var today = LocalDate.of(2027, 1, 31)
        val monthlyColors = MonthlyColors(context)
        var look = MonthlyLook.Base
        var canvas = Color.Unspecified
        var paper = Color.Unspecified
        rule.setContent {
            look = rememberMonthlyLook(monthlyColors) { today }
            ParcoursesTheme(look = look) {
                KitchenTheme {
                    canvas = Kitchen.colors.canvas
                    paper = Ticket.colors.paper
                }
            }
        }
        rule.waitForIdle()
        assertEquals(MonthlyLook(KitchenPalette.January), look)

        for ((action, date, expected) in listOf(
            Triple(Intent.ACTION_DATE_CHANGED, LocalDate.of(2027, 2, 1), MonthlyLook(KitchenPalette.February)),
            Triple(
                Intent.ACTION_TIME_CHANGED,
                LocalDate.of(2027, 10, 31),
                MonthlyLook(KitchenPalette.October, Celebration.Halloween),
            ),
            Triple(Intent.ACTION_TIMEZONE_CHANGED, LocalDate.of(2027, 11, 1), MonthlyLook(KitchenPalette.November)),
        )) {
            today = date
            context.sendBroadcast(Intent(action))
            shadowOf(Looper.getMainLooper()).idle()
            rule.waitForIdle()
            assertEquals(action, expected, look)
            // Cuisine et listes, que leurs `remember` ne doivent pas garder à l'ancien mois.
            val colors = kitchenColors(dark = false, palette = expected.palette)
            assertEquals(action, colors.canvas, canvas)
            assertEquals(action, colors.canvas, paper)
        }
    }

    /** App quittée le 31, rouverte le 1er : relue au retour. Rien n'est écouté tant que l'app n'est pas à l'écran. */
    @Test
    fun returningToTheAppFollowsTheMonth() {
        var today = LocalDate.of(2027, 1, 31)
        var look = MonthlyLook.Base
        val owner =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
        val monthlyColors = MonthlyColors(context)
        val before = dateReceivers()
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                look = rememberMonthlyLook(monthlyColors) { today }
            }
        }
        rule.waitForIdle()
        assertEquals(before + 1, dateReceivers())

        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        rule.waitForIdle()
        assertEquals(before, dateReceivers())
        today = LocalDate.of(2027, 2, 1)
        assertEquals(KitchenPalette.January, look.palette)

        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.waitForIdle()
        assertEquals(KitchenPalette.February, look.palette)
    }

    private fun dateReceivers() =
        shadowOf(context).registeredReceivers.count { it.intentFilter.hasAction(Intent.ACTION_DATE_CHANGED) }

    @Test
    fun theSwitchOfAboutTurnsTheColorsOffAtOnce() {
        val monthlyColors = MonthlyColors(context)
        var canvas = Color.Unspecified
        rule.setContent {
            ParcoursesTheme(look = rememberMonthlyLook(monthlyColors) { LocalDate.of(2027, 7, 14) }) {
                KitchenTheme { canvas = Kitchen.colors.canvas }
                val enabled by monthlyColors.enabled.collectAsState()
                AboutScreen("1.0", {}, appearance = AppearanceSetting(enabled, monthlyColors::setEnabled))
            }
        }
        val switch = rule.onNodeWithTag(TAG_MONTHLY_COLORS)
        switch.performScrollTo().assertIsOn()
        assertEquals(kitchenColors(dark = false, palette = KitchenPalette.July).canvas, canvas)

        switch.performClick().assertIsOff()
        rule.waitForIdle()
        assertEquals(kitchenColors(dark = false).canvas, canvas)
        assertFalse(MonthlyColors(context).enabled.value)

        switch.performClick().assertIsOn()
        rule.waitForIdle()
        assertEquals(kitchenColors(dark = false, palette = KitchenPalette.July).canvas, canvas)
    }
}
