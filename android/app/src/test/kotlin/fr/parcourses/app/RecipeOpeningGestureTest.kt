package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Un geste pendant la montée de la recette ne la referme pas (#258) ; les fermetures voulues restent. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class RecipeOpeningGestureTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)

    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val entry =
        Json
            .parseToJsonElement(
                """{"id":"e1","date":"2026-12-17","servings":2,"revision":1,"recipe":{"name":"Gratin",
                "recipeIngredient":[],"recipeInstructions":[${
                    (1..12).joinToString { """{"text":"Remuer doucement, numéro $it."}""" }
                }]}}""",
            ).jsonObject

    private var open by mutableStateOf(false)
    private var back: OnBackPressedDispatcher? = null

    /** Fenêtre de la feuille, voile compris. */
    private val sheet get() = rule.onNode(isRoot() and hasAnyDescendant(hasTestTag(TAG_RECIPE_DETAIL)))

    @Before
    fun setContent() {
        val store = RecipeProgressStore(preferences, { "a" })
        restoration.setContent {
            ParcoursesTheme {
                if (open) {
                    val banner = @Composable {
                        back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                    }
                    RecipeDetailSheet(entry, store, RecipeKitchen(), banner) { open = false }
                }
            }
        }
    }

    /** Ouvre la recette et arrête l'horloge [delay] ms après sa première image. */
    private fun openFor(delay: Long) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { open = true }
        var frames = 0
        while (rule.onAllNodesWithTag(TAG_RECIPE_DETAIL).fetchSemanticsNodes().isEmpty()) {
            assertTrue("la recette ne s'affiche pas", frames++ < MAX_FRAMES)
            rule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
        }
        rule.mainClock.advanceTimeBy(delay)
    }

    private fun settle() {
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    private fun swipe(
        from: Float,
        to: Float,
        duration: Long,
    ) = sheet.performTouchInput { swipe(Offset(centerX, height * from), Offset(centerX, height * to), duration) }

    /** [gesture] à chaque moment de la montée : la recette finit ouverte, et en haut. */
    private fun assertStaysOpen(
        until: Long = RISE_MS,
        gesture: () -> Unit,
    ) {
        for (delay in 0L..until step 10) {
            openFor(delay)
            gesture()
            settle()
            assertTrue("geste à $delay ms", open)
            val top =
                rule
                    .onNodeWithTag(TAG_RECIPE_DETAIL)
                    .fetchSemanticsNode()
                    .positionInRoot.y
            val height = sheet.fetchSemanticsNode().size.height
            assertTrue("geste à $delay ms : haut à $top sur $height", top < height * TOP)
            rule.runOnUiThread { open = false }
            rule.waitForIdle()
        }
    }

    @Test
    fun aQuickSwipeUpWhileTheRecipeOpensKeepsIt() = assertStaysOpen { swipe(from = 0.8f, to = 0.3f, duration = 60) }

    @Test
    fun aSlowSwipeUpWhileTheRecipeOpensKeepsIt() = assertStaysOpen { swipe(from = 0.8f, to = 0.3f, duration = 200) }

    @Test
    fun aSwipeDownWhileTheRecipeRisesKeepsIt() =
        assertStaysOpen(until = 300) { swipe(from = 0.4f, to = 0.8f, duration = 60) }

    /** Écran tourné pendant la montée : la recette revient ouverte, et se referme par glissement. */
    @Test
    fun aRotationWhileTheRecipeOpensKeepsItClosable() {
        for (delay in listOf(0L, 100L, 300L)) {
            openFor(delay)
            rule.mainClock.autoAdvance = true
            restoration.emulateSavedInstanceStateRestore()
            rule.waitForIdle()
            assertTrue("rotation à $delay ms", open)
            swipe(from = 0.2f, to = 0.9f, duration = 200)
            rule.waitForIdle()
            assertFalse("glissement après une rotation à $delay ms", open)
        }
    }

    @Test
    fun aTapOnTheScrimWhileTheRecipeOpensKeepsIt() =
        assertStaysOpen { sheet.performTouchInput { click(Offset(centerX, height * 0.03f)) } }

    @Test
    fun backStillClosesTheRecipeWhileItOpens() {
        for (delay in listOf(0L, 100L, 200L, 400L)) {
            openFor(delay)
            rule.runOnUiThread { checkNotNull(back).onBackPressed() }
            settle()
            assertFalse("Retour à $delay ms", open)
        }
    }

    @Test
    fun anOpenRecipeStillClosesWithASwipeTheScrimOrBack() {
        val closings =
            mapOf(
                "glissement" to { swipe(from = 0.2f, to = 0.9f, duration = 200) },
                "voile" to { sheet.performTouchInput { click(Offset(centerX, 2f)) } },
                "Retour" to { rule.runOnUiThread { checkNotNull(back).onBackPressed() } },
            )
        for ((name, close) in closings) {
            openFor(0)
            settle()
            assertTrue(open)
            close()
            rule.waitForIdle()
            assertFalse(name, open)
        }
    }

    private companion object {
        const val MAX_FRAMES = 60
        const val RISE_MS = 500L
        const val TOP = 0.1f
    }
}
