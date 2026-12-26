import Foundation

/// Textes du signalement et du blocage (#173 §7, maquette #175), identiques sur Android (vecteur `moderation/002`).
/// Espaces insécables dans les guillemets, avant « ? », « : » et « h ».
nonisolated enum ModerationTexts {
  private static let nbsp = "\u{00A0}"

  private static func quoted(_ text: String) -> String { "«\(nbsp)\(text)\(nbsp)»" }

  // MARK: - Menus

  static let reportInvitationMenu = "Signaler l'invitation"
  static let reportListMenu = "Signaler la liste"
  static let reportCalendarMenu = "Signaler le calendrier"
  static func reportMemberMenu(_ name: String) -> String { "Signaler \(name)" }
  static func reportProductMenu(_ label: String) -> String { "Signaler \(quoted(label))" }
  static func blockMenu(_ name: String) -> String { "Bloquer \(name)" }

  // MARK: - Feuille « Signaler »

  /// Titre selon ce qu'on signale : `name` est le nom de la liste ou du calendrier, le prénom du membre ou le libellé du produit.
  static func reportTitle(kind: ContentReportKind, name: String?) -> String {
    switch kind {
    case .list: "Signaler la liste \(quoted(name ?? ""))\(nbsp)?"
    case .member: "Signaler \(name ?? "")\(nbsp)?"
    case .product: "Signaler \(quoted(name ?? ""))\(nbsp)?"
    case .calendar: "Signaler le calendrier \(quoted(name ?? ""))\(nbsp)?"
    case .invitation: "Signaler cette invitation\(nbsp)?"
    }
  }

  static let reportMessage = "L'équipe Parcourses examine chaque signalement sous 24\(nbsp)h."
  static let productReportMessage =
    "Ce mot vient du catalogue commun. L'équipe Parcourses l'examine sous 24\(nbsp)h et le retire s'il est choquant. Il disparaît dès maintenant de vos suggestions."
  static let reportButton = "Signaler"
  static func reportAndBlockButton(_ name: String) -> String { "Signaler et bloquer \(name)" }
  static let blockButton = "Bloquer"
  static let cancelButton = "Annuler"

  // MARK: - Feuille « Bloquer »

  static func blockTitle(_ name: String) -> String { "Bloquer \(name)\(nbsp)?" }
  static func blockMessage(_ name: String) -> String {
    "\(name) ne pourra plus vous inviter. Vous quittez ses listes et ses menus, et \(name) quitte les vôtres. Cette personne n'en est pas prévenue."
  }

  // MARK: - Confirmations

  static let reported = "Merci. Nous examinons votre signalement sous 24\(nbsp)h."
  static func productReported(_ label: String) -> String { "Merci, \(quoted(label)) ne vous sera plus proposé." }
  /// `leftList` : liste ou calendrier quitté parce que la personne bloquée en est propriétaire.
  static func blocked(_ name: String, leftList: String? = nil) -> String {
    let left = leftList.map { " Vous avez quitté \(quoted($0))." } ?? ""
    return "Vous avez bloqué \(name).\(left)"
  }
  static func reportedAndBlocked(_ name: String, leftList: String? = nil) -> String {
    "\(reported) \(blocked(name, leftList: leftList))"
  }

  // MARK: - Erreurs

  static let reportLimitError = "Trop de signalements aujourd'hui. Réessayez demain."
  static let offlineError = "Pas de connexion. Réessayez plus tard."
  static let reportFailedError = "Le signalement n'a pas abouti. Réessayez dans un instant."
  static let blockFailedError = "Le blocage n'a pas abouti. Réessayez dans un instant."
  /// Cible disparue (`not_found`) : réessayer ne servirait à rien, l'écran la retire.
  static let goneError = "Introuvable\(nbsp): ce contenu a été retiré entre-temps."

  /// Message d'un refus : `blocking` choisit le message générique du blocage seul.
  static func error(_ kind: ContentReportErrorKind, blocking: Bool = false) -> String {
    switch kind {
    case .reportLimit: reportLimitError
    case .offline: offlineError
    case .notFound, .unknown: blocking ? blockFailedError : reportFailedError
    }
  }

  // MARK: - À propos et règles

  static let contactTitle = "Contact"
  static let contactBody =
    "Une question, un contenu choquant, un abus\(nbsp)? Écrivez-nous\(nbsp): parcourses@hadrien.eu. Nous répondons aux signalements sous 24\(nbsp)h."
  static let rulesLink = "Règles d'utilisation"
  static let rulesNotice = "En partageant, vous acceptez les règles d'utilisation."
}

/// Adresses publiques du signalement (#173 §7, §8).
nonisolated enum ModerationLinks {
  static let contactAddress = "parcourses@hadrien.eu"
  static let contact = URL(string: "mailto:parcourses@hadrien.eu")
  static let rules = URL(string: "https://parcourses.hadrien.eu/regles/")
}
