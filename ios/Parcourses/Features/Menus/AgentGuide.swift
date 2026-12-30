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

  struct Notice: Equatable, Sendable {
    let title: String
    let text: String
  }

  /// Premier paragraphe de la page.
  let intro: String
  /// Compte à utiliser, visible avant le bouton (#407).
  var account: Notice?
  /// Aide au retour du navigateur, sans connexion (#407).
  var unconnected: Notice?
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
    case .other: other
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

  private static let result = Step(text: "Retrouvez vos repas dans l’onglet Menus de Parcourses.")

  private static let claude = AgentGuide(
    intro:
      "Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » et choisissez vos calendriers.",
    account: Notice(
      title: "Utilisez un compte Claude personnel",
      text:
        "Avec Claude Team ou Enterprise, demandez d’abord à un propriétaire de l’organisation d’ajouter le connecteur, puis connectez-vous ici."
    ),
    unconnected: Notice(
      title: "Claude n’est pas encore connecté",
      text:
        "Si rien ne s’est passé, vérifiez le compte sélectionné dans Claude. Choisissez votre compte personnel, puis touchez de nouveau « Ajouter à Claude »."
    ),
    video: Video(url: "https://parcourses.hadrien.eu/aide/agents/claude.mp4", seconds: 53),
    steps: [
      Step(text: "Touchez « Ajouter à Claude ». Connectez-vous à Claude si besoin."),
      Step(
        text:
          "Une fenêtre s’ouvre pour ajouter un connecteur personnalisé. Le nom et l’adresse sont déjà remplis : touchez « Ajouter ».",
        note: "Si Claude affiche « Continuer », touchez-le d’abord."),
      Step(text: "Touchez « Connecter ». La page de Parcourses s’ouvre."),
      Step(
        text: "Touchez « Ouvrir dans Parcourses ».",
        note: "Sur un ordinateur : scannez le QR code, ou saisissez le code dans « Approuver une connexion »."),
      approval,
      Step(
        text: "Dans une conversation avec Claude, demandez vos repas.",
        note:
          "Claude peut vous demander d’accepter chaque ajout. S’il ne trouve pas Parcourses : « + », « Connecteurs », puis activez Parcourses."
      ),
      result,
    ])

  private static let grok = AgentGuide(
    intro:
      "Sur grok.com/connectors, ajoutez un nouveau connecteur personnalisé. Collez l’adresse ci-dessous, puis connectez-vous à Parcourses et choisissez vos calendriers.",
    steps: [
      Step(text: "Touchez « Copier l’adresse »."),
      Step(text: "Dans un navigateur, ouvrez grok.com/connectors et connectez-vous à Grok."),
      Step(
        text: "Ajoutez un nouveau connecteur, puis choisissez un connecteur personnalisé.",
        note: "Si Grok s’affiche en anglais : « New Connector », puis « Custom »."),
      Step(text: "Collez l’adresse de Parcourses et lancez la connexion."),
      approvalPage,
      approval,
      Step(text: "Dans une conversation avec Grok, demandez vos repas."),
      result,
    ])

  private static let chatgpt = AgentGuide(
    intro:
      "Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Ajouter un serveur MCP personnalisé ». Collez l’adresse ci-dessous et choisissez l’authentification OAuth.",
    video: Video(url: "https://parcourses.hadrien.eu/aide/agents/chatgpt.mp4", seconds: 59),
    steps: [
      Step(text: "Touchez « Partager l’adresse » et envoyez-la à votre ordinateur."),
      Step(
        text:
          "Sur l’ordinateur, dans chatgpt.com, ouvrez « Plugins », puis « + » et « Ajouter un serveur MCP personnalisé »."
      ),
      Step(text: "Nommez-le Parcourses, collez l’adresse sous « Connexion » et choisissez l’authentification OAuth."),
      Step(text: "Cochez « Je comprends et souhaite continuer », puis « Créer en tant que plugin »."),
      Step(text: "Choisissez « Installer le plugin », puis « Connecter »."),
      approvalPage,
      approval,
      Step(
        text: "Dans une nouvelle conversation, tapez @, choisissez Parcourses et demandez vos repas.",
        note: "ChatGPT peut vous demander de confirmer chaque ajout."),
      result,
    ])

  private static let other = AgentGuide(
    intro: "Ajoutez cette adresse comme serveur MCP distant, avec une connexion OAuth.")
}
