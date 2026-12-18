package fr.parcourses.core.categorizer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Vecteurs de shared/test-vectors/spoken-entry/ (#166), lus directement dans le dépôt, sans copie.
class SpokenEntryVectorTest {
    private val splitter = SpokenEntrySplitter(CategoryClassifier())

    private val dir =
        File(
            requireNotNull(System.getProperty("parcourses.spokenEntryVectors")) {
                "parcourses.spokenEntryVectors absent"
            },
        )

    private fun JsonObject.strings(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun everyCaseMatchesTheReference() {
        val files =
            dir
                .listFiles()
                .orEmpty()
                .filter { it.extension == "json" }
                .sortedBy { it.name }
        assertTrue("vecteurs introuvables dans $dir", files.isNotEmpty())
        val failures =
            files.flatMap { file ->
                val vector = Json.parseToJsonElement(file.readText()).jsonObject
                assertEquals(file.name, "splitSpokenEntry", vector.getValue("function").jsonPrimitive.content)
                val cases = vector.getValue("cases").jsonArray.map { it.jsonObject }
                assertTrue(file.name, cases.isNotEmpty())
                cases.mapNotNull { case ->
                    val input = case.getValue("input").jsonObject
                    val text = input.getValue("text").jsonPrimitive.content
                    val got = splitter.split(text, input.strings("knownLabels"))
                    val want = case.strings("expected")
                    val name = case.getValue("name").jsonPrimitive.content
                    if (got == want) null else "${file.name} « $name » : attendu $want, obtenu $got"
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    // Les saisies découpées sont lues par la saisie rapide, qui ne change pas.
    @Test
    fun entriesAreReadByQuickEntryParser() {
        val phrase = "du lait, un kilo et demi de tomates, deux paquets de pâtes et deux ou trois pommes"
        val entries = splitter.split(phrase).map(QuickEntryParser()::parse)
        assertEquals(
            listOf(
                QuickEntry(null, "lait"),
                QuickEntry("1,5 kg", "tomates"),
                QuickEntry("2 paquets", "pâtes"),
                QuickEntry(null, "pommes 2 ou 3"),
            ),
            entries,
        )
    }
}
