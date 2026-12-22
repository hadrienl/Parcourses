package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.LocalMenuImages
import fr.parcourses.core.designsystem.MenuImageCache
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.TAG_MENU_THUMBNAIL
import fr.parcourses.core.designsystem.TAG_PRODUCT_PHOTO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Recette illustrée (#182) en cuisine et depuis la liste : photos, agrandissement, repli, TalkBack. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class IllustratedRecipeTest {
    @get:Rule
    val rule = createComposeRule()

    private val fixture = IllustratedRecipeFixture
    private val dishPhoto = "Photo : Spaghetti nappés de tomates cerises"
    private val panPhoto = "Photo : Tomates cerises fondantes dans la poêle"
    private val credit = "Exemple généré pour Parcourses"

    private fun show(
        cache: MenuImageCache?,
        mode: RecipeDetailMode = RecipeDetailMode.Cooking,
        fontScale: Float = 1f,
    ) {
        val prefs =
            ApplicationProvider
                .getApplicationContext<Application>()
                .getSharedPreferences("menus", Context.MODE_PRIVATE)
        val store = RecipeProgressStore(prefs, { "a" }).takeIf { mode == RecipeDetailMode.Cooking }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalMenuImages provides cache,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                ParcoursesTheme {
                    RecipeDetail(fixture.entry, mode, store, {}, kitchen = RecipeKitchen(photosReady = true))
                }
            }
        }
    }

    private fun scrollTo(matcher: SemanticsMatcher) =
        rule
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToNode(matcher)

    @Test
    fun theDishPhotoEnlargesWithItsCreditThenTheRecipeComesBack() {
        show(fixture.cache())
        rule.onNodeWithContentDescription(dishPhoto).assertIsDisplayed().performClick()
        rule.onNodeWithText("Spaghetti nappés de tomates cerises").assertIsDisplayed()
        rule.onNodeWithText(credit).assertIsDisplayed()
        rule.onNode(hasContentDescription("Fermer") and hasAnyPhotoSheet()).performClick()
        rule.onNodeWithText(credit).assertDoesNotExist()
        rule.onNodeWithContentDescription(dishPhoto).assertIsDisplayed()
    }

    private fun hasAnyPhotoSheet() =
        SemanticsMatcher("dans la feuille de la photo") { node ->
            generateSequence(node.parent) { it.parent }.any {
                it.config.getOrNull(SemanticsProperties.TestTag) == "photoSheet"
            }
        }

    @Test
    fun aStepKeepsItsCheckboxNextToItsPhoto() {
        show(fixture.cache())
        scrollTo(hasContentDescription(panPhoto))
        rule.onNodeWithTag(recipeStepTag(0)).assertIsOff()
        rule.onNodeWithContentDescription(panPhoto).performClick()
        rule.onNodeWithText("Tomates cerises fondantes dans la poêle").assertIsDisplayed()
        rule.onNodeWithTag(recipeStepTag(0)).assertIsOff()
    }

    @Test
    fun anIllustratedIngredientIsCheckedByATapAndEnlargedByALongPress() {
        show(fixture.cache())
        val row = recipeIngredientTag(1)
        scrollTo(hasTestTag(row))
        rule.onNodeWithTag(row).assertIsOff().performClick()
        rule.onNodeWithTag(row).assertIsOn().performTouchInput { longClick() }
        rule.onNodeWithTag(row).assertIsOn()
        rule.onNodeWithText("Agrandir la photo").performClick()
        rule.onNodeWithText(credit).assertIsDisplayed()
    }

    @Test
    fun talkBackEnlargesOnlyIllustratedIngredients() {
        show(fixture.cache())

        fun actions(index: Int) =
            rule
                .onNodeWithTag(recipeIngredientTag(index))
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsActions.CustomActions)
                .orEmpty()
        scrollTo(hasTestTag(recipeIngredientTag(1)))
        assertTrue(actions(0).isEmpty())
        val action = actions(1).single()
        assertEquals("Agrandir la photo", action.label)
        val row = rule.onNodeWithTag(recipeIngredientTag(1)).fetchSemanticsNode().config
        assertEquals("Agrandir la photo", row[SemanticsActions.OnLongClick].label)
        rule.runOnIdle { action.action() }
        rule.onNodeWithText(credit).assertIsDisplayed()
    }

    @Test
    fun offlineTheRecipeKeepsItsStandardPhotosAndNoHole() {
        show(fixture.cache(offline = { true }))
        rule.onNodeWithText("Ingrédients principaux · photo du plat à venir").assertIsDisplayed()
        scrollTo(hasTestTag(recipeIngredientTag(1)))
        rule.onAllNodesWithTag(TAG_MENU_THUMBNAIL, useUnmergedTree = true).fetchSemanticsNodes().let {
            assertTrue(it.isEmpty())
        }
        rule.onNodeWithTag("$TAG_PRODUCT_PHOTO.cherry-tomato", useUnmergedTree = true).assertExists()
        scrollTo(hasTestTag(recipeStepTag(1)))
        rule.onNodeWithContentDescription(panPhoto).assertDoesNotExist()
        // Agrandir reste possible : la photo standard, avec sa provenance.
        scrollTo(hasTestTag(recipeIngredientTag(1)))
        rule.onNodeWithTag(recipeIngredientTag(1)).performTouchInput { longClick() }
        rule.onNodeWithText("Agrandir la photo").performClick()
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText("Illustration Parcourses")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun aPhotoReceivedLaterAppearsByItself() {
        var offline = true
        val cache = fixture.cache(offline = { offline })
        show(cache)
        rule.onNodeWithContentDescription(dishPhoto).assertDoesNotExist()
        offline = false
        cache.prefetch(
            "menus",
            fixture.entry
                .toMenuEntry()!!
                .recipe.images,
        )
        rule.waitUntil(5_000) { rule.onAllNodes(hasContentDescription(dishPhoto)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun losingAccessClosesTheEnlargedPhotoAndRemovesIt() {
        val missing = mutableSetOf<String>()
        val cache = fixture.cache(missing = missing)
        show(cache)
        rule.onNodeWithContentDescription(dishPhoto).performClick()
        rule.onNodeWithText(credit).assertIsDisplayed()
        missing += listOf(fixture.dish, fixture.pan, fixture.tomatoes)
        runBlocking { cache.reconcile(fixture.ACCOUNT, emptySet()) }
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(credit)).fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription(dishPhoto).assertDoesNotExist()
        rule.onNodeWithText("Ingrédients principaux · photo du plat à venir").assertIsDisplayed()
    }

    @Test
    fun theListSheetShowsThePhotosReadOnly() {
        show(fixture.cache(), RecipeDetailMode.Shopping)
        rule.onNodeWithContentDescription(dishPhoto).assertIsDisplayed()
        val row = recipeIngredientTag(1)
        scrollTo(hasTestTag(row))
        val config = rule.onNodeWithTag(row).fetchSemanticsNode().config
        assertNull(config.getOrNull(SemanticsProperties.ToggleableState))
        rule.onNodeWithTag(row).performTouchInput { longClick() }
        rule.onNodeWithText("Agrandir la photo").performClick()
        rule.onNodeWithText(credit).assertIsDisplayed()
    }

    @Test
    fun largeTextKeepsTheDishPhoto() {
        show(fixture.cache(), fontScale = 2f)
        rule.onNodeWithContentDescription(dishPhoto).assertIsDisplayed()
    }
}
