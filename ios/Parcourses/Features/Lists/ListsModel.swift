import Foundation
import Observation

/// Une liste telle qu'affichée : une valeur, jamais l'objet SwiftData, pour survivre à sa suppression.
struct ListSummary: Identifiable, Equatable {
  let id: UUID
  let name: String
  let remaining: Int
  let total: Int
  /// Mon rôle et les participants (#87, lot 87.4).
  var access = ListAccess()
  /// Dernière modification de la liste ou d'un de ses articles : choix des courses en cours de l'accueil (#202).
  var lastActivity = Date.distantPast
  /// Libellés des prochains articles à prendre, dans l'ordre de la liste, au plus `upcomingLimit` (#202).
  var upcoming: [String] = []

  /// Articles cochés.
  var checked: Int { total - remaining }

  /// Badge de la ligne : « LECTURE SEULE » pour un lecteur, « PARTAGÉE » pour une autre liste partagée.
  var badge: SharingBadge.Kind? {
    if access.role == .viewer { return .readOnly }
    return access.isShared ? .shared : nil
  }

  /// « Courses de la semaine, partagée avec Léa et Tom, 7 articles restants » (maquette, écran 1).
  var accessibilityLabel: String {
    var parts = [name]
    if access.role == .viewer { parts.append("lecture seule") }
    if access.isShared { parts.append("partagée avec \(ListAccess.sentence(access.others.map(\.name)))") }
    parts.append(subtitle)
    return parts.joined(separator: ", ")
  }

  var subtitle: String {
    if total == 0 { return "Aucun article" }
    if remaining == 0 { return "Tout est coché" }
    return remaining == 1 ? "1 article restant" : "\(remaining) articles restants"
  }
}

/// Modèle de l'écran Listes.
@Observable
final class ListsModel {
  private(set) var lists: [ListSummary] = []
  var errorMessage: String?

  private let repository: any ListRepository
  private let now: () -> Date
  private let accountId: () -> UUID?
  /// Cache des recettes des listes (#181) : celui d'une liste disparue de l'appareil est effacé.
  private let recipes: ListRecipesStore?

  init(
    lists: any ListRepository, now: @escaping () -> Date = { .now }, accountId: @escaping () -> UUID? = { nil },
    recipes: ListRecipesStore? = nil
  ) {
    self.recipes = recipes
    repository = lists
    self.now = now
    self.accountId = accountId
  }

  /// Liste à soi, ou partagée avec moi : le menu propose Renommer et Supprimer, ou Quitter.
  func summary(id: UUID) -> ListSummary? {
    lists.first { $0.id == id }
  }

  func load() {
    perform {
      lists = try repository.lists().map(summary(of:))
      recipes?.prune(keeping: Set(lists.map(\.id)))
    }
  }

  /// Crée une liste et renvoie son identifiant, `nil` si le nom est vide ou en cas d'erreur.
  func create(name: String) -> UUID? {
    guard let name = Self.cleaned(name) else { return nil }
    var id: UUID?
    perform { id = try repository.createList(name: name, at: now()).id }
    load()
    return id
  }

  func rename(id: UUID, name: String) {
    guard let name = Self.cleaned(name) else { return }
    perform { try repository.renameList(id: id, name: name, at: now()) }
    load()
  }

  func delete(id: UUID) {
    perform { try repository.deleteList(id: id, at: now()) }
    load()
  }

  /// Nombre de prochains articles montrés par la carte des courses en cours.
  static let upcomingLimit = 3

  /// Vrai si le nom saisi peut être enregistré.
  static func isValid(name: String) -> Bool {
    cleaned(name) != nil
  }

  private func summary(of list: ShoppingList) throws -> ListSummary {
    let items = try repository.items(listId: list.id)
    let toBuy = items.filter { $0.checkedAt == nil }
    return ListSummary(
      id: list.id, name: list.name, remaining: toBuy.count, total: items.count,
      access: ListAccess(list: list, me: accountId()),
      lastActivity: items.map(\.updatedAt).reduce(list.updatedAt, max),
      upcoming: toBuy.prefix(Self.upcomingLimit).map(\.label))
  }

  private static func cleaned(_ name: String) -> String? {
    let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
    return trimmed.isEmpty ? nil : trimmed
  }

  private func perform(_ work: () throws -> Void) {
    do {
      try work()
    } catch {
      errorMessage = "L'opération a échoué : \(error.localizedDescription)"
    }
  }
}
