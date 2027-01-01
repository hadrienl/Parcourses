package fr.parcourses.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
            val result = RecipePhotoResult.parse(vector.getValue("text").jsonPrimitive.content)
            // Le JSON distingue 50 et 50.0 lexicalement ; le contrat les traite comme le même nombre.
            val expected = vector.getValue("expected")
            val actual = result?.payload ?: JsonNull
            assertEquals(
                Json.parseToJsonElement(canonical(expected.toString())),
                Json.parseToJsonElement(canonical(actual.toString())),
            )
        }
    }

    private fun canonical(json: String) = json.replace(Regex("""(?<=\d)\.0(?=[,}\]])"""), "")
}
