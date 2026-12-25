import Foundation
import Observation
import UIKit

/// Article proposé par la dictée, en relecture : corrigible et retirable avant l'ajout (D1).
struct DictatedEntry: Identifiable, Equatable {
  let id: UUID
  var entry: AnalyzedEntry

  init(id: UUID = UUID(), entry: AnalyzedEntry) {
    self.id = id
    self.entry = entry
  }

  /// « Yaourts nature, 3 », lu par VoiceOver.
  var accessibilityLabel: String {
    [entry.label, entry.quantity].compactMap(\.self).joined(separator: ", ")
  }
}

/// Délais de l'écoute (#166, §7.2).
struct DictationTiming {
  /// Silence après le dernier mot : l'écoute s'arrête seule, sans viser de bouton (une main, §3.3).
  var silence = Duration.seconds(2)
  /// Rien entendu depuis l'ouverture du micro : « Je n'ai rien entendu. »
  var initialSilence = Duration.seconds(8)
  /// Écoute la plus longue.
  var maximum = Duration.seconds(30)
  /// VoiceOver : sa voix ne doit pas finir dans le micro. L'annonce « À l'écoute » part, puis le micro s'ouvre.
  var voiceOverPause = Duration.milliseconds(1200)
  /// « Ajouter N articles » prend la place de « Terminé » : un appui parti pour « Terminé » (double appui, ou écoute
  /// arrêtée seule au même instant) n'ajoute rien avant ce délai.
  var reviewPause = Duration.milliseconds(700)
  /// Cadence de la surveillance des délais.
  var tick = Duration.milliseconds(100)
}

/// Écoute puis relecture des articles dictés (#166, D1) : rien n'est ajouté sans « Ajouter N articles ».
@Observable
final class DictationModel: Identifiable {
  enum Phase: Equatable {
    /// Micro demandé, écoute pas encore ouverte.
    case starting
    /// Modèle français en téléchargement.
    case preparing
    case listening
    case review
    case nothingHeard
    case denied
    /// Modèle à télécharger, sans réseau : la dictée du clavier reste.
    case offline
  }

  let id = UUID()
  private(set) var phase = Phase.starting
  /// Texte arrêté et fin incertaine, pendant l'écoute.
  private(set) var settled = ""
  private(set) var volatile = ""
  /// Niveau sonore, de 0 à 1.
  private(set) var level = 0.0
  /// Phrase entendue, affichée au-dessus de la relecture.
  private(set) var heard = ""
  private(set) var entries: [DictatedEntry] = []
  /// Le panneau doit se fermer : annulé, dernier article retiré ou articles ajoutés.
  private(set) var isClosed = false

  private let engine: any SpeechTranscription
  private let analyze: (String) -> [AnalyzedEntry]
  /// Libellé corrigé dans le panneau de l'article → saisie avec son rayon.
  let reanalyze: (String) -> AnalyzedEntry
  private let contextualStrings: [String]
  private let timing: DictationTiming
  private let isVoiceOverRunning: () -> Bool
  private var run: Task<Void, Never>?
  private var lastChange = ContinuousClock.now
  private var reviewStart = ContinuousClock.now
  /// « Terminé » touché avant que le micro soit ouvert : honoré dès que `engine.start` rend la main.
  private var stopRequested = false
  /// Flux du moteur ouvert : `engine.stop()` a quelque chose à arrêter.
  private var isStreaming = false
  /// Arrêts et abandons lancés hors de `listen()`, attendus par `released()`.
  private var pending: [Task<Void, Never>] = []
  /// Écoute du panneau précédent : le moteur est partagé, celle-ci attend qu'il soit rendu. Sinon un abandon tardif
  /// de l'ancienne (panneau fermé pendant le démarrage du moteur) couperait la nouvelle.
  private var predecessor: DictationModel?

  /// `analyze` : phrase → saisies (`EntryAnalyzer.analyze(spoken:knownLabels:)`). `reanalyze` : libellé corrigé dans
  /// le panneau de l'article → rayon et forme normalisée.
  init(
    engine: any SpeechTranscription, after predecessor: DictationModel? = nil, contextualStrings: [String] = [],
    timing: DictationTiming = DictationTiming(),
    isVoiceOverRunning: @escaping () -> Bool = { UIAccessibility.isVoiceOverRunning },
    analyze: @escaping (String) -> [AnalyzedEntry], reanalyze: @escaping (String) -> AnalyzedEntry
  ) {
    self.engine = engine
    self.predecessor = predecessor
    self.contextualStrings = contextualStrings
    self.timing = timing
    self.isVoiceOverRunning = isVoiceOverRunning
    self.analyze = analyze
    self.reanalyze = reanalyze
  }

  /// Titre du panneau.
  var title: String {
    switch phase {
    case .starting, .listening: "À l'écoute"
    case .review: entries.count <= 1 ? "\(entries.count) article proposé" : "\(entries.count) articles proposés"
    case .preparing, .nothingHeard, .denied, .offline: ""
    }
  }

  /// « Ajouter 3 articles ».
  var addTitle: String {
    entries.count <= 1 ? "Ajouter \(entries.count) article" : "Ajouter \(entries.count) articles"
  }

  var isListening: Bool { phase == .starting || phase == .listening }

  /// Ouvre l'écoute (premier toucher du micro, « Réessayer »).
  func start() {
    let previous = run
    previous?.cancel()
    run = Task {
      await previous?.value
      await listen()
    }
  }

  /// Le moteur est rendu : écoute terminée, arrêts et abandons compris.
  func released() async {
    await run?.value
    for task in pending { await task.value }
  }

  private func send(_ action: @escaping @MainActor (any SpeechTranscription) async -> Void) {
    pending.append(Task { await action(self.engine) })
  }

