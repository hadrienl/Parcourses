package fr.parcourses.core.categorizer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Vecteurs de shared/test-vectors/photos/ (#182), lus directement dans le dépôt, sans copie.
class StandardPhotoVectorTest {
    private val dir =
        File(requireNotNull(System.getProperty("parcourses.photoVectors")) { "parcourses.photoVectors absent" })

    private fun files() =
        dir
            .listFiles()
            .orEmpty()
            .filter { it.isFile && it.extension == "json" }
            .sortedBy { it.name }

    @Test
    fun everyCaseMatchesTheReference() {
        val files = files()
        assertTrue("vecteurs introuvables dans $dir", files.isNotEmpty())
        val failures =
            files.flatMap { file ->
                val root = Json.parseToJsonElement(file.readText()).jsonObject
                assertEquals(file.nameWithoutExtension, root.getValue("id").jsonPrimitive.content)
                root.getValue("cases").jsonArray.mapNotNull { element ->
                    val case = element.jsonObject
                    val label =
                        case
                            .getValue("input")
                            .jsonObject
                            .getValue("label")
                            .jsonPrimitive.content
                    val expected =
                        case
                            .getValue("expected")
                            .takeUnless { it is JsonNull }
                            ?.jsonPrimitive
                            ?.content
                    val actual = matchStandardPhoto(label)
                    if (actual ==
                        expected
                    ) {
                        null
                    } else {
                        "${file.name} « ${case["name"]} » : $label → $actual, attendu $expected"
                    }
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    // Comme `photos.test.ts` : chaque photo du catalogue est atteinte par au moins une de ses expressions.
    @Test
    fun everyPhotoIsReachable() {
        val stream = javaClass.classLoader!!.getResourceAsStream("fr/parcourses/core/categorizer/photos.fr.json")!!
        val photos =
            Json
                .parseToJsonElement(stream.use { it.readBytes().decodeToString() })
                .jsonObject
                .getValue("photos")
                .jsonArray
                .map { it.jsonObject }
        val unreachable =
            photos.filter { photo ->
                val key = photo.getValue("key").jsonPrimitive.content
                val expressions =
                    listOf(photo.getValue("name").jsonPrimitive.content) +
                        photo["match"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                expressions.none { StandardPhotoCatalog.default.match(it) == key }
            }
        assertTrue(unreachable.joinToString { it.getValue("key").jsonPrimitive.content }, unreachable.isEmpty())
    }
}
