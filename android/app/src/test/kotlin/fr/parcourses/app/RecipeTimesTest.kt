package fr.parcourses.app

import fr.parcourses.core.model.RecipeDuration
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** Temps de recette et rappel « à lancer la veille » (#225) : vecteurs partagés, puis affichage propre à Android. */
class RecipeTimesTest {
    private val dir =
        File(
            requireNotNull(
                System.getProperty("parcourses.recipeTimesVectors"),
            ) { "parcourses.recipeTimesVectors absent" },
        )

    private fun vectors() =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }

    @Test
    fun everyVectorFunctionIsKnown() {
        val functions = vectors().map { it.getValue("function").jsonPrimitive.content }.toSet()
        assertEquals(setOf("durationText", "recipeTimes", "startsToday", "startReminders", "stepDuration"), functions)
    }

    @Test
    fun everyCaseMatchesTheReference() {
        val failures =
            vectors().flatMap { vector ->
                val function = vector.getValue("function").jsonPrimitive.content
                vector.getValue("cases").jsonArray.map { it.jsonObject }.mapNotNull { case ->
                    val input = case.getValue("input").jsonObject
                    val actual = run(function, input)
                    val expected = case.getValue("expected")
                    if (actual == expected) null else "${vector["id"]} « ${case["name"]} » : $actual ≠ $expected"
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun run(
        function: String,
        input: JsonObject,
    ): JsonElement =
        when (function) {
            "durationText" -> {
                val minutes = RecipeDuration.minutes(input.opt("iso"))
                buildJsonObject {
                    put("minutes", minutes)
                    put("text", minutes?.let(RecipeDuration::text))
                    put("spoken", minutes?.let(RecipeDuration::spoken))
                }
            }

            "recipeTimes" -> {
                val t = RecipeTimes.of(input.opt("prepTime"), input.opt("cookTime"), input.opt("totalTime"))
                buildJsonObject {
                    put("prepMinutes", t.prepMinutes)
                    put("cookMinutes", t.cookMinutes)
                    put("totalMinutes", t.totalMinutes)
                    put("waitMinutes", t.waitMinutes)
                    put("activeMinutes", t.activeMinutes)
                    put("startDaysBefore", t.startDaysBefore)
                    put("startLabel", t.startDaysBefore?.let(RecipeStart::startLabel))
                }
            }

            "stepDuration" -> {
                JsonPrimitive(RecipeStepDuration.seconds(input.opt("timeRequired"), input.opt("text")!!))
            }

            "startsToday" -> {
                JsonArray(
                    RecipeStart.startsToday(LocalDate.parse(input.opt("today")), entries(input)).map(::notice),
                )
            }

            else -> {
                JsonArray(
                    RecipeStart.startReminders(LocalDateTime.parse(input.opt("now")), entries(input)).map {
                        JsonObject(
                            notice(it.notice) +
                                mapOf(
                                    "id" to JsonPrimitive(it.id),
                                    "fireAt" to JsonPrimitive(it.fireAt.toString()),
                                    "title" to JsonPrimitive(it.title),
                                ),
                        )
                    },
                )
            }
        }

    private fun JsonObject.opt(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun entries(input: JsonObject) =
        input.getValue("entries").jsonArray.map { it.jsonObject }.map {
            RecipeStart.Entry(
                it.opt("entryId")!!,
                LocalDate.parse(it.opt("date")),
                it.opt("name")!!,
                RecipeTimes.of(it.opt("prepTime"), it.opt("cookTime"), it.opt("totalTime")),
            )
        }

    private fun notice(n: RecipeStart.Notice) =
        JsonObject(
            mapOf(
                "entryId" to JsonPrimitive(n.entryId),
                "startDate" to JsonPrimitive(n.startDate.toString()),
                "banner" to JsonPrimitive(n.banner),
                "body" to JsonPrimitive(n.body),
            ),
        )

    @Test
    fun chipsOfAMarinatedDish() {
        val chips = RecipeTimes.of("PT20M", "PT15M", "PT12H35M").chips()
        assertEquals(
            listOf("À table en 12 h 35", "Prép. 20 min", "Cuisson 15 min", "Attente 12 h", "À lancer la veille"),
            chips.map { it.text },
        )
        assertEquals("À table en 12 heures 35 minutes", chips.first().spoken)
    }

    @Test
    fun chipsWithoutCookingOrTimes() {
        assertEquals(
            listOf("À table en 10 min", "Prép. 10 min", "Sans cuisson"),
            RecipeTimes.of("PT10M", "PT0M", "PT10M").chips().map { it.text },
        )
        assertTrue(RecipeTimes.of(null, null, null).chips().isEmpty())
        assertNull(RecipeTimes.of(null, null, null).summary())
        assertEquals("À table en 35 min", RecipeTimes.of("PT20M", "PT15M", null).summary())
    }

    @Test
    fun lateReminderIsDropped() {
        val start = LocalDate.parse("2026-12-14")
        assertEquals(false, RecipeStartReminders.isLate(start, start))
        assertEquals(true, RecipeStartReminders.isLate(start, start.plusDays(1)))
        assertEquals(false, RecipeStartReminders.isLate(null, start))
    }

    @Test
    fun entryReadFromTheMenusCache() {
        val entry =
            Json
                .parseToJsonElement(
                    """{"id":"e","date":"2026-12-15","recipe":{"name":"Bœuf mariné","prepTime":"PT20M",
                |"cookTime":"PT15M","totalTime":"PT12H35M"}}
                    """.trimMargin(),
                ).jsonObject
        val read = RecipeStart.Entry.of(entry)!!
        assertEquals(
            LocalDate.parse("2026-12-14"),
            RecipeStart.startsToday(LocalDate.parse("2026-12-14"), listOf(read)).single().startDate,
        )
        assertNull(RecipeStart.Entry.of(JsonObject(mapOf("id" to JsonPrimitive("e"), "date" to JsonNull))))
    }
}
