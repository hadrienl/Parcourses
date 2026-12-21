package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.TicketDimens
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** « Se connecter » s'arrête juste au-dessus du clavier : la barre de navigation, dessous, ne s'y ajoute pas (#259). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w740dp-h740dp-xxhdpi")
class AccountLinkKeyboardTest {
    @get:Rule
    val rule = createComposeRule()

    private var navigationBar by mutableStateOf(0.dp)

    @Test
    fun thePortraitContentStopsRightAboveTheKeyboard() = check(width = 360.dp, height = 480.dp)

    @Test
    fun theLandscapeContentStopsRightAboveTheKeyboard() = check(width = 740.dp, height = 360.dp)

    private fun check(
        width: Dp,
        height: Dp,
    ) {
        rule.setContent {
            val density = LocalDensity.current
            val insets =
                with(density) {
                    WindowInsetsCompat
                        .Builder()
                        .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, KEYBOARD.roundToPx()))
                        .setInsets(
                            WindowInsetsCompat.Type.navigationBars(),
                            Insets.of(0, 0, 0, navigationBar.roundToPx()),
                        ).build()
                }
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                ParcoursesTheme {
                    Box(Modifier.width(width).height(height)) {
                        AccountLinkScreen(AccountLinkUiState(), AccountLinkActions(), onClose = {})
                    }
                }
            }
        }
        for (bar in listOf(0.dp, NAVIGATION_BAR)) {
            navigationBar = bar
            rule.waitForIdle()
            rule.onNode(hasScrollAction()).performTouchInput {
                repeat(4) { swipeUp(startY = this.height * SWIPE_START, endY = 0f) }
            }
            // Dernier élément de la feuille de papier, qui garde sa marge.
            val button = rule.onNodeWithTag(TAG_LINK_SEND).getBoundsInRoot()
            val expected = height - KEYBOARD - TicketDimens.spaceM
            assertEquals("barre de $bar", expected.value, button.bottom.value, TOLERANCE)
        }
    }

    private companion object {
        val KEYBOARD = 200.dp
        val NAVIGATION_BAR = 48.dp
        const val SWIPE_START = 0.4f
        const val TOLERANCE = 1f
    }
}
