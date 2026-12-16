package fr.parcourses.feature.lists

import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import kotlin.time.Instant

// Mêmes cas que `HomeTests` d'iOS (#202, lot 2) : fonctions pures de l'accueil.
class HomeSummaryTest {
    private fun entry(
        id: String,
        date: String,
        position: Int = 0,
        calendar: String = "cal",
        name: String = id,
    ) = MenuEntry(id, calendar, date, position, servings = 2.0, recipe = MenuRecipe(name))

    @Test
    fun greetingSwitchesAtFiveAndSixPm() {
        assertEquals("Bonsoir", HomeSummary.greeting(4))
        assertEquals("Bonjour", HomeSummary.greeting(5))
        assertEquals("Bonjour", HomeSummary.greeting(17))
        assertEquals("Bonsoir", HomeSummary.greeting(18))
    }

    @Test
    fun dateTitleIsCapitalizedFrench() {
        assertEquals("Mercredi 9 décembre", HomeSummary.dateTitle(LocalDate.of(2026, 12, 9)))
    }

    @Test
    fun tonightKeepsTheChosenCalendarInCalendarOrder() {
        val entries =
            listOf(
                entry("b", "2026-12-10", position = 2),
                entry("a", "2026-12-10", position = 1),
                entry("other", "2026-12-10", calendar = "autre"),
                entry("tomorrow", "2026-12-11"),
            )
        assertEquals(listOf("a", "b"), HomeSummary.tonight(entries, "cal", "2026-12-10").map { it.id })
    }

    @Test
    fun weekRunsFromMondayToSundayWithTodayAndPastDays() {
        val week = HomeSummary.week(LocalDate.of(2026, 12, 9), listOf(entry("curry", "2026-12-09")), "cal")
        assertEquals(7, week.size)
        assertEquals("2026-12-07", week.first().id)
        assertEquals("2026-12-13", week.last().id)
        assertEquals(listOf("L", "M", "M", "J", "V", "S", "D"), week.map { it.letter })
        assertEquals(listOf(true, true, false, false, false, false, false), week.map { it.isPast })
        assertEquals("2026-12-09", week.single { it.isToday }.id)
        assertEquals(listOf("curry"), week[2].dishes)
        assertEquals("curry", week[2].firstEntry?.id)
        assertEquals("mercredi 9 décembre", week[2].fullName)
    }

    @Test
    fun currentShoppingPrefersAStartedListThenTheMostRecent() {
        val old = Instant.fromEpochSeconds(1_000)
        val recent = Instant.fromEpochSeconds(2_000)
        val fresh = ListSummary("fresh", "B", remaining = 3, total = 3, lastActivity = recent)
        val started = ListSummary("started", "C", remaining = 1, total = 3, lastActivity = old)
        val done = ListSummary("done", "A", remaining = 0, total = 2, lastActivity = recent)
        assertEquals("started", HomeSummary.currentShopping(listOf(fresh, started, done))?.id)
        val older = ListSummary("older", "A", remaining = 3, total = 3, lastActivity = old)
        assertEquals("fresh", HomeSummary.currentShopping(listOf(older, fresh))?.id)
        val sameTime = ListSummary("same", "A", remaining = 3, total = 3, lastActivity = recent)
        assertEquals("same", HomeSummary.currentShopping(listOf(fresh, sameTime))?.id)
        assertNull(HomeSummary.currentShopping(listOf(done)))
    }

    @Test
    fun tomorrowCrossesTheMonthAndTheYear() {
        assertEquals("2027-01-01", HomeSummary.tomorrow(LocalDate.of(2026, 12, 31)))
    }

    @Test
    fun dishMetaLeadsWithTheTotalTime() {
        val quick = entry("a", "2026-12-10").let { it.copy(recipe = it.recipe.copy(times = times("PT20M", "PT15M"))) }
        assertEquals("35 min · 2 parts", DishMeta.compact(quick))
        assertEquals("a, 35 minutes, 2 parts, cuisiné", DishSpeech.label(quick, cooked = true))
        assertEquals("2 parts", DishMeta.compact(entry("b", "2026-12-10")))
    }

    @Test
    fun dishesToStartTodayComeFromEveryCalendar() {
        val marinade = MenuRecipe("Bœuf mariné", times = times("PT20M", "PT15M", "PT12H35M"))
        val entries =
            listOf(
                entry("other", "2026-12-10", calendar = "autre").copy(recipe = marinade),
                entry("quick", "2026-12-10"),
                entry("later", "2026-12-12").copy(recipe = marinade),
            )
        val today = LocalDate.of(2026, 12, 9)
        val line = RecipeStart.banner(today, today, entries.mapNotNull { it.startEntry() })!!.lines.single()
        assertEquals("other", line.entryId)
        assertEquals("Pour demain : Bœuf mariné, à lancer ce soir", line.text)
        assertEquals(listOf("À lancer la veille"), entries.first().chipKinds(cooked = false).map { it.title })
    }

    private fun times(
        prep: String?,
        cook: String?,
        total: String? = null,
    ) = RecipeTimes.of(prep, cook, total)

    @Test
    fun servingsAreWrittenInFrench() {
        assertEquals("Parts à préciser", DishMeta.servings(null))
        assertEquals("1 part", DishMeta.servings(1.0))
        assertEquals("4 parts", DishMeta.servings(4.0))
        assertEquals("0,5 part", DishMeta.servings(0.5))
        assertEquals("1,5 parts", DishMeta.servings(1.5))
    }
}
