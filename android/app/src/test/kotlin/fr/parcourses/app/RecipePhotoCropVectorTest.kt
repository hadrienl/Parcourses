package fr.parcourses.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/** Calcul du cadre de recadrage (#423), mêmes vecteurs que `RecipePhotoCropTests` sur iOS. */
class RecipePhotoCropVectorTest {
    private val vectors =
        Json
            .parseToJsonElement(
                File(requireNotNull(System.getProperty("parcourses.recipePhotoVectors")), "crop.json").readText(),
            ).jsonObject

    @Test
    fun followsTheSharedAreaVectors() =
        each("areas") { vector, name ->
            val photo = vector.numbers("photo").let { RecipePhotoSize(it[0], it[1]) }
            val result =
                vector.getValue("ops").jsonArray.fold(area(vector.numbers("area"))) { area, step ->
                    step(area, step.jsonArray, photo)
                }
            val actual = doubleArrayOf(result.x, result.y, result.width, result.height)
            assertArrayEquals(name, vector.numbers("expected"), actual, 1e-6)
        }

    @Test
    fun followsTheSharedLayoutVectors() =
        each("layouts") { vector, name ->
            val view = vector.numbers("view").let { RecipePhotoSize(it[0], it[1]) }
            val margin = vector.getValue("margin").jsonPrimitive.double
            val layout = RecipePhotoCropLayout.fitting(area(vector.numbers("area")), view, margin)
            val actual = doubleArrayOf(layout.scale, layout.x, layout.y)
            assertArrayEquals(name, vector.numbers("expected"), actual, 1e-6)
        }

    @Test
    fun followsTheSharedEdgeVectors() =
        each("edges") { vector, name ->
            val (x, y) = vector.numbers("point").toList()
            val reach = vector.getValue("reach").jsonPrimitive.double
            val held = RecipePhotoCropLayout.edges(x, y, area(vector.numbers("frame")), reach)
            assertEquals(name, edges(vector.getValue("expected")), held)
        }

    private fun each(
        key: String,
        check: (JsonObject, String) -> Unit,
    ) {
        val cases = vectors.getValue(key).jsonArray
        assertFalse(cases.isEmpty())
        cases.forEach {
            check(
                it.jsonObject,
                it.jsonObject
                    .getValue("name")
                    .jsonPrimitive.content,
            )
        }
    }

    private fun step(
        area: RecipePhotoCropArea,
        step: JsonArray,
        photo: RecipePhotoSize,
    ): RecipePhotoCropArea {
        val numbers = step.drop(1).filterIsInstance<JsonPrimitive>().map { it.double }
        return when (val name = step[0].jsonPrimitive.content) {
            "move" -> area.moved(numbers[0], numbers[1])
            "zoom" -> area.zoomed(numbers[0], numbers[1], numbers[2])
            "resize" -> area.resized(edges(step[1]), numbers[0], numbers[1], photo)
            "settle" -> area.settled(photo)
            "stretch" -> area.stretched(photo)
            "pixels" -> area.pixels(photo)
            else -> error("opération inconnue : $name")
        }
    }

    private fun edges(names: JsonElement) =
        names.jsonArray
            .map { name ->
                RecipePhotoCropEdge.entries.first { it.name.equals(name.jsonPrimitive.content, ignoreCase = true) }
            }.toSet()

    private fun JsonObject.numbers(key: String) =
        getValue(key).jsonArray.map { it.jsonPrimitive.double }.toDoubleArray()

    private fun area(values: DoubleArray) = RecipePhotoCropArea(values[0], values[1], values[2], values[3])
}
