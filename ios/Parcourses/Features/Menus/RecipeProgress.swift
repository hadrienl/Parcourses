import Foundation

/// Coches d'une recette pendant qu'on la cuisine (#184). Locales à l'appareil, rattachées au repas (l'entrée du
/// calendrier), jamais envoyées au serveur. Les indices désignent les lignes de `recipeIngredient` et
/// `recipeInstructions` dans leur ordre (base 0, comme les `ingredientRefs` de #180) : ils ne valent que pour la
/// `revision` de l'entrée au moment des coches.
nonisolated struct RecipeProgress: Codable, Equatable, Sendable {
  let entryId: UUID
  var revision: Int
  /// Triés, sans doublon.
  var checkedIngredients: [Int] = []
  /// Triés, sans doublon.
  var checkedSteps: [Int] = []
  var stepTimers: [Int: RecipeStepTimer]?
  var updatedAt: Date

  init(entryId: UUID, revision: Int, updatedAt: Date = .now) {
    self.entryId = entryId
    self.revision = revision
    self.updatedAt = updatedAt
  }

  var isEmpty: Bool { checkedIngredients.isEmpty && checkedSteps.isEmpty }

  /// Étape en cours : la première non cochée, `nil` quand toutes le sont (ou qu'il n'y en a pas).
  func currentStepIndex(stepCount: Int) -> Int? {
    (0..<max(stepCount, 0)).first { !checkedSteps.contains($0) }
  }

  /// Recette terminée : toutes les étapes cochées, et au moins une. Les ingrédients ne comptent pas.
  func isFinished(stepCount: Int) -> Bool {
    stepCount > 0 && currentStepIndex(stepCount: stepCount) == nil
  }

  /// Coche ou décoche un ingrédient ; un indice négatif est ignoré, comme sur Android.
  mutating func toggleIngredient(_ index: Int, at date: Date = .now) {
    guard index >= 0 else { return }
    checkedIngredients = Self.toggled(checkedIngredients, index)
    updatedAt = date
  }

  /// Coche ou décoche une étape ; un indice négatif est ignoré, comme sur Android.
  mutating func toggleStep(_ index: Int, at date: Date = .now) {
    guard index >= 0 else { return }
    checkedSteps = Self.toggled(checkedSteps, index)
    updatedAt = date
  }

  /// Progrès repris pour une recette modifiée (#229) : un minuteur dont l'étape garde sa place et son texte continue,
  /// avec sa coche ; les autres coches sont effacées (#184).
  func carried(to revision: Int, steps: [String]) -> RecipeProgress {
    let kept = (stepTimers ?? [:]).filter { index, timer in
      !timer.step.isEmpty && steps.indices.contains(index) && steps[index] == timer.step
    }
    var next = RecipeProgress(entryId: entryId, revision: revision, updatedAt: updatedAt)
    next.checkedSteps = kept.keys.sorted()
    next.stepTimers = kept.isEmpty ? nil : kept
    return next
  }

  private static func toggled(_ indices: [Int], _ index: Int) -> [Int] {
    var set = Set(indices)
    if set.remove(index) == nil { set.insert(index) }
    return set.sorted()
  }
}

/// Coches de toutes les recettes d'un compte, dans `UserDefaults` sous `menus.progress.<compte>` : un dictionnaire JSON
/// `entryId → RecipeProgress`. Le préfixe `menus.` les fait purger à la déconnexion (`LocalDataPurge`).
@MainActor final class RecipeProgressStore {
  let key: String
  private let accountId: UUID
  private let defaults: UserDefaults
  private let now: () -> Date
  private let notifications: any RecipeStepNotifying
  private let widget: RecipeTimersPublisher?

