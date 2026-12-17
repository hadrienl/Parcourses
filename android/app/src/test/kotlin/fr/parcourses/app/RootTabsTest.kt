package fr.parcourses.app

import android.app.Application
import android.content.ComponentName
import android.view.WindowManager
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Barre des cinq onglets (#212, #233) : sélection, pastille, grand texte, clavier. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class RootTabsTest {
    @get:Rule
    val rule = createComposeRule()

    private val navigation = newNavigation()

    private fun tab(tab: AppTab) = rule.onNodeWithTag("$TAG_ROOT_TAB.${tab.name}")

    @Test
    fun theBarSelectsATabAndSaysIt() {
        rule.setContent { ParcoursesTheme { RootTabs(navigation, invitations = 2, keyboard = false) {} } }
        tab(AppTab.Today).assertIsSelected()
        tab(AppTab.Menus).performClick()
        assertEquals(AppTab.Menus, navigation.tab)
        tab(AppTab.Menus)
            .assertIsSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithContentDescription("Listes, 2 invitations").assertExists()
    }

    /** Session illisible (#51) : l'onglet Compte le dit, puisqu'À propos n'est plus en tête des écrans. */
    @Test
    fun theAccountTabSaysWhenItNeedsAttention() {
        var attention by mutableStateOf(false)
        rule.setContent { ParcoursesTheme { RootTabs(navigation, 0, attention, keyboard = false) {} } }
        rule.onNodeWithContentDescription("Compte").assertExists()
        attention = true
        rule.onNodeWithContentDescription("Compte, action requise").assertExists()
    }

    /** À cinq sur 360 dp, les libellés gardent leur taille normale. */
    @Test
    fun fiveLabelsKeepTheirSizeOnACommonPhone() {
        rule.setContent { ParcoursesTheme { RootTabBar(AppTab.Today, invitations = 0) {} } }
        val results = mutableListOf<TextLayoutResult>()
        val node = rule.onNodeWithText("Aujourd'hui", useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
        assertEquals(
            1f,
            results
                .single()
                .layoutInput.density.fontScale,
        )
    }

    /** À 200 % sur un téléphone étroit, aucun libellé n'est coupé, et tous gardent la même taille. */
    @Test
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun largeTextKeepsEveryLabelWhole() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                ParcoursesTheme { RootTabBar(AppTab.Today, invitations = 0) {} }
            }
        }
        val sizes =
            listOf("Aujourd'hui", "Menus", "Recettes", "Listes", "Compte").map { label ->
                val results = mutableListOf<TextLayoutResult>()
                val node = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
                node.config[SemanticsActions.GetTextLayoutResult].action!!(results)
                val layout = results.single()
                // Largeur du texte entier contre la place de l'onglet : `hasVisualOverflow` se trompe sans retour ligne.
                assertTrue(label, layout.multiParagraph.maxIntrinsicWidth <= layout.layoutInput.constraints.maxWidth)
                layout.layoutInput.density.fontScale
            }
        assertEquals(1, sizes.distinct().size)
    }

    /** Sans `adjustResize`, Android fait glisser la fenêtre au clavier : le retour et le titre sortent de l'écran. */
    @Test
    fun theKeyboardNeverPansTheWindow() {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
            info.softInputMode and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST,
        )
    }

    /** Clavier ouvert : la barre se retire, la saisie et le focus restent. */
    @Test
    fun theKeyboardHidesTheBarAndKeepsTheInput() {
        var keyboard by mutableStateOf(false)
        rule.setContent {
            ParcoursesTheme {
                RootTabs(navigation, invitations = 0, keyboard = keyboard) {
                    var text by remember { mutableStateOf("") }
                    BasicTextField(text, { text = it }, Modifier.testTag("field"))
                }
            }
        }
        rule.onNodeWithTag("field").performClick()
        rule.onNodeWithTag("field").performTextInput("riz")
        keyboard = true
        rule.onNodeWithTag(TAG_ROOT_TABS).assertDoesNotExist()
        rule.onNodeWithTag("field").assertIsFocused().assertTextContains("riz")
        keyboard = false
        rule.onNodeWithTag(TAG_ROOT_TABS).assertExists()
        rule.onNodeWithTag("field").assertIsFocused().assertTextContains("riz")
    }
}
