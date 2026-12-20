import Foundation
import Observation
import SwiftUI

nonisolated struct MenuCalendar: Codable, Identifiable {
  let id: UUID
  let name: String
  let role: String
  let suggestedStart: String?
  enum CodingKeys: String, CodingKey {
    case id, name, role
    case suggestedStart = "suggested_start"
  }
}
nonisolated struct MenuIngredient: Codable, Equatable {
  let name: String
  let value: Double
  let unitCode: String
  var image: MenuImage? = nil
  var unit: String {
    ["GRM": "g", "KGM": "kg", "MLT": "ml", "CLT": "cl", "LTR": "l", "C62": "pièce(s)"][unitCode] ?? unitCode
  }
}
nonisolated struct MenuStep: Codable, Equatable {
  let text: String
  var image: MenuImage? = nil
}
nonisolated struct MenuRecipe: Codable, Equatable {
  let name: String
  let recipeIngredient: [MenuIngredient]
  let recipeInstructions: [MenuStep]
  /// Durées ISO 8601 du contrat (`PT20M`), facultatives (#202, lot 3) : voir `RecipeDuration`. `totalTime` : temps
  /// avant de passer à table, attentes comprises (#225).
  var prepTime: String? = nil
  var cookTime: String? = nil
  var totalTime: String? = nil
  var image: MenuImage? = nil

  init(
    name: String, recipeIngredient: [MenuIngredient], recipeInstructions: [MenuStep], prepTime: String? = nil,
    cookTime: String? = nil, totalTime: String? = nil, image: MenuImage? = nil
  ) {
    self.name = name
    self.recipeIngredient = recipeIngredient
    self.recipeInstructions = recipeInstructions
    self.prepTime = prepTime
    self.cookTime = cookTime
    self.totalTime = totalTime
    self.image = image
  }

  /// Durées lues sans exiger leur type : le serveur ne le vérifie pas, et une valeur qui n'est pas du texte (un
  /// nombre écrit par un agent) ne doit pas rendre tout l'instantané illisible. Elle est ignorée.
  init(from decoder: any Decoder) throws {
    let container = try decoder.container(keyedBy: CodingKeys.self)
    name = try container.decode(String.self, forKey: .name)
    recipeIngredient = try container.decode([MenuIngredient].self, forKey: .recipeIngredient)
    recipeInstructions = try container.decode([MenuStep].self, forKey: .recipeInstructions)
    prepTime = try? container.decodeIfPresent(String.self, forKey: .prepTime)
    cookTime = try? container.decodeIfPresent(String.self, forKey: .cookTime)
    totalTime = try? container.decodeIfPresent(String.self, forKey: .totalTime)
    image = try? container.decodeIfPresent(MenuImage.self, forKey: .image)
  }
}
nonisolated struct MenuEntry: Codable, Identifiable {
  let id: UUID
  let calendarId: UUID
  let date: String
  let position: Int
  let servings: Double?
  let recipe: MenuRecipe
  let ready: Bool
  let shoppingOutdated: Bool
  /// +1 à chaque modification de l'entrée. Absente d'un cache antérieur à #184.
  var revision: Int? = nil
  /// Revision qui vaut pour les coches de la recette (#184).
  var currentRevision: Int { revision ?? 0 }
  /// Favori dont le contenu est celui de ce repas (#235), calculé par le serveur sur la recette entière.
  var favoriteId: UUID? = nil
  enum CodingKeys: String, CodingKey {
    case id, date, position, servings, recipe, ready, revision
    case calendarId = "calendar_id"
    case shoppingOutdated = "shopping_outdated"
    case favoriteId = "favorite_id"
  }
}
/// Recette favorite (#235) : copie privée et immuable d'une recette, avec son propre identifiant, indépendante du
/// calendrier et du repas d'origine.
nonisolated struct MenuFavorite: Codable, Identifiable, Equatable {
  /// Favoris par compte au plus (`favorite_limit` du serveur).
  static let limit = 200
  let id: UUID
  let recipe: MenuRecipe
  let servings: Double?
  let createdAt: String
  enum CodingKeys: String, CodingKey {
    case id, recipe, servings
    case createdAt = "created_at"
  }

  /// Le favori présenté comme un plat, pour la recette en cuisine : identifiant du favori (ses coches lui sont
  /// propres), aucun calendrier, révision 0.
  var menuEntry: MenuEntry {
    MenuEntry(
      id: id, calendarId: Self.noCalendar, date: String(createdAt.prefix(10)), position: 0, servings: servings,
      recipe: recipe, ready: false, shoppingOutdated: false, revision: 0, favoriteId: id)
  }

  /// Calendrier d'un favori ouvert en cuisine : aucun.
  static let noCalendar = UUID(uuid: (0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
}
nonisolated struct MenuBatch: Codable, Identifiable {
  let id: UUID
  let calendarId: UUID
  let listId: UUID?
  let startDate: String
  let endDate: String
  let completedAt: String?
  enum CodingKeys: String, CodingKey {
    case id
    case calendarId = "calendar_id"
    case listId = "list_id"
    case startDate = "start_date"
    case endDate = "end_date"
    case completedAt = "completed_at"
  }
}
nonisolated struct MenuInvitation: Codable, Identifiable {
  let id: UUID
  let name: String
  let role: String
}
nonisolated struct MenuSnapshot: Codable {
  var calendars: [MenuCalendar] = []
  var entries: [MenuEntry] = []
  var batches: [MenuBatch] = []
  var invitations: [MenuInvitation] = []
  /// Recettes favorites du compte (#235), de la plus récente à la plus ancienne.
  var favorites: [MenuFavorite] = []

  init(
    calendars: [MenuCalendar] = [], entries: [MenuEntry] = [], batches: [MenuBatch] = [],
    invitations: [MenuInvitation] = [], favorites: [MenuFavorite] = []
  ) {
    self.calendars = calendars
    self.entries = entries
    self.batches = batches
    self.invitations = invitations
    self.favorites = favorites
  }

  /// Un cache antérieur à #235 n'a pas de favoris : il reste lisible.
  init(from decoder: any Decoder) throws {
    let container = try decoder.container(keyedBy: CodingKeys.self)
    calendars = try container.decode([MenuCalendar].self, forKey: .calendars)
    entries = try container.decode([MenuEntry].self, forKey: .entries)
    batches = try container.decode([MenuBatch].self, forKey: .batches)
    invitations = try container.decode([MenuInvitation].self, forKey: .invitations)
    favorites = try container.decodeIfPresent([MenuFavorite].self, forKey: .favorites) ?? []
  }

  /// Favori par son identifiant.
  func favorite(_ id: UUID) -> MenuFavorite? { favorites.first { $0.id == id } }
}

@MainActor @Observable final class MenusModel {
  private(set) var hasSnapshot = false
  var snapshot = MenuSnapshot()
  var endpoint: URL?
  var selected: UUID?
  var error: String?
  var offline = false
  var busy = false
  /// Minuteurs arrêtés par une modification du calendrier (#229), affichés jusqu'à leur lecture.
  var stoppedTimers: [RecipeStoppedTimer] = []
  private let gateway: (any RemoteGateway)?
  private var account: UUID?
  /// Compte dont l'instantané est affiché (cache compris).
  var accountId: UUID? { account }
  private let synchronize: () async -> Void
  init(gateway: (any RemoteGateway)?, synchronize: @escaping () async -> Void = {}) {
    self.gateway = gateway
    self.synchronize = synchronize
  }
  var calendar: MenuCalendar? { snapshot.calendars.first { $0.id == selected } }
  var canWrite: Bool { calendar?.role == "owner" || calendar?.role == "editor" }
  /// Coches des recettes du compte (#184), sur l'appareil seulement.
  var progressStore: RecipeProgressStore? { account.map { RecipeProgressStore(accountId: $0) } }
  /// Lecture en cours, partagée : l'accueil, Menus et le carnet lisent le même modèle (#212).
  @ObservationIgnored private var loading: Task<Void, Never>?
  /// Lecture demandée pendant une autre : elle sera refaite une fois, pour ne rien manquer de récent.
  @ObservationIgnored private var reloadRequested = false

  /// Lit l'instantané des menus. Les appels simultanés se rejoignent : une seule requête à la fois, et aucune réponse
  /// plus ancienne n'écrase une plus récente.
  func load() async {
    if let loading {
      reloadRequested = true
      await loading.value
      return
    }
    let task = Task {
      repeat {
        reloadRequested = false
        await fetch()
      } while reloadRequested
    }
    loading = task
    await task.value
    loading = nil
  }

  private func fetch() async {
    guard !busy else { return }
    guard let gateway else {
      error = "Connectez-vous pour accéder aux menus partagés."
      return
    }
    do {
      endpoint = await gateway.menusEndpoint()
      let id = try await gateway.currentAccountId()
      loadCachedAccount(id)
      MenuImageCache.shared.activate(account: id, gateway: gateway)
      let data = try await gateway.menusRequest(action: "snapshot", arguments: Data("{}".utf8))
      snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: data)
      hasSnapshot = true
      UserDefaults.standard.set(data, forKey: "menus.cache.\(id)")
      // Instantané complet reçu : les coches des plats retirés du calendrier ne servent plus.
      // Les favoris (#235) gardent aussi leurs coches, sous leur propre identifiant.
      let cooking = snapshot.entries + snapshot.favorites.map(\.menuEntry)
      let revisions = Dictionary(cooking.map { ($0.id, $0.currentRevision) }) { first, _ in first }
      // Parts ou date changées : le minuteur d'une étape inchangée continue, les autres sont arrêtés et annoncés.
      let steps = Dictionary(cooking.map { ($0.id, $0.recipe.recipeInstructions.map(\.text)) }) { first, _ in
        first
      }
      announce(
        RecipeProgressStore(accountId: id).prune(keeping: Set(revisions.keys), revisions: revisions, steps: steps))
      if !snapshot.calendars.contains(where: { $0.id == selected }) { selected = snapshot.calendars.first?.id }
      // Recette mise en favori ailleurs (autre plat, autre appareil, agent) : plus de rappel pour ses plats (#235).
      RecipeFavoriteReminders.cancel(entryIds: snapshot.entries.filter { $0.favoriteId != nil }.map(\.id))
      offline = false
      MenuImageCache.shared.reconcile(account: id)
      MenuImageCache.shared.update(entries: snapshot.entries)
    } catch {
      if (error as? RemoteError) == .network, let id = try? await gateway.localSessionAccountId() {
        loadCachedAccount(id)
        MenuImageCache.shared.activate(account: id, gateway: gateway)
        MenuImageCache.shared.reconcile(account: id)
      }
      offline = true
      if snapshot.calendars.isEmpty {
        self.error = "Menus indisponibles. Vérifiez votre connexion et connectez-vous à un compte e-mail."
      }
    }
  }

  private func announce(_ stopped: [RecipeStoppedTimer]) {
    guard !stopped.isEmpty else { return }
    stoppedTimers += stopped
    AccessibilityNotification.Announcement("Minuteur arrêté. " + stopped.map(\.message).joined(separator: " ")).post()
  }

  private func loadCachedAccount(_ id: UUID) {
    guard account != id else { return }
    account = id
    stoppedTimers = []
    let cached = UserDefaults.standard.data(forKey: "menus.cache.\(id)")
      .flatMap { try? JSONDecoder().decode(MenuSnapshot.self, from: $0) }
    // Sans cache, rien n'est encore connu de ce compte : ses rappels (#225) attendent la première réponse.
    hasSnapshot = cached != nil
    snapshot = cached ?? MenuSnapshot()
    selected = snapshot.calendars.first?.id
  }

  /// Lecture des agents, sans écraser l'intention idempotente d'une création de jeton en attente.
  func loadGrants() async -> [[String: Any]]? {
    guard let gateway else { return nil }
    do {
      let data = try await gateway.menusRequest(action: "agent_grants", arguments: Data("{}".utf8))
      let result = try JSONSerialization.jsonObject(with: data) as? [String: Any]
      return result?["grants"] as? [[String: Any]]
    } catch { return nil }
  }

  /// `reportsError` faux : l'appelant montre lui-même l'échec (feuille de recette, feuille des agents), le message
  /// des menus n'est pas touché.
  @discardableResult func perform(
    _ action: String, _ arguments: [String: Any] = [:], reportsError: Bool = true
  ) async -> [String: Any]? {
    guard !busy, let gateway else { return nil }
    busy = true
    defer { busy = false }
    var args = arguments
    if let selected { args["calendar_id"] = selected.uuidString }
    do {
      let user = try await gateway.currentAccountId()
      let pendingKey = "menus.pending.\(user)"
      let intent = try JSONSerialization.data(
        withJSONObject: ["action": action, "arguments": args], options: .sortedKeys)
      let saved = UserDefaults.standard.dictionary(forKey: pendingKey)
      let requestId = (saved?["intent"] as? Data == intent ? saved?["id"] as? String : nil) ?? UUID().uuidString
      UserDefaults.standard.set(["intent": intent, "id": requestId], forKey: pendingKey)
      args["request_id"] = requestId
      let data = try JSONSerialization.data(withJSONObject: args)
      let response = try await gateway.menusRequest(action: action, arguments: data)
      UserDefaults.standard.removeObject(forKey: pendingKey)
      let result = try JSONSerialization.jsonObject(with: response) as? [String: Any]
      if let id = result?["calendar_id"] as? String { selected = UUID(uuidString: id) }
      busy = false
      if action == "shopping_generate" { await synchronize() }
      await load()
      if action == "invite", result?["sent"] as? Bool == false {
        error = "Invitation enregistrée dans l’app, mais l’e-mail n’a pas pu être envoyé."
      }
      return result
    } catch {
      if reportsError {
        self.error =
          "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion. Réactualisez avant de réessayer."
      }
      return nil
    }
  }

  /// Ajoute la recette du plat aux favoris, ou retire son favori (#235). Le cœur affiché suit ensuite l'instantané
  /// relu, donc l'état confirmé par le serveur. Faux si l'opération n'a pas abouti : l'instantané est alors relu, pour
  /// qu'un nouvel essai parte de la révision et du cœur du serveur (plat modifié entre-temps par un proche ou un agent).
  @discardableResult func toggleFavorite(_ entry: MenuEntry) async -> Bool {
    let adding = entry.favoriteId == nil
    let result =
      if let favoriteId = entry.favoriteId {
        await perform("favorite_remove", ["favorite_id": favoriteId.uuidString], reportsError: false)
      } else {
        await perform(
          "favorite_add", ["entry_id": entry.id.uuidString, "expected_revision": entry.currentRevision],
          reportsError: false)
      }
    guard result != nil else {
      await load()
      return false
    }
    // Plat ajouté : le rappel après la recette (#235) n'a plus lieu d'être.
    if adding { RecipeFavoriteReminders.cancel(entryId: entry.id) }
    AccessibilityNotification.Announcement(adding ? "Ajoutée aux favoris" : "Retirée des favoris").post()
    return true
  }

  static func day(_ date: Date) -> String {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.dateFormat = "yyyy-MM-dd"
    return f.string(from: date)
  }
  static func date(_ day: String) -> Date {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.dateFormat = "yyyy-MM-dd"
    return f.date(from: day) ?? .now
  }
}