  init(
    accountId: UUID, defaults: UserDefaults = .standard, now: @escaping () -> Date = { .now },
    notifications: any RecipeStepNotifying = RecipeTimerAlarms.shared, widget: RecipeTimersPublisher? = nil
  ) {
    key = Self.key(accountId: accountId)
    self.accountId = accountId
    self.defaults = defaults
    self.now = now
    self.notifications = notifications
    // Coches d'un test ou d'un aperçu : hors du widget de l'appareil.
    self.widget = widget ?? (defaults === UserDefaults.standard ? .shared : nil)
  }

  static func key(accountId: UUID) -> String { "menus.progress.\(accountId)" }

  /// Coches du repas. Si la recette a changé depuis (autre `revision`), les coches ne désignent plus les mêmes lignes :
  /// elles sont effacées, sauf celles des minuteurs dont l'étape est inchangée.
  func progress(for entry: MenuEntry) -> RecipeProgress {
    var all = load()
    guard let saved = all[entry.id] else {
      return RecipeProgress(entryId: entry.id, revision: entry.currentRevision, updatedAt: now())
    }
    if saved.revision == entry.currentRevision { return saved }
    let next = saved.carried(to: entry.currentRevision, steps: entry.recipe.recipeInstructions.map(\.text))
    all[entry.id] = next.isEmpty ? nil : next
    save(all)
    cancelTimers(in: saved, keeping: next)
    rearm(next)
    return next
  }

  @discardableResult func toggleIngredient(_ index: Int, in entry: MenuEntry) -> RecipeProgress {
    update(entry) { $0.toggleIngredient(index, at: now()) }
  }

  @discardableResult func toggleStep(_ index: Int, in entry: MenuEntry) -> RecipeProgress {
    let timestamp = now()
    var started: RecipeStepTimer?
    var cancelled: UUID?
    let progress = update(entry) {
      $0.toggleStep(index, at: timestamp)
      var timers = $0.stepTimers ?? [:]
      if !$0.checkedSteps.contains(index) {
        cancelled = timers.removeValue(forKey: index)?.id
      } else if entry.recipe.recipeInstructions.indices.contains(index),
        let seconds = RecipeStepDuration.seconds(
          timeRequired: nil, text: entry.recipe.recipeInstructions[index].text)
      {
        let text = entry.recipe.recipeInstructions[index].text
        let timer = RecipeStepTimer(
          durationSeconds: seconds, now: timestamp, title: entry.recipe.name,
          body: "Étape \(index + 1) terminée · \(text)", step: text,
          calendarId: entry.calendarId)
        timers[index] = timer
        started = timer
      }
      $0.stepTimers = timers.isEmpty ? nil : timers
    }
    if let cancelled { notifications.cancel([cancelled]) }
    if let started {
      notifications.schedule(started, destination: destination(of: started, at: index, in: progress))
    }
    return progress
  }

  /// « Recommencer » : efface les coches du repas et rend l'état d'avant, pour « Annuler ».
  @discardableResult func reset(_ entry: MenuEntry) -> RecipeProgress {
    let previous = progress(for: entry)
    var all = load()
    all.removeValue(forKey: entry.id)
    save(all)
    cancelTimers(in: previous)
    return previous
  }

  /// « Annuler » après « Recommencer » : remet les coches.
  func restore(_ progress: RecipeProgress) {
    var all = load()
    var restored = progress
    restored.stepTimers = nil
    let displaced = all.updateValue(restored, forKey: progress.entryId)
    save(all)
    if let displaced { cancelTimers(in: displaced) }
  }

  /// Plats « cuisinés » sur ce téléphone (#202, question 5) : toutes les étapes cochées, pour la `revision` en cours.
  /// Lecture seule : les coches d'une autre revision ne comptent pas, sans être effacées ici.
  func cookedEntryIds(_ entries: [MenuEntry]) -> Set<UUID> {
    let all = load()
    return Set(
      entries.filter { entry in
        guard let saved = all[entry.id], saved.revision == entry.currentRevision else { return false }
        return saved.isFinished(stepCount: entry.recipe.recipeInstructions.count)
      }.map(\.id))
  }

