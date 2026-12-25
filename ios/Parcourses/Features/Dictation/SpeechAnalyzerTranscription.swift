import AVFoundation
import Speech

/// Reconnaissance sur l'appareil (#166, §3.1) : `SpeechTranscriber`, ou `DictationTranscriber` sur les appareils qui
/// n'ont pas le premier (repli conseillé par Apple). L'audio ne quitte pas l'appareil et n'est jamais écrit. Pas de
/// `SFSpeechRecognizer`, donc pas d'autorisation « Reconnaissance vocale » : le micro seulement (D4).
@available(iOS 26, *)
final class SpeechAnalyzerTranscription: SpeechTranscription {
  /// L'app est en français ; « fr_FR » couvre aussi les variantes que le système juge équivalentes.
  private let locale = Locale(identifier: "fr_FR")
  private var analyzer: SpeechAnalyzer?
  private var capture: AudioCapture?
  private var input: AsyncStream<AnalyzerInput>.Continuation?
  private var results: Task<Void, Never>?
  private var continuation: AsyncThrowingStream<SpeechEvent, any Error>.Continuation?

  /// Module de transcription : les deux transcripteurs n'ont pas le même type de résultat.
  private enum Module {
    case speech(SpeechTranscriber)
    case dictation(DictationTranscriber)

    var module: any SpeechModule {
      switch self {
      case .speech(let transcriber): transcriber
      case .dictation(let transcriber): transcriber
      }
    }
  }

  private func makeModule() async -> Module? {
    if SpeechTranscriber.isAvailable, let locale = await SpeechTranscriber.supportedLocale(equivalentTo: locale) {
      return .speech(
        SpeechTranscriber(
          locale: locale, transcriptionOptions: [], reportingOptions: [.volatileResults], attributeOptions: []))
    }
    if let locale = await DictationTranscriber.supportedLocale(equivalentTo: locale) {
      return .dictation(DictationTranscriber(locale: locale, preset: .progressiveShortDictation))
    }
    return nil
  }

  func isSupported() async -> Bool {
    await makeModule() != nil
  }

  func requestMicrophone() async -> Bool {
    await AVAudioApplication.requestRecordPermission()
  }

  func preparation() async -> SpeechPreparation {
    guard let module = await makeModule() else { return .unavailable }
    switch await AssetInventory.status(forModules: [module.module]) {
    case .installed: return .ready
    case .supported, .downloading: return .needsDownload
    default: return .unavailable
    }
  }

  func install() async throws {
    guard let module = await makeModule() else { throw SpeechUnavailable() }
    try await AssetInventory.assetInstallationRequest(supporting: [module.module])?.downloadAndInstall()
  }

  func start(contextualStrings: [String]) async throws -> AsyncThrowingStream<SpeechEvent, any Error> {
    await cancel()
    guard let module = await makeModule() else { throw SpeechUnavailable() }
    let (stream, continuation) = AsyncThrowingStream.makeStream(of: SpeechEvent.self, throwing: (any Error).self)
    self.continuation = continuation
    let (inputs, input) = AsyncStream.makeStream(of: AnalyzerInput.self)
    self.input = input
    let analyzer = SpeechAnalyzer(modules: [module.module])
    self.analyzer = analyzer
    if !contextualStrings.isEmpty {
      // Libellés de la liste et de l'historique : marques et produits habituels mieux reconnus (§3.1, Vocabulaire).
      let context = AnalysisContext()
      context.contextualStrings[.general] = Array(contextualStrings.prefix(100))
      try? await analyzer.setContext(context)
    }
    guard let format = await SpeechAnalyzer.bestAvailableAudioFormat(compatibleWith: [module.module]) else {
      await cancel()
      throw SpeechUnavailable()
    }
    results = Task { await Self.relay(module, to: continuation) }
    do {
      try AudioCapture.activateSession()
      let capture = AudioCapture()
      self.capture = capture
      try capture.start(format: format, input: input) { level in continuation.yield(.level(level)) }
      try await analyzer.start(inputSequence: inputs)
    } catch {
      await cancel()
      throw error
    }
    return stream
  }

  func stop() async {
    capture?.stop()
    capture = nil
    input?.finish()
    input = nil
    // Le texte encore incertain est arrêté, puis les résultats se terminent : le relais ferme le flux.
    let analyzer = self.analyzer
    try? await analyzer?.finalizeAndFinishThroughEndOfInput()
    await results?.value
    // Une autre écoute ouverte pendant l'attente garde son analyseur et la session audio.
    guard self.analyzer === analyzer else { return }
    self.analyzer = nil
    results = nil
    continuation = nil
    AudioCapture.deactivateSession()
  }

  func cancel() async {
    capture?.stop()
    capture = nil
    input?.finish()
    input = nil
    let analyzer = self.analyzer
    await analyzer?.cancelAndFinishNow()
    guard self.analyzer === analyzer else { return }
    self.analyzer = nil
    results?.cancel()
    results = nil
    continuation?.finish()
    continuation = nil
    AudioCapture.deactivateSession()
  }

