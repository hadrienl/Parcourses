package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
