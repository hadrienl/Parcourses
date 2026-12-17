package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.feature.lists.ShareListActions
import fr.parcourses.feature.lists.ShareListScreen
import fr.parcourses.feature.lists.ShareListUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** « Partager la liste » réserve la place du clavier (`adjustResize` : Android ne le fait pas pour elle). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class ShareKeyboardTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theSheetStopsAboveTheKeyboard() {
        val keyboard = 300.dp
        rule.setContent {
            val bottom = with(LocalDensity.current) { keyboard.roundToPx() }
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                    .build()
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                ParcoursesTheme { ShareListScreen(ShareListUiState(), TextFieldState(), ShareListActions()) }
            }
        }
        val sheet = rule.onNode(hasScrollToNodeAction()).getBoundsInRoot()
        assertTrue(
            "$sheet",
            sheet.bottom <= rule
                .onAllNodes(isRoot())
                .onFirst()
                .getBoundsInRoot()
                .bottom - keyboard,
        )
    }
}
