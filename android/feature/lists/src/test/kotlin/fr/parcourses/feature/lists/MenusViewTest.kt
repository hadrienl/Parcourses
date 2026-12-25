package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Écran Menus et vue jour (#226) : ce qui s'affiche, ce qui s'ouvre, ce que lit TalkBack. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusViewTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 9)
    private val events = mutableListOf<String>()

    private fun dish(
        id: String,
        date: String,
        name: String,
        total: String? = null,
    ) = MenuEntry(
        id,
        "cal",
        date,
        0,
        4.0,
        MenuRecipe(name, listOf("Courgettes"), RecipeTimes.of("PT20M", "PT15M", total), total),
        ready = true,
    )

    private val snapshot =
        MenuSnapshot(
            calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner"), MenuCalendar("b", "Été", "viewer")),
            entries =
                listOf(
                    dish("soup", "2026-12-07", "Soupe"),
                    dish("gratin", "2026-12-09", "Gratin"),
                    dish("beef", "2026-12-11", "Bœuf mariné", "PT12H35M"),
                ),
            batches =
                listOf(
                    MenuBatch("open", "cal", "list", "2026-12-07", "2026-12-13"),
                    MenuBatch("done", "cal", null, "2026-11-30", "2026-12-06", "2026-12-01T10:00:00Z"),
                    MenuBatch("other", "b", "list2", "2026-12-14", "2026-12-20"),
                ),
        )

    private var ui by mutableStateOf(MenusUi(snapshot, "cal", LocalDate.of(2026, 12, 7), today))

    private fun show(
        menus: MenusUi = ui,
        fontScale: Float = 1f,
    ) {
        ui = menus
        content(fontScale) {
            MenusView(
                ui,
                MenusActions(
                    onWeek = { ui = ui.copy(week = it) },
                    onCalendar = { events += "calendar $it" },
                    onDay = { events += "day $it" },
                    onCook = { events += "cook ${it.id}" },
                    onCreate = { events += "create" },
                    onAgents = { events += "agents" },
                    onShopping = { events += "shopping" },
                    onAccept = { events += "accept ${it.id}" },
                    onDecline = { events += "decline ${it.id}" },
                    onRetry = { events += "retry" },
                ),
            )
        }
    }

    private fun content(
        fontScale: Float = 1f,
        view: @Composable () -> Unit,
    ) = rule.setContent {
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) { ParcoursesTheme { view() } }
    }

    private fun scrollTo(matcher: SemanticsMatcher) = rule.onNodeWithTag(TAG_MENUS_WEEK).performScrollToNode(matcher)

    private fun tap(tag: String) {
        scrollTo(hasTestTag(tag))
        rule.onNodeWithTag(tag).performClick()
    }

    @Test
    fun pastDaysAreFoldedUntilAskedAndAgainAfterAnotherWeek() {
        show()
        val past = rule.onNodeWithTag(TAG_MENUS_PAST)
        past.assertContentDescriptionEquals("Jours passés, Lun. et mar. · 1 plat").assertHeightIsAtLeast(48.dp)
        past.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "masqués"))
        rule.onNodeWithTag("$TAG_MENUS_DAY.2026-12-07").assertDoesNotExist()
        past.performClick()
        past.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "affichés"))
        scrollTo(hasTestTag("$TAG_MENUS_DISH.soup"))
        tap(TAG_MENUS_NEXT)
        rule.onNodeWithTag(TAG_MENUS_PAST).assertDoesNotExist()
        tap(TAG_MENUS_THIS_WEEK)
        rule
            .onNodeWithTag(TAG_MENUS_PAST)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "masqués"))
    }

    @Test
    fun aPastWeekShowsAllItsDays() {
        show(ui.copy(week = LocalDate.of(2026, 11, 30)))
        rule.onNodeWithTag(TAG_MENUS_PAST).assertDoesNotExist()
        rule.onNodeWithText("Semaine dernière").assert(isHeading())
        scrollTo(hasTestTag("$TAG_MENUS_DAY.2026-11-30"))
    }

    @Test
    fun aDayAndADishOpen() {
        show()
        scrollTo(hasTestTag("$TAG_MENUS_DAY.2026-12-09"))
        rule
            .onNodeWithTag("$TAG_MENUS_DAY.2026-12-09")
            .assertContentDescriptionEquals("mercredi 9 décembre, aujourd'hui, 1 plat")
            .assert(isHeading())
        tap("$TAG_MENUS_DAY.2026-12-09")
        scrollTo(hasTestTag("$TAG_MENUS_DISH.gratin"))
        rule
            .onNodeWithTag("$TAG_MENUS_DISH.gratin")
            .assertContentDescriptionEquals("Gratin, 35 minutes, 4 parts, prêt à cuisiner")
        tap("$TAG_MENUS_DISH.gratin")
        scrollTo(hasTestTag("$TAG_MENUS_DAY.2026-12-10"))
        rule
            .onNodeWithTag("$TAG_MENUS_DAY.2026-12-10")
            .assertContentDescriptionEquals("jeudi 10 décembre, soirée libre")
        assertEquals(listOf("day 2026-12-09", "cook gratin"), events)
    }

    @Test
    fun aCookedDishSaysSo() {
        show(ui.copy(cooked = setOf("gratin")))
        scrollTo(hasTestTag("$TAG_MENUS_DISH.gratin"))
        rule
            .onNodeWithTag("$TAG_MENUS_DISH.gratin")
            .assertContentDescriptionEquals("Gratin, 35 minutes, 4 parts, prêt à cuisiner, cuisiné")
    }

    @Test
    fun preparedShoppingIsNotShownInTheCalendar() {
        show()
        // La recherche parcourt toute la liste paresseuse, même les éléments hors écran.
        assertThrows(AssertionError::class.java) { scrollTo(hasText("Courses préparées")) }
        rule.onNodeWithText("Ouvrir la liste").assertDoesNotExist()
        rule.onNodeWithText("Déclarer les achats terminés").assertDoesNotExist()
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsEnabled().performClick()
        assertEquals(listOf("shopping"), events)
    }

    @Test
    fun aViewerReadsWithoutShopping() {
        show(ui.copy(snapshot = snapshot.copy(calendars = listOf(MenuCalendar("cal", "Menus", "viewer")))))
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_MENUS_ACTIONS).performClick()
        rule.onNodeWithText("Partager").assertIsNotEnabled()
    }

    /** Refusée pendant une autre action, la lecture des membres ouvrirait une feuille vide (#369). */
    @Test
    fun sharingWaitsForTheRunningAction() {
        show()
        rule.onNodeWithTag(TAG_MENUS_ACTIONS).performClick()
        rule.onNodeWithText("Partager").assertIsEnabled()
        rule.runOnIdle { ui = ui.copy(busy = true) }
        rule.onNodeWithText("Partager").assertIsNotEnabled()
    }

    @Test
    fun shoppingNeedsTheNetwork() {
        show()
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsEnabled().performClick()
        assertEquals(listOf("shopping"), events)
        rule.runOnIdle { ui = ui.copy(offline = true) }
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsNotEnabled()
        rule.onNodeWithText("Hors connexion · dernière version reçue").assertExists()
    }

    /** Action ratée depuis le bas de l'écran : le message, en tête, doit se voir. */
    @Test
    fun anErrorScrollsBackToTheTop() {
        show()
        scrollTo(hasTestTag("$TAG_MENUS_DAY.2026-12-13"))
        rule.onNodeWithTag(TAG_MENUS_WEEK_TITLE).assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(error = "L’opération n’a pas abouti.") }
        rule.onNodeWithText("L’opération n’a pas abouti.").assertIsDisplayed()
    }

    /** Deuxième échec, même texte : l'écran remonte encore. */
    @Test
    fun theSameErrorAgainScrollsBackToo() {
        show(ui.copy(error = "L’opération n’a pas abouti.", errorCount = 1))
        scrollTo(hasTestTag("$TAG_MENUS_DAY.2026-12-13"))
        rule.onNodeWithText("L’opération n’a pas abouti.").assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(errorCount = 2) }
        rule
            .onNodeWithText("L’opération n’a pas abouti.")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun shoppingWaitsDuringAnotherAction() {
        show(ui.copy(busy = true))
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsNotEnabled()
        rule.runOnIdle { ui = ui.copy(busy = false) }
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertIsEnabled()
    }

    /** Calendrier choisi absent de l'instantané : ce n'est pas « aucun calendrier ». */
    @Test
    fun anUnknownCalendarIsNotTheEmptyState() {
        show(ui.copy(calendarId = "new"))
        rule.onNodeWithTag(TAG_MENUS_EMPTY).assertDoesNotExist()
        rule.onNodeWithTag(TAG_MENUS_LOADING).assertExists()
    }

    @Test
    fun theDayViewWaitsForTheFirstSnapshot() {
        ui = ui.copy(snapshot = MenuSnapshot(), calendarId = null, hasSnapshot = false)
        content { MenuDayView(ui, "2026-12-10", onBack = {}, onCook = {}) }
        val header = rule.onNodeWithTag(TAG_MENU_DAY_HEADER)
        header.assertContentDescriptionEquals("jeudi 10 décembre")
        rule.onNodeWithText("Rien de prévu ce jour-là.").assertDoesNotExist()
        rule.onNodeWithTag(TAG_MENUS_LOADING).assertExists()
        rule.runOnIdle { ui = ui.copy(error = "Menus indisponibles.") }
        rule.onNodeWithText("Menus indisponibles.").assertExists()
        rule.runOnIdle { ui = ui.copy(snapshot = snapshot, calendarId = "cal", hasSnapshot = true, error = null) }
        rule.onNodeWithText("Rien de prévu ce jour-là.").assertExists()
        // Annoncé depuis la barre, toujours à l'écran.
        rule
            .onNodeWithTag(TAG_MENU_DAY_TITLE)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun anotherCalendarIsChosenFromItsMenu() {
        show()
        rule.onNodeWithTag(TAG_MENUS_CALENDAR).assertContentDescriptionEquals("Calendrier, Menus du foyer")
        rule.onNodeWithTag(TAG_MENUS_CALENDAR).performClick()
        rule.onNodeWithText("Été").performClick()
        assertEquals(listOf("calendar b"), events)
    }

    @Test
    fun withoutCalendarTheEmptyStateProposesToCreateOne() {
        val invitation = MenuInvitation("inv", "Menus de Léa")
        show(ui.copy(snapshot = MenuSnapshot(invitations = listOf(invitation)), calendarId = null))
        rule.onNodeWithText("Menus de Léa").assertExists()
        rule.onNodeWithText("Accepter").performClick()
        rule.onNodeWithText("Refuser").performClick()
        tap(TAG_MENUS_CREATE)
        tap(TAG_MENUS_CONNECT)
        rule.onNodeWithTag(TAG_MENUS_SHOPPING).assertDoesNotExist()
        assertEquals(listOf("accept inv", "decline inv", "create", "agents"), events)
    }

    /** Premier chargement : ni « créez un calendrier », ni semaine vide. */
    @Test
    fun theEmptyStateWaitsForTheFirstSnapshot() {
        show(ui.copy(snapshot = MenuSnapshot(), calendarId = null, hasSnapshot = false, offline = true))
        // Rien n'a encore été reçu : pas de « dernière version reçue ».
        rule.onNodeWithText("Hors connexion · dernière version reçue").assertDoesNotExist()
        rule.onNodeWithTag(TAG_MENUS_EMPTY).assertDoesNotExist()
        rule.runOnIdle { ui = ui.copy(error = "Menus indisponibles.") }
        rule.onNodeWithText("Menus indisponibles.").assertExists()
        rule.onNodeWithText("Réessayer").performClick()
        assertEquals(listOf("retry"), events)
    }

    @Test
    fun theDayViewTurnsItsPagesAndCooks() {
        content { MenuDayView(ui, "2026-12-09", onBack = {}, onCook = { events += it.id }) }
        val header = rule.onNodeWithTag(TAG_MENU_DAY_HEADER)
        header
            .assertContentDescriptionEquals("mercredi 9 décembre, aujourd'hui, 1 plat · courses faites")
            .assert(isHeading())
        rule.onNodeWithTag(TAG_MENU_DAY).performScrollToNode(hasTestTag("$TAG_DAY_COOK.gratin"))
        rule.onNodeWithTag("$TAG_DAY_COOK.gratin").performClick()
        rule.onNodeWithContentDescription("Jour suivant").performClick()
        header.assertContentDescriptionEquals("jeudi 10 décembre, Soirée libre")
        rule.onNodeWithText("Rien de prévu ce jour-là.").assertExists()
        // Le bœuf de vendredi se lance ce jeudi-là.
        rule.onNodeWithText("Pour vendredi : Bœuf mariné").performClick()
        rule.onNodeWithContentDescription("Jour précédent").performClick()
        header.assertContentDescriptionEquals("mercredi 9 décembre, aujourd'hui, 1 plat · courses faites")
        assertEquals(listOf("gratin", "beef"), events)
    }
}
