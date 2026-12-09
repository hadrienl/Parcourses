import Foundation

/// Ce qu'on signale (#173 §4) : mêmes valeurs que `moderation.reports.kind` et qu'Android. `calendar` est déclaré dès la
/// v0.1.x pour garder les mêmes noms ; aucun écran ne l'utilise avant le lot 3.
nonisolated enum ContentReportKind: String, Codable, Sendable, CaseIterable {
  case list
  case calendar
  case invitation
  case member
  case product
}

/// Réponse de l'Edge Function `report-content`. `notified` est lu mais ne sert pas : depuis le §12, l'équipe reçoit
/// un récapitulatif horaire et le serveur renvoie toujours `true`.
nonisolated struct ContentReportResult: Sendable, Equatable {
  let reportId: UUID
  let notified: Bool
}

/// Message affiché après un refus du serveur (vecteur `moderation/001`).
nonisolated enum ContentReportErrorKind: String, Sendable, Equatable {
  case reportLimit
  case notFound
  case offline
  case unknown
}

/// Décisions du signalement, communes avec Android (`object ModerationDecisions`), vérifiées par les vecteurs de
/// `shared/test-vectors/moderation/`.
nonisolated enum ModerationDecisions {
  /// Vecteur `001`. `error` nul : pas de réponse (hors ligne, délai). Seuls les noms du contrat §4 sont lus.
  static func reportErrorKind(_ error: String?) -> ContentReportErrorKind {
    guard let error else { return .offline }
    switch error {
    case "report_limit": return .reportLimit
    case "not_found": return .notFound
    default: return .unknown
    }
  }
}

extension SharingRequestError {
  /// Lecture d'un refus de `report-content` ou de `block_user` (vecteur `moderation/001`).
  nonisolated var reportKind: ContentReportErrorKind { ModerationDecisions.reportErrorKind(error) }
}
