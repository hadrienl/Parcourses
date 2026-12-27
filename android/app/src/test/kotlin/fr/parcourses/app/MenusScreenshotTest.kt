package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuAgentCalendar
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.feature.lists.ListsAccountUi
import fr.parcourses.feature.lists.MenuDayView
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import fr.parcourses.feature.lists.RecipeBook
import fr.parcourses.feature.lists.RootChrome
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Captures des menus, style Marché (#226) : semaine, vue jour, état vide. Même mode d'emploi que [ScreenshotTest]. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class MenusScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun dish(
        id: String,
        date: String,
        name: String,
        ingredients: List<String>,
        ready: Boolean = false,
        total: String? = null,
    ) = MenuEntry(
        id,
        "cal",
        date,
        id.toInt(),
        4.0,
        MenuRecipe(name, ingredients, RecipeTimes.of("PT15M", "PT20M", total), total),
        ready = ready,
        shoppingOutdated = id == "4",
    )

    private val entries =
        listOf(
            dish("1", "2026-12-07", "Soupe de potiron", listOf("Potiron", "Oignons", "Crème fraîche")),
            dish("2", "2026-12-09", "Gratin de courgettes", listOf("Courgettes", "Œufs", "Riz"), ready = true),
            dish("3", "2026-12-09", "Salade verte", listOf("Salade")),
            dish("4", "2026-12-11", "Bœuf mariné aux carottes", listOf("Bœuf", "Carottes"), total = "PT12H35M"),
            dish("5", "2026-12-12", "Curry de pois chiches", listOf("Lait de coco", "Riz")),
        )

    private val week =
        MenusUi(
            snapshot =
                MenuSnapshot(
                    calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner")),
                    entries = entries,
                    batches =
                        listOf(
                            MenuBatch("a", "cal", "l", "2026-12-07", "2026-12-13"),
                            MenuBatch("b", "cal", "m", "2026-11-30", "2026-12-06", "2026-12-01T10:00:00Z"),
                        ),
                ),
            calendarId = "cal",
            week = LocalDate.of(2026, 12, 7),
            today = LocalDate.of(2026, 12, 9),
            cooked = setOf("3"),
        )

    private val empty =
        week.copy(
            snapshot = MenuSnapshot(invitations = listOf(MenuInvitation("i", "Menus des grands-parents"))),
            calendarId = null,
        )

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        tap: String? = null,
        content: @Composable () -> Unit,
    ) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        // Comme l'app avant d'afficher les plats : sinon la capture dépendrait du décodage en arrière-plan.
        val recipes = entries.map { it.recipe } + favorites.map { it.recipe }
        DishPhotos.prepare(context, Density(context), recipes.map { it.ingredients })
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) { content() }
            }
        }
        tap?.let { rule.onNodeWithTag(it).performClick() }
        rule.mainClock.advanceTimeBy(SETTLE_MS)
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    private val view: @Composable () -> Unit = { MenusView(week, MenusActions()) }
    private val emptyView: @Composable () -> Unit = { MenusView(empty, MenusActions()) }
    private val day: @Composable () -> Unit = { MenuDayView(week, "2026-12-09", {}, {}) }

    /** Jeudi : soirée libre, et le bœuf de vendredi à lancer. */
    private val freeDay: @Composable () -> Unit = { MenuDayView(week, "2026-12-10", {}, {}) }

    /** Racine à onglets (#212) : l'écran Menus au-dessus de la barre, avec deux invitations de liste. */
    private val tabs: @Composable () -> Unit = {
        val navigation = remember { newNavigation().apply { select(AppTab.Menus) } }
        RootTabs(navigation, invitations = 2, keyboard = false) { view() }
    }

    @Test
    fun tabsLight() = capture("root-tabs-light", content = tabs)

    @Test
    fun tabsDark() = capture("root-tabs-dark", dark = true, content = tabs)

    @Test
    fun tabsLarge() = capture("root-tabs-200", fontScale = 2f, content = tabs)

    /** Sans compte e-mail : l'onglet dit ce qu'il apporte et propose de se connecter. */
    @Test
    fun signedOutLarge() =
        capture("menus-signed-out-200", fontScale = 2f) {
            MenusView(
                empty.copy(snapshot = MenuSnapshot(), signedOut = true),
                MenusActions(),
                RootChrome(ListsAccountUi(AccountEntry.SignIn)),
            )
        }

    @Test
    fun weekLight() = capture("menus-week-light", content = view)

    @Test
    fun weekDark() = capture("menus-week-dark", dark = true, content = view)

    @Test
    fun weekLarge() = capture("menus-week-200", fontScale = 2f, content = view)

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun weekNarrow() = capture("menus-week-360", content = view)

    @Test
    fun dayLight() = capture("menu-day-light", content = day)

    @Test
    fun dayDark() = capture("menu-day-dark", dark = true, content = day)

    @Test
    fun dayLarge() = capture("menu-day-200", fontScale = 2f, content = day)

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun dayNarrow() = capture("menu-day-360", content = day)

    @Test
    fun freeDayLight() = capture("menu-day-free-light", content = freeDay)

    @Test
    fun freeDayDark() = capture("menu-day-free-dark", dark = true, content = freeDay)

    @Test
    fun freeDayLarge() = capture("menu-day-free-200", fontScale = 2f, content = freeDay)

    @Test
    fun emptyLight() = capture("menus-empty-light", content = emptyView)

    @Test
    fun emptyDark() = capture("menus-empty-dark", dark = true, content = emptyView)

    @Test
    fun emptyLarge() = capture("menus-empty-200", fontScale = 2f, content = emptyView)

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun emptyNarrow() = capture("menus-empty-360", content = emptyView)

    /** Copies de recettes des menus (#235), dont une à cinq ingrédients et une sans durée. */
    private val favorites =
        listOf(
            MenuFavorite(
                "f1",
                MenuRecipe(
                    "Raclette de la montagne",
                    listOf("Pommes de terre", "Raclette", "Jambon", "Cornichons", "Oignons"),
                    RecipeTimes.of("PT15M", "PT20M", null),
                ),
                4.0,
                "2026-12-01T10:00:00Z",
            ),
            MenuFavorite("f2", entries[1].recipe, 2.0, "2026-11-20T10:00:00Z"),
            MenuFavorite("f3", MenuRecipe("Salade de lentilles", listOf("Lentilles")), null, "2026-11-02T10:00:00Z"),
        )
    private val book: @Composable () -> Unit = {
        RecipeBook(week.copy(snapshot = week.snapshot.copy(favorites = favorites)), {})
    }
    private val noFavorite: @Composable () -> Unit = { RecipeBook(week, {}) }

    @Test
    fun bookAllLight() = capture("recipe-book-all-light", tap = ALL, content = book)

    @Test
    fun bookNoFavoriteLight() = capture("recipe-book-no-favorite-light", content = noFavorite)

    @Test
    fun bookNoFavoriteDark() = capture("recipe-book-no-favorite-dark", dark = true, content = noFavorite)

    @Test
    fun bookNoFavoriteLarge() = capture("recipe-book-no-favorite-200", fontScale = 2f, content = noFavorite)

    @Test
    fun bookLight() = capture("recipe-book-light", content = book)

    @Test
    fun bookDark() = capture("recipe-book-dark", dark = true, content = book)

    @Test
    fun bookLarge() = capture("recipe-book-200", fontScale = 2f, content = book)

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun bookNarrow() = capture("recipe-book-360", content = book)

    @Test
    fun bookEmpty() =
        capture("recipe-book-empty-light", tap = ALL) { RecipeBook(week.copy(snapshot = MenuSnapshot()), {}) }

    /** Calendrier vide (#385) : un agent, avec ou sans l'écriture, ou aucun. */
    private fun agentCard(writable: Boolean?): @Composable () -> Unit =
        {
            val agents =
                listOfNotNull(
                    writable?.let {
                        MenuAgent("c", "Claude", MenuAgent.Kind.OAuth, listOf(MenuAgentCalendar("cal", it)))
                    },
                )
            MenusView(week.copy(snapshot = week.snapshot.copy(entries = emptyList(), agents = agents)), MenusActions())
        }

    @Test
    fun agentConnectLight() = capture("menus-agent-connect-light", content = agentCard(null))

    @Test
    fun agentConnectDark() = capture("menus-agent-connect-dark", dark = true, content = agentCard(null))

    @Test
    fun agentConnectLarge() = capture("menus-agent-connect-200", fontScale = 2f, content = agentCard(null))

    @Test
    fun agentAskLight() = capture("menus-agent-ask-light", content = agentCard(true))

    @Test
    fun agentAskDark() = capture("menus-agent-ask-dark", dark = true, content = agentCard(true))

    @Test
    fun agentAskLarge() = capture("menus-agent-ask-200", fontScale = 2f, content = agentCard(true))

    @Test
    fun agentReadOnlyLight() = capture("menus-agent-read-only-light", content = agentCard(false))

    @Test
    fun agentReadOnlyDark() = capture("menus-agent-read-only-dark", dark = true, content = agentCard(false))

    @Test
    fun agentReadOnlyLarge() = capture("menus-agent-read-only-200", fontScale = 2f, content = agentCard(false))

    /** Même tolérance que [ScreenshotTest]. */
    private val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))

    private companion object {
        const val ALL = "recipeBookFilter.All"
        const val SETTLE_MS = 1_000L
    }
}
