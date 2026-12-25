import Domain
import Foundation
import SwiftData

/// Rayon d'un article (#186), calculé puis enregistré à l'ajout, à la réception, au renommage et au choix : même calcul
/// pour les dépôts (contexte principal) et la descente (`SyncStore`).
extension ModelContext {
  /// Rayons de cette version de l'app : un choix venu d'une version plus récente est gardé, mais ignoré ici.
  private nonisolated static let knownCategoryIds = Set(((try? CategoryResources.categories()) ?? []).map(\.id))
  /// Le catalogue garde les libellés au pluriel, la forme de l'article est au singulier : les deux sont cherchées.
  private nonisolated static let normalizer = (try? CategoryResources.normalizationRules()).map(
    LabelNormalizer.init(rules:))

  /// Choix retenu pour un mot : le plus récent des listes non supprimées (`ChosenCategory.rememberedChoice`).
  nonisolated func rememberedChoice(normalizedName: String) throws -> CategoryChoice? {
    guard !normalizedName.isEmpty else { return nil }
    let items = try fetch(
      FetchDescriptor<ListItem>(
        predicate: #Predicate { $0.normalizedName == normalizedName && $0.chosenCategoryId != nil }))
    guard !items.isEmpty else { return nil }
    let active = Set(
      try fetch(FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.deletedAt == nil })).map(\.id))
    return ChosenCategory.rememberedChoice(
      normalizedName: normalizedName,
      history: items.filter { active.contains($0.listId) }.map {
        ChoiceHistoryItem(
          id: $0.id.uuidString, normalizedName: $0.normalizedName, chosenCategoryId: $0.chosenCategoryId,
          chosenCategoryAt: $0.chosenCategoryAt)
      },
      known: Self.knownCategoryIds)
  }

  /// Rayon enregistré dans `ListItem.categoryId` : choix de l'article, choix retenu, produit du catalogue, classifieur.
  nonisolated func resolvedCategoryId(
    chosen: String?, remembered: String?, productId: UUID?, label: String, normalizedName: String, classified: String
  ) throws -> String {
    ChosenCategory.resolvedCategory(
      chosen: chosen, remembered: remembered,
      product: try productCategoryId(productId: productId, label: label, normalizedName: normalizedName),
      classified: classified, known: Self.knownCategoryIds)
  }

  /// Rayon du produit de l'article, sinon de celui de même nom au catalogue local : un mot rangé par d'autres n'attend
  /// pas la synchronisation.
  private nonisolated func productCategoryId(
    productId: UUID?, label: String, normalizedName: String
  ) throws -> String? {
    if let productId,
      let product = try fetch(FetchDescriptor<Product>(predicate: #Predicate { $0.id == productId })).first
    {
      return product.categoryId
    }
    let text = Self.normalizer?.normalizeText(label) ?? normalizedName
    guard !text.isEmpty else { return nil }
    let products = try fetch(
      FetchDescriptor<Product>(
        predicate: #Predicate { $0.normalizedName == text || $0.normalizedName == normalizedName }))
    // Le libellé tel quel avant sa forme au singulier, puis l'id : même réponse quel que soit l'ordre du store.
    return products.min { a, b in
      if (a.normalizedName == text) != (b.normalizedName == text) { return a.normalizedName == text }
      return a.id.uuidString < b.id.uuidString
    }?.categoryId
  }
}
