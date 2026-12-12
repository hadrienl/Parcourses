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
  private let defaults: UserDefaults
  private let now: () -> Date

  init(accountId: UUID, defaults: UserDefaults = .standard, now: @escaping () -> Date = { .now }) {
    key = Self.key(accountId: accountId)
    self.defaults = defaults
    self.now = now
  }

  static func key(accountId: UUID) -> String { "menus.progress.\(accountId)" }

  /// Coches du repas. Si la recette a changé depuis (autre `revision`), les coches ne désignent plus les mêmes lignes :
  /// elles sont effacées et un progrès vide est rendu.
  func progress(for entry: MenuEntry) -> RecipeProgress {
    var all = load()
    if let saved = all[entry.id], saved.revision == entry.currentRevision { return saved }
    if all.removeValue(forKey: entry.id) != nil { save(all) }
    return RecipeProgress(entryId: entry.id, revision: entry.currentRevision, updatedAt: now())
  }

  @discardableResult func toggleIngredient(_ index: Int, in entry: MenuEntry) -> RecipeProgress {
    update(entry) { $0.toggleIngredient(index, at: now()) }
  }

  @discardableResult func toggleStep(_ index: Int, in entry: MenuEntry) -> RecipeProgress {
    update(entry) { $0.toggleStep(index, at: now()) }
  }

  /// « Recommencer » : efface les coches du repas et rend l'état d'avant, pour « Annuler ».
  @discardableResult func reset(_ entry: MenuEntry) -> RecipeProgress {
    let previous = progress(for: entry)
    var all = load()
    all.removeValue(forKey: entry.id)
    save(all)
    return previous
  }

  /// « Annuler » après « Recommencer » : remet l'état d'avant tel quel.
  func restore(_ progress: RecipeProgress) {
    var all = load()
    all[progress.entryId] = progress
    save(all)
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
  /// durée : les coches restent jusqu'à « Recommencer » (#184, décision du 9 décembre 2026).
  func prune(keeping entryIds: Set<UUID>) {
    let all = load()
    let kept = all.filter { entryIds.contains($0.key) }
    if kept.count != all.count { save(kept) }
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

  private func save(_ all: [UUID: RecipeProgress]) {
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
