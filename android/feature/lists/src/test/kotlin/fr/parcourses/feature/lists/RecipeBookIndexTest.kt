package fr.parcourses.feature.lists

import fr.parcourses.core.designsystem.DishPhoto
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

// Mêmes cas que `RecipeBookIndexTests` d'iOS : regroupement par nom, jour ouvert, filtres, recherche, pastilles.
class RecipeBookIndexTest {
    private val today = LocalDate.of(2026, 12, 10)

    private fun entry(
        name: String,
        date: String,
        position: Int = 0,
        ready: Boolean = false,
        ingredients: List<String> = emptyList(),
    ) = MenuEntry(
        "$name $date",
        "cal",
        date,
        position,
        4.0,
        MenuRecipe(name, ingredients, RecipeTimes.of("PT15M", "PT20M", null)),
        ready = ready,
    )

    private fun items(
        vararg entries: MenuEntry,
        cooked: Set<String> = emptySet(),
    ) = RecipeBookIndex.items(entries.toList(), cooked, today)

    private fun List<RecipeBookItem>.names() = map { it.entry.recipe.name }

    @Test
    fun recipesAreGroupedByNameAndOpenOnTheLastPlannedDay() {
        val past = entry("Curry de pois chiches", "2026-12-01")
        val tonight = entry("curry de\u00A0 POIS chiches", "2026-12-10", ready = true)
        val later = entry("Curry de pois chiches", "2026-12-20")
        val gone = entry("Gratin", "2026-12-02")
        val goneAgain = entry("Gratin", "2026-12-05")
        val items = items(later, gone, tonight, past, goneAgain, cooked = setOf(goneAgain.id))
        assertEquals(listOf(3, 2), items.map { it.entries.size })
        // L'appui ouvre le dernier jour prévu, y compris si un jour plus proche existe.
        assertEquals(later, items[0].entry)
        assertEquals(tonight, items[0].next)
        assertFalse(items[0].cooked)
        assertEquals(goneAgain, items[1].entry)
        assertNull(items[1].next)
        assertTrue(items[1].cooked)
    }

    @Test
    fun upcomingRecipesComeFirstThenTheMostRecentPastOnes() {
        val items =
            items(
                entry("Ancienne", "2026-11-01"),
                entry("Récente", "2026-12-08"),
                entry("Demain", "2026-12-11"),
                entry("Curry", "2026-12-10"),
            )
        assertEquals(listOf("Curry", "Demain", "Récente", "Ancienne"), items.names())
    }

    @Test
    fun filtersKeepTheMatchingRecipes() {
        val done = entry("Cuisinée", "2026-11-30")
        val items =
            items(
                entry("Lundi", "2026-12-07"),
                entry("Prête", "2026-12-12", ready = true),
                entry("À acheter", "2026-12-13", position = 1),
                entry("Semaine prochaine", "2026-12-14", ready = true),
                done,
                cooked = setOf(done.id),
            )
        val names = { filter: RecipeBookFilter -> RecipeBookIndex.filter(items, filter, today).names().toSet() }
        assertEquals(setOf("Lundi", "Prête", "À acheter"), names(RecipeBookFilter.ThisWeek))
        assertEquals(setOf("Prête", "Semaine prochaine"), names(RecipeBookFilter.Ready))
        assertEquals(setOf("Cuisinée"), names(RecipeBookFilter.Cooked))
        assertEquals(5, names(RecipeBookFilter.All).size)
    }

    @Test
    fun searchLooksAtNamesAndIngredientsWithoutAccents() {
        val items =
            items(
                entry("Gratin de courgettes", "2026-12-11", ingredients = listOf("Courgettes", "Emmental râpé")),
                entry("Velouté de potiron", "2026-12-12", ingredients = listOf("Potiron", "Lait de coco")),
            )
        val search = { query: String -> RecipeBookIndex.search(items, query).names() }
        assertEquals(listOf("Velouté de potiron"), search("veloute"))
        assertEquals(listOf("Gratin de courgettes"), search("  RAPE "))
        assertEquals(listOf("Velouté de potiron"), search("coco"))
        assertEquals(2, search("").size)
        assertEquals(emptyList<String>(), search("chou"))
        // Ingrédient d'un autre jour de la même recette.
        val twoDays =
            items(
                entry("Soupe", "2026-12-11", ingredients = listOf("Poireaux", "Navets")),
                entry("Soupe", "2026-12-18", ingredients = listOf("Poireaux")),
            )
        assertEquals(1, RecipeBookIndex.search(twoDays, "navet").size)
    }

    @Test
    fun tagsSayWhenTheRecipeIsPlanned() {
        val tag = { date: String, ready: Boolean ->
            RecipeBookIndex.tag(items(entry("A", date, ready = ready)).single(), today)
        }
        assertEquals(
            RecipeBookTag("Aujourd'hui", "prévue aujourd'hui", RecipeBookTag.Kind.Ready),
            tag("2026-12-10", true),
        )
        assertEquals(RecipeBookTag("Ven.", "prévue vendredi", RecipeBookTag.Kind.ToBuy), tag("2026-12-11", false))
        assertEquals("Mer.", tag("2026-12-16", false)?.text)
        assertEquals("17 déc.", tag("2026-12-17", false)?.text)
        assertEquals(
            RecipeBookTag("24 déc.", "prévue le 24 décembre", RecipeBookTag.Kind.Ready),
            tag("2026-12-24", true),
        )
        assertEquals(
            RecipeBookTag("Le 3 déc.", "dernière fois le 3 décembre", RecipeBookTag.Kind.Past),
            tag("2026-12-03", false),
        )
        val cooked = entry("A", "2026-12-03")
        assertNull(RecipeBookIndex.tag(items(cooked, cooked = setOf(cooked.id)).single(), today))
        assertNull(tag("bientôt", false))
    }

    @Test
    fun cardsAreReadInFull() {
        val entry = entry("Curry", "2026-12-10", ready = true)
        val item = items(entry, cooked = setOf(entry.id)).single()
        val tag = RecipeBookIndex.tag(item, today)
        val label = "Curry, 35 minutes, 4 parts, prévue aujourd'hui, prête à cuisiner, déjà cuisinée"
        assertEquals(label, RecipeBookIndex.spoken(item, tag))
        assertEquals(
            "$label, Ingrédients principaux : riz",
            RecipeBookIndex.spoken(item, tag, listOf(DishPhoto("riz", "Riz"))),
        )
    }
}
