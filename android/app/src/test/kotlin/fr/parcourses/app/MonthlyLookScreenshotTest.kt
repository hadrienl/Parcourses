package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.designsystem.Celebration
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenBasket
import fr.parcourses.core.designsystem.KitchenPalette
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MonthlyLook
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Planche des douze paniers et des cinq accessoires (#285), chacun sur le fond de son mois. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class MonthlyLookScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val looks =
        KitchenPalette.entries.map { MonthlyLook(it) } +
            listOf(
                MonthlyLook(KitchenPalette.January, Celebration.Epiphany),
                MonthlyLook(KitchenPalette.February, Celebration.Valentine),
                MonthlyLook(KitchenPalette.April, Celebration.Easter),
                MonthlyLook(KitchenPalette.July, Celebration.BastilleDay),
                MonthlyLook(KitchenPalette.October, Celebration.Halloween),
            )

    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private fun capture(
        name: String,
        dark: Boolean,
    ) {
        rule.setContent {
            Column {
                looks.chunked(COLUMNS).forEach { line ->
                    Row {
                        line.forEach { look ->
                            ParcoursesTheme(darkTheme = dark, look = look) {
                                KitchenTheme {
                                    val tile = Modifier.background(Kitchen.colors.canvas).padding(8.dp)
                                    KitchenBasket(tile.width(104.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = options,
        )
    }

    @Test
    fun basketsLight() = capture("monthly-baskets-light", dark = false)

    @Test
    fun basketsDark() = capture("monthly-baskets-dark", dark = true)

    private companion object {
        const val COLUMNS = 3
    }
}
