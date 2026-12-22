import Domain
import Foundation
import SwiftData
import Testing

@testable import Parcourses

private let t0 = Date(timeIntervalSince1970: 1_800_000_000)

/// Délais courts : le faux moteur parle en quelques millisecondes.
private let fast = DictationTiming(
  silence: .milliseconds(150), initialSilence: .milliseconds(300), maximum: .seconds(10),
  voiceOverPause: .milliseconds(1), reviewPause: .zero, tick: .milliseconds(10))

/// Attend une condition, au plus `timeout`.
@MainActor
private func waitUntil(_ condition: () -> Bool, timeout: Duration = .seconds(5)) async {
  let deadline = ContinuousClock.now + timeout
  while !condition(), ContinuousClock.now < deadline {
    try? await Task.sleep(for: .milliseconds(10))
  }
}

/// Écoute et relecture (#166, lot 3) : faux moteur, vrai découpeur.
@MainActor
@Suite struct DictationModelTests {
  private let analyzer: EntryAnalyzer

  init() throws {
    analyzer = try EntryAnalyzer()
  }

  private func model(
    _ script: ScriptedTranscription.Script, timing: DictationTiming = fast, voiceOver: Bool = false,
    startDelay: Duration = .zero
  ) -> (DictationModel, ScriptedTranscription) {
    let engine = ScriptedTranscription(script, wordDelay: .milliseconds(5), startDelay: startDelay)
    let analyzer = analyzer
    let model = DictationModel(
      engine: engine, contextualStrings: ["Ricoré"], timing: timing, isVoiceOverRunning: { voiceOver },
      analyze: { analyzer.analyze(spoken: $0, knownLabels: []) }, reanalyze: { analyzer.analyze(label: $0) })
    return (model, engine)
  }

  @Test func aSentenceBecomesEntriesAfterTheSilence() async {
    let (model, engine) = model(.says("Du lait, trois yaourts nature et un kilo de pommes"))
    #expect(model.title == "À l'écoute")
    model.start()
    await waitUntil { model.phase == .review }
    #expect(model.phase == .review)
    #expect(model.heard == "Du lait, trois yaourts nature et un kilo de pommes")
    #expect(model.entries.map { $0.entry.label.lowercased() } == ["lait", "yaourts nature", "pommes"])
    #expect(model.entries.map(\.entry.quantity) == [nil, "3", "1 kg"])
    #expect(model.entries.map(\.entry.categoryId).first == "dairy")
    #expect(model.title == "3 articles proposés")
    #expect(model.addTitle == "Ajouter 3 articles")
    #expect(engine.contextualStrings == ["Ricoré"])
    #expect(!model.isClosed)
  }

  @Test func doneStopsTheListeningAtOnce() async {
    // Un silence trop long pour le test : seul « Terminé » peut arrêter l'écoute.
    var timing = fast
    timing.silence = .seconds(60)
    let (model, _) = model(.says("du pain"), timing: timing)
    model.start()
    await waitUntil { !model.volatile.isEmpty || !model.settled.isEmpty }
    model.finishListening()
    await waitUntil { model.phase == .review }
    #expect(model.entries.map { $0.entry.label.lowercased() } == ["pain"])
    #expect(model.title == "1 article proposé")
    #expect(model.addTitle == "Ajouter 1 article")
  }

  @Test func theLongestListeningStopsByItself() async {
    var timing = fast
    timing.silence = .seconds(60)
    timing.maximum = .milliseconds(200)
    let (model, _) = model(.says("du pain"), timing: timing)
    model.start()
    await waitUntil { model.phase == .review }
    #expect(model.phase == .review)
  }

  @Test func nothingHeardOffersARetry() async {
    let (model, engine) = model(.nothing)
    model.start()
    await waitUntil { model.phase == .nothingHeard }
    #expect(model.phase == .nothingHeard)
    #expect(model.title.isEmpty)
    model.start()
    await waitUntil { engine.starts == 2 }
    #expect(engine.starts == 2)
  }

  @Test func aSentenceWithoutArticlesIsNothingHeard() async {
    let (model, _) = model(.says("s'il te plaît"))
    model.start()
    await waitUntil { model.phase == .nothingHeard }
    #expect(model.phase == .nothingHeard)
    #expect(model.entries.isEmpty)
  }

  @Test func aDeniedMicrophoneNeverListens() async {
    let (model, engine) = model(.denied)
    model.start()
    await waitUntil { model.phase == .denied }
    #expect(model.phase == .denied)
    #expect(engine.starts == 0)
  }

  @Test func theModelDownloadsThenListens() async {
    let (model, _) = model(.download("du lait"))
    var phases: [DictationModel.Phase] = []
    model.start()
    await waitUntil {
      if phases.last != model.phase { phases.append(model.phase) }
      return model.phase == .review
    }
    #expect(phases.contains(.preparing))
    #expect(model.entries.count == 1)
  }

