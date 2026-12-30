package fr.parcourses.feature.lists

import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

// Mêmes cas que `MenuPresentationTests` d'iOS (#202, lot 3) : informations d'un plat, semaines et jours.
class MenuPresentationTest {
    private val thursday = LocalDate.of(2026, 12, 10)
    private val start = LocalDate.of(2026, 12, 7)

    private fun entry(
        name: String,
        day: String = "2026-12-10",
        servings: Double? = 4.0,
        ready: Boolean = false,
        prep: String? = null,
        cook: String? = null,
        total: String? = null,
    ) = MenuEntry(
        name,
        "cal",
        day,
        0,
        servings,
        MenuRecipe(name, times = RecipeTimes.of(prep, cook, total), totalTime = total),
        ready = ready,
    )

    private fun day(value: String) = LocalDate.parse(value)

    @Test
    fun dishMetaShowsDurationAndServings() {
        val gratin = entry("Gratin", prep = "PT20M", cook = "PT30M")
        assertEquals("50 min · 4 parts", DishMeta.compact(gratin))
        assertEquals("Prép. 20 min · cuisson 30 min · 4 parts", DishMeta.detailed(gratin))
        assertEquals("50 minutes, 4 parts", DishMeta.spoken(gratin))
        assertEquals(
            "préparation 20 minutes, cuisson 30 minutes, 4 parts",
            DishMeta.spoken(gratin, detailed = true),
        )
        assertEquals("Cuisson 1 h 05 · 1 part", DishMeta.detailed(entry("Soupe", servings = 1.0, cook = "PT1H5M")))
        assertEquals("Parts à préciser", DishMeta.detailed(entry("Salade", servings = null)))
    }

    @Test
    fun dishMetaShowsTotalAndWaitingWithoutCooking() {
        val salad = entry("Salade", prep = "PT15M", cook = "PT0M", total = "PT8H15M")
        assertEquals(
            "À table en 8 h 15 · Prép. 15 min · Sans cuisson · Attente 8 h · 4 parts",
            DishMeta.detailed(salad),
        )
        assertEquals(listOf("À lancer la veille"), salad.chipKinds(cooked = false).map { it.title })
    }

    @Test
    fun dishSpeechListsChips() {
        val gratin = entry("Gratin", ready = true, prep = "PT20M", cook = "PT30M")
        assertEquals(
            "Gratin, 50 minutes, 4 parts, prêt à cuisiner, cuisiné",
            DishSpeech.label(gratin, cooked = true),
        )
        assertEquals(
            "Gratin, préparation 20 minutes, cuisson 30 minutes, 4 parts, prêt à cuisiner",
            DishSpeech.label(gratin, cooked = false, detailed = true),
        )
    }

    @Test
    fun weekStartsOnMondayAndIsTitled() {
        assertEquals(start, MenuWeek.start(of = thursday))
        assertEquals(start, MenuWeek.start(of = start))
        assertEquals(start, MenuWeek.start(of = day("2026-12-13")))
        assertEquals("Cette semaine", MenuWeek.title(start, thursday))
        assertEquals("Semaine prochaine", MenuWeek.title(start.plusDays(7), thursday))
        assertEquals("Semaine dernière", MenuWeek.title(start.minusDays(7), thursday))
        assertEquals("Semaine du 21 décembre", MenuWeek.title(start.plusDays(14), thursday))
        assertEquals("7 – 13 décembre", MenuWeek.range(start))
        assertEquals("du 7 décembre au 13 décembre", MenuWeek.spokenRange(start))
        assertEquals("28 décembre – 3 janvier", MenuWeek.range(start.plusDays(21)))
    }

    @Test
    fun daysCarryTheirDishesAndPastFlags() {
        val entries = listOf(entry("Curry", day = "2026-12-08"), entry("Gratin"))
        val days = MenuWeek.days(start, entries, "cal", thursday)
        assertEquals((7..13).map { "2026-12-%02d".format(it) }, days.map { it.id })
        assertEquals(listOf(true, true, true, false, false, false, false), days.map { it.isPast })
        assertEquals(listOf(3), days.indices.filter { days[it].isToday })
        assertEquals(
            listOf(emptyList(), listOf("Curry"), emptyList(), listOf("Gratin"), emptyList(), emptyList(), emptyList()),
            days.map { day -> day.entries.map { it.recipe.name } },
        )
        assertEquals("Lun. au mer. · 1 plat", MenuWeek.pastSummary(days.take(3)))
        assertEquals("Lun. et mar. · 1 plat", MenuWeek.pastSummary(days.take(2)))
        assertEquals("Lundi · 0 plat", MenuWeek.pastSummary(days.take(1)))
        assertEquals("", MenuWeek.pastSummary(emptyList()))
    }

