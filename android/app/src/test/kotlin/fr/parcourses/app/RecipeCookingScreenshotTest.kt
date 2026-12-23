package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Captures de la recette en cuisine, style Marché (#226). Même mode d'emploi que [ScreenshotTest]. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class RecipeCookingScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val entry =
        Json.parseToJsonElement(
            """
            {"id":"e1","revision":1,"date":"2026-12-10","servings":4,"recipe":{"name":"Gratin de courgettes au riz",
            "prepTime":"PT15M","cookTime":"PT50M","recipeIngredient":[
              {"name":"Courgettes","value":250,"unitCode":"GRM"},
              {"name":"Œufs","value":1,"unitCode":"C62"},
              {"name":"Riz","value":50,"unitCode":"GRM"}],
            "recipeInstructions":[{"text":"Cuire le riz 10 min."},
              {"text":"Couper les courgettes en rondelles et les faire revenir."},
              {"text":"Mélanger avec les œufs battus, puis enfourner."}]}}
            """.trimIndent(),
        ) as JsonObject

    private val next =
        MenuEntry("e2", "cal", "2026-12-11", 0, 4.0, MenuRecipe("Curry de pois chiches", listOf("Lait de coco", "Riz")))

    private val kitchen =
        RecipeKitchen(next, LocalDate.of(2026, 12, 10), photosReady = true, favorite = RecipeFavoriteControl(false))

    /** [steps] premières étapes faites ; leur minuteur est échu, son temps restant ne change donc pas. */
    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        steps: Int = 1,
        scrollTo: String? = null,
        favorite: Boolean = false,
        toEnd: Boolean = false,
    ) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val names = listOf(listOf("Courgettes", "Œufs", "Riz"), next.recipe.ingredients)
        DishPhotos.prepare(context, Density(context), names)
        val prefs = context.getSharedPreferences("menus", Context.MODE_PRIVATE)
        val store = RecipeProgressStore(prefs, { "a" }, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        store.toggleIngredient("e1", 1, 0)
        repeat(steps) { store.toggleStep("e1", 1, it, if (it == 0) TEN_MINUTES else null) }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) {
                    val shown = kitchen.copy(favorite = RecipeFavoriteControl(favorite))
                    RecipeDetail(entry, RecipeDetailMode.Cooking, store, close = {}, kitchen = shown)
                }
            }
        }
        scrollTo?.let {
            rule
                .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                .performScrollToNode(hasTestTag(it))
        }
        // Le bas de la liste passe sinon sous la barre des étapes.
        if (toEnd) {
            rule
                .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, END_PX) }
        }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Test
    fun cookingLight() = capture("recipe-cooking-light")

    @Test
    fun cookingDark() = capture("recipe-cooking-dark", dark = true)

    @Test
    fun cookingLarge() = capture("recipe-cooking-200", fontScale = 2f, scrollTo = recipeStepTag(1))

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun cookingNarrow() = capture("recipe-cooking-360", fontScale = 1.3f)

    /** Cœur plein (#235) et « Recommencer » sous les étapes. */
    @Test
    fun resetLight() = capture("recipe-reset-light", scrollTo = TAG_RECIPE_RESET, favorite = true, toEnd = true)

    @Test
    fun resetLarge() = capture("recipe-reset-200", fontScale = 2f, scrollTo = TAG_RECIPE_RESET, favorite = true)

    @Test
    fun doneFavoriteDark() =
        capture(
            "recipe-done-favorite-dark",
            dark = true,
            steps = 3,
            scrollTo = TAG_RECIPE_FINISHED,
            favorite = true,
            toEnd = true,
        )

    /** « C'était bon ? » (#235), en bas de la carte de fin. */
    @Test
    fun doneAskLight() = capture("recipe-done-ask-light", steps = 3, scrollTo = TAG_RECIPE_FINISHED, toEnd = true)

    @Test
    fun doneAskLarge() =
        capture("recipe-done-ask-200", fontScale = 2f, steps = 3, scrollTo = TAG_RECIPE_FINISHED, toEnd = true)

    @Test
    fun doneLight() = capture("recipe-done-light", steps = 3, scrollTo = TAG_RECIPE_FINISHED)

    @Test
    fun doneDark() = capture("recipe-done-dark", dark = true, steps = 3, scrollTo = TAG_RECIPE_FINISHED)

    @Test
    fun doneLarge() = capture("recipe-done-200", fontScale = 2f, steps = 3, scrollTo = TAG_RECIPE_FINISHED)

    /** Même tolérance que [ScreenshotTest]. */
    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private companion object {
        const val SETTLE_MS = 2_000L
        const val TEN_MINUTES = 600
        const val END_PX = 10_000f
    }
}