  /// Résultats du transcripteur → texte arrêté et fin incertaine, depuis le début de l'écoute.
  private static func relay(_ module: Module, to continuation: AsyncThrowingStream<SpeechEvent, any Error>.Continuation)
    async
  {
    var settled = ""
    func receive(_ text: AttributedString, isFinal: Bool) {
      let text = String(text.characters)
      if isFinal {
        settled = SpeechEvent.joined(settled, text)
        continuation.yield(.transcript(settled: settled, volatile: ""))
      } else {
        continuation.yield(.transcript(settled: settled, volatile: text))
      }
    }
    do {
      switch module {
      case .speech(let transcriber):
        for try await result in transcriber.results { receive(result.text, isFinal: result.isFinal) }
      case .dictation(let transcriber):
        for try await result in transcriber.results { receive(result.text, isFinal: result.isFinal) }
      }
      continuation.finish()
    } catch {
      continuation.finish(throwing: error)
    }
  }
}

/// Français non reconnu sur l'appareil.
struct SpeechUnavailable: Error {}

/// Micro de l'appareil : session audio de l'écoute, et prise du son hors de l'acteur principal (le bloc du tap tourne
/// sur le fil audio). Le son est converti au format du transcripteur, puis oublié.
@available(iOS 26, *)
nonisolated private final class AudioCapture: @unchecked Sendable {
  private let engine = AVAudioEngine()

  /// Enregistrement seul, le temps de l'écoute : la musique reprend à la fin (`notifyOthersOnDeactivation`).
  static func activateSession() throws {
    // Un minuteur qui sonne ne reprend pas la session (#308).
    MicrophoneUse.begin()
    let session = AVAudioSession.sharedInstance()
    try session.setCategory(.record, mode: .measurement)
    try session.setActive(true, options: .notifyOthersOnDeactivation)
  }

  static func deactivateSession() {
    MicrophoneUse.end {
      try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
  }

  func start(
    format: AVAudioFormat, input: AsyncStream<AnalyzerInput>.Continuation,
    level: @escaping @Sendable (Double) -> Void
  ) throws {
    let node = engine.inputNode
    let natural = node.outputFormat(forBus: 0)
    // Pas d'entrée (micro pris par un appel ou une autre app) : `installTap` lèverait une exception Objective-C,
    // que Swift ne rattrape pas.
    guard natural.sampleRate > 0, natural.channelCount > 0 else { throw SpeechUnavailable() }
    // Formats que le convertisseur ne sait pas relier : on refuse plutôt que d'envoyer un son illisible.
    var converter: AVAudioConverter?
    if natural != format {
      guard let made = AVAudioConverter(from: natural, to: format) else { throw SpeechUnavailable() }
      made.primeMethod = .none
      converter = made
    }
    node.installTap(onBus: 0, bufferSize: 4096, format: natural) { buffer, _ in
      level(Self.level(buffer))
      if let converter {
        if let converted = Self.convert(buffer, with: converter, to: format) {
          input.yield(AnalyzerInput(buffer: converted))
        }
      } else {
        input.yield(AnalyzerInput(buffer: buffer))
      }
    }
    engine.prepare()
    try engine.start()
  }

  func stop() {
    engine.inputNode.removeTap(onBus: 0)
    engine.stop()
  }

  /// Niveau RMS du premier canal, ramené de −50…0 dB à 0…1.
  private static func level(_ buffer: AVAudioPCMBuffer) -> Double {
    guard let samples = buffer.floatChannelData?[0], buffer.frameLength > 0 else { return 0 }
    let count = Int(buffer.frameLength)
    var sum: Float = 0
    for index in 0..<count { sum += samples[index] * samples[index] }
    let rms = (sum / Float(count)).squareRoot()
    let decibels = 20 * log10(max(rms, 0.000_01))
    return Double(min(max((decibels + 50) / 50, 0), 1))
  }

  private static func convert(
    _ buffer: AVAudioPCMBuffer, with converter: AVAudioConverter, to format: AVAudioFormat
  ) -> AVAudioPCMBuffer? {
    let ratio = format.sampleRate / buffer.format.sampleRate
    let capacity = AVAudioFrameCount((Double(buffer.frameLength) * ratio).rounded(.up)) + 1
    guard let output = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: capacity) else { return nil }
    let source = ConsumedOnce(buffer)
    var error: NSError?
    converter.convert(to: output, error: &error) { _, status in
      guard let buffer = source.take() else {
        status.pointee = .noDataNow
        return nil
      }
      status.pointee = .haveData
      return buffer
    }
    return error == nil && output.frameLength > 0 ? output : nil
  }
}

/// Tampon rendu une seule fois au convertisseur, qui en redemande tant qu'il a de la place.
nonisolated private final class ConsumedOnce: @unchecked Sendable {
  private var buffer: AVAudioPCMBuffer?

  init(_ buffer: AVAudioPCMBuffer) { self.buffer = buffer }

  func take() -> AVAudioPCMBuffer? {
    defer { buffer = nil }
    return buffer
  }
}
