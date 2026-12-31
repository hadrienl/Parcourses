import Foundation

/// Agent IA à connecter depuis « Connexion agents » (#158, lot 1). Mêmes noms sur Android.
enum AgentClient: String, CaseIterable, Identifiable, Sendable {
  case claude, grok, chatgpt, other

  var id: String { rawValue }

  var title: String {
    switch self {
    case .claude: "Claude"
    case .grok: "Grok"
    case .chatgpt: "ChatGPT"
    case .other: "Autre agent"
    }
  }

  /// Ligne de la liste « Connecter un agent ».
  var subtitle: String {
    switch self {
    case .claude: "Lien vers claude.ai, déjà rempli"
    case .grok: "Sur grok.com, avec l’adresse du serveur MCP"
    case .chatgpt: "Business, Enterprise ou Edu, sur le web"
    case .other: "Adresse du serveur MCP"
    }
  }

  /// Identifiant de test commun avec Android.
  var testTag: String {
    switch self {
    case .claude: "agentsConnectClaude"
    case .grok: "agentsConnectGrok"
    case .chatgpt: "agentsConnectChatGPT"
    case .other: "agentsConnectOther"
    }
  }
}

/// Lien pré-rempli de Claude, construit depuis l'adresse du serveur MCP, et connexions à approuver. Règles et vecteurs
/// communs avec Android : `shared/test-vectors/agent-connection/` (référence `shared/reference/agent_connection.ts`).
enum AgentConnection {
  /// Fenêtre d'ajout d'un connecteur personnalisé de claude.ai, nom et adresse pré-remplis.
  static func claudeURL(endpoint: String) -> URL? {
    URL(
      string: "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=Parcourses"
        + "&connectorUrl=" + percentEncode(endpoint))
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

  /// Claude figure parmi les agents connectés, par connexion ou par jeton (#407).
  static func includesClaude(names: [String]) -> Bool {
    names.contains { $0.lowercased().contains("claude") }
  }

  /// Encodage strict RFC 3986 : seuls `A–Z a–z 0–9 - . _ ~` restent en clair, octets UTF-8 en `%XX` majuscules.
  static func percentEncode(_ value: String) -> String {
    value.utf8.map { byte in
      unreserved.contains(byte) ? String(UnicodeScalar(byte)) : String(format: "%%%02X", byte)
    }.joined()
  }

  private static let unreserved = Set(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~".utf8)
}
