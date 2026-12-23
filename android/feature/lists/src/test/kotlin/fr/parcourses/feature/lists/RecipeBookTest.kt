package fr.parcourses.feature.lists

import android.app.Application
import android.graphics.Insets
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEqualTo
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Carnet de recettes (#226) : filtres, recherche, carte ouverte, états vides. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeBookTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()

    private fun dish(
        id: String,
        date: String,
        name: String,
        calendar: String = "cal",
    ) = MenuEntry(id, calendar, date, 0, 4.0, MenuRecipe(name, listOf("Sel"), RecipeTimes.of("PT20M", "PT15M", null)))

    private val snapshot =
        MenuSnapshot(
            calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner"), MenuCalendar("b", "Été", "viewer")),
            entries =
                listOf(
                    dish("gratin", "2026-12-09", "Gratin"),
                    dish("gratin2", "2026-12-30", "Gratin"),
                    dish("tarte", "2027-01-05", "Tarte"),
                    dish("glace", "2026-12-09", "Glace", calendar = "b"),
                ),
        )
    private var ui by mutableStateOf(
        MenusUi(snapshot, "cal", LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 9), cooked = setOf("gratin2")),
    )

    private fun show(menus: MenusUi = ui) {
        ui = menus
        rule.setContent {
            ParcoursesTheme { RecipeBook(ui, { events += it.id }, onOpenFavorite = { events += "copie " + it.id }) }
        }
    }

    private fun filter(option: RecipeBookFilter) = rule.onNodeWithTag("$TAG_RECIPE_BOOK_FILTER.${option.name}")

    private fun card(id: String) = rule.onNodeWithTag("$TAG_RECIPE_CARD.$id")

    @Test
    fun aFilterShowsItsRecipesAndOpensTheirLastDay() {
        show()
        filter(RecipeBookFilter.ThisWeek)
            .performClick()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Cette semaine, 1 recette")
        card("gratin").assertContentDescriptionEquals(
            "Gratin, 35 minutes, 4 parts, prévue aujourd'hui, déjà cuisinée, " +
                "Ingrédients principaux : sel",
        )
        card("tarte").assertDoesNotExist()
        card("glace").assertDoesNotExist()
        filter(RecipeBookFilter.All).performClick().assertIsSelected()
        card("tarte").assertExists()
        filter(RecipeBookFilter.Ready).performClick()
        rule.onNodeWithText("Aucune recette trouvée").assertExists()
        // Le dernier jour prévu s'ouvre, pas celui d'aujourd'hui.
        filter(RecipeBookFilter.Cooked).performClick()
        card("gratin").performClick()
        assertEquals(listOf("gratin2"), events)
    }

    /** Filtre « Cette semaine » choisi : la recherche trouve aussi la recette de janvier. */
    @Test
    fun searchingLooksInTheWholeBook() {
        show()
        filter(RecipeBookFilter.ThisWeek).performClick()
        rule.onNodeWithText("Calendrier « Menus du foyer »").assertExists()
        rule.onNodeWithTag(TAG_RECIPE_BOOK_SEARCH).performTextInput("tarté")
        rule.onNodeWithText("Recherche dans toutes les recettes").assertExists()
        filter(RecipeBookFilter.ThisWeek).assertDoesNotExist()
        card("tarte").assertExists()
        card("gratin").assertDoesNotExist()
        rule.onNodeWithContentDescription("Effacer la recherche").performClick()
        filter(RecipeBookFilter.ThisWeek).assertIsSelected()
        card("gratin").assertExists()
    }

    @Test
    fun withoutFavoriteTheBookSaysHowToAddOneAndLeadsToAllRecipes() {
        show()
        filter(RecipeBookFilter.Favorites).assertIsSelected().assertContentDescriptionEquals("Favoris, 0 recette")
        rule.onNodeWithTag(TAG_RECIPE_BOOK_EMPTY).assertDoesNotExist()
        rule.onNodeWithText("Pas encore de favori").assertExists()
        rule.onNodeWithTag("$TAG_FAVORITES_EMPTY.all").performScrollTo().performClick()
        filter(RecipeBookFilter.All).assertIsSelected()
        rule.onNodeWithTag(TAG_RECIPE_BOOK).performScrollToNode(hasTestTag("$TAG_RECIPE_CARD.tarte"))
    }

    @Test
    fun anEmptyBookWaitsForTheFirstSnapshot() {
        show(ui.copy(snapshot = MenuSnapshot(), calendarId = null, hasSnapshot = false))
        rule.onNodeWithTag(TAG_MENUS_LOADING).assertExists()
        rule.onNodeWithTag(TAG_RECIPE_BOOK_EMPTY).assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(error = "Menus indisponibles.") }
        rule.onNodeWithTag(TAG_MENUS_LOADING).assertDoesNotExist()
        rule.onNodeWithText("Menus indisponibles.").assertExists()
        rule.runOnIdle { ui = ui.copy(hasSnapshot = true, error = null) }
        rule.onNodeWithTag(TAG_FAVORITES_EMPTY).assertExists()
        filter(RecipeBookFilter.All).performClick()
        rule.onNodeWithText("Pas encore de recette").assertExists()
    }

    private fun favorite(
        id: String,
        name: String,
        vararg ingredients: String,
    ) = MenuFavorite(
        id,
        MenuRecipe(name, ingredients.toList(), RecipeTimes.of("PT20M", "PT15M", null)),
        4.0,
        "2026-12-01T10:00:00Z",
    )

    /** Copies de tous les calendriers (#235) : choisies d'office, une carte chacune, ouvertes à la place du plat. */
    @Test
    fun favoritesAreShownFirstAndOpenTheirCopy() {
        val favorites =
            listOf(
                favorite("f1", "Raclette", "Pommes de terre", "Raclette", "Jambon", "Cornichons"),
                favorite("f2", "Soupe"),
            )
        show(ui.copy(snapshot = snapshot.copy(favorites = favorites)))
        filter(RecipeBookFilter.Favorites).assertIsSelected().assertContentDescriptionEquals("Favoris, 2 recettes")
        // Les favoris viennent de tous les calendriers : aucun n'est nommé.
        rule.onNodeWithText("Calendrier « Menus du foyer »").assertDoesNotExist()
        card("gratin").assertDoesNotExist()
        rule
            .onNodeWithTag("$TAG_FAVORITE_CARD.Raclette")
            .assertContentDescriptionEquals(
                "Raclette, 35 minutes, 4 parts, avec Pommes de terre, Raclette, Jambon…",
            ).performClick()
        rule.onNodeWithTag("$TAG_FAVORITE_CARD.Soupe").assertContentDescriptionEquals("Soupe, 35 minutes, 4 parts")
        assertEquals(listOf("copie f1"), events)
    }

    /** Une recherche sépare les copies et les recettes des menus, chacune sous son titre. */
    @Test
    fun searchingGroupsFavoritesThenMenuRecipes() {
        show(ui.copy(snapshot = snapshot.copy(favorites = listOf(favorite("f1", "Tarte", "Pommes")))))
        rule.onNodeWithTag(TAG_RECIPE_BOOK_SEARCH).performTextInput("tarte")
        rule.onNodeWithText("Favoris").assertExists()
        rule.onNodeWithTag("$TAG_FAVORITE_CARD.Tarte").assertExists()
        // Petit écran : la suite de la liste n'est composée qu'une fois atteinte.
        val list = rule.onNodeWithTag(TAG_RECIPE_BOOK)
        list.performScrollToNode(hasText("Recettes des menus"))
        list.performScrollToNode(hasTestTag("$TAG_RECIPE_CARD.tarte"))
        // Trouvée par un ingrédient de la copie seulement.
        rule.onNodeWithTag(TAG_RECIPE_BOOK_SEARCH).performTextReplacement("pommes")
        rule.onNodeWithTag("$TAG_FAVORITE_CARD.Tarte").assertExists()
        rule.onNodeWithText("Recettes des menus").assertDoesNotExist()
        rule.onNodeWithTag(TAG_RECIPE_BOOK_SEARCH).performTextReplacement("zzz")
        rule.onNodeWithText("Aucune recette trouvée").assertExists()
    }

    private val longBook =
        ui.copy(
            snapshot = snapshot.copy(entries = (10..29).map { dish("r$it", "2026-12-$it", "r$it") }),
            today = LocalDate.of(2026, 12, 9),
        )

    /** Rotation : les menus sont relus, la liste attend donc son contenu avant de reprendre sa place. */
    @Test
    fun thePositionSurvivesARotationUntilAnotherFilterIsChosen() {
        val restoration = StateRestorationTester(rule)
        ui = longBook
        restoration.setContent { ParcoursesTheme { RecipeBook(ui, onOpen = {}) } }
        filter(RecipeBookFilter.All).performClick()
        rule.onNodeWithTag(TAG_RECIPE_BOOK).performScrollToNode(hasTestTag("$TAG_RECIPE_CARD.r25"))
        card("r25").assertIsDisplayed()
        rule.runOnIdle { ui = ui.copy(snapshot = MenuSnapshot(), calendarId = null, hasSnapshot = false) }
        restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle { ui = longBook }
        card("r25").assertIsDisplayed()
        rule.onNodeWithTag(TAG_RECIPE_BOOK_SEARCH).performTextInput("r")
        card("r10").assertIsDisplayed()
    }

    /** Deux colonnes, puis quatre : la rangée de même numéro contient d'autres recettes. */
    @Test
    @Config(qualifiers = "w1000dp-h400dp")
    fun theFirstRecipeStaysWhenTheNumberOfColumnsChanges() {
        val restoration = StateRestorationTester(rule)
        var width = 360.dp
        ui = longBook
        restoration.setContent {
            // Largeur relue à la recréation seulement, comme à la rotation.
            val shown = remember { width }
            ParcoursesTheme { Box(Modifier.width(shown)) { RecipeBook(ui, onOpen = {}) } }
        }
        filter(RecipeBookFilter.All).performClick()
        rule.onNodeWithTag(TAG_RECIPE_BOOK).performScrollToIndex(6)
        val top = card("r20").assertIsDisplayed().getUnclippedBoundsInRoot().top
        width = 1000.dp
        restoration.emulateSavedInstanceStateRestore()
        card("r20").assertIsDisplayed()
        width = 360.dp
        restoration.emulateSavedInstanceStateRestore()
        // Retour à la même rangée, pas à celle de « r18 », première de la sienne à quatre colonnes.
        card("r20").getUnclippedBoundsInRoot().top.assertIsEqualTo(top, "r20")
    }

    /** En fin de liste, la rangée demandée ne peut pas monter en haut : la recette retenue ne change pas pour autant. */
    @Test
    @Config(qualifiers = "w1000dp-h1000dp")
    fun theLastRowsStayAfterARotationAndBack() {
        val restoration = StateRestorationTester(rule)
        var width = 360.dp
        ui = longBook
        restoration.setContent {
            val shown = remember { width }
            ParcoursesTheme { Box(Modifier.width(shown)) { RecipeBook(ui, onOpen = {}) } }
        }
        filter(RecipeBookFilter.All).performClick()
        rule.onNodeWithTag(TAG_RECIPE_BOOK).performScrollToIndex(10)
        card("r18").assertIsNotDisplayed()
        width = 1000.dp
        restoration.emulateSavedInstanceStateRestore()
        card("r18").assertIsDisplayed()
        width = 360.dp
        restoration.emulateSavedInstanceStateRestore()
        card("r29").assertIsDisplayed()
        card("r18").assertIsNotDisplayed()
    }

    /** Les coches se lisent après les menus : la grille « Déjà cuisinées » attend, elle ne paraît pas vide. */
    @Test
    fun cookedRecipesKeepTheirPositionWhileTheirChecksAreRead() {
        val restoration = StateRestorationTester(rule)
        val cooked =
            longBook.copy(
                cooked =
                    longBook.snapshot.entries
                        .map { it.id }
                        .toSet(),
            )
        ui = cooked
        restoration.setContent { ParcoursesTheme { RecipeBook(ui, onOpen = {}) } }
        filter(RecipeBookFilter.Cooked).performClick()
        rule.onNodeWithTag(TAG_RECIPE_BOOK).performScrollToNode(hasTestTag("$TAG_RECIPE_CARD.r25"))
        rule.runOnIdle { ui = cooked.copy(cooked = emptySet(), cookedReady = false) }
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_RECIPE_BOOK_EMPTY).assertDoesNotExist()
        rule.runOnIdle { ui = cooked }
        card("r25").assertIsDisplayed()
    }

    @Test
    fun theLastResultStaysAboveTheKeyboard() {
        lateinit var view: View
        ui = longBook
        rule.setContent {
            view = LocalView.current
            ParcoursesTheme { RecipeBook(ui, onOpen = {}) }
        }
        filter(RecipeBookFilter.All).performClick()
        // La liste va jusqu'en bas, derrière le clavier ; sa fin, elle, doit s'en dégager.
        val lastCard = {
            rule.onNodeWithTag(TAG_RECIPE_BOOK).performTouchInput { repeat(LONG_SWIPES) { swipeUp() } }
            card("r29").getUnclippedBoundsInRoot().bottom
        }
        val before = lastCard()
        val keyboard = with(rule.density) { KEYBOARD.roundToPx() }
        rule.runOnIdle {
            val type = WindowInsets.Type.ime()
            val insets = WindowInsets.Builder().setInsets(type, Insets.of(0, 0, 0, keyboard)).setVisible(type, true)
            view.dispatchApplyWindowInsets(insets.build())
        }
        rule.waitForIdle()
        (before - lastCard()).assertIsEqualTo(KEYBOARD, "clavier")
    }

    private companion object {
        val KEYBOARD = 150.dp

        /** Assez de glissements pour atteindre la fin du carnet, d'où qu'on parte. */
        const val LONG_SWIPES = 12
    }
}
