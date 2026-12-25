package fr.parcourses.core.categorizer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.time.Instant

// Vecteurs de shared/test-vectors/chosen-category/ (#186), lus directement dans le dépôt, sans copie.
class ChosenCategoryVectorTest {
    private val dir =
        File(
            requireNotNull(System.getProperty("parcourses.chosenCategoryVectors")) {
                "parcourses.chosenCategoryVectors absent"
            },
        )

    private val vectors =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }

    @Test
    fun theVectorsCoverEveryFunction() {
        assertEquals(
            setOf("rememberedChoice", "resolvedCategory", "offersCategoryChoice", "choiceAfterEdit"),
            vectors.map { it.text("function") }.toSet(),
        )
    }

    @Test
    fun everyCaseMatchesTheReference() {
        for (vector in vectors) {
            val cases = vector.getValue("cases").jsonArray.map { it.jsonObject }
            assertTrue(cases.isNotEmpty())
            for (case in cases) {
                val input = case.getValue("input").jsonObject
                val got = run(checkNotNull(vector.text("function")), input)
                assertEquals("${vector.text("id")} « ${case.text("name")} »", case.getValue("expected"), got)
            }
        }
    }

    private fun run(
        function: String,
        input: JsonObject,
    ): JsonElement {
        val known =
            input["known"]
                ?.jsonArray
                .orEmpty()
                .map { it.jsonPrimitive.content }
                .toSet()
        return when (function) {
            "rememberedChoice" -> {
                val history =
                    input.getValue("history").jsonArray.map { it.jsonObject }.map {
                        ChoiceHistoryItem(
                            id = checkNotNull(it.text("id")),
                            normalizedName = checkNotNull(it.text("normalized_name")),
                            chosenCategoryId = it.text("chosen_category_id"),
                            chosenCategoryAt = it.text("chosen_category_at")?.let(Instant::parse),
                        )
                    }
                val name = checkNotNull(input.text("normalized_name"))
                json(ChosenCategory.rememberedChoice(name, history, known), input)
            }

            "resolvedCategory" -> {
                JsonPrimitive(
                    ChosenCategory.resolvedCategory(
                        chosen = input.text("chosen"),
                        remembered = input.text("remembered"),
                        product = input.text("product"),
                        classified = checkNotNull(input.text("classified")),
                        known = known,
                    ),
                )
            }

            "offersCategoryChoice" -> {
                val match = MatchKind.entries.single { it.wireName == input.text("match") }
                JsonPrimitive(
                    ChosenCategory.offersCategoryChoice(match, input.text("remembered"), input.text("product"), known),
                )
            }

            "choiceAfterEdit" -> {
                json(
                    ChosenCategory.choiceAfterEdit(
                        current = choice(input["current"]),
                        picked = choice(input["picked"]),
                        sameForm = input.getValue("same_form").jsonPrimitive.boolean,
                        remembered = choice(input["remembered"]),
                    ),
                    input,
                )
            }

            else -> {
                error("fonction inconnue $function")
            }
        }
    }

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.contentOrNull

    private fun choice(element: JsonElement?): CategoryChoice? =
        (element as? JsonObject)?.let {
            CategoryChoice(checkNotNull(it.text("category_id")), it.text("chosen_at")?.let(Instant::parse))
        }

    /** L'heure est rendue telle qu'écrite dans l'entrée : `Instant` ne garde pas son décalage horaire. */
    private fun json(
        choice: CategoryChoice?,
        input: JsonObject,
    ): JsonElement {
        if (choice == null) return JsonNull
        val written = dates(input).firstOrNull { Instant.parse(it) == choice.chosenAt }
        return JsonObject(
            mapOf("category_id" to JsonPrimitive(choice.categoryId), "chosen_at" to JsonPrimitive(written)),
        )
    }

    private fun dates(element: JsonElement): List<String> =
        when (element) {
            is JsonObject -> {
                element.flatMap { (key, value) ->
                    if (key == "chosen_at" || key == "chosen_category_at") {
                        listOfNotNull(value.jsonPrimitive.contentOrNull)
                    } else {
                        dates(value)
                    }
                }
            }

            is kotlinx.serialization.json.JsonArray -> {
                element.flatMap(::dates)
            }

            else -> {
                emptyList()
            }
        }
}
