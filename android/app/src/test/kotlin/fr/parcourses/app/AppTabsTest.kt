package fr.parcourses.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Clock

/** Les quatre onglets et la vue Compte de bout en bout dans l'app, build sans Supabase donc sans compte (#212). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-xxhdpi")
class AppTabsTest {
    private val rule = createComposeRule()

    private val restoration = StateRestorationTester(rule)
    private val container =
        AppContainer(RuntimeEnvironment.getApplication(), config = null) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }

    /** Base fermée après le démontage de l'app, pas avant. */
    @get:Rule
    val rules = closeAfterCompose(rule) { container.database.close() }

    @Before
    fun setUp() {
        runBlocking {
            container.categories.seedIfNeeded()
            container.lists.createList("Semaine", Clock.System.now())
        }
        restoration.setContent { ParcoursesTheme { ParcoursesNavHost(container) } }
    }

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

    /** Supprimée depuis Aujourd'hui, une liste ouverte dans Listes n'y laisse pas « Liste introuvable ». */
    @Test
    fun aListDeletedFromTodayLeavesItsTab() {
        openListFromToday()
        tab(AppTab.Today).performClick()
        rule.onNodeWithTag("lists").performScrollToNode(hasText("Semaine"))
        // Appui long : le menu de la liste, comme le menu contextuel d'iOS.
        rule.onNodeWithText("Semaine").performTouchInput { longClick() }
        rule.onNodeWithText("Supprimer").performClick()
        waitForText("Aucune liste")
        tab(AppTab.Lists).performClick()
        // L'onglet, hors écran, n'apprend la suppression qu'à son retour : « Liste introuvable » peut passer un instant.
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Liste introuvable").fetchSemanticsNodes().isEmpty() &&
                rule.onAllNodesWithText("Mes listes").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Mes listes").assertIsDisplayed()
    }

    /** Liste vide : la saisie prend le focus à l'ouverture, pas au retour d'un autre onglet. */
    @Test
    fun theKeyboardStaysClosedWhenReturningToAnEmptyList() {
        openListFromToday()
        rule.waitUntil(5_000) { rule.onAllNodes(isFocused() and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        tab(AppTab.Menus).performClick()
        tab(AppTab.Lists).performClick()
        rule.onNodeWithTag("quickEntry").assertIsDisplayed()
        rule.waitForIdle()
        rule.onNode(isFocused() and hasSetTextAction()).assertDoesNotExist()
    }

    /** Sans compte, Menus et Recettes restent visibles et s'expliquent ; sans serveur, pas de « Se connecter ». */
    @Test
    fun menusAndRecipesExplainThemselvesWithoutAnAccount() {
        for (tab in listOf(AppTab.Menus, AppTab.Recipes)) {
            tab(tab).performClick()
            rule.onNodeWithTag("menusSignedOut").assertIsDisplayed()
            rule.onNodeWithTag("menusSignIn").assertDoesNotExist()
        }
    }

    /** Compte, sans serveur : la pastille y mène depuis chaque onglet, À propos seul, gardé à la rotation. */
    @Test
    fun theBadgeLeadsToAboutFromEveryTabAndBack() {
        for (tab in AppTab.entries) {
            tab(tab).performClick()
            rule.onNodeWithContentDescription("À propos").assertDoesNotExist()
            rule.onNodeWithTag("lists-account").performClick()
            rule.onNodeWithTag(TAG_ACCOUNT_SIGN_IN).assertDoesNotExist()
            rule.onNodeWithTag(TAG_ACCOUNT_BACK).performClick()
            tab(tab).assertIsSelected()
        }
        rule.onNodeWithTag("lists-account").performClick()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT).performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Confidentialité").assertIsDisplayed()
        rule.onNodeWithContentDescription("Retour").performClick()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT).assertIsDisplayed()
        Espresso.pressBack()
        tab(AppTab.entries.last()).assertIsSelected()
    }
}
