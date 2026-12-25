package fr.parcourses.feature.shopping

import androidx.activity.ComponentDialog
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.feature.shopping.recipes.ListRecipe
import fr.parcourses.feature.shopping.recipes.ListRecipes
import fr.parcourses.feature.shopping.recipes.RecipeSheetTarget
import fr.parcourses.feature.shopping.recipes.RecipeUse
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Menu d'appui long, actions TalkBack et feuille de recette du mode courses (#181). */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h1400dp-xxhdpi")
class ShoppingRecipesScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val opened = mutableListOf<Pair<String, String>>()
    private var closed = 0
    private var tipDismissed = 0
    private val notFound = mutableListOf<String>()

    private val tomatoes = ShoppingRow("t", "Tomates", "800 g", isChecked = false, aisleId = "produce")
    private val oil = ShoppingRow("h", "Huile d'olive", "60 ml", isChecked = false, aisleId = "grocery")
    private val coffee = ShoppingRow("c", "Café moulu", "250 g", isChecked = false, aisleId = "grocery")
    private val onions = ShoppingRow("o", "Oignons", "2 pièce(s)", isChecked = true, aisleId = "produce")
    private val capers = ShoppingRow("k", "Câpres", null, isChecked = false, aisleId = "grocery")

    private fun recipe(
        id: String,
        date: String,
        name: String,
    ) = ListRecipe(id, date, 0, 4.0, 1, JsonObject(mapOf("name" to JsonPrimitive(name))))

    private val listRecipes =
        ListRecipes(
            listId = "l",
            recipes =
                listOf(
                    recipe(NICE, "2026-12-11", "Salade niçoise"),
                    recipe(RATA, "2026-12-09", "Ratatouille"),
                    recipe("e3", "2026-12-10", "Soupe"),
                    recipe("e4", "2026-12-12", "Tarte"),
                ),
            uses =
                listOf(
                    RecipeUse("t", RATA, listOf(0), 500.0, "g", "500 g"),
                    RecipeUse("t", NICE, listOf(1), 300.0, "g", "300 g"),
                    RecipeUse("h", RATA, listOf(4), 40.0, "ml", "40 ml"),
                    RecipeUse("o", RATA, listOf(3), 2.0, "pièce(s)", "2 pièce(s)"),
                    RecipeUse("k", RATA, listOf(5), 1.0, "pièce(s)", "1 pièce(s)"),
                    RecipeUse("k", NICE, listOf(6), 1.0, "pièce(s)", "1 pièce(s)"),
                    RecipeUse("k", "e3", listOf(), 1.0, "pièce(s)", "1 pièce(s)"),
                    RecipeUse("k", "e4", listOf(), 1.0, "pièce(s)", "1 pièce(s)"),
                ),
        )

    private fun state(
        listRecipes: ListRecipes? = this.listRecipes,
        fromBatch: Boolean = true,
        sheet: RecipeSheetTarget? = null,
        tip: Boolean = false,
        notFoundRows: List<ShoppingRow> = emptyList(),
    ): ShoppingUiState {
        val toBuy =
            listOf(tomatoes, oil, coffee, capers, onions).filter { row ->
                notFoundRows.none { it.id == row.id }
            }
        return ShoppingUiState(
            isLoaded = true,
            name = "Menus",
            storeName = "Magasin du centre",
            toBuy = toBuy,
            notFound = notFoundRows,
            sections = listOf(ShoppingSection("produce", "Fruits et légumes", toBuy)),
            knowledge = RouteKnowledge.Unknown,
            listRecipes = listRecipes,
            listFromBatch = fromBatch,
            recipeSheet = sheet,
            showsRecipeTip = tip,
        )
    }

    private fun show(state: ShoppingUiState) {
        val actions =
            ShoppingActions(
                onNotFound = { notFound += it.id },
                onOpenRecipe = { item, entry -> opened += item to entry },
                onCloseRecipe = { closed++ },
                onDismissRecipeTip = { tipDismissed++ },
            )
        rule.setContent { ParcoursesTheme { ShoppingScreen(state, TextFieldState(), actions, announce = {}) } }
    }

    private fun SemanticsNodeInteraction.customActionLabels() =
        fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()
            .map { it.label }

    private fun SemanticsNodeInteraction.invokeCustomAction(label: String) {
        val action = fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        rule.runOnUiThread { action.action() }
    }

    @Test
    fun twoRecipesComeAfterTheExistingEntriesInMenuOrder() {
        show(state())
        rule.onNodeWithContentDescription("Tomates, 800 g").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_NOT_FOUND).assertExists()
        rule.onNodeWithTag(TAG_ROW_MENU_QUANTITY).assertExists()
        rule.onNodeWithTag(rowMenuRecipeTag(RATA)).assert(hasText("Recette « Ratatouille »", substring = true))
        // Repas du mercredi 9 et du vendredi 11 décembre 2026 : quantité de la recette, puis son jour.
        rule.onNodeWithText("500 g · mercredi 9 déc.", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(rowMenuRecipeTag(NICE)).assertExists()
        rule.onNodeWithText("300 g · vendredi 11 déc.", useUnmergedTree = true).assertExists()

        rule.onNodeWithTag(rowMenuRecipeTag(NICE)).performClick()
        assertEquals(listOf("t" to NICE), opened)
        rule.onNodeWithTag(TAG_ROW_MENU).assertDoesNotExist()
    }

    @Test
    fun aRowWithoutRecipeKeepsTodaysMenu() {
        show(state())
        rule.onNodeWithContentDescription("Café moulu, 250 g").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_NOT_FOUND).assertExists()
        rule.onNodeWithTag(TAG_ROW_MENU_RECIPES).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ROW_MENU_UNAVAILABLE).assertDoesNotExist()
    }

    @Test
    fun moreThanThreeRecipesGiveOneGroupedEntry() {
        show(state())
        rule.onNodeWithContentDescription("Câpres").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_RECIPES).assert(hasText("Recettes (4)")).performClick()
        // La feuille s'ouvre sur la première recette du menu (date la plus proche).
        assertEquals(listOf("k" to RATA), opened)
    }

    @Test
    fun aCheckedRowWithARecipeHasTheRecipeOnly() {
        show(state())
        rule.onNodeWithContentDescription("Oignons, 2 pièce(s)").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU).assertExists()
        rule.onNodeWithTag(TAG_ROW_MENU_NOT_FOUND).assertDoesNotExist()
        rule.onNodeWithTag(rowMenuRecipeTag(RATA)).performClick()
        assertEquals(listOf("o" to RATA), opened)
    }

    @Test
    fun aCheckedRowWithoutRecipeHasNoMenu() {
        show(state(listRecipes = listRecipes.copy(uses = emptyList())))
        rule.onNodeWithContentDescription("Oignons, 2 pièce(s)").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU).assertDoesNotExist()
    }

    @Test
    fun aNotFoundRowOffersItsRecipes() {
        show(state(notFoundRows = listOf(oil)))
        val row = rule.onNodeWithContentDescription("Huile d'olive, 60 ml")
        assertEquals(listOf("Recette Ratatouille"), row.customActionLabels())
        row.performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_NOT_FOUND).assertDoesNotExist()
        rule.onNodeWithTag(rowMenuRecipeTag(RATA)).performClick()
        assertEquals(listOf("h" to RATA), opened)
    }

    @Test
    fun offlineWithoutCacheShowsADisabledEntry() {
        show(state(listRecipes = null, fromBatch = true))
        val row = rule.onNodeWithContentDescription("Tomates, 800 g")
        assertEquals(listOf("Pas trouvé", "Modifier la quantité et le rayon"), row.customActionLabels())
        row.performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_UNAVAILABLE).assertIsNotEnabled()
        rule.onNodeWithText("Hors connexion, jamais chargées ici", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aHandMadeListOfflineShowsNothing() {
        show(state(listRecipes = null, fromBatch = false))
        rule.onNodeWithContentDescription("Tomates, 800 g").performTouchInput { longClick() }
        rule.onNodeWithTag(TAG_ROW_MENU_UNAVAILABLE).assertDoesNotExist()
    }

    @Test
    fun talkBackHasOneActionPerRecipeAfterTheExistingOnes() {
        show(state())
        val row = rule.onNodeWithContentDescription("Tomates, 800 g")
        assertEquals(
            listOf(
                "Pas trouvé",
                "Modifier la quantité et le rayon",
                "Recette Ratatouille",
                "Recette Salade niçoise",
            ),
            row.customActionLabels(),
        )
        row.invokeCustomAction("Recette Salade niçoise")
        assertEquals(listOf("t" to NICE), opened)

        val checked = rule.onNodeWithContentDescription("Oignons, 2 pièce(s)")
        assertEquals(listOf("Décocher", "Recette Ratatouille"), checked.customActionLabels())

        val grouped = rule.onNodeWithContentDescription("Câpres")
        assertTrue("Recettes" in grouped.customActionLabels())
    }

    @Test
    fun theSheetShowsTheShareOfThisRecipeAndTheOtherOne() {
        show(state(sheet = RecipeSheetTarget("t", RATA)))
        rule.onNodeWithTag(TAG_RECIPE_SHEET).assertExists()
        rule
            .onNodeWithTag(TAG_RECIPE_USE_CARD)
            .assert(
                hasContentDescription(
                    "Pour cette recette : 500 g de tomates, sur 800 g dans la liste · le reste : Salade niçoise",
                ),
            )
        rule.onNodeWithTag(recipeChipTag(NICE)).assert(hasText("Salade niçoise · 300 g")).performClick()
        assertEquals(listOf("t" to NICE), opened)
        // « Fermer » : l'action est appelée sans attendre la fin de l'animation de la feuille.
        val close = rule.onNodeWithContentDescription("Fermer").fetchSemanticsNode().config[SemanticsActions.OnClick]
        rule.runOnUiThread { close.action?.invoke() }
        assertEquals(1, closed)
    }

    /** Rotation : la cible vit dans l'état du modèle, la feuille est reposée à l'identique après recréation. */
    @Test
    fun theSheetSurvivesARotation() {
        val restoration = StateRestorationTester(rule)
        val actions = ShoppingActions(onCloseRecipe = { closed++ })
        restoration.setContent {
            ParcoursesTheme {
                ShoppingScreen(state(sheet = RecipeSheetTarget("t", RATA)), TextFieldState(), actions, announce = {})
            }
        }
        rule.onNodeWithTag(TAG_RECIPE_SHEET).assertExists()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_RECIPE_SHEET).assertExists()
        rule.onNodeWithTag(TAG_RECIPE_USE_CARD).assertExists()
        assertEquals(0, closed)
    }

    /** Retour (prédictif compris) : il ferme la feuille, pas le mode courses. */
    @Test
    fun backClosesTheSheetOnly() {
        var back = 0
        val actions = ShoppingActions(onBack = { back++ }, onCloseRecipe = { closed++ })
        rule.setContent {
            ParcoursesTheme {
                ShoppingScreen(state(sheet = RecipeSheetTarget("t", RATA)), TextFieldState(), actions, announce = {})
            }
        }
        rule.onNodeWithTag(TAG_RECIPE_SHEET).assertExists()
        // Retour reçu par la fenêtre de la feuille : le geste prédictif passe par le même `OnBackPressedDispatcher`.
        val sheet = ShadowDialog.getLatestDialog() as ComponentDialog
        rule.runOnUiThread { sheet.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertEquals(1, closed)
        assertEquals(0, back)
    }

    @Test
    fun theSheetIsNotShownWhenTheItemLostTheRecipe() {
        show(state(sheet = RecipeSheetTarget("c", RATA)))
        rule.onNodeWithTag(TAG_RECIPE_SHEET).assertDoesNotExist()
    }

    @Test
    fun theTipIsShownOnceAndClosable() {
        show(state(tip = true))
        rule.onNodeWithText("Un doute sur un ingrédient ?").assertIsDisplayed()
        rule.onNodeWithTag(TAG_RECIPE_TIP_CLOSE).performClick()
        assertEquals(1, tipDismissed)
    }

    @Test
    fun partitiveElidesBeforeAVowel() {
        assertEquals("de tomates", partitive("Tomates"))
        assertEquals("d’huile d'olive", partitive("Huile d'olive"))
        assertEquals("d’oignons", partitive("oignons"))
    }

    private companion object {
        const val RATA = "e1"
        const val NICE = "e2"
    }
}