  @Test func offlineWithoutModelSendsToTheKeyboard() async {
    let (model, engine) = model(.offline)
    model.start()
    await waitUntil { model.phase == .offline }
    #expect(model.phase == .offline)
    #expect(engine.starts == 0)
  }

  @Test func voiceOverSpeaksBeforeTheMicrophoneOpens() async {
    var timing = fast
    timing.voiceOverPause = .milliseconds(300)
    let (model, engine) = model(.says("du lait"), timing: timing, voiceOver: true)
    model.start()
    await waitUntil { model.phase == .listening }
    #expect(engine.starts == 0)
    await waitUntil { engine.starts == 1 }
    #expect(engine.starts == 1)
  }

  @Test func doneDuringTheVoiceOverPauseNeverOpensTheMicrophone() async {
    var timing = fast
    timing.voiceOverPause = .milliseconds(300)
    timing.initialSilence = .seconds(60)
    let (model, engine) = model(.says("du lait"), timing: timing, voiceOver: true)
    model.start()
    await waitUntil { model.phase == .listening }
    model.finishListening()
    await waitUntil { model.phase == .nothingHeard }
    #expect(model.phase == .nothingHeard)
    #expect(engine.starts == 0)
  }

  @Test func doneWhileTheEngineStartsStopsAsSoonAsItIsOpen() async {
    var timing = fast
    timing.initialSilence = .seconds(60)
    timing.silence = .seconds(60)
    let (model, engine) = model(.says("du lait"), timing: timing, startDelay: .milliseconds(200))
    model.start()
    await waitUntil { model.phase == .listening }
    model.finishListening()
    await waitUntil { model.phase == .review }
    #expect(model.entries.map { $0.entry.label.lowercased() } == ["lait"])
    #expect(engine.starts == 1)
    #expect(!engine.isOpen)
  }

  @Test func cancelWhileTheEngineStartsReleasesTheMicrophone() async {
    var timing = fast
    timing.initialSilence = .seconds(60)
    let (model, engine) = model(.says("du lait"), timing: timing, startDelay: .milliseconds(200))
    model.start()
    await waitUntil { model.phase == .listening }
    model.cancel()
    await waitUntil { engine.starts == 1 }
    try? await Task.sleep(for: .milliseconds(100))
    #expect(engine.starts == 1)
    #expect(!engine.isOpen)
  }

  /// Panneau fermé pendant le démarrage du moteur, puis rouvert aussitôt : l'abandon tardif de la première écoute ne
  /// doit pas couper la seconde, qui attend que le moteur soit rendu.
  @Test func aNewDictationWaitsForThePreviousOneToReleaseTheEngine() async {
    var timing = fast
    timing.initialSilence = .seconds(60)
    timing.silence = .seconds(60)
    let engine = ScriptedTranscription(.says("du lait"), wordDelay: .milliseconds(5), startDelay: .milliseconds(300))
    let analyzer = analyzer
    func make(after previous: DictationModel?) -> DictationModel {
      DictationModel(
        engine: engine, after: previous, timing: timing, isVoiceOverRunning: { false },
        analyze: { analyzer.analyze(spoken: $0, knownLabels: []) }, reanalyze: { analyzer.analyze(label: $0) })
    }
    let first = make(after: nil)
    first.start()
    await waitUntil { first.phase == .listening }
    first.cancel()
    // Le second démarrage serait le plus rapide : sans attente, il ouvrirait le micro avant l'abandon du premier.
    engine.startDelay = .zero
    let second = make(after: first)
    second.start()
    await waitUntil { engine.starts == 2 }
    try? await Task.sleep(for: .milliseconds(100))
    #expect(engine.isOpen)
    #expect(second.phase == .listening)
    second.finishListening()
    await waitUntil { second.phase == .review }
    #expect(second.entries.map { $0.entry.label.lowercased() } == ["lait"])
  }

