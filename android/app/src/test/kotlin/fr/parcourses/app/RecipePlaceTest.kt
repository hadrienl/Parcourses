package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Place dans la recette en cuisine quand l'écran change de hauteur à la rotation. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class RecipePlaceTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private val preferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }

    // Pas un état : la hauteur ne change qu'avec la recréation, comme à la rotation.
    private var height = PORTRAIT

    private val entry =
        Json
            .parseToJsonElement(
                """{"id":"e1","date":"2026-12-17","servings":2,"revision":1,"recipe":{"name":"Gratin",
                "recipeIngredient":[],"recipeInstructions":[${
                    (1..12).joinToString { """{"text":"Remuer doucement, numéro $it."}""" }
                }]}}""",
            ).jsonObject

    @Before
    fun cookToTheEighthStep() {
        val store = RecipeProgressStore(preferences, { "a" })
        restoration.setContent {
            val place = rememberSaveable(saver = RecipePlace.Saver) { RecipePlace() }
            ParcoursesTheme {
                Box(Modifier.height(height.dp)) {
                    RecipeDetail(entry, RecipeDetailMode.Cooking, store, {}, kitchen = RecipeKitchen(place = place))
                }
            }
        }
        repeat(CURRENT) { rule.onNodeWithText("Étape faite").performClick() }
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertIsDisplayed()
    }

    private fun rotate(to: Int) {
        height = to
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
    }

    /** Étape en cours au bas du portrait : en paysage, plus court, elle reste à l'écran ; au retour aussi. */
    @Test
    fun theCurrentStepStaysOnScreen() {
        rotate(to = LANDSCAPE)
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertIsDisplayed()
        rotate(to = PORTRAIT)
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertIsDisplayed()
    }

    /** Étape en cours hors de l'écran : la personne lisait ailleurs, et y reste. */
    @Test
    fun theReadingPlaceStaysWhenTheCurrentStepWasAway() {
        rule.onNode(LIST).performScrollToIndex(0)
        rotate(to = LANDSCAPE)
        rule.onNodeWithText("Gratin").assertIsDisplayed()
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertDoesNotExist()
    }

    private companion object {
        const val CURRENT = 7
        const val PORTRAIT = 700
        const val LANDSCAPE = 330
        val LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    }
}