  /// « Terminé », ou le micro touché à nouveau : la relecture suit.
  func finishListening() {
    guard isListening else { return }
    stopRequested = true
    // Micro pas encore ouvert (autorisation, pause VoiceOver, démarrage du moteur) : `listen()` s'en charge.
    guard isStreaming else { return }
    send { await $0.stop() }
  }

  /// Croix, glisser vers le bas : rien n'est ajouté, le micro est rendu.
  func cancel() {
    guard !isClosed else { return }
    // `run` est gardé : l'écoute suivante attend sa fin (`released()`).
    run?.cancel()
    isClosed = true
    send { await $0.cancel() }
  }

  /// Retire un article de la relecture ; le dernier retiré ferme le panneau, sans rien ajouter.
  func remove(_ id: UUID) {
    entries.removeAll { $0.id == id }
    if entries.isEmpty, phase == .review { isClosed = true }
  }

  /// Panneau « Article » : libellé reclassé (le rayon peut changer), quantité telle que saisie.
  func apply(_ edit: ItemEdit, to id: UUID) {
    guard let index = entries.firstIndex(where: { $0.id == id }) else { return }
    var entry = entries[index].entry
    if let label = edit.label {
      let analyzed = reanalyze(label)
      // Même mot : le rayon choisi reste (#186).
      let chosen = analyzed.normalizedName == entry.normalizedName ? entry.chosenCategoryId : nil
      entry = AnalyzedEntry(
        quantity: entry.quantity, label: analyzed.label, normalizedName: analyzed.normalizedName,
        categoryId: chosen ?? analyzed.categoryId, organic: analyzed.organic, match: analyzed.match,
        chosenCategoryId: chosen)
    }
    if let chosen = edit.chosenCategoryId {
      entry.chosenCategoryId = chosen
      entry.categoryId = chosen
    }
    if edit.changesQuantity {
      entry = AnalyzedEntry(
        quantity: edit.quantity, label: entry.label, normalizedName: entry.normalizedName,
        categoryId: entry.categoryId, organic: entry.organic, match: entry.match,
        chosenCategoryId: entry.chosenCategoryId)
    }
    entries[index].entry = entry
  }

  /// « Ajouter N articles » : les articles relus, une seule fois, et le panneau se ferme. Rien si la relecture vient
  /// d'apparaître (`reviewPause`).
  func confirm() -> [AnalyzedEntry] {
    guard phase == .review, !isClosed, !entries.isEmpty, ContinuousClock.now - reviewStart >= timing.reviewPause else {
      return []
    }
    isClosed = true
    return entries.map(\.entry)
  }

  private func listen() async {
    settled = ""
    volatile = ""
    level = 0
    heard = ""
    entries = []
    stopRequested = false
    phase = .starting
    if let predecessor {
      self.predecessor = nil
      await predecessor.released()
      guard !Task.isCancelled else { return }
    }
    guard await engine.requestMicrophone() else {
      if !Task.isCancelled { phase = .denied }
      return
    }
    switch await engine.preparation() {
    case .ready: break
    case .needsDownload:
      phase = .preparing
      do {
        try await engine.install()
      } catch {
        if !Task.isCancelled { phase = .offline }
        return
      }
    case .unavailable:
      if !Task.isCancelled { phase = .offline }
      return
    }
    guard !Task.isCancelled else { return }
    phase = .listening
    if isVoiceOverRunning() { try? await Task.sleep(for: timing.voiceOverPause) }
    guard !Task.isCancelled else { return }
    // « Terminé » avant l'ouverture du micro : on ne l'ouvre pas.
    guard !stopRequested else {
      review()
      return
    }
    let stream: AsyncThrowingStream<SpeechEvent, any Error>
    do {
      stream = try await engine.start(contextualStrings: contextualStrings)
    } catch {
      if !Task.isCancelled { phase = .nothingHeard }
      return
    }
    // Panneau fermé pendant le démarrage : l'annulation de `cancel()` est passée avant que le moteur ouvre le micro,
    // elle n'avait rien à fermer. On le rend ici.
    guard !Task.isCancelled else {
      await engine.cancel()
      return
    }
    isStreaming = true
    defer { isStreaming = false }
    if stopRequested { send { await $0.stop() } }
    let started = ContinuousClock.now
    lastChange = started
    let watch = Task { await self.watch(since: started) }
    defer { watch.cancel() }
    do {
      for try await event in stream {
        switch event {
        case .transcript(let settled, let volatile):
          guard settled != self.settled || volatile != self.volatile else { continue }
          self.settled = settled
          self.volatile = volatile
          lastChange = .now
        case .level(let level):
          self.level = level
        }
      }
    } catch {
      // Écoute interrompue (appel, autre app) : ce qui a déjà été entendu passe en relecture.
    }
    guard !Task.isCancelled else { return }
    review()
  }

  /// Arrête l'écoute après le silence ou la durée maximale.
  private func watch(since started: ContinuousClock.Instant) async {
    while !Task.isCancelled {
      try? await Task.sleep(for: timing.tick)
      guard !Task.isCancelled, phase == .listening else { return }
      let now = ContinuousClock.now
      let hasText = !SpeechEvent.joined(settled, volatile).isEmpty
      let quiet = now - lastChange >= (hasText ? timing.silence : timing.initialSilence)
      if quiet || now - started >= timing.maximum {
        send { await $0.stop() }
        return
      }
    }
  }

  private func review() {
    heard = SpeechEvent.joined(settled, volatile)
    level = 0
    entries = analyze(heard).map { DictatedEntry(entry: $0) }
    reviewStart = .now
    phase = entries.isEmpty ? .nothingHeard : .review
  }
}
