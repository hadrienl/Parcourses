package fr.parcourses.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class RecipePhotoVectorTest {
    @Test
    fun parsesTheSharedPhotoVectors() {
        val dir = File(requireNotNull(System.getProperty("parcourses.recipePhotoVectors")))
        val cases = Json.parseToJsonElement(dir.resolve("cases.json").readText()).jsonArray
        assertFalse(cases.isEmpty())
        for (case in cases) {
            val vector = case.jsonObject
            val result = RecipePhotoResult.parse(lines(vector))
            // Le JSON distingue 50 et 50.0 lexicalement ; le contrat les traite comme le même nombre.
            val expected = vector.getValue("expected")
            val actual = result?.payload ?: JsonNull
            assertEquals(
                (vector["name"] ?: vector["text"]).toString(),
                Json.parseToJsonElement(canonical(expected.toString())),
                Json.parseToJsonElement(canonical(actual.toString())),
            )
        }
    }

    /** Lignes placées, `[texte, x, y, largeur, hauteur]`, ou texte simple, une ligne sous l'autre. */
    private fun lines(vector: JsonObject): List<RecipePhotoLine> =
        vector["lines"]?.jsonArray?.map { line ->
            val place = line.jsonArray.drop(1).map { it.jsonPrimitive.double }
            RecipePhotoLine(
                line.jsonArray
                    .first()
                    .jsonPrimitive.content,
                place[0],
                place[1],
                place[2],
                place[3],
            )
        } ?: vector.getValue("text").jsonPrimitive.content.trim().lines().mapIndexed { index, text ->
            RecipePhotoLine(text, 0.0, index * 20.0, text.length * 5.0, 10.0)
        }

    private fun canonical(json: String) = json.replace(Regex("""(?<=\d)\.0(?=[,}\]])"""), "")
}
