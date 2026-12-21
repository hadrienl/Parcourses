import Foundation

/// Agent IA à connecter depuis « Agents autorisés » (#158, lot 1). Mêmes noms sur Android.
enum AgentClient: String, CaseIterable, Identifiable, Sendable {
  case claude, codex, chatgpt, other

  var id: String { rawValue }

  var title: String {
    switch self {
    case .claude: "Claude"
    case .codex: "Codex"
    case .chatgpt: "ChatGPT"
    case .other: "Autre agent"
    }
  }

  /// Ligne de la liste « Connecter un agent ».
  var subtitle: String {
    switch self {
    case .claude: "Lien vers claude.ai, déjà rempli"
    case .codex: "Commande à coller dans un terminal"
    case .chatgpt: "Business, Enterprise ou Edu, sur le web"
    case .other: "Adresse du serveur MCP"
    }
  }

  /// Identifiant de test commun avec Android.
  var testTag: String {
    switch self {
    case .claude: "agentsConnectClaude"
    case .codex: "agentsConnectCodex"
    case .chatgpt: "agentsConnectChatGPT"
    case .other: "agentsConnectOther"
    }
  }
}

/// Lien pré-rempli de Claude et commande Codex, construits depuis l'adresse du serveur MCP. Règles et vecteurs communs
/// avec Android : `shared/test-vectors/agent-connection/` (référence `shared/reference/agent_connection.ts`).
enum AgentConnection {
  /// Fenêtre d'ajout d'un connecteur personnalisé de claude.ai, nom et adresse pré-remplis.
  static func claudeURL(endpoint: String) -> URL? {
    URL(
      string: "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses"
        + "&connectorUrl=" + percentEncode(endpoint))
  }

  /// `codex mcp add` détecte OAuth et lance la connexion aussitôt (codex-cli 0.177.4) : une seule commande.
  static func codexCommand(endpoint: String) -> String {
    "codex mcp add parcourses --url " + shellWord(endpoint)
  }

  static func codexTokenCommand(endpoint: String, token: String) -> String {
    "export PARCOURSES_TOKEN=" + shellWord(token) + "\n" + codexCommand(endpoint: endpoint)
      + " --bearer-token-env-var PARCOURSES_TOKEN"
  }

  static func codexTokenConfig(endpoint: String, token: String) -> String {
    func quoted(_ value: String) -> String {
      let data = try? JSONSerialization.data(
        withJSONObject: value, options: [.fragmentsAllowed, .withoutEscapingSlashes])
      return data.flatMap { String(data: $0, encoding: .utf8) } ?? "\"\""
    }
    return "[mcp_servers.parcourses]\nurl = " + quoted(endpoint)
      + "\nhttp_headers = { Authorization = " + quoted("Bearer " + token) + " }"
  }

  /// Code court d'une connexion à approuver (#158, lot 2) : 8 caractères Crockford, sans espace ni tiret.
  static func pairingCode(text: String) -> String? {
    let code = text.filter { !$0.isWhitespace && $0 != "-" }
    let upper = String(code.map { $0.isASCII ? Character($0.uppercased()) : $0 })
    return upper.wholeMatch(of: /[0-9A-HJKMNP-TV-Z]{8}/) == nil ? nil : upper
  }

  /// Lien du QR ou du bouton « Ouvrir dans Parcourses » : hôte et chemin exacts, secret et code dans le fragment.
  static func pairingLink(url: String) -> PairingSecret? {
    let pattern =
      /(?:https:\/\/parcourses\.hadrien\.eu\/p\/|parcourses:\/\/oauth-pairing)#([A-Za-z0-9_-]{43})\.([0-9A-HJKMNP-TV-Z]{8})/
    guard let match = url.wholeMatch(of: pattern) else { return nil }
    return PairingSecret(claimSecret: String(match.1), code: String(match.2))
  }

  /// Encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX` majuscules.
  static func percentEncode(_ value: String) -> String {
    value.utf8.map { byte in
      unreserved.contains(byte) ? String(UnicodeScalar(byte)) : String(format: "%%%02X", byte)
    }.joined()
  }

  /// Adresse collée telle quelle si aucun caractère n'a d'effet dans un shell, sinon entre apostrophes (`?` est un
  /// joker de zsh ; `&` ou une espace couperaient la commande).
  static func shellWord(_ value: String) -> String {
    let plain = !value.isEmpty && value.utf8.allSatisfy { unreserved.contains($0) || shellSafe.contains($0) }
    return plain ? value : "'" + value.replacing("'", with: "'\\''") + "'"
  }

  private static let unreserved = Set(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".utf8)
  private static let shellSafe = Set(":/%+=@,".utf8)
}
