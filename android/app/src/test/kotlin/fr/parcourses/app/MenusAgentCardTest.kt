package fr.parcourses.app

import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenusAgentCard
import fr.parcourses.feature.lists.AGENT_REQUEST
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Carte des Menus vides et pas à pas (#385) : vecteurs communs avec iOS. */
class MenusAgentCardTest {
    private fun files(property: String) =
        File(requireNotNull(System.getProperty(property)) { "$property absent" })
            .listFiles()
            .orEmpty()
            .filter { it.extension == "json" }
            .sortedBy { it.name }
            .map { Json.parseToJsonElement(it.readText()).jsonObject }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content

    /** Lus comme dans l'instantané : les vecteurs vérifient aussi le décodage. */
    private fun agents(value: JsonElement): List<MenuAgent>? =
        buildJsonObject { if (value != JsonNull) put("agents", value) }.toMenuSnapshot().agents

    private fun card(input: JsonObject): JsonElement {
        val calendar =
            (input["calendar"] as? JsonObject)?.let { MenuCalendar(it.string("id"), "Menus", it.string("role")) }
        val entries = input.getValue("entries").jsonArray.map { it.jsonPrimitive.content }
        val card = MenusAgentCard.card(agents(input.getValue("agents")), calendar, entries) ?: return JsonNull
        return buildJsonObject {
            put("state", card.state.name.replaceFirstChar(Char::lowercase))
            put("title", card.title)
            put("text", card.text)
            put("button", card.button)
            put("grantClientId", card.grantClientId)
        }
    }

    private fun grantCalendars(input: JsonObject): JsonElement {
        val agent = agents(JsonArray(listOf(input.getValue("agent"))))!!.single()
        return buildJsonArray {
            MenusAgentCard.grantCalendars(agent, input.string("calendarId")).forEach { (id, writable) ->
                addJsonObject {
                    put("id", id)
                    put("writable", writable)
                }
            }
        }
    }

    private fun firstMealWeek(input: JsonObject): JsonElement =
        JsonPrimitive(
            MenusAgentCard
                .firstMealWeek(
                    input.getValue("wasEmpty").jsonPrimitive.boolean,
                    input.getValue("dates").jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) },
                    LocalDate.parse(input.string("shownWeek")),
                    LocalDate.parse(input.string("today")),
                )?.toString(),
        )

    @Test
    fun everyCaseMatchesTheReference() {
        val vectors = files("parcourses.menusAgentCardVectors")
        assertEquals(setOf("card", "grantCalendars", "firstMealWeek"), vectors.map { it.string("function") }.toSet())
        for (vector in vectors) {
            for (case in vector.getValue("cases").jsonArray.map { it.jsonObject }) {
                val input = case.getValue("input").jsonObject
                val actual =
                    when (vector.string("function")) {
                        "card" -> card(input)
                        "grantCalendars" -> grantCalendars(input)
                        else -> firstMealWeek(input)
                    }
                assertEquals("${vector.string("id")} « ${case.string("name")} »", case.getValue("expected"), actual)
            }
        }
    }

    @Test
    fun everyGuideMatchesTheSharedTexts() {
        val shared = files("parcourses.agentGuideVectors").single()
        assertEquals(shared.string("request"), AGENT_REQUEST)
        val guides = shared.getValue("guides").jsonObject
        assertEquals(AgentClient.entries.map { it.name.lowercase() }.toSet(), guides.keys)
        for (client in AgentClient.entries) {
            val expected = guides.getValue(client.name.lowercase()).jsonObject
            assertEquals(client.title, expected.string("intro"), client.guide.intro)
            val steps =
                expected.getValue("steps").jsonArray.map { it.jsonObject }.map {
                    AgentStep(it.string("text"), it.getValue("note").jsonPrimitive.contentOrNull)
                }
            assertEquals(client.title, steps, client.guide.steps)
            val notice = { key: String ->
                (expected[key] as? JsonObject)?.let { AgentNotice(it.string("title"), it.string("text")) }
            }
            assertTrue(client.title, expected.keys.containsAll(listOf("account", "unconnected")))
            assertEquals(client.title, notice("account"), client.guide.account)
            assertEquals(client.title, notice("unconnected"), client.guide.unconnected)
            val video = expected["video"] as? JsonObject
            assertEquals(client.title, video?.string("url"), client.guide.video?.url)
            assertEquals(
                client.title,
                video?.string("seconds"),
                client.guide.video
                    ?.seconds
                    ?.toString(),
            )
        }
    }
}
