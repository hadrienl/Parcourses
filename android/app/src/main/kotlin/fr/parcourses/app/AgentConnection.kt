package fr.parcourses.app

import kotlinx.serialization.json.JsonPrimitive

/** Agent IA à connecter depuis « Agents autorisés » (#158, lot 1). Mêmes noms sur iOS. */
enum class AgentClient(
    val title: String,
    val subtitle: String,
    val testTag: String,
) {
    Claude("Claude", "Lien vers claude.ai, déjà rempli", "agentsConnectClaude"),
    Codex("Codex", "Commande à coller dans un terminal", "agentsConnectCodex"),
    ChatGPT("ChatGPT", "Business, Enterprise ou Edu, sur le web", "agentsConnectChatGPT"),
    Other("Autre agent", "Adresse du serveur MCP", "agentsConnectOther"),
}

/**
 * Lien pré-rempli de Claude et commande Codex, construits depuis l'adresse du serveur MCP. Règles et vecteurs communs
 * avec iOS : `shared/test-vectors/agent-connection/` (référence `shared/reference/agent_connection.ts`).
 */
object AgentConnection {
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private const val SHELL_SAFE = ":/%+=@,"

    /** Fenêtre d'ajout d'un connecteur personnalisé de claude.ai, nom et adresse pré-remplis. */
    fun claudeURL(endpoint: String): String =
        "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses" +
            "&connectorUrl=" + percentEncode(endpoint)

    /** `codex mcp add` détecte OAuth et lance la connexion aussitôt (codex-cli 0.177.4) : une seule commande. */
    fun codexCommand(endpoint: String): String = "codex mcp add parcourses --url " + shellWord(endpoint)

    fun codexTokenCommand(
        endpoint: String,
        token: String,
    ): String =
        "export PARCOURSES_TOKEN=" + shellWord(token) + "\n" + codexCommand(endpoint) +
            " --bearer-token-env-var PARCOURSES_TOKEN"

    fun codexTokenConfig(
        endpoint: String,
        token: String,
    ): String =
        "[mcp_servers.parcourses]\nurl = " + JsonPrimitive(endpoint) +
            "\nhttp_headers = { Authorization = " + JsonPrimitive("Bearer " + token) + " }"

    /** Encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX` majuscules. */
    fun percentEncode(value: String): String =
        value.toByteArray(Charsets.UTF_8).joinToString("") { byte ->
            val code = byte.toUByte().toInt()
            val char = code.toChar()
            if (char in UNRESERVED) char.toString() else "%%%02X".format(code)
        }

    /**
     * Adresse collée telle quelle si aucun caractère n'a d'effet dans un shell, sinon entre apostrophes (`?` est un
     * joker de zsh ; `&` ou une espace couperaient la commande).
     */
    fun shellWord(value: String): String {
        val plain = value.isNotEmpty() && value.all { it in UNRESERVED || it in SHELL_SAFE }
        return if (plain) value else "'" + value.replace("'", "'\\''") + "'"
    }
}