  @Test func reviewEditsRemovesAndConfirms() async throws {
    let (model, _) = model(.says("du lait et trois pâtés"))
    model.start()
    await waitUntil { model.phase == .review }
    let pate = try #require(model.entries.last)
    // Panneau « Article » : le libellé corrigé change de rayon, la quantité suit la saisie.
    let target = ItemEditTarget(id: pate.id, label: pate.entry.label, quantity: pate.entry.quantity)
    model.apply(try #require(ItemEdit(target: target, label: "pâtes", quantityText: "4")), to: pate.id)
    let edited = try #require(model.entries.last)
    #expect(edited.entry.label == "pâtes")
    #expect(edited.entry.quantity == "4")
    #expect(edited.entry.categoryId == analyzer.analyze(label: "pâtes").categoryId)
    #expect(edited.accessibilityLabel == "pâtes, 4")

    model.remove(try #require(model.entries.first).id)
    #expect(model.entries.count == 1)
    #expect(!model.isClosed)
    let confirmed = model.confirm()
    #expect(confirmed.map(\.label) == ["pâtes"])
    #expect(model.isClosed)
  }

  /// Double appui sur « Terminé » : « Ajouter N articles » prend sa place, le second appui n'ajoute rien sans relecture.
  @Test func aSecondTapOnDoneAddsNothing() async {
    var timing = fast
    timing.silence = .seconds(60)
    timing.reviewPause = .milliseconds(500)
    let (model, _) = model(.says("du pain"), timing: timing)
    model.start()
    await waitUntil { !model.volatile.isEmpty || !model.settled.isEmpty }
    model.finishListening()
    await waitUntil { model.phase == .review }
    #expect(model.confirm().isEmpty)
    #expect(!model.isClosed)
    #expect(model.phase == .review)

    // Relecture affichée depuis un moment : l'appui compte, une seule fois.
    try? await Task.sleep(for: .milliseconds(600))
    #expect(model.confirm().map { $0.label.lowercased() } == ["pain"])
    #expect(model.isClosed)
    #expect(model.confirm().isEmpty)
  }

  @Test func removingTheLastEntryClosesWithoutAdding() async throws {
    let (model, _) = model(.says("du lait"))
    model.start()
    await waitUntil { model.phase == .review }
    model.remove(try #require(model.entries.first).id)
    #expect(model.isClosed)
    #expect(model.confirm().isEmpty)
  }

  @Test func cancelClosesAndReleasesTheMicrophone() async {
    var timing = fast
    timing.silence = .seconds(60)
    let (model, _) = model(.says("du lait"), timing: timing)
    model.start()
    await waitUntil { model.phase == .listening }
    model.cancel()
    #expect(model.isClosed)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(model.phase != .review)
  }
}

/// Phrase dictée → saisies (`EntryAnalyzer`, §6.1).
@MainActor
@Suite struct SpokenEntryAnalysisTests {
  @Test func aLongSentenceFitsTheServerLimits() throws {
    let analyzer = try EntryAnalyzer()
    let long = String(repeating: "très ", count: 60) + "long fromage"
    let entries = analyzer.analyze(spoken: long, knownLabels: [])
    let label = try #require(entries.first?.label)
    #expect(label.unicodeScalars.count <= ItemEdit.maxLabelLength)
    #expect(entries.allSatisfy { ($0.quantity?.unicodeScalars.count ?? 0) <= ItemQuantity.maxLength })
  }

  @Test func knownLabelsAreNeverCut() throws {
    let analyzer = try EntryAnalyzer()
    let cut = analyzer.analyze(spoken: "crème fraîche et ciboulette", knownLabels: [])
    #expect(cut.count == 2)
    let kept = analyzer.analyze(spoken: "crème fraîche et ciboulette", knownLabels: ["Crème fraîche et ciboulette"])
    #expect(kept.map { $0.label.lowercased() } == ["crème fraîche et ciboulette"])
  }
}

/// Le micro n'apparaît que si l'appareil sait faire (§7.1).
@MainActor
@Suite struct DictationCenterTests {
  @Test func noEngineMeansNoMicrophone() async throws {
    let center = DictationCenter(engine: nil)
    await center.refresh()
    #expect(!center.isAvailable)
    #expect(center.makeModel(analyzer: try EntryAnalyzer(), knownLabels: []) == nil)
  }

  @Test func unsupportedFrenchMeansNoMicrophone() async throws {
    let center = DictationCenter(engine: ScriptedTranscription(.unsupported))
    await center.refresh()
    #expect(!center.isAvailable)
  }

  @Test func aSupportedDeviceShowsTheMicrophone() async throws {
    let center = DictationCenter(engine: ScriptedTranscription(.says("du lait")))
    await center.refresh()
    #expect(center.isAvailable)
    #expect(center.makeModel(analyzer: try EntryAnalyzer(), knownLabels: ["lait"]) != nil)
  }

  @Test func texts() {
    #expect(DictationButton.added(1) == "1 article ajouté")
    #expect(DictationButton.added(3) == "3 articles ajoutés")
  }
}

/// Écriture groupée (§6.2) : chaque saisie suit la règle du clavier, mais une même phrase ne fusionne pas avec
/// elle-même, et un article présent avant la phrase ne sert de cible qu'une fois.
@MainActor
@Suite struct DictatedEntriesSubmitTests {
  private struct Harness {
    let context: ModelContext
    let environment: AppEnvironment
    let lists: SwiftDataListRepository
    let listId: UUID
    let analyzer: EntryAnalyzer

    init() throws {
      let container = try PersistenceStack.makeContainer(storage: .inMemory)
      context = container.mainContext
      environment = try AppEnvironment(container: container)
      lists = SwiftDataListRepository(context: context)
      listId = try lists.createList(name: "L", at: t0).id
      analyzer = try EntryAnalyzer()
    }

    func detail() -> ListDetailModel {
      let model = environment.makeListDetailModel(listId: listId)
      model.load()
      return model
    }

    func entries(_ sentence: String) -> [AnalyzedEntry] {
      analyzer.analyze(spoken: sentence, knownLabels: [])
    }

    func items() throws -> [ListItem] {
      try lists.items(listId: listId)
    }

    func shopping() throws -> ShoppingSession {
      let stores = SwiftDataStoreRepository(context: context)
      let storeId = UUID()
      try stores.upsertStore(
        id: storeId, name: "Leclerc", chain: nil, address: nil, lastDistanceM: nil, organicAisle: false)
      return ShoppingSession(
        listId: listId, storeId: storeId, lists: lists, visits: SwiftDataVisitRepository(context: context),
        stores: stores, categories: SwiftDataCategoryRepository(context: context), analyzer: analyzer,
        cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
        settleDelay: .milliseconds(1), highlightDelay: .seconds(60))
    }
  }

  @Test func aSentenceNeverMergesWithItself() throws {
    let h = try Harness()
    let apples = try h.lists.addItem(
      listId: h.listId, label: "pommes", normalizedName: "pomme", quantity: nil, productId: nil, categoryId: "produce",
      at: t0)
    let model = h.detail()
    model.input = "2 lait"
    let outcomes = model.submit(entries: h.entries("un kilo de pommes et trois pommes"))
    // Le kilo met à jour l'article présent ; les trois pommes en ajoutent un autre, sans effacer le kilo.
    #expect(outcomes.count == 2)
    #expect(outcomes.first == .updated(apples.id))
    let items = try h.items()
    #expect(items.count == 2)
    #expect(Set(items.map(\.quantity)) == ["1 kg", "3"])
    // La saisie au clavier en cours n'est pas touchée.
    #expect(model.input == "2 lait")
    #expect(model.sections.flatMap(\.items).count == 2)
  }

  @Test func newEntriesAreQueuedForSync() throws {
    let h = try Harness()
    let model = h.detail()
    let outcomes = model.submit(entries: h.entries("du lait, trois yaourts et du pain"))
    #expect(outcomes.count == 3)
    let ids = Set(try h.items().map(\.id))
    let queued = Set(try h.context.fetch(FetchDescriptor<OutboxEntry>()).map(\.entityId))
    #expect(ids.isSubset(of: queued))
  }

  @Test func aViewerCannotAddDictatedEntries() throws {
    let h = try Harness()
    try #require(try h.lists.list(id: h.listId)).role = .viewer
    try h.context.save()
    let model = h.detail()
    #expect(model.submit(entries: h.entries("du lait")).isEmpty)
    #expect(try h.items().isEmpty)
  }

  @Test func knownLabelsComeFromTheListAndTheHistory() throws {
    let h = try Harness()
    let other = try h.lists.createList(name: "Autre", at: t0).id
    _ = try h.lists.addItem(
      listId: other, label: "Crème fraîche et ciboulette", normalizedName: "creme fraiche ciboulette", quantity: nil,
      productId: nil, categoryId: "dairy", at: t0)
    _ = try h.lists.addItem(
      listId: h.listId, label: "Lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy",
      at: t0)
    let labels = h.detail().knownLabels
    #expect(Set(labels) == ["Lait", "Crème fraîche et ciboulette"])
  }

  @Test func shoppingPlacesEachEntryAndHighlightsThem() async throws {
    let h = try Harness()
    let milk = try h.lists.addItem(
      listId: h.listId, label: "lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy",
      at: t0)
    let session = try h.shopping()
    await session.start()
    session.input = "pain"
    let count = await session.submit(entries: h.entries("deux litres de lait et des tomates"))
    #expect(count == 2)
    #expect(session.input == "pain")
    #expect(session.toBuy.count == 2)
    #expect(session.toBuy.first { $0.id == milk.id }?.quantity == "2 l")
    #expect(session.highlightedItemIds.count == 2)
    #expect(session.highlightedItemIds.contains(milk.id))
    await session.waitUntilSettled()
  }

  @Test func shoppingWithNothingToAddChangesNothing() async throws {
    let h = try Harness()
    let session = try h.shopping()
    await session.start()
    #expect(await session.submit(entries: []) == 0)
    #expect(session.highlightedItemIds.isEmpty)
  }
}
