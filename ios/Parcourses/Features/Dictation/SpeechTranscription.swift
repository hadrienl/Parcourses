import Foundation

/// Ce que rend le moteur pendant l'écoute (#166).
enum SpeechEvent: Equatable, Sendable {
  /// Texte reconnu depuis le début : la partie arrêtée, puis la fin encore incertaine, moins marquée à l'écran.
  case transcript(settled: String, volatile: String)
  /// Niveau sonore du micro, de 0 à 1.
  case level(Double)
}

/// Modèle de reconnaissance du français sur l'appareil.
enum SpeechPreparation: Equatable, Sendable {
  case ready
  /// À télécharger une fois (« Préparation de la dictée… »).
  case needsDownload
  /// Ni installé ni téléchargeable.
  case unavailable
}

/// Moteur de reconnaissance vocale (#166, §11) : `SpeechAnalyzer` sur l'appareil à partir d'iOS 26, ou un faux moteur
/// qui « dit » une phrase donnée (tests unitaires et UI). Rien ne quitte l'appareil.
protocol SpeechTranscription: AnyObject {
  /// Le français est reconnu sur cet appareil, modèle installé ou téléchargeable : décide de l'affichage du micro.
  func isSupported() async -> Bool
  /// Autorisation du micro, demandée par le système au premier usage. Faux si elle est refusée.
  func requestMicrophone() async -> Bool
  func preparation() async -> SpeechPreparation
  /// Télécharge le modèle français. Échoue sans réseau.
  func install() async throws
  /// Ouvre le micro. Le flux se termine après `stop()`, une fois le dernier texte arrêté rendu.
  func start(contextualStrings: [String]) async throws -> AsyncThrowingStream<SpeechEvent, any Error>
  /// Fin de l'écoute : la fin incertaine est arrêtée, puis le flux se termine. Le micro est rendu.
  func stop() async
  /// Abandon : micro rendu, flux terminé sans attendre le texte.
  func cancel() async
}

extension SpeechEvent {
  /// Texte complet, la fin incertaine comprise.
  static func joined(_ settled: String, _ volatile: String) -> String {
    [settled, volatile].map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
      .joined(separator: " ")
  }
}
