package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.LocalDate
import kotlin.uuid.Uuid

/** Recette ouverte par-dessus les onglets (#212) : rotation, retrait du calendrier, changement de compte. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class CookingRecipeTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private val gateway = MenusStateTest.MenusGateway(snapshot("Gratin"))
    private val preferences =
        RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }
    private lateinit var navigation: AppNavigation
    private lateinit var menus: MenusState
    private var account by mutableStateOf<String?>("a")

    private fun snapshot(vararg dishes: String) =
        Json
            .parseToJsonElement(
                """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[${
                    dishes.joinToString {
                        """{"id":"$it","calendar_id":"cal","date":"${LocalDate.now()}","servings":2,"revision":1,
                        "recipe":{"name":"$it","recipeIngredient":[],"recipeInstructions":[${
                            (1..12).joinToString { step -> """{"text":"Étape numéro $step, remuer doucement."}""" }
                        }]}}"""
                    }
                }]}""",
            ).jsonObject

    private fun snapshotWithCopy() =
        JsonObject(
            snapshot("Gratin") +
                Json
                    .parseToJsonElement(
                        """{"favorites":[{"id":"f1","servings":2,"created_at":"2026-12-01T10:00:00Z",
                        "recipe":{"name":"Copie","recipeInstructions":[{"text":"Cuire"}]}}]}""",
                    ).jsonObject,
        )

    /** Même montage que `ParcoursesNavHost` : compte suivi, menus du compte, recette par-dessus. */
    private fun show() {
        restoration.setContent {
            navigation = rememberAppNavigation()
            val switches = followAccount(AccountKind.Email, account, navigation)
            menus = remember(switches) { MenusState(gateway, preferences, {}) }
            LaunchedEffect(menus) { menus.reload() }
            ParcoursesTheme { CookingRecipe(navigation, menus) }
        }
        rule.waitUntil(5_000) { menus.hasSnapshot }
    }

    private fun openGratin() {
        rule.runOnIdle { navigation.cook(menus.entries.single { it.id == "Gratin" }) }
        rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun aRotationKeepsTheRecipeAtItsStep() {
        show()
        openGratin()
        rule.onNode(LIST).performScrollToNode(hasTestTag(recipeStepTag(9)))
        rule.onNodeWithTag(recipeStepTag(9)).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(recipeStepTag(9)).assertIsDisplayed()
    }

    /** Retrait d'une copie (#235) à confirmer, puis rotation : la question est encore là, au-dessus de la recette. */
    @Test
    fun aRotationKeepsTheRemovalQuestionAboveTheRecipe() {
        gateway.snapshot = snapshotWithCopy()
        show()
        rule.runOnIdle { navigation.recipe = "f1" }
        rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE).performClick()
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
        // Chaque dialogue est une fenêtre : la question doit être la dernière montrée.
        val question = rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).fetchSemanticsNode()
        val window = (question.root as ViewRootForTest).view.rootView
        rule.runOnIdle { assertSame(window, ShadowDialog.getLatestDialog().window?.decorView) }
        rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).performClick()
        rule.waitUntil(5_000) { "favorite_remove" in gateway.done }
    }

    /** Copie quittée avec sa question ouverte (notification, lien) : rouverte, elle ne la repose pas. */
    @Test
    fun theRemovalQuestionIsForgottenWithItsRecipe() {
        gateway.snapshot = snapshotWithCopy()
        show()
        rule.runOnIdle { navigation.recipe = "f1" }
        rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
        // Remplacée par une autre recette, ou seulement fermée.
        for (next in listOf("Gratin", null)) {
            rule.onNodeWithTag(TAG_RECIPE_FAVORITE).performClick()
            rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).assertIsDisplayed()
            rule.runOnIdle { navigation.recipe = next }
            rule.waitForIdle()
            rule.runOnIdle { navigation.recipe = "f1" }
            rule.waitUntil(5_000) { rule.onAllNodes(LIST).fetchSemanticsNodes().isNotEmpty() }
            rule.runOnIdle { assertEquals("f1", navigation.recipe) }
            rule.onNodeWithTag(TAG_RECIPE_DETAIL).assertIsDisplayed()
            rule.onNodeWithTag(TAG_RECIPE_FAVORITE_REMOVE).assertDoesNotExist()
        }
    }

    /** #408 : « Plat suivant » saute les plats cuisinés ; tous cuisinés, il n'y a plus rien à proposer. */
    @Test
    fun theNextDishSkipsTheCookedOnes() =
        runBlocking {
            fun dish(
                id: String,
                day: String,
                position: Int,
            ) = """{"id":"$id","calendar_id":"cal","date":"$day","position":$position,"revision":1,
                "recipe":{"name":"$id","recipeInstructions":[{"text":"Cuire."}]}}"""
            val dishes = listOf(dish("e1", "2026-12-10", 0), dish("e2", "2026-12-10", 1), dish("e3", "2026-12-11", 0))
            gateway.snapshot = Json.parseToJsonElement("""{"calendars":[],"entries":$dishes}""").jsonObject
            val state = MenusState(gateway, preferences, {})
            state.reload()

            suspend fun nextOnceCooked(id: String): String? {
                state.progress.toggleStep(id, 1, 0)
                state.refreshCooked()
                return state.kitchen("e1", AppTab.Menus, LocalDate.of(2026, 12, 10)) {}.upNext?.id
            }
            assertEquals("plat courant terminé", "e2", nextOnceCooked("e1"))
            assertEquals("e3", nextOnceCooked("e2"))
            assertNull(nextOnceCooked("e3"))
        }

    /** Recette terminée puis remplacée sans être fermée (notification d'un minuteur) : déjà « cuisinée » (#408). */
    @Test
    fun aRecipeReplacedByAnotherCountsAsCooked() {
        gateway.snapshot = snapshot("Curry", "Gratin")
        show()
        openGratin()
        rule.runOnIdle {
            repeat(12) { menus.progress.toggleStep("Gratin", 1, it) }
            navigation.recipe = "Curry"
        }
        rule.waitUntil(5_000) { menus.cooked == setOf("Gratin") }
    }

    @Test
    fun aRecipeRemovedElsewhereClosesAndSaysSo() {
        show()
        openGratin()
        gateway.snapshot = snapshot("Curry")
        rule.runOnIdle { runBlocking { menus.reload() } }
        rule.waitUntil(5_000) { rule.onAllNodesWithText(GONE).fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { assertNull(navigation.recipe) }
        rule.onNodeWithTag(TAG_RECIPE_DETAIL).assertDoesNotExist()
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithText(GONE).assertDoesNotExist()
    }

    /** D'un compte e-mail à un autre, le type ne change pas : rien de l'ancien ne reste pour autant. */
    @Test
    fun anotherEmailAccountStartsWithItsOwnMenus() {
        show()
        openGratin()
        val before = menus
        restoration.emulateSavedInstanceStateRestore()
        rule.waitUntil(5_000) { menus.hasSnapshot }
        rule.runOnIdle {
            assertEquals("même compte", "Gratin", navigation.recipe)
            assertNotSame(before, menus)
        }
        // Session relue : identifiant inconnu un instant, puis le même.
        val same = menus
        rule.runOnIdle { account = null }
        rule.runOnIdle { account = "a" }
        rule.runOnIdle { assertSame(same, menus) }

        gateway.account = Uuid.random()
        gateway.snapshot = snapshot("Curry")
        rule.runOnIdle { account = "b" }
        rule.runOnIdle {
            assertNotSame(same, menus)
            assertNull(navigation.recipe)
            assertEquals(1, navigation.stack(AppTab.Menus).size)
        }
        rule.waitUntil(5_000) { menus.hasSnapshot }
        rule.runOnIdle { assertEquals(listOf("Curry"), menus.entries.map { it.id }) }
        rule.onNodeWithText(GONE).assertDoesNotExist()
    }

    @Test
    fun theAccountIdentifierIsReadAgainAtEachSessionChange() =
        runBlocking {
            val kind = MutableStateFlow(AccountKind.Email)
            val changes = MutableStateFlow(0)
            var id = "a"
            val seen = mutableListOf<String?>()
            val reading = launch { emailAccountIds(kind, changes) { id }.take(3).toList(seen) }
            try {
                withTimeout(10_000) {
                    while (seen.size < 1) yield()
                    id = "b"
                    changes.value++
                    while (seen.size < 2) yield()
                    kind.value = AccountKind.Anonymous
                    reading.join()
                }
            } finally {
                reading.cancel()
            }
            assertEquals(listOf("a", "b", null), seen)
        }

    private companion object {
        const val GONE = "Cette recette n'est plus au menu"
        val LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    }
}