  /// Oublie les coches des repas absents du dernier instantané des menus (plat retiré du calendrier). Pas de limite de
  /// durée : les coches restent jusqu'à « Recommencer » (#184, décision du 9 décembre 2026). Une recette modifiée garde
  /// les minuteurs dont l'étape est inchangée dans `steps`. Rend les minuteurs arrêtés avant leur échéance, à annoncer.
  @discardableResult func prune(
    keeping entryIds: Set<UUID>, revisions: [UUID: Int] = [:], steps: [UUID: [String]] = [:]
  ) -> [RecipeStoppedTimer] {
    let all = load()
    var kept: [UUID: RecipeProgress] = [:]
    for (id, progress) in all where entryIds.contains(id) {
      let revision = revisions[id] ?? progress.revision
      let next = revision == progress.revision ? progress : progress.carried(to: revision, steps: steps[id] ?? [])
      if !next.isEmpty { kept[id] = next }
    }
    guard kept != all else { return [] }
    save(kept)
    // Recette modifiée : l'alerte des minuteurs gardés doit viser la nouvelle révision, sinon elle perdrait son étape.
    for (id, progress) in kept where progress.revision != all[id]?.revision { rearm(progress) }
    let date = now()
    return all.flatMap { id, progress in
      cancelTimers(in: progress, keeping: kept[id])
        .filter { $0.value.endsAt > date }
        .sorted { $0.key < $1.key }
        .map { index, timer in
          RecipeStoppedTimer(
            id: timer.id, recipe: timer.title, stepNumber: index + 1, removed: !entryIds.contains(id),
            // Origine gardée avec les coches, la copie déjà partie. Minuteur sans calendrier (version antérieure) : la
            // révision en décide, comme sur Android.
            favorite: timer.calendarId.map { $0 == MenuFavorite.noCalendar }
              ?? (progress.revision == MenuFavorite.revision))
        }
    }
  }

  func cancelAllTimers() {
    for progress in load().values { cancelTimers(in: progress) }
    widget?.publish([])
  }

  /// Rend la façon dont un minuteur se fera entendre (#308) ; `off`, ni alarme ni notification : il ne sonnera pas. Sinon
  /// reprogramme les minuteurs en cours. L'accord a pu être donné dans les
  /// réglages, recette fermée ou app arrêtée : rien n'en garde la trace. Même identifiant, donc jamais de doublon.
  func refreshAlerts() async -> RecipeAlertState {
    let state = await notifications.alertState()
    if state != .off { rearmFuture() }
    return state
  }

  /// « Arrêter le minuteur » depuis son décompte (#308) : l'étape reste cochée, sans minuteur.
  func stopTimer(_ id: UUID) {
    var all = load()
    for (entryId, progress) in all {
      guard let index = progress.stepTimers?.first(where: { $0.value.id == id })?.key else { continue }
      all[entryId]?.stepTimers?[index] = nil
      if all[entryId]?.stepTimers?.isEmpty == true { all[entryId]?.stepTimers = nil }
      save(all)
    }
    notifications.cancel([id])
  }

  func rearmFuture() {
    let all = load()
    for progress in all.values { rearm(progress) }
    // Minuteur lancé avant l'arrivée du widget : son résumé n'est pas encore écrit.
    widget?.publish(summaries(all))
  }

  /// Programme de nouveau les minuteurs en cours, pour la révision de `progress`. Même identifiant : l'alerte est
  /// remplacée, jamais doublée.
  private func rearm(_ progress: RecipeProgress) {
    let date = now()
    for (index, timer) in progress.stepTimers ?? [:] where timer.endsAt > date {
      notifications.schedule(timer, destination: destination(of: timer, at: index, in: progress))
    }
  }

