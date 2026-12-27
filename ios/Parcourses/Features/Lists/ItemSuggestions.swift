import Foundation

/// Proposition d'autocomplétion.
struct ItemSuggestion: Identifiable, Equatable {
  /// Forme normalisée : deux saisies de même forme ne font qu'une proposition.
  let normalizedName: String
  let label: String
  let productId: UUID?
  let categoryId: String?
  let useCount: Int
  let lastUsedAt: Date?

  var id: String { normalizedName }

  /// Venue du catalogue commun, jamais saisie par la personne : seule une telle suggestion se signale (#173 §2).
  var isFromCatalog: Bool { productId != nil && useCount == 0 }
}

/// Index d'autocomplétion : historique de l'utilisateur et catalogue local.
///
/// Calcul pur, en mémoire : recherché à chaque frappe sans toucher au store.
struct ItemSuggestionIndex {
  private let entries: [ItemSuggestion]

  init(history: [ListItem], products: [Product], normalizeFallback: (String) -> String) {
    var byName: [String: ItemSuggestion] = [:]
    // Ordres totaux : à date égale, le résultat ne dépend pas de l'ordre rendu par le store.
    for product in products.sorted(by: { $0.id.uuidString < $1.id.uuidString }) {
      let key = product.normalizedName.isEmpty ? normalizeFallback(product.name) : product.normalizedName
      guard !key.isEmpty else { continue }
      byName[key] = ItemSuggestion(
        normalizedName: key, label: product.name, productId: product.id, categoryId: product.categoryId, useCount: 0,
        lastUsedAt: nil)
    }
    // Du plus ancien au plus récent : le dernier libellé saisi l'emporte.
    for item in history.sorted(by: Self.isOlder) {
      let key = item.normalizedName.isEmpty ? normalizeFallback(item.label) : item.normalizedName
      guard !key.isEmpty else { continue }
      let known = byName[key]
      byName[key] = ItemSuggestion(
        normalizedName: key, label: item.label, productId: item.productId ?? known?.productId,
        categoryId: item.categoryId, useCount: (known?.useCount ?? 0) + 1, lastUsedAt: item.updatedAt)
    }
    entries = byName.values.sorted(by: Self.isRankedBefore)
  }

  /// Propositions dont un mot commence par l'une des formes, hors articles déjà à acheter.
  func suggestions(forms: [String], excluding excluded: Set<String>, limit: Int = 5) -> [ItemSuggestion] {
    guard !forms.isEmpty else { return [] }
    return Array(
      entries.lazy
        .filter { entry in
          !excluded.contains(entry.normalizedName)
            && forms.contains { entry.normalizedName.hasPrefix($0) || entry.normalizedName.contains(" \($0)") }
        }
        .prefix(limit))
  }

  private static func isOlder(_ a: ListItem, _ b: ListItem) -> Bool {
    a.updatedAt != b.updatedAt ? a.updatedAt < b.updatedAt : a.id.uuidString < b.id.uuidString
  }

  /// Le plus utilisé, puis le plus récent, puis l'id, unique, comparé octet par octet.
  private static func isRankedBefore(_ a: ItemSuggestion, _ b: ItemSuggestion) -> Bool {
    if a.useCount != b.useCount { return a.useCount > b.useCount }
    if a.lastUsedAt != b.lastUsedAt { return (a.lastUsedAt ?? .distantPast) > (b.lastUsedAt ?? .distantPast) }
    return Array(a.id.utf8).lexicographicallyPrecedes(Array(b.id.utf8))
  }
}
