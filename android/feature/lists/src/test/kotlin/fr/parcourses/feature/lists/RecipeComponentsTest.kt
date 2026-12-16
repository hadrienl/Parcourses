package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.StepPhase
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Composants de la recette en cuisine (#226) : libellés lus, cases, barre d'étape, fin de recette. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeComponentsTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()
    private val place = RecipeRowPlace.of(0, 1)

    private fun show(content: @Composable () -> Unit) =
        rule.setContent { ParcoursesTheme { KitchenTheme { Column { content() } } } }

    @Test
    fun rowsAreCheckboxesReadInFull() {
        show {
            CookingIngredientRow("Riz", "200 g", "Riz, 200 grammes", true, place, { events += "rice" }, tag("rice"))
            CookingStepRow(2, 3, "Cuire.", StepPhase.Current, place, { events += "step" }, tag("step"))
        }
        rule
            .onNodeWithTag("rice")
            .assertContentDescriptionEquals("Riz, 200 grammes")
            .assertIsOn()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        // Les textes du libellé ne se lisent pas une seconde fois.
        listOf("Riz", "200 g", "EN COURS", "Cuire.").forEach {
            rule.onNodeWithText(it).assertDoesNotExist()
        }
        rule
            .onNodeWithTag("step")
            .assertContentDescriptionEquals("Étape 2 sur 3, en cours. Cuire.")
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf("rice", "step"), events)
    }

    /** Minuteur (#229) : sous l'étape, lu à part ; y toucher ne décoche rien. */
    @Test
    fun whatSitsBelowAStepIsNotItsCheckbox() {
        show {
            CookingStepRow(1, 1, "Enfourner.", StepPhase.Done, place, { events += "step" }, tag("step")) {
                Text("44:59", tag("timer"))
            }
        }
        rule.onNodeWithTag("step").assertIsOn().assertContentDescriptionEquals("Étape 1 sur 1. Enfourner.")
        rule.onNodeWithTag("timer").performClick()
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun theBarUnchecksTheLastStepAndChecksTheCurrentOne() {
        show { RecipeStepBar(last = 1, current = 2, onToggle = { events += "$it" }) }
        rule.onNodeWithContentDescription("Étape précédente").performClick()
        rule.onNodeWithText("Étape faite").performClick()
        assertEquals(listOf("1", "2"), events)
    }

    @Test
    fun nothingComesBeforeTheFirstStep() {
        show { RecipeStepBar(last = null, current = 0, onToggle = {}) }
        rule.onNodeWithTag(TAG_PREVIOUS_STEP).assertIsNotEnabled()
    }

    @Test
    fun theEndSumsUpAndProposesTheNextDish() {
        val next = MenuEntry("n", "cal", "2026-12-10", 0, 4.0, MenuRecipe("Gratin"))
        show {
            RecipeDoneView(checkedIngredients = 5, ingredients = 6, steps = 1, minutes = 65)
            UpNextCard("Demain soir", next, photosReady = true, onOpen = { events += "next" })
        }
        rule.onNodeWithText("Recette terminée").assertExists()
        rule.onNodeWithContentDescription("Ingrédients cochés : 5 sur 6").assertExists()
        rule.onNodeWithContentDescription("Étapes faites : 1 sur 1").assertExists()
        rule.onNodeWithContentDescription("1 heure 5 minutes de cuisine").assertExists()
        rule.onNodeWithContentDescription("Demain soir : Gratin").performClick()
        assertEquals(listOf("next"), events)
    }

    @Test
    fun theHeaderReadsTimesAndServings() {
        show { RecipeHeader("Curry", emptyList(), RecipeTimes.of("PT15M", "PT20M", null), servings = null) }
        rule.onNodeWithText("Curry").assertExists()
        rule.onNodeWithContentDescription("Préparation 15 minutes").assertExists()
        rule.onNodeWithContentDescription("Quantités pour une personne · parts à préciser").assertExists()
        rule.onNodeWithText("Ingrédients principaux · photo du plat à venir").assertDoesNotExist()
    }

    private fun tag(value: String) = Modifier.testTag(value)
}