    @Test
    fun dayTextsAreFrench() {
        assertEquals("Jeudi 10", MenuWeek.dayTitle(thursday))
        assertEquals("jeudi 10 décembre", MenuWeek.fullName(thursday))
        assertEquals("Jeudi · décembre", MenuWeek.daySubtitle(thursday))
        assertEquals("Du 7 au 13 décembre", MenuWeek.period("2026-12-07", "2026-12-13"))
        assertEquals("Du 28 décembre au 3 janvier", MenuWeek.period("2026-12-28", "2027-01-03"))
        assertEquals("Du ? au 2027-01-03", MenuWeek.period("?", "2027-01-03"))
        assertNull(MenuWeek.date("demain"))
    }

    @Test
    fun dayMetaSaysWhenShoppingIsDone() {
        assertEquals("Soirée libre", MenuWeek.dayMeta(emptyList()))
        assertEquals("1 plat · courses faites", MenuWeek.dayMeta(listOf(entry("A", ready = true))))
        assertEquals("2 plats", MenuWeek.dayMeta(listOf(entry("A", ready = true), entry("B"))))
    }

    /** Vue jour : « ce soir » et « demain » ne valent que pour aujourd'hui ; un autre jour nomme celui du repas. */
    @Test
    fun theStartBannerFollowsTheDisplayedDay() {
        val beef = entry("Bœuf mariné", day = "2026-12-11", prep = "PT20M", cook = "PT15M", total = "PT12H35M")
        val starts = listOfNotNull(beef.startEntry(), entry("Gratin").startEntry())
        val today = RecipeStart.banner(thursday, thursday, starts)!!
        assertEquals("À lancer aujourd'hui", today.title)
        assertEquals(listOf("Pour demain : Bœuf mariné, à lancer ce soir"), today.lines.map { it.text })
        val ahead = RecipeStart.banner(thursday, thursday.minusDays(2), starts)!!
        assertEquals("À lancer ce jour-là", ahead.title)
        assertEquals(listOf("Pour vendredi : Bœuf mariné"), ahead.lines.map { it.text })
        assertEquals("Bœuf mariné", ahead.lines.single().entryId)
        assertNull(RecipeStart.banner(thursday, thursday.plusDays(1), starts))
        assertNull(RecipeStart.banner(thursday.plusDays(1), thursday, starts))
    }

    /** Plat suivant de la fin de recette : même calendrier, ordre du calendrier ; surtitre selon le jour. */
    @Test
    fun nextDishFollowsTheCalendar() {
        val tonight = entry("Soupe")
        val dessert = entry("Crème").copy(position = 1)
        val tomorrow = entry("Gratin", "2026-12-11")
        val later = entry("Tarte", "2026-12-14")
        val other = entry("Ailleurs").copy(position = 2, calendarId = "autre")
        val snapshot = MenuSnapshot(entries = listOf(later, tomorrow, other, dessert, tonight))
        assertEquals(dessert, MenuWeek.next(after = tonight, snapshot, thursday, emptySet()))
        assertEquals(tomorrow, MenuWeek.next(after = dessert, snapshot, thursday, emptySet()))
        assertNull(MenuWeek.next(after = later, snapshot, thursday, emptySet()))
        // Recette d'hier cuisinée en retard : pas de plat déjà passé.
        assertEquals(tomorrow, MenuWeek.next(after = tonight, snapshot, thursday.plusDays(1), emptySet()))
        assertEquals("Aujourd'hui", MenuWeek.upNextTitle(dessert, thursday))
        assertEquals("Demain soir", MenuWeek.upNextTitle(tomorrow, thursday))
        assertEquals("Lundi 14", MenuWeek.upNextTitle(later, thursday))
        assertEquals("Aujourd'hui", MenuWeek.upNextTitle(tomorrow, thursday.plusDays(1)))
    }
}
