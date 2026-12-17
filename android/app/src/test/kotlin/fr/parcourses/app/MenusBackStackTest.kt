package fr.parcourses.app

import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Écrans des menus dans la pile (#226), mêmes règles qu'`AppNavigation` d'iOS. */
class MenusBackStackTest {
    private val today = LocalDate.of(2026, 12, 9)

    private fun stack(vararg keys: NavKey) = mutableListOf(*keys)

    private fun MutableList<NavKey>.names() =
        map {
            when (it) {
                is Route.Menus -> "week ${it.week}"
                is Route.MenuDay -> "day ${it.day}"
                is Route.Recipes -> "recipes"
                is Route.ListDetail -> "list ${it.listId}"
                else -> it.toString()
            }
        }

    @Test
    fun theMenusOpenOnTheCurrentWeekOnlyOnce() {
        val stack = stack(Route.Lists)
        assertTrue(stack.openMenus(today))
        assertFalse(stack.openMenus(today))
        assertEquals(listOf("Lists", "week 2026-12-07"), stack.names())
    }

    /** « Demain » un dimanche : la vue jour est posée sur la semaine de ce jour, Retour y ramène. */
    @Test
    fun aDayFromTheHomeSitsOnItsWeek() {
        val stack = stack(Route.Lists)
        assertTrue(stack.openMenuDay("2026-12-14"))
        assertFalse(stack.openMenuDay("2026-12-14"))
        assertEquals(listOf("Lists", "week 2026-12-14", "day 2026-12-14"), stack.names())
        stack.popIfTop((stack.last() as Route.MenuDay).slot)
        assertEquals(listOf("Lists", "week 2026-12-14"), stack.names())
        assertTrue(stack.popIfTop((stack.last() as Route.Menus).slot))
    }

    @Test
    fun aDayFromTheWeekKeepsTheDisplayedWeek() {
        val stack = stack(Route.Lists, Route.Menus("2026-12-07"))
        assertTrue(stack.openMenuDay("2026-12-23"))
        assertEquals(listOf("Lists", "week 2026-12-07", "day 2026-12-23"), stack.names())
    }

    @Test
    fun anUnreadableDayOrAnotherScreenOpensNothing() {
        assertFalse(stack(Route.Lists).openMenuDay("demain"))
        val stack = stack(Route.Lists, Route.About)
        assertFalse(stack.openMenuDay("2026-12-10"))
        assertFalse(stack.openMenus(today))
        assertEquals(2, stack.size)
    }

    /** Liste préparée : la synchronisation peut finir après qu'on a quitté l'écran. */
    @Test
    fun aListTakesThePlaceOfTheMenus() {
        val stack = stack(Route.Lists, Route.Menus("2026-12-07"))
        assertTrue(stack.openListFromMenus("a"))
        assertEquals(listOf("Lists", "list a"), stack.names())
        assertFalse(stack.openListFromMenus("a"))
        assertFalse(stack(Route.Lists).openListFromMenus("a"))
    }

    /** Le carnet se pose sur l'écran d'où il est demandé, une seule fois. */
    @Test
    fun theRecipeBookReturnsWhereItWasOpened() {
        for (below in listOf(listOf(Route.Lists), listOf(Route.Lists, Route.Menus("2026-12-07")))) {
            val stack = below.toMutableList<NavKey>()
            assertTrue(stack.openRecipes())
            assertFalse(stack.openRecipes())
            assertFalse(stack.openMenus(today))
            assertTrue(stack.popIfTop((stack.last() as Route.Recipes).slot))
            assertEquals(below, stack)
        }
        assertFalse(stack(Route.Lists, Route.About).openRecipes())
    }

    @Test
    fun signingOutClosesTheMenus() {
        val stack =
            stack(
                Route.Lists,
                Route.Menus("2026-12-07"),
                Route.MenuDay("2026-12-09"),
                Route.Recipes(),
                Route.Account,
            )
        stack.closeMenus()
        assertEquals(listOf("Lists", "Account"), stack.names())
    }
}
