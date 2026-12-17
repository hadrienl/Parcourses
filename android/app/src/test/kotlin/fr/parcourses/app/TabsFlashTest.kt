package fr.parcourses.app

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.feature.lists.ListsRole
import fr.parcourses.feature.lists.ListsScreen
import fr.parcourses.feature.lists.ListsUiState
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import fr.parcourses.feature.lists.RecipeBook
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Mode sombre, changement d'onglet : aucune image ne laisse voir ce qu'il y a derrière les écrans. Sur téléphone, la
 * barre d'onglets devenait blanche pendant trois images : sans fond, elle attendait celui de l'écran suivant.
 *
 * Les vrais écrans des onglets sont posés sur du magenta, absent de l'app : toute fuite se voit, barre comprise.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h740dp-night-mdpi")
class TabsFlashTest {
    @get:Rule
    val rule = createComposeRule()

    private val navigation =
        AppNavigation(
            mutableStateOf(AppTab.Today),
            mutableStateOf(null),
            mapOf(
                AppTab.Today to mutableStateListOf<NavKey>(Route.Today),
                AppTab.Menus to mutableStateListOf<NavKey>(Route.Menus("2026-12-14")),
                AppTab.Recipes to mutableStateListOf<NavKey>(Route.Recipes()),
                AppTab.Lists to mutableStateListOf<NavKey>(Route.Lists),
            ),
            mutableStateListOf(),
        )
    private val day = LocalDate.of(2026, 12, 14)
    private val menus = MenusUi(MenuSnapshot(), calendarId = null, week = day, today = day)

    @Test
    fun noFrameShowsThroughFromTodayToLists() = check(AppTab.Menus, AppTab.Recipes, AppTab.Lists, AppTab.Today)

    @Test
    fun noFrameShowsThroughFromListsToToday() = check(AppTab.Lists, AppTab.Recipes, AppTab.Menus, AppTab.Today)

    /** Deux tours : la première ouverture de chaque onglet, puis son retour. */
    private fun check(vararg tabs: AppTab) {
        rule.setContent {
            Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                ParcoursesTheme(darkTheme = true) {
                    TabsDisplay(navigation, invitations = 0, onBack = navigation::back) { key ->
                        NavEntry(key) { Tab(key) }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        (tabs.toList() + tabs).forEach { tab ->
            rule.runOnUiThread {
                navigation.select(tab)
                Snapshot.sendApplyNotifications()
            }
            repeat(FRAMES) { frame ->
                assertEquals("$tab, image $frame", 0, leaks())
                rule.mainClock.advanceTimeByFrame()
            }
        }
    }

    @Composable
    private fun Tab(key: NavKey) =
        when (key) {
            is Route.Menus -> MenusView(menus, MenusActions())
            is Route.Recipes -> RecipeBook(menus, onOpen = {})
            else -> Lists(if (key == Route.Today) ListsRole.Today else ListsRole.Lists)
        }

    @Composable
    private fun Lists(role: ListsRole) =
        ListsScreen(ListsUiState(isLoaded = true), {}, {}, { _, _ -> }, {}, {}, role = role)

    /** Pixels où le magenta transparaît, même à moitié. */
    private fun leaks(): Int {
        val pixels = rule.onRoot().captureToImage().toPixelMap()
        return (0 until pixels.height).sumOf { y ->
            (0 until pixels.width).count { x ->
                val color = pixels[x, y]
                minOf(color.red, color.blue) - color.green > LEAK
            }
        }
    }

    private companion object {
        const val FRAMES = 12
        const val LEAK = 0.15f
    }
}
