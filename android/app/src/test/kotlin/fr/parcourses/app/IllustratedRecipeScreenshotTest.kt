package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureScreenRoboImage
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.LocalMenuImages
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.feature.lists.MenuDayView
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import fr.parcourses.feature.lists.RecipeBook
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Captures des recettes illustrées (#182), à comparer à `design/182-recettes.html` et aux captures d'iOS. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class IllustratedRecipeScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val fixture = IllustratedRecipeFixture
    private val dish: MenuEntry = checkNotNull(fixture.entry.toMenuEntry())
    private val today = LocalDate.of(2026, 12, 19)
    private val menus =
        MenusUi(
            snapshot =
                MenuSnapshot(
                    calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner")),
                    entries = listOf(dish),
                    // Copie avec ses photos (#235) : le carnet s'ouvre sur les favoris.
                    favorites = listOf(MenuFavorite("f1", dish.recipe, dish.servings, "2026-12-19T10:00:00Z")),
                ),
            calendarId = "cal",
            week = LocalDate.of(2026, 12, 14),
            today = today,
        )

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        offline: Boolean = false,
        scrollTo: SemanticsMatcher? = null,
        tap: String? = null,
        content: @Composable () -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        DishPhotos.prepare(context, Density(context), listOf(dish.recipe.ingredients))
        val cache = fixture.cache(offline = { offline })
        // Échelle du système : la fenêtre de la photo agrandie ne reçoit pas celle d'un `LocalDensity` posé ici.
        RuntimeEnvironment.setFontScale(fontScale)
        rule.setContent {
            CompositionLocalProvider(LocalMenuImages provides cache) {
                ParcoursesTheme(darkTheme = dark) { content() }
            }
        }
        scrollTo?.let {
            rule
                .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                .performScrollToNode(it)
        }
        tap?.let { rule.onNodeWithContentDescription(it).performClick() }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    private val cooking: @Composable () -> Unit = {
        val prefs =
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSharedPreferences("menus", Context.MODE_PRIVATE)
        val store = RecipeProgressStore(prefs, { "a" }, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))
        val kitchen = RecipeKitchen(today = today, photosReady = true, favorite = RecipeFavoriteControl(false))
        RecipeDetail(fixture.entry, RecipeDetailMode.Cooking, store, close = {}, kitchen = kitchen)
    }

    private val shopping: @Composable () -> Unit = {
        KitchenTheme {
            Column(Modifier.background(Kitchen.colors.canvas)) {
                RecipeDetail(
                    fixture.entry,
                    RecipeDetailMode.Shopping,
                    store = null,
                    close = {},
                    highlighted = setOf(1),
                    lead = { Text("Pour cette recette : 300 g", Modifier.padding(vertical = 12.dp)) },
                )
            }
        }
    }

    private val step = hasContentDescription(PAN)

    @Test
    fun dishLight() = capture("illustrated-dish-light", content = cooking)

    @Test
    fun dishDark() = capture("illustrated-dish-dark", dark = true, content = cooking)

    @Test
    fun dishLarge() = capture("illustrated-dish-200", fontScale = 2f, content = cooking)

    @Test
    fun dishOffline() = capture("illustrated-dish-offline", offline = true, content = cooking)

    @Test
    fun stepLight() = capture("illustrated-step-light", scrollTo = step, content = cooking)

    @Test
    fun stepDark() = capture("illustrated-step-dark", dark = true, scrollTo = step, content = cooking)

    @Test
    fun stepLarge() = capture("illustrated-step-200", fontScale = 2f, scrollTo = step, content = cooking)

    @Test
    fun enlargedLight() = capture("illustrated-enlarged-light", tap = DISH, content = cooking)

    @Test
    fun enlargedLarge() =
        capture("illustrated-enlarged-200", dark = true, fontScale = 2f, tap = DISH, content = cooking)

    @Test
    fun shoppingLight() = capture("illustrated-shopping-light", content = shopping)

    @Test
    fun shoppingStepsLarge() =
        capture(
            "illustrated-shopping-200",
            fontScale = 2f,
            scrollTo = hasTestTag(recipeIngredientTag(1)),
            content = shopping,
        )

    @Test
    fun weekLight() = capture("illustrated-week-light") { MenusView(menus, MenusActions()) }

    @Test
    fun weekDark() = capture("illustrated-week-dark", dark = true) { MenusView(menus, MenusActions()) }

    @Test
    fun dayLight() = capture("illustrated-day-light") { MenuDayView(menus, today.toString(), {}, {}) }

    @Test
    fun dayDark() = capture("illustrated-day-dark", dark = true) { MenuDayView(menus, today.toString(), {}, {}) }

    @Test
    fun bookLight() = capture("illustrated-book-light") { RecipeBook(menus, {}) }

    /** Même tolérance que [ScreenshotTest] ; à demi-taille, car ces photos pèsent plusieurs mégaoctets en PNG. */
    private val options =
        RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f),
            recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5),
        )

    private companion object {
        const val SETTLE_MS = 2_000L
        const val DISH = "Photo : Spaghetti nappés de tomates cerises"
        const val PAN = "Photo : Tomates cerises fondantes dans la poêle"
    }
}
