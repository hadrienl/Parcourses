#if DEBUG
  import Foundation

  /// Faux moteur (#166, §11) : il « dit » une phrase donnée, un mot à la fois, sans micro ni modèle. Tests unitaires,
  /// et tests UI par `PARCOURSES_TEST_DICTATION` (`DictationCenter.live()`).
  final class ScriptedTranscription: SpeechTranscription {
    enum Script: Equatable {
      /// Une phrase, dite mot à mot ; l'écoute attend ensuite `stop()`, comme un vrai micro.
      case says(String)
      /// Micro refusé.
      case denied
      /// Le moteur s'arrête sans rien avoir entendu.
      case nothing
      /// Modèle à télécharger, puis la phrase.
      case download(String)
      /// Modèle à télécharger, sans réseau.
      case offline
      /// Français non reconnu sur l'appareil : pas de micro.
      case unsupported

      /// `PARCOURSES_TEST_DICTATION` : `denied`, `nothing`, `offline`, `unsupported`, `download:<phrase>`, ou la phrase.
      init(_ value: String) {
        switch value {
        case "denied": self = .denied
        case "nothing": self = .nothing
        case "offline": self = .offline
        case "unsupported": self = .unsupported
        default:
          if value.hasPrefix("download:") {
            self = .download(String(value.dropFirst("download:".count)))
          } else {
            self = .says(value)
          }
        }
      }
    }

    private let script: Script
    private let wordDelay: Duration
    /// Durée du faux téléchargement : assez longue pour voir « Préparation de la dictée… ».
    private let installDelay: Duration
    /// Durée du démarrage du moteur (modèle chargé, micro ouvert), pour les tests d'annulation. Lue au début de
    /// chaque `start`.
    var startDelay: Duration
    private var continuation: AsyncThrowingStream<SpeechEvent, any Error>.Continuation?
    private var speaking: Task<Void, Never>?
    private var settled = ""
    /// Écoutes ouvertes, pour les tests.
    private(set) var starts = 0
    private(set) var contextualStrings: [String] = []
    /// Micro ouvert : flux en cours, ni arrêté ni annulé.
    var isOpen: Bool { continuation != nil }

    init(
      _ script: Script, wordDelay: Duration = .milliseconds(80), installDelay: Duration = .milliseconds(600),
      startDelay: Duration = .zero
    ) {
      self.script = script
      self.wordDelay = wordDelay
      self.installDelay = installDelay
      self.startDelay = startDelay
    }

    func isSupported() async -> Bool { script != .unsupported }

    func requestMicrophone() async -> Bool { script != .denied }

    func preparation() async -> SpeechPreparation {
      switch script {
      case .download, .offline: .needsDownload
      case .unsupported: .unavailable
      default: .ready
      }
    }

    func install() async throws {
      try await Task.sleep(for: installDelay)
      if script == .offline { throw URLError(.notConnectedToInternet) }
    }

    func start(contextualStrings: [String]) async throws -> AsyncThrowingStream<SpeechEvent, any Error> {
      // Comme le vrai moteur : une annulation pendant le démarrage ne l'interrompt pas.
      if startDelay > .zero { try? await Task.sleep(for: startDelay) }
      starts += 1
      self.contextualStrings = contextualStrings
      settled = ""
      let (stream, continuation) = AsyncThrowingStream.makeStream(of: SpeechEvent.self, throwing: (any Error).self)
      self.continuation = continuation
      let sentence: String? =
        switch script {
        case .says(let text), .download(let text): text
        default: nil
        }
      guard let sentence else {
        continuation.finish()
        return stream
      }
      speaking = Task { [wordDelay] in
        let words = sentence.split(separator: " ").map(String.init)
        for (index, word) in words.enumerated() {
          try? await Task.sleep(for: wordDelay)
          guard !Task.isCancelled else { return }
          continuation.yield(.level(index.isMultiple(of: 2) ? 0.7 : 0.3))
          // Le dernier mot reste incertain jusqu'au suivant, comme `SpeechTranscriber`.
          let previous = words.prefix(index).joined(separator: " ")
          self.settled = previous
          continuation.yield(.transcript(settled: previous, volatile: word))
        }
        self.settled = sentence
      }
      return stream
    }

    func stop() async {
      speaking?.cancel()
      if case .says(let text) = script { settled = text }
      if case .download(let text) = script { settled = text }
      continuation?.yield(.transcript(settled: settled, volatile: ""))
      continuation?.finish()
      continuation = nil
    }

    func cancel() async {
      speaking?.cancel()
      continuation?.finish()
      continuation = nil
    }
  }
#endif
