package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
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

    private lateinit var place: RecipePlace
    private var entry by mutableStateOf(entry(revision = 1))

    /** Doigt posé sur la liste dès la recréation ; levé quand la valeur arrive. */
    private var finger: CompletableDeferred<Unit>? = null

    private fun entry(revision: Int) =
        Json
            .parseToJsonElement(
                """{"id":"e1","date":"2026-12-17","servings":2,"revision":$revision,"recipe":{"name":"Gratin",
                "recipeIngredient":[],"recipeInstructions":[${
                    (1..12).joinToString { """{"text":"Remuer doucement, numéro $it, version $revision."}""" }
                }]}}""",
            ).jsonObject

    @Before
    fun cookToTheEighthStep() {
        val store = RecipeProgressStore(preferences, { "a" })
        restoration.setContent {
            place = rememberSaveable(saver = RecipePlace.Saver) { RecipePlace() }
            LaunchedEffect(place) {
                finger?.let { up -> place.list.scroll(MutatePriority.UserInput) { up.await() } }
            }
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
        rule.onNode(HEADER_NAME).assertIsDisplayed()
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertDoesNotExist()
    }

    /** Recette modifiée par un autre membre : les coches s'effacent, la place de lecture reste. */
    @Test
    fun aChangedRecipeKeepsTheReadingPlace() {
        rotate(to = LANDSCAPE)
        val before = rule.runOnIdle { place.list.firstVisibleItemIndex to place.list.firstVisibleItemScrollOffset }
        assertTrue(before.first > 0)
        rule.runOnIdle { entry = entry(revision = 2) }
        rule.onNodeWithContentDescription("numéro $CURRENT, version 2", substring = true).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(before, place.list.firstVisibleItemIndex to place.list.firstVisibleItemScrollOffset)
        }
        // La nouvelle étape en cours, la première, n'est pas à l'écran : la rotation suivante n'y ramène pas.
        rotate(to = LANDSCAPE)
        rule.runOnIdle { assertEquals(before.first, place.list.firstVisibleItemIndex) }
    }

    /** Doigt posé pendant le retour à l'étape : la personne reprend la main, et la rotation suivante la lui laisse. */
    @Test
    fun aGestureDuringTheReturnWins() {
        val up = CompletableDeferred<Unit>()
        finger = up
        rotate(to = LANDSCAPE)
        finger = null
        up.complete(Unit)
        rule.onNode(LIST).performScrollToIndex(0)
        rotate(to = LANDSCAPE)
        rule.onNode(HEADER_NAME).assertIsDisplayed()
        rule.onNodeWithTag(recipeStepTag(CURRENT)).assertDoesNotExist()
    }

    /** Étape plus haute que l'écran, lue en son milieu : elle le remplit déjà, la place ne bouge pas (#259). */
    @Test
    fun aStepTallerThanTheScreenKeepsItsReadingPlace() {
        rule.runOnIdle { entry = tallStep }
        rule.waitForIdle()
        rule.runOnIdle { runBlocking { place.list.scrollToItem(TALL_STEP_ROW, TALL_STEP_OFFSET) } }
        rule.waitForIdle()
        rule.runOnIdle { assertTrue("l'étape remplit l'écran", place.stepShown) }
        val before = rule.runOnIdle { place }
        rotate(to = PORTRAIT)
        rule.runOnIdle {
            assertNotSame(before, place)
            assertEquals(
                TALL_STEP_ROW to TALL_STEP_OFFSET,
                place.list.firstVisibleItemIndex to place.list.firstVisibleItemScrollOffset,
            )
        }
    }

    private companion object {
        /** En-tête et deux titres de section, sans ingrédient. */
        const val TALL_STEP_ROW = 3
        const val TALL_STEP_OFFSET = 900
        val tallStep =
            Json
                .parseToJsonElement(
                    """{"id":"e2","date":"2026-12-17","servings":2,"revision":1,"recipe":{"name":"Gratin",
                    "recipeIngredient":[],"recipeInstructions":[{"text":"${"Remuer.\\n".repeat(120)}"}]}}""",
                ).jsonObject
        const val CURRENT = 7
        const val PORTRAIT = 700
        const val LANDSCAPE = 330
        val LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    }
}

/** Nom de la recette dans l'en-tête de la liste, et non dans la barre, qui le garde toujours (écart 14). */
private val HEADER_NAME = hasText("Gratin") and !hasAnyAncestor(hasTestTag(TAG_RECIPE_BAR_TITLE))
