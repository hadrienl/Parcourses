import Foundation

/// Pas à pas et vidéo d'un agent (#385). Textes, adresses et durées communs avec Android :
/// `shared/test-vectors/agent-guide/guides.json`.
nonisolated struct AgentGuide: Equatable, Sendable {
  struct Video: Equatable, Sendable {
    let url: String
    let seconds: Int
  }

  struct Step: Equatable, Sendable {
    let text: String
    var note: String?
  }

  /// `nil` : aucune vidéo pour cet agent.
  var video: Video?
  var steps: [Step] = []

  /// Demande à copier pour l'agent connecté.
  static let request = "Prépare cinq dîners à partir de demain et ajoute-les à mon calendrier Parcourses."

  static func guide(for client: AgentClient) -> AgentGuide {
    switch client {
    case .claude: claude
    case .grok: grok
    case .chatgpt: chatgpt
    case .other: AgentGuide()
    }
  }

  private static let approvalPage = Step(
    text:
      "La page de Parcourses s’ouvre. Approuvez depuis l’app : QR code, ou code à saisir dans « Approuver une connexion »."
  )
  private static let approval = Step(
    text:
      "Dans Parcourses, vérifiez que votre calendrier est coché, activez « Autoriser l’écriture », confirmez que vous avez lancé la connexion, puis « Autoriser ».",
    note: "Sans l’écriture, l’agent lit vos menus mais ne peut rien y ajouter.")

  private static let claude = AgentGuide(
    video: Video(url: "https://parcourses.hadrien.eu/aide/agents/claude.mp4", seconds: 30),
    steps: [
      Step(text: "Touchez « Ajouter à Claude ». Connectez-vous à Claude si besoin."),
      Step(text: "Le nom et l’adresse sont déjà remplis. Touchez « Ajouter »."),
      Step(text: "Touchez « Connecter ». La page de Parcourses s’ouvre."),
      Step(
        text: "Touchez « Ouvrir dans Parcourses ».",
        note: "Sur un ordinateur : scannez le QR code, ou saisissez le code dans « Approuver une connexion »."),
      approval,
      Step(
        text: "Dans une conversation avec Claude, demandez vos repas.",
        note: "Claude peut vous demander d’accepter chaque ajout."),
    ])

  private static let grok = AgentGuide(
    steps: [
      Step(text: "Copiez l’adresse ci-dessus."),
      Step(text: "Dans un navigateur, ouvrez grok.com/connectors."),
      Step(text: "Choisissez « New Connector », puis « Custom »."),
      Step(text: "Collez l’adresse et lancez la connexion."),
      approvalPage,
      approval,
      Step(text: "Dans une conversation avec Grok, demandez vos repas."),
    ])

  private static let chatgpt = AgentGuide(
    video: Video(url: "https://parcourses.hadrien.eu/aide/agents/chatgpt.mp4", seconds: 36),
    steps: [
      Step(text: "Partagez l’adresse vers votre ordinateur."),
      Step(text: "Sur chatgpt.com, ouvrez « Plugins », « + », puis « Add custom MCP server »."),
      Step(text: "Nommez-le Parcourses, collez l’adresse et choisissez « OAuth »."),
      Step(text: "Cochez « I understand and want to continue », puis « Create as a plugin »."),
      Step(text: "Installez le plugin Parcourses et connectez-vous."),
      approvalPage,
      approval,
      Step(
        text: "Dans une conversation, tapez @, choisissez Parcourses et demandez vos repas.",
        note: "ChatGPT peut vous demander de confirmer chaque ajout."),
    ])
}
