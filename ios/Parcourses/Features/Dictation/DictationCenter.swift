import Foundation
import Observation

/// Dictée de l'app (#166) : un seul moteur, et la réponse à « faut-il un bouton micro ? ». Pas de micro avant iOS 26
/// (D4), ni si le français n'est pas reconnu sur l'appareil (§7.1). La lecture seule est décidée par chaque écran.
@Observable
final class DictationCenter {
  /// Le micro s'affiche. Faux tant que l'appareil n'a pas répondu.
  private(set) var isAvailable = false
  @ObservationIgnored private let engine: (any SpeechTranscription)?
  @ObservationIgnored private let timing: DictationTiming
  @ObservationIgnored private var checked = false
  /// Dernière écoute créée : la suivante attend qu'elle ait rendu le moteur.
  @ObservationIgnored private var last: DictationModel?

  /// `engine` : `nil` avant iOS 26, où la dictée du clavier reste la seule.
  init(engine: (any SpeechTranscription)?, timing: DictationTiming = DictationTiming()) {
    self.engine = engine
    self.timing = timing
  }

  /// Le moteur de l'appareil ; en Debug, le faux moteur des tests UI (`PARCOURSES_TEST_DICTATION`).
  static func live() -> DictationCenter {
    guard #available(iOS 26, *) else { return DictationCenter(engine: nil) }
    #if DEBUG
      // `PARCOURSES_TEST_DICTATION_SILENCE` : silence en secondes avant l'arrêt de l'écoute, pour auditer le panneau
      // pendant qu'il écoute.
      let variables = ProcessInfo.processInfo.environment
      if let script = variables["PARCOURSES_TEST_DICTATION"] {
        var timing = DictationTiming()
        if let seconds = variables["PARCOURSES_TEST_DICTATION_SILENCE"].flatMap(Int.init) {
          timing.silence = .seconds(seconds)
          timing.initialSilence = .seconds(seconds)
          timing.maximum = .seconds(seconds)
        }
        return DictationCenter(engine: ScriptedTranscription(ScriptedTranscription.Script(script)), timing: timing)
      }
    #endif
    return DictationCenter(engine: SpeechAnalyzerTranscription())
  }

  /// Une fois par lancement : le français est-il reconnu sur l'appareil ?
  func refresh() async {
    guard !checked, let engine else { return }
    checked = true
    isAvailable = await engine.isSupported()
  }

  /// Une écoute, pour une liste : `knownLabels` ne sont jamais coupés et aident la reconnaissance. `resolving` : rayon
  /// que l'article aura une fois ajouté (`ListRepository.resolving`, #186), montré à la relecture.
  func makeModel(
    analyzer: EntryAnalyzer, knownLabels: [String], resolving: @escaping (AnalyzedEntry) -> AnalyzedEntry = { $0 }
  ) -> DictationModel? {
    guard isAvailable, let engine else { return nil }
    let model = DictationModel(
      engine: engine, after: last, contextualStrings: knownLabels, timing: timing,
      analyze: { analyzer.analyze(spoken: $0, knownLabels: knownLabels).map(resolving) },
      reanalyze: { resolving(analyzer.analyze(label: $0)) })
    last = model
    return model
  }
}

/// Textes du bouton micro (#166, §7.3), partagés par l'écran Liste et le mode courses.
enum DictationButton {
  static let label = "Dicter des articles"
  static let hint = "Ouvre l'écoute ; dites plusieurs articles séparés par “et”"

  /// Annonce VoiceOver après l'ajout : « 3 articles ajoutés ».
  static func added(_ count: Int) -> String {
    count <= 1 ? "\(count) article ajouté" : "\(count) articles ajoutés"
  }
}
