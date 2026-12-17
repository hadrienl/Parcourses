package fr.parcourses.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Clock

/** Les quatre onglets de bout en bout dans l'app, build sans Supabase donc sans compte (#212). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class AppTabsTest {
    @get:Rule
    val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private val container =
        AppContainer(RuntimeEnvironment.getApplication(), config = null) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }

    @Before
    fun setUp() {
        runBlocking {
            container.categories.seedIfNeeded()
            container.lists.createList("Semaine", Clock.System.now())
        }
        restoration.setContent { ParcoursesTheme { ParcoursesNavHost(container) } }
    }

    @After
    fun tearDown() = container.database.close()

    private fun tab(tab: AppTab) = rule.onNodeWithTag("$TAG_ROOT_TAB.${tab.name}")

    private fun waitForText(text: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun openListFromToday() {
        waitForText("Semaine")
        rule.onNodeWithTag("lists").performScrollToNode(hasText("Semaine"))
        rule.onNodeWithText("Semaine").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("quickEntry").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Une liste de l'accueil s'ouvre dans Listes, barre visible ; sa pile attend pendant qu'on regarde ailleurs. */
    @Test
    fun aListOpensInItsTabAndWaitsThere() {
        tab(AppTab.Today).assertIsSelected()
        openListFromToday()
        tab(AppTab.Lists).assertIsSelected()

        tab(AppTab.Recipes).performClick()
        rule.onNodeWithTag("quickEntry").assertDoesNotExist()
        tab(AppTab.Lists).performClick()
        rule.onNodeWithTag("quickEntry").assertIsDisplayed()
        // Recréation de l'activité : même onglet, même écran.
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag("quickEntry").assertIsDisplayed()

        tab(AppTab.Lists).performClick()
        rule.onNodeWithText("Mes listes").assertIsDisplayed()
        Espresso.pressBack()
        tab(AppTab.Today).assertIsSelected()
    }

    /** Sans compte, Menus et Recettes restent visibles et s'expliquent ; sans serveur, pas de « Se connecter ». */
    @Test
    fun menusAndRecipesExplainThemselvesWithoutAnAccount() {
        for (tab in listOf(AppTab.Menus, AppTab.Recipes)) {
            tab(tab).performClick()
            rule.onNodeWithTag("menusSignedOut").assertIsDisplayed()
            rule.onNodeWithTag("menusSignIn").assertDoesNotExist()
            rule.onNodeWithContentDescription("À propos").performClick()
            rule.onNodeWithTag(TAG_ROOT_TABS).assertDoesNotExist()
            Espresso.pressBack()
            tab(tab).assertIsSelected()
        }
    }
}
