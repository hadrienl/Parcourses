package fr.parcourses.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Lien Claude et connexions à approuver de « Connecter un agent » (#158) : vecteurs communs avec iOS. */
class AgentConnectionTest {
    private val dir =
        File(
            requireNotNull(System.getProperty("parcourses.agentConnectionVectors")) {
                "parcourses.agentConnectionVectors absent"
            },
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
        assertEquals(
            setOf(
                "claudeURL",
                "pairingCode",
                "pairingLink",
                "includesClaude",
            ),
            functions,
        )
    }

    @Test
    fun everyCaseMatchesTheReference() {
        val failures =
            vectors().flatMap { vector ->
                val function = vector.getValue("function").jsonPrimitive.content
                vector.getValue("cases").jsonArray.map { it.jsonObject }.mapNotNull { case ->
                    if (function.startsWith("pairing")) {
                        return@mapNotNull pairingFailure(function, case)
                    }
                    if (function == "includesClaude") {
                        return@mapNotNull claudeFailure(case)
                    }
                    val endpoint =
                        case
                            .getValue("input")
                            .jsonObject
                            .getValue("endpoint")
                            .jsonPrimitive.content
                    val expected = case.getValue("expected").jsonPrimitive.content
                    val actual =
                        when (function) {
                            "claudeURL" -> {
                                AgentConnection.claudeURL(endpoint)
                            }

                            else -> {
                                "fonction inconnue"
                            }
                        }
                    if (actual == expected) null else "${vector["id"]} « ${case["name"]} » : $actual ≠ $expected"
                }
            }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun claudeFailure(case: JsonObject): String? {
        val names =
            case
                .getValue("input")
                .jsonObject
                .getValue("names")
                .jsonArray
        val actual = AgentConnection.includesClaude(names.map { it.jsonPrimitive.content })
        val expected = case.getValue("expected").jsonPrimitive.boolean
        return if (actual == expected) null else "${case["name"]} : $actual ≠ $expected"
    }

    private fun pairingFailure(
        function: String,
        case: JsonObject,
    ): String? {
        val input = case.getValue("input").jsonObject
        val expected = case.getValue("expected")
        val actual =
            if (function == "pairingCode") {
                AgentConnection
                    .pairingCode(input.getValue("text").jsonPrimitive.content)
                    ?.let(::JsonPrimitive) ?: JsonNull
            } else {
                AgentConnection.pairingLink(input.getValue("url").jsonPrimitive.content)?.let {
                    buildJsonObject {
                        put("claimSecret", it.claimSecret)
                        put("code", it.code)
                    }
                } ?: JsonNull
            }
        return if (actual == expected) null else "${case["name"]} : $actual ≠ $expected"
    }

    /** Les quatre agents, dans l'ordre de la liste, avec les identifiants de test d'iOS. */
    @Test
    fun clientsKeepTheirOrderAndTags() {
        assertEquals(listOf("Claude", "Grok", "ChatGPT", "Autre agent"), AgentClient.entries.map { it.title })
        assertEquals(
            listOf("agentsConnectClaude", "agentsConnectGrok", "agentsConnectChatGPT", "agentsConnectOther"),
            AgentClient.entries.map { it.testTag },
        )
    }
}