  /// Ce qu'ouvre l'alerte d'un minuteur (#243) : sa recette, à l'étape terminée, pour la révision des coches.
  private func destination(of timer: RecipeStepTimer, at index: Int, in progress: RecipeProgress) -> RecipeDestination {
    let isCopy = timer.calendarId == MenuFavorite.noCalendar
    // Calendrier inconnu (minuteur d'une version antérieure) : plat ou copie, l'identifiant est cherché des deux côtés.
    return RecipeDestination(
      accountId: accountId, calendarId: isCopy ? nil : timer.calendarId, entryId: isCopy ? nil : progress.entryId,
      favoriteId: isCopy || timer.calendarId == nil ? progress.entryId : nil, revision: progress.revision,
      source: RecipeDestination.stepTimer, stepIndex: index)
  }

  /// Minuteurs à montrer dans le widget (#308) ; ceux finis depuis longtemps restent dans les coches, pas ici.
  private func summaries(_ all: [UUID: RecipeProgress]) -> [RecipeTimerSummary] {
    let limit = now().addingTimeInterval(-RecipeTimersSnapshot.finishedFor)
    return all.values.flatMap { progress in
      (progress.stepTimers ?? [:]).filter { $0.value.endsAt > limit }.map { index, timer in
        // À la seconde, comme les coches relues : sinon le premier passage par le disque changerait le résumé.
        let endsAt = Date(timeIntervalSince1970: timer.endsAt.timeIntervalSince1970.rounded(.down))
        return RecipeTimerSummary(
          id: timer.id, recipe: timer.title, stepNumber: index + 1, step: timer.step,
          startedAt: endsAt.addingTimeInterval(-Double(timer.durationSeconds)), endsAt: endsAt,
          destination: destination(of: timer, at: index, in: progress).json)
      }
    }
    .sorted { $0.id.uuidString < $1.id.uuidString }
  }

  /// Annule les minuteurs absents de `keeping` et les rend.
  @discardableResult private func cancelTimers(
    in progress: RecipeProgress, keeping: RecipeProgress? = nil
  ) -> [Int: RecipeStepTimer] {
    let kept = Set((keeping?.stepTimers ?? [:]).values.map(\.id))
    let dropped = (progress.stepTimers ?? [:]).filter { !kept.contains($0.value.id) }
    if !dropped.isEmpty { notifications.cancel(dropped.values.map(\.id)) }
    return dropped
  }

  private func update(_ entry: MenuEntry, _ change: (inout RecipeProgress) -> Void) -> RecipeProgress {
    var progress = progress(for: entry)
    change(&progress)
    var all = load()
    all[entry.id] = progress.isEmpty ? nil : progress
    save(all)
    return progress
  }

  private func load() -> [UUID: RecipeProgress] {
    guard let data = defaults.data(forKey: key),
      let rows = try? Self.decoder.decode([String: RecipeProgress].self, from: data)
    else { return [:] }
    return Dictionary(rows.compactMap { k, v in UUID(uuidString: k).map { ($0, v) } }) { first, _ in first }
  }

  /// Minuteurs gardés sous `key`, finis compris ; `nil` si les coches sont illisibles.
  static func timerIds(forKey key: String, in defaults: UserDefaults) -> Set<UUID>? {
    guard let data = defaults.data(forKey: key),
      let rows = try? decoder.decode([String: RecipeProgress].self, from: data)
    else { return nil }
    return Set(rows.values.flatMap { ($0.stepTimers ?? [:]).values.map(\.id) })
  }

  private func save(_ all: [UUID: RecipeProgress]) {
    widget?.publish(summaries(all))
    guard !all.isEmpty else {
      defaults.removeObject(forKey: key)
      return
    }
    let rows = Dictionary(uniqueKeysWithValues: all.map { ($0.key.uuidString.lowercased(), $0.value) })
    if let data = try? Self.encoder.encode(rows) { defaults.set(data, forKey: key) }
  }

  private static let encoder: JSONEncoder = {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .iso8601
    encoder.outputFormatting = .sortedKeys
    return encoder
  }()
  private static let decoder: JSONDecoder = {
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .iso8601
    return decoder
  }()
}
