package fr.parcourses.app

import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuAgentCalendar
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Mes agents connectés (#385) ; `null` : inconnus, et non « aucun ». Champ absent (serveur ou cache antérieur), ou
 * illisible, sans rendre l'instantané illisible.
 */
internal fun JsonObject.menuAgents(): List<MenuAgent>? =
    (get("agents") as? JsonArray)?.map { agent ->
        val fields = agent as? JsonObject ?: return null
        MenuAgent(
            clientId = fields.text("client_id").ifBlank { return null },
            name = fields.text("name").ifBlank { null },
            kind =
                when (fields.text("kind")) {
                    "oauth" -> MenuAgent.Kind.OAuth
                    "token" -> MenuAgent.Kind.Token
                    else -> return null
                },
            calendars =
                (fields["calendars"] as? JsonArray ?: return null).map {
                    val rights = it as? JsonObject ?: return null
                    // Lu à tort « sans écriture », ce droit serait retiré par le prochain `agent_grant`.
                    MenuAgentCalendar(
                        id = rights.text("id").ifBlank { return null },
                        writable = (rights["writable"] as? JsonPrimitive)?.booleanOrNull ?: return null,
                    )
                },
        )
    }
