package fr.parcourses.feature.lists

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Menu de la pastille d'une suggestion du catalogue (#173, alignement sur #178) : toucher = ajouter, appui long =
 * menu ancré ; le champ garde le focus et le clavier ; vibration de l'appui long à chaque ouverture, jamais au toucher
 * ni au défilement ; le menu tient aux rechargements des suggestions.
 */
@RunWith(AndroidJUnit4::class)
class SuggestionMenuTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val yakitori = ItemSuggestion("yakitori", "yakitori", "77777777-7777-4777-8777-777777777777", null, 0, null)
    private val yaourt = ItemSuggestion("yaourt", "yaourt", null, "dairy", 3, null)

    private val added = mutableListOf<String>()
    private val reported = mutableListOf<String>()
    private val haptics = mutableListOf<HapticFeedbackType>()
    private var suggestions by mutableStateOf(listOf(yaourt, yakitori))

    private val chip get() = rule.onNodeWithTag("$TAG_SUGGESTION_REPORTABLE-yakitori")
    private val reportItem get() = rule.onNodeWithTag(TAG_MENU_REPORT)

    private fun show() {
        val recorder =
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics += hapticFeedbackType
                }
            }
        rule.setContent {
            ParcoursesTheme {
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    ListDetailScreen(
                        state = ListDetailUiState(name = "Apéro", suggestions = suggestions, isLoaded = true),
                        input = TextFieldState("ya"),
                        onSubmit = {},
                        onSuggestion = { added += it.id },
                        onToggle = {},
                        onDelete = {},
                        onBack = {},
                        onDismissError = {},
                        suggestionReporting = SuggestionReporting(onReport = { reported += it.id }),
                    )
                }
            }
        }
    }

    /** Fenêtres flottantes (menus) ouvertes : sous-fenêtres de l'activité. */
    @Suppress("UNCHECKED_CAST")
    private fun panels(): List<WindowManager.LayoutParams> {
        val global = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
        val params =
            global.javaClass
                .getDeclaredField("mParams")
                .apply { isAccessible = true }
                .get(global)
                as List<WindowManager.LayoutParams>
        return params.filter {
            it.type in WindowManager.LayoutParams.FIRST_SUB_WINDOW..WindowManager.LayoutParams.LAST_SUB_WINDOW
        }
    }

    @Test
    fun aTapAddsAndALongPressOpensTheMenu() {
        show()
        chip.performClick()
        assertEquals(listOf("yakitori"), added)
        reportItem.assertDoesNotExist()

        chip.performTouchInput { longClick() }
        rule.onNodeWithText("Ajouter").assertExists()
        reportItem.assertExists()
        assertEquals("L'appui long n'ajoute rien", listOf("yakitori"), added)
    }

    @Test
    fun theFieldKeepsFocusWhileTheMenuOpensAndCloses() {
        show()
        rule.onNodeWithTag(TAG_QUICK_ENTRY).performClick().assertIsFocused()

        chip.performTouchInput { longClick() }
        reportItem.assertExists()
        rule.onNodeWithTag(TAG_QUICK_ENTRY).assertIsFocused()
        // Le menu ne prend pas le focus de la fenêtre : le clavier reste ouvert, le dock ne bouge pas sous le menu.
        val menus = panels()
        assertTrue("Menu ouvert", menus.isNotEmpty())
        assertTrue(
            "Menu sans focus",
            menus.all { it.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0 },
        )

        rule.onNodeWithText("Ajouter").performClick()
        reportItem.assertDoesNotExist()
        rule.onNodeWithTag(TAG_QUICK_ENTRY).assertIsFocused()
        assertEquals(listOf("yakitori"), added)
    }

    @Test
    fun backClosesTheMenu() {
        show()
        chip.performTouchInput { longClick() }
        reportItem.assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        reportItem.assertDoesNotExist()
    }

    @Test
    fun everyMenuOpeningVibratesLikeTheItemsButNeverATapOrAScroll() {
        show()
        chip.performClick()
        chip.performTouchInput {
            down(center)
            moveBy(Offset(-200f, 0f))
            advanceEventTime(1_000)
            up()
        }
        assertEquals("Ni le toucher ni le défilement", emptyList<HapticFeedbackType>(), haptics)
        reportItem.assertDoesNotExist()

        repeat(3) {
            chip.performTouchInput { longClick() }
            reportItem.assertExists()
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            reportItem.assertDoesNotExist()
        }
        // Même retour que l'appui long des articles (`combinedClickable`, `hapticFeedbackEnabled`).
        assertEquals(List(3) { HapticFeedbackType.LongPress }, haptics)
    }

    @Test
    fun theMenuSurvivesSuggestionReloads() {
        show()
        // Rechargement pendant l'appui long.
        chip.performTouchInput {
            down(center)
            advanceEventTime(200)
        }
        suggestions = listOf(yakitori.copy(), yaourt.copy())
        rule.waitForIdle()
        chip.performTouchInput {
            advanceEventTime(1_000)
            up()
        }
        reportItem.assertExists()

        // Rechargements pendant que le menu est ouvert : nouvelles instances, autre ordre, une suggestion de plus.
        suggestions = listOf(yaourt.copy(), yakitori.copy())
        rule.waitForIdle()
        suggestions = listOf(yakitori.copy(), yaourt.copy(), ItemSuggestion("yuzu", "yuzu", "u", null, 0, null))
        rule.waitForIdle()
        reportItem.assertExists().performClick()
        rule.onNodeWithTag(TAG_REPORT_CONFIRM).performClick()
        assertEquals(listOf("yakitori"), reported)
        assertEquals(emptyList<String>(), added)
    }

    /** TalkBack : « Ajouter yakitori », l'appui long libellé « Signaler » ouvre le même menu, l'action « Signaler ». */
    @Test
    fun talkBackOffersTheMenuAndTheReportAction() {
        show()
        chip.assert(hasContentDescription("Ajouter yakitori"))
        chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals("Signaler", chip.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
        chip.performSemanticsAction(SemanticsActions.OnLongClick)
        reportItem.assertExists()
        rule.onNodeWithTag(TAG_QUICK_ENTRY).assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

        val report = chip.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Signaler" }
        rule.runOnUiThread { report.action() }
        rule.onNodeWithTag(TAG_REPORT_CONFIRM).performClick()
        assertEquals(listOf("yakitori"), reported)
    }
}
