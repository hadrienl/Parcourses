package fr.parcourses.app

import android.app.Application
import android.graphics.drawable.ColorDrawable
import android.view.ContextThemeWrapper
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Fond de la fenêtre : il transparaît au lancement et pendant les fondus entre écrans. Blanc sous un thème sombre, il
 * faisait un flash à chaque transition.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WindowThemeTest {
    @get:Rule
    val rule = createComposeRule()

    private fun assertWindowMatchesTheCanvas() {
        var canvas = Color.Unspecified
        rule.setContent { ParcoursesTheme { KitchenTheme { canvas = Kitchen.colors.canvas } } }
        rule.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        // Le thème déclaré dans le manifeste, celui que l'activité reçoit.
        val themed = ContextThemeWrapper(app, app.applicationInfo.theme)
        val values = themed.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        val window = values.getDrawable(0) as ColorDrawable
        values.recycle()
        assertEquals(canvas.toArgb(), window.color)
    }

    @Test
    @Config(qualifiers = "notnight")
    fun theLightWindowMatchesTheCanvas() = assertWindowMatchesTheCanvas()

    @Test
    @Config(qualifiers = "night")
    fun theDarkWindowMatchesTheCanvas() = assertWindowMatchesTheCanvas()
}
