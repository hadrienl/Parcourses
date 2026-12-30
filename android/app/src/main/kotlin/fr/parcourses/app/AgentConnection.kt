package fr.parcourses.app

import kotlinx.serialization.Serializable

/** Agent IA à connecter depuis « Connexion agents » (#158, lot 1). Mêmes noms sur iOS. */
@Serializable
enum class AgentClient(
    val title: String,
    val subtitle: String,
    val testTag: String,
) {
    Claude("Claude", "Lien vers claude.ai, déjà rempli", "agentsConnectClaude"),
    Grok("Grok", "Sur grok.com, avec l’adresse du serveur MCP", "agentsConnectGrok"),
    ChatGPT("ChatGPT", "Business, Enterprise ou Edu, sur le web", "agentsConnectChatGPT"),
    Other("Autre agent", "Adresse du serveur MCP", "agentsConnectOther"),
}

/** Ce que « Connexion agents » ouvre. */
internal data class AgentsLinks(
    val onClient: (AgentClient) -> Unit = {},
    val onCode: () -> Unit = {},
    val onSignIn: () -> Unit = {},
)

/**
 * Lien pré-rempli de Claude, construit depuis l'adresse du serveur MCP, et connexions à approuver. Règles et vecteurs
 * communs avec iOS : `shared/test-vectors/agent-connection/` (référence `shared/reference/agent_connection.ts`).
 */
object AgentConnection {
    private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    /** Fenêtre d'ajout d'un connecteur personnalisé de claude.ai, nom et adresse pré-remplis. */
    fun claudeURL(endpoint: String): String =
        "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses" +
            "&connectorUrl=" + percentEncode(endpoint)

    private val PAIRING_CODE = Regex("[0-9A-HJKMNP-TV-Z]{8}")
    private val PAIRING_LINK =
        Regex(
            "(?:https://parcourses\\.hadrien\\.eu/p/|parcourses://oauth-pairing)" +
                "#([A-Za-z0-9_-]{43})\\.([0-9A-HJKMNP-TV-Z]{8})",
        )

    /** Code court d'une connexion à approuver (#158, lot 2) : 8 caractères Crockford, sans espace ni tiret. */
    fun pairingCode(text: String): String? =
        text
            .filterNot { it.isWhitespace() || it == '-' }
            .map { if (it in 'a'..'z') it.uppercaseChar() else it }
            .joinToString("")
            .takeIf(PAIRING_CODE::matches)

    /** Lien du QR ou du bouton « Ouvrir dans Parcourses » : hôte et chemin exacts, secret et code dans le fragment. */
    fun pairingLink(url: String): PairingSecret? =
        PAIRING_LINK.matchEntire(url)?.let { PairingSecret(it.groupValues[1], it.groupValues[2]) }

    /** Claude figure parmi les agents connectés, par connexion ou par jeton (#407). */
    fun includesClaude(names: List<String>): Boolean = names.any { it.contains("claude", ignoreCase = true) }

    /** Encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX` majuscules. */
    fun percentEncode(value: String): String =
        value.toByteArray(Charsets.UTF_8).joinToString("") { byte ->
            val code = byte.toUByte().toInt()
            val char = code.toChar()
            if (char in UNRESERVED) char.toString() else "%%%02X".format(code)
        }
}
