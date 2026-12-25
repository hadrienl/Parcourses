import Foundation

/// Rayon choisi à la main pour un article (#186), et heure de ce choix selon l'appareil. Sans heure connue, le choix
/// passe pour le plus ancien.
public struct CategoryChoice: Sendable, Hashable {
  public let categoryId: String
  public let chosenAt: Date?

  public init(categoryId: String, chosenAt: Date?) {
    self.categoryId = categoryId
    self.chosenAt = chosenAt
  }
}

/// Article de l'historique (listes non supprimées), vu par la mémoire des rayons choisis.
public struct ChoiceHistoryItem: Sendable, Hashable {
  public let id: String
  public let normalizedName: String
  public let chosenCategoryId: String?
  public let chosenCategoryAt: Date?

  public init(id: String, normalizedName: String, chosenCategoryId: String?, chosenCategoryAt: Date?) {
    self.id = id
    self.normalizedName = normalizedName
    self.chosenCategoryId = chosenCategoryId
    self.chosenCategoryAt = chosenCategoryAt
  }
}

/// Règles du rayon choisi (#186), identiques à `shared/reference/chosen_category.ts` et vérifiées par
/// `shared/test-vectors/chosen-category/`. `known` : rayons connus de cette version de l'app.
public enum ChosenCategory {
  /// Un choix inconnu de cette version est ignoré, sans être effacé. « bio » dépend du magasin (#28).
  private static func usable(_ categoryId: String?, _ known: Set<String>) -> String? {
    guard let categoryId, categoryId != organicCategoryId, known.contains(categoryId) else { return nil }
    return categoryId
  }

  /// Choix retenu pour un mot : celui de l'article de même forme normalisée dont l'heure du choix est la plus récente.
  /// À heure égale, le plus petit `id`, en minuscules, comparé octet par octet. Une forme vide n'est jamais retenue.
  public static func rememberedChoice(
    normalizedName: String, history: [ChoiceHistoryItem], known: Set<String>
  ) -> CategoryChoice? {
    guard !normalizedName.isEmpty else { return nil }
    let candidates = history.filter {
      $0.normalizedName == normalizedName && usable($0.chosenCategoryId, known) != nil
    }
    let best = candidates.min { a, b in
      let (left, right) = (a.chosenCategoryAt ?? .distantPast, b.chosenCategoryAt ?? .distantPast)
      if left != right { return left > right }
      return Array(a.id.lowercased().utf8).lexicographicallyPrecedes(Array(b.id.lowercased().utf8))
    }
    return best.flatMap { item in
      item.chosenCategoryId.map { CategoryChoice(categoryId: $0, chosenAt: item.chosenCategoryAt) }
    }
  }

  /// Rayon d'un article : choix porté par l'article, sinon choix retenu pour le mot, sinon rayon du produit au
  /// catalogue (« Autres » ne dit rien), sinon rayon du classifieur.
  public static func resolvedCategory(
    chosen: String?, remembered: String?, product: String?, classified: String, known: Set<String>
  ) -> String {
    if let chosen = usable(chosen, known) { return chosen }
    if let remembered = usable(remembered, known) { return remembered }
    if let product, product != CategoryClassifier.otherCategoryId, known.contains(product) { return product }
    return classified
  }

  /// Vrai si l'app propose de ranger l'article qui vient d'être ajouté : rien ni personne ne connaît son rayon.
  public static func offersCategoryChoice(
    match: MatchKind, remembered: String?, product: String?, known: Set<String>
  ) -> Bool {
    guard match == .none, usable(remembered, known) == nil else { return false }
    let other = CategoryClassifier.otherCategoryId
    return resolvedCategory(chosen: nil, remembered: nil, product: product, classified: other, known: known) == other
  }

  /// Choix porté par l'article après « Enregistrer » dans son panneau. Un rayon choisi dans le panneau l'emporte ;
  /// sinon un libellé de même forme garde le choix, et une autre forme prend celui retenu pour le nouveau mot, ou aucun.
  public static func choiceAfterEdit(
    current: CategoryChoice?, picked: CategoryChoice?, sameForm: Bool, remembered: CategoryChoice?
  ) -> CategoryChoice? {
    if let picked { return picked }
    return sameForm ? current : remembered
  }
}
