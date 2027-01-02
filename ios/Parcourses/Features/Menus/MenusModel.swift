import Foundation
import Observation
import SwiftUI

nonisolated struct MenuCalendar: Codable, Identifiable, Equatable {
  let id: UUID
  let name: String
  let role: String
  let suggestedStart: String?
  /// Propriétaire (#173). Absent d'un cache antérieur.
  var ownerId: UUID? = nil
  enum CodingKeys: String, CodingKey {
    case id, name, role
    case suggestedStart = "suggested_start"
    case ownerId = "owner_id"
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
nonisolated struct MenuEntry: Codable, Identifiable, Equatable {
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
  /// Refus du serveur au-delà de `limit`.
  static let limitCode = "favorite_limit"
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
      recipe: recipe, ready: false, shoppingOutdated: false, revision: Self.revision, favoriteId: id)
  }

  /// Révision d'une copie, immuable ; un plat du calendrier commence à 1.
  static let revision = 0

  /// Calendrier d'un favori ouvert en cuisine : aucun.
  static let noCalendar = UUID(uuid: (0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
}
nonisolated struct MenuBatch: Codable, Identifiable, Equatable {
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
nonisolated struct MenuInvitation: Codable, Identifiable, Equatable {
  let id: UUID
  let name: String
  let role: String
  /// Expéditeur : le propriétaire du calendrier (#173). Absents d'un cache antérieur.
  var ownerId: UUID? = nil
  var ownerName: String? = nil
  enum CodingKeys: String, CodingKey {
    case id, name, role
    case ownerId = "owner_id"
    case ownerName = "owner_name"
  }
}
nonisolated struct MenuSnapshot: Codable, Equatable {
  var calendars: [MenuCalendar] = []
  var entries: [MenuEntry] = []
  var batches: [MenuBatch] = []
  var invitations: [MenuInvitation] = []
  /// Recettes favorites du compte (#235), de la plus récente à la plus ancienne.
  var favorites: [MenuFavorite] = []
  /// Agents connectés du compte (#385) ; `nil` : inconnu, à ne pas confondre avec aucun.
  var agents: [MenuAgent]?

  init(
    calendars: [MenuCalendar] = [], entries: [MenuEntry] = [], batches: [MenuBatch] = [],
    invitations: [MenuInvitation] = [], favorites: [MenuFavorite] = [], agents: [MenuAgent]? = nil
  ) {
    self.calendars = calendars
    self.entries = entries
    self.batches = batches
    self.invitations = invitations
    self.favorites = favorites
    self.agents = agents
  }

  /// Un cache antérieur à #235 n'a pas de favoris : il reste lisible.
  init(from decoder: any Decoder) throws {
    let container = try decoder.container(keyedBy: CodingKeys.self)
    calendars = try container.decode([MenuCalendar].self, forKey: .calendars)
    entries = try container.decode([MenuEntry].self, forKey: .entries)
    batches = try container.decode([MenuBatch].self, forKey: .batches)
    invitations = try container.decode([MenuInvitation].self, forKey: .invitations)
    favorites = try container.decodeIfPresent([MenuFavorite].self, forKey: .favorites) ?? []
    // Serveur ou cache d'avant #385, ou forme inattendue : inconnu, sans perdre le reste.
    agents = try? container.decodeIfPresent([MenuAgent].self, forKey: .agents)
  }

  /// Ajout confirmé par le serveur : cœur plein sur les plats de même recette, copie en tête des favoris.
  mutating func addFavorite(_ id: UUID, from entry: MenuEntry, createdAt: String = Date.now.formatted(.iso8601)) {
    for index in entries.indices where entries[index].recipe == entry.recipe { entries[index].favoriteId = id }
    guard favorite(id) == nil else { return }
    favorites.insert(
      MenuFavorite(id: id, recipe: entry.recipe, servings: entry.servings, createdAt: createdAt), at: 0)
  }

  /// Retrait confirmé par le serveur.
  mutating func removeFavorite(_ id: UUID) {
    for index in entries.indices where entries[index].favoriteId == id { entries[index].favoriteId = nil }
    favorites.removeAll { $0.id == id }
  }

  /// Personne bloquée (#173) : ses calendriers, leurs plats et ses invitations quittent l'écran.
  mutating func removeOwner(_ userId: UUID) {
    removeCalendars(Set(calendars.filter { $0.ownerId == userId }.map(\.id)))
    invitations.removeAll { $0.ownerId == userId }
  }

  /// Calendrier ou invitation signalé puis disparu, ou quitté par un blocage (#173).
  mutating func removeModerated(_ request: ModerationRequest) {
    switch request.kind {
    case .calendar: removeCalendars([request.targetId])
    case .invitation: invitations.removeAll { $0.id == request.targetId }
    case .list, .member, .product: break
    }
  }

  private mutating func removeCalendars(_ gone: Set<UUID>) {
    calendars.removeAll { gone.contains($0.id) }
    entries.removeAll { gone.contains($0.calendarId) }
    batches.removeAll { gone.contains($0.calendarId) }
  }

  /// Favori par son identifiant.
  func favorite(_ id: UUID) -> MenuFavorite? { favorites.first { $0.id == id } }
}

/// Partage d'un calendrier : la feuille garde celui pour lequel elle a été demandée, même si la sélection change (#368).
struct MenuSharing: Identifiable {
  let calendarId: UUID
  var members: [[String: String]]
  var id: UUID { calendarId }
}

/// Adresse saisie dans « Partager » : gardée d'une ouverture à l'autre pour le même calendrier, vidée pour un autre,
/// qu'elle ferait inviter au mauvais endroit (#368).
struct MenuInvitationDraft {
  var email = ""
  private var calendarId: UUID?

  mutating func open(for calendar: UUID) {
    if calendarId != calendar { email = "" }
    calendarId = calendar
  }

  /// Invitation envoyée : adresse vidée, sauf si une autre a été saisie ou un autre calendrier ouvert entre-temps (#375).
  mutating func sent(_ address: String, for calendar: UUID) {
    if calendarId == calendar, email == address { email = "" }
  }
}

@MainActor @Observable final class MenusModel {
  private(set) var hasSnapshot = false
  var snapshot = MenuSnapshot()
  var endpoint: URL?
  var selected: UUID?
  var error: String? {
    didSet { if error != nil { errorCount += 1 } }
  }
  /// Nombre d'erreurs signalées : deux échecs de suite portent le même texte, l'écran doit voir le second (#251).
  private(set) var errorCount = 0
  var offline = false
  var busy = false
  /// Minuteurs arrêtés par une modification du calendrier (#229), affichés jusqu'à leur lecture.
  var stoppedTimers: [RecipeStoppedTimer] = []
  private let gateway: (any RemoteGateway)?
  private var account: UUID?
  /// Relecture qui suit un signalement ou un blocage (#173) : pour les tests.
  @ObservationIgnored private(set) var rereading: Task<Void, Never>?
  /// Retraits faits sans attendre le serveur : un instantané demandé avant l'un d'eux est périmé.
  @ObservationIgnored private var removals = 0
  /// Prénoms des propriétaires (#173), par calendrier : l'instantané ne donne que leur compte.
  private var ownerNames: [UUID: String] = [:]
  /// Compte dont l'instantané est affiché (cache compris).
  var accountId: UUID? { account }
  private let prepareList: @MainActor (UUID) async -> Bool
  @ObservationIgnored private let defaults: UserDefaults
  @ObservationIgnored private let day: CurrentDay
  /// Un instant du jour en cours : l'écran qui le lit est redessiné à minuit (#348).
  var today: Date { day.date }
  init(
    gateway: (any RemoteGateway)?, defaults: UserDefaults = .standard, day: CurrentDay = .shared,
    prepareList: @escaping @MainActor (UUID) async -> Bool = { _ in true }
  ) {
    self.gateway = gateway
    self.defaults = defaults
    self.day = day
    self.prepareList = prepareList
  }
  var calendar: MenuCalendar? { snapshot.calendars.first { $0.id == selected } }
  var canWrite: Bool { calendar?.role == "owner" || calendar?.role == "editor" }
  /// Coches des recettes du compte (#184), sur l'appareil seulement.
  var progressStore: RecipeProgressStore? { account.map { RecipeProgressStore(accountId: $0, defaults: defaults) } }
  /// Plat proposé à la fin de la recette de `entry`, sans les plats déjà cuisinés (#408). Coches relues ici : les
  /// « Cuisiné » gardés par un onglet ne sont à jour qu'après la fermeture de sa propre recette.
  func upNext(after entry: MenuEntry) -> MenuEntry? {
    MenuWeek.next(
      after: entry, in: snapshot, today: HomeSummary.dayString(today),
      cooked: progressStore?.cookedEntryIds(snapshot.entries) ?? [])
  }
  /// Lecture en cours, partagée : l'accueil, Menus et le carnet lisent le même modèle (#212).
  @ObservationIgnored private var loading: Task<Void, Never>?
  /// Lecture demandée pendant une autre : elle sera refaite une fois, pour ne rien manquer de récent.
  @ObservationIgnored private var reloadRequested = false
  /// Instantanés reçus du serveur depuis le lancement.
  @ObservationIgnored private var snapshotsRead = 0
  /// Plats en favori au dernier instantané lu : leurs rappels sont déjà retirés (#235).
  @ObservationIgnored private var knownFavorites: Set<UUID> = []
  /// La dernière lecture a été refusée : session absente ou expirée (#243). Une panne de réseau n'en dit rien.
  @ObservationIgnored private(set) var sessionRefused = false

  /// Témoin des données de menus sur l'appareil. Sous le préfixe `menus.`, il part avec elles à la déconnexion ou à la
  /// suppression du compte (`LocalDataPurge`) : une réponse partie avant l'effacement ne retrouve plus son témoin, et
  /// rien de l'ancien compte n'est réécrit.
  private static let purgeMarkerKey = "menus.purge-marker"

  private func purgeMarker() -> String {
    if let marker = defaults.string(forKey: Self.purgeMarkerKey) { return marker }
    let marker = UUID().uuidString
    defaults.set(marker, forKey: Self.purgeMarkerKey)
    return marker
  }

  private func wasPurged(since marker: String) -> Bool { defaults.string(forKey: Self.purgeMarkerKey) != marker }

  /// Relit les menus en attendant `limit` au plus ; vrai si le serveur a répondu à temps. Sinon l'instantané gardé sur
  /// l'appareil est montré, et la lecture continue derrière.
  func load(within limit: Duration) async -> Bool {
    let before = snapshotsRead
    sessionRefused = false
    let (first, end) = AsyncStream.makeStream(of: Void.self)
    // Pas de groupe de tâches : il attendrait la fin de la lecture, partagée et non annulable.
    let reading = Task {
      await load()
      end.finish()
    }
    let timeout = Task {
      try? await Task.sleep(for: limit)
      end.finish()
    }
    for await _ in first {}
    timeout.cancel()
    _ = reading
    if snapshotsRead > before { return true }
    // À froid, le compte lui-même peut attendre le réseau : celui de la session gardée suffit à lire le cache.
    let marker = purgeMarker()
    if account == nil, let id = try? await gateway?.localSessionAccountId(), account == nil, !wasPurged(since: marker) {
      loadCachedAccount(id)
    }
    return false
  }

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

  /// Relit les menus ; vrai si le serveur vient de répondre, et non le cache.
  func readAgain() async -> Bool {
    let before = snapshotsRead
    await load()
    return snapshotsRead > before
  }

  /// Nom proposé pour un nouveau calendrier.
  static let defaultCalendarName = "Menus du foyer"

  /// Même création que « Nouveau calendrier », depuis une page d'agent (#396) : son échec se dit là-bas, pas dans Menus.
  func createFirstCalendar(named name: String) async -> UUID? {
    let result = await perform("calendar_create", ["name": name])
    guard let id = (result?["calendar_id"] as? String).flatMap(UUID.init(uuidString:)) else {
      error = nil
      return nil
    }
    return id
  }

  /// Adresse MCP seule, pour « Connecter un agent » : sans compte, rien d'autre ne la lit avant une visite de Menus.
  func loadEndpoint() async {
    guard endpoint == nil, let gateway else { return }
    endpoint = await gateway.menusEndpoint()
  }

  private func fetch() async {
    guard !busy else { return }
    guard let gateway else {
      // Relu toutes les 3 s : signalé une seule fois.
      if error == nil { error = "Connectez-vous pour accéder aux menus partagés." }
      return
    }
    let marker = purgeMarker()
    do {
      endpoint = await gateway.menusEndpoint()
      let id = try await gateway.currentAccountId()
      guard !wasPurged(since: marker) else {
        reloadRequested = true
        return
      }
      loadCachedAccount(id)
      MenuImageCache.shared.activate(account: id, gateway: gateway)
      let removalsBefore = removals
      let data = try await gateway.menusRequest(action: "snapshot", arguments: Data("{}".utf8))
      // Compte quitté, ou personne bloquée (#173), pendant la lecture : sa réponse n'est ni montrée ni gardée, les
      // menus sont relus.
      guard !wasPurged(since: marker), removals == removalsBefore else {
        reloadRequested = true
        return
      }
      let received = try JSONDecoder().decode(MenuSnapshot.self, from: data)
      // Relu toutes les 3 s : réécrire un instantané identique reconstruisait le menu ouvert, et l'appui en cours sur
      // une de ses lignes était perdu (#338).
      if received != snapshot { snapshot = received }
      hasSnapshot = true
      snapshotsRead += 1
      sessionRefused = false
      defaults.set(data, forKey: "menus.cache.\(id)")
      // Instantané complet reçu : les coches des plats retirés du calendrier ne servent plus.
      // Les favoris (#235) gardent aussi leurs coches, sous leur propre identifiant.
      let cooking = snapshot.entries + snapshot.favorites.map(\.menuEntry)
      let revisions = Dictionary(cooking.map { ($0.id, $0.currentRevision) }) { first, _ in first }
      // Parts ou date changées : le minuteur d'une étape inchangée continue, les autres sont arrêtés et annoncés.
      let steps = Dictionary(cooking.map { ($0.id, $0.recipe.recipeInstructions.map(\.text)) }) { first, _ in
        first
      }
      announce(
        RecipeProgressStore(accountId: id, defaults: defaults).prune(
          keeping: Set(revisions.keys), revisions: revisions, steps: steps))
      if !snapshot.calendars.contains(where: { $0.id == selected }) { selected = snapshot.calendars.first?.id }
      // Recette mise en favori ailleurs (autre plat, autre appareil, agent) : plus de rappel pour ses plats (#235).
      // Seulement ceux qui viennent de le devenir : la relecture revient toutes les quelques secondes.
      let favorites = Set(snapshot.entries.filter { $0.favoriteId != nil }.map(\.id))
      RecipeFavoriteReminders.cancel(entryIds: Array(favorites.subtracting(knownFavorites)))
      knownFavorites = favorites
      offline = false
      MenuImageCache.shared.reconcile(account: id, defaults: defaults)
      MenuImageCache.shared.update(entries: snapshot.entries)
    } catch {
      // La requête elle-même laisse sortir l'erreur brute de PostgREST ou d'Auth : elle est classée ici.
      sessionRefused = SupabaseGateway.classify(error) == .unauthorized
      if (error as? RemoteError) == .network, let id = try? await gateway.localSessionAccountId(),
        !wasPurged(since: marker)
      {
        loadCachedAccount(id)
        MenuImageCache.shared.activate(account: id, gateway: gateway)
        MenuImageCache.shared.reconcile(account: id, defaults: defaults)
      }
      offline = true
      // Relu toutes les 3 s : l'erreur déjà affichée n'est ni remplacée, ni signalée de nouveau.
      if snapshot.calendars.isEmpty, self.error == nil {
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
    ownerNames = [:]
    stoppedTimers = []
    let cached = defaults.data(forKey: "menus.cache.\(id)")
      .flatMap { try? JSONDecoder().decode(MenuSnapshot.self, from: $0) }
    // Sans cache, rien n'est encore connu de ce compte : ses rappels (#225) attendent la première réponse.
    hasSnapshot = cached != nil
    snapshot = cached ?? MenuSnapshot()
    selected = snapshot.calendars.first?.id
  }

  /// Appel à la fonction de jumelage (#158, lot 2) ; les refus sont dans la réponse (`error`).
  func pairingRequest(_ body: Data) async throws -> Data {
    guard let gateway else { throw RemoteError.unexpected }
    return try await gateway.pairingRequest(body)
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

  /// Partage du calendrier choisi, pour ouvrir sa feuille. `nil` si un autre calendrier a été choisi avant la réponse :
  /// la feuille montrerait les membres d'un calendrier que l'écran n'affiche plus (#368).
  func loadSharing() async -> MenuSharing? {
    guard let asked = selected else { return nil }
    let result = await perform("sharing", calendar: asked)
    guard selected == asked else {
      // L'échec de cette lecture ne concerne pas le calendrier affiché maintenant.
      if result == nil, !busy { error = nil }
      return nil
    }
    let rows = result?["members"] as? [[String: Any]] ?? []
    return MenuSharing(
      calendarId: asked,
      members: rows.map {
        [
          "id": $0["user_id"] as? String ?? "", "name": $0["name"] as? String ?? ModerationRequest.Person.unnamedMember,
          "role": $0["role"] as? String ?? "",
        ]
      })
  }

  /// Une action demandée pendant une autre n'est pas envoyée, et le dit (#251). `calendar` : calendrier visé par une
  /// feuille déjà ouverte ; sinon, celui qui est choisi à l'écran.
  @discardableResult func perform(
    _ action: String, _ arguments: [String: Any] = [:], calendar: UUID? = nil
  ) async -> [String: Any]? {
    guard !busy else {
      error = Self.busyMessage
      return nil
    }
    guard gateway != nil else { return nil }
    error = nil
    do {
      return try await request(action, arguments, calendar: calendar)
    } catch {
      self.error =
        error is ListNotReady
        ? "La liste attend sa synchronisation. Réessayez."
        : "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion. Réactualisez avant de réessayer."
      return nil
    }
  }

  /// Donne à un agent l'écriture dans ce calendrier, sans toucher à ses autres droits (#385). `agent_grant` les
  /// remplace tous : ils sont relus juste avant, et rien n'est envoyé si cette lecture échoue.
  @discardableResult func grantWriting(to clientId: String, calendar id: UUID) async -> Bool {
    // Second appui pendant la relecture des droits : le premier continue.
    guard !isGranting else { return false }
    guard !busy else {
      error = Self.busyMessage
      return false
    }
    isGranting = true
    defer { isGranting = false }
    error = nil
    let owner = account
    let before = snapshotsRead
    await load()
    // Agent révoqué ou calendrier quitté entre-temps : la carte relue le dit, il n'y a plus rien à donner.
    if snapshotsRead > before, account == owner,
      let agent = snapshot.agents?.first(where: { $0.clientId == clientId && $0.kind == .oauth }),
      let role = snapshot.calendars.first(where: { $0.id == id })?.role, role == "owner" || role == "editor"
    {
      if agent.rights(on: id)?.writable == true { return true }
      let calendars = MenusAgentCard.grantCalendars(agent: agent, calendarId: id)
        .map { ["id": $0.id.uuidString.lowercased(), "writable": $0.writable] as [String: Any] }
      do {
        _ = try await request("agent_grant", ["client_id": clientId, "calendars": calendars], calendar: id)
        return true
      } catch {
        // Réponse perdue : le serveur a pu donner le droit. Les menus relus tranchent.
        await load()
        let agent = snapshot.agents?.first { $0.clientId == clientId }
        if account == owner, agent?.rights(on: id)?.writable == true { return true }
      }
    }
    error = Self.grantFailure
    return false
  }

  /// Écriture en cours d'envoi, relecture des droits comprise.
  private(set) var isGranting = false

  static let grantFailure = "Le droit n’a pas pu être donné. Vérifiez la connexion, puis réessayez."

  private static let busyMessage = "Une autre action est en cours. Réessayez dans un instant."

  /// Liste générée par le serveur, pas encore sur l'appareil.
  private struct ListNotReady: Error {}

  /// Envoie l'action, puis relit les menus. `confirmed` reçoit la réponse du serveur, avant cette relecture et après
  /// elle si elle échoue : l'écran ne garde pas un état que le serveur vient de changer.
  private func request(
    _ action: String, _ arguments: [String: Any], calendar: UUID? = nil,
    confirmed: ([String: Any]?) -> Void = { _ in }
  ) async throws -> [String: Any]? {
    guard !busy, let gateway else { throw RemoteError.unexpected }
    busy = true
    // Rendu avant la relecture des menus : une autre action peut avoir commencé depuis, son `busy` n'est pas à nous.
    var isBusyOurs = true
    defer {
      if isBusyOurs { busy = false }
      // Action finie : « Une autre action est en cours » n'est plus vrai.
      if error == Self.busyMessage { error = nil }
    }
    var args = arguments
    if let target = calendar ?? selected { args["calendar_id"] = target.uuidString }
    let marker = purgeMarker()
    let user = try await gateway.currentAccountId()
    guard !wasPurged(since: marker) else { throw RemoteError.accountChanged }
    let pendingKey = "menus.pending.\(user)"
    let intent = try JSONSerialization.data(
      withJSONObject: ["action": action, "arguments": args], options: .sortedKeys)
    // Droits d'un agent : l'envoi les remplace tous, et un ancien identifiant rejouerait un résultat dépassé (#385).
    let saved = action == "agent_grant" ? nil : defaults.dictionary(forKey: pendingKey)
    let requestId = (saved?["intent"] as? Data == intent ? saved?["id"] as? String : nil) ?? UUID().uuidString
    defaults.set(["intent": intent, "id": requestId], forKey: pendingKey)
    args["request_id"] = requestId
    let data = try JSONSerialization.data(withJSONObject: args)
    let response = try await gateway.menusRequest(action: action, arguments: data)
    // Compte quitté pendant l'opération : sa réponse ne touche plus à l'appareil.
    guard !wasPurged(since: marker) else { throw RemoteError.accountChanged }
    let result = try JSONSerialization.jsonObject(with: response) as? [String: Any]
    // Le serveur renvoie le calendrier visé : pour une feuille liée au sien, l'écran garde son choix (#368).
    if calendar == nil, let id = result?["calendar_id"] as? String { selected = UUID(uuidString: id) }
    if action == "shopping_generate" {
      // L'intention est gardée tant que la liste n'est pas sur l'appareil : un nouvel essai rend la même liste.
      guard let value = result?["list_id"] as? String, let id = UUID(uuidString: value), await prepareList(id) else {
        throw ListNotReady()
      }
    }
    defaults.removeObject(forKey: pendingKey)
    busy = false
    isBusyOurs = false
    confirmed(result)
    await load()
    if offline, !wasPurged(since: marker) { confirmed(result) }
    if action == "invite", result?["sent"] as? Bool == false {
      error = "Invitation enregistrée dans l’app, mais l’e-mail n’a pas pu être envoyé."
    }
    return result
  }

  /// Enregistre une recette lue sur une photo (#423). Après un échec, les menus sont relus : si seule la réponse s'est
  /// perdue, la recette apparaît, et un nouvel essai la retrouve sans la dupliquer.
  func importFavorite(_ recipe: RecipePhotoResult) async -> RecipeImportOutcome {
    guard let owner = account else { return .failed }
    let entry = recipe.entry
    do {
      let result = try await request("favorite_import", recipe.payload) { confirmed in
        guard account == owner, let raw = confirmed?["favorite_id"] as? String, let id = UUID(uuidString: raw) else {
          return
        }
        snapshot.addFavorite(id, from: entry)
        cacheSnapshot()
      }
      guard account == owner, let raw = result?["favorite_id"] as? String, let id = UUID(uuidString: raw) else {
        return .refused
      }
      return .saved(id)
    } catch {
      await load()
      if error as? RemoteError == .constraint(code: MenuFavorite.limitCode) { return .limitReached }
      return error is URLError || error as? RemoteError == .network ? .failed : .refused
    }
  }

  /// Ajoute la recette du plat aux favoris, ou retire son favori (#235). Le cœur affiché suit la réponse du serveur,
  /// puis l'instantané relu. Si l'opération n'a pas abouti, l'instantané est relu aussi, pour qu'un nouvel essai parte
  /// de la révision et du cœur du serveur (plat modifié entre-temps par un proche ou un agent).
  @discardableResult func toggleFavorite(_ entry: MenuEntry) async -> RecipeFavoriteOutcome {
    let removed = entry.favoriteId
    let owner = account
    do {
      _ = try await request(
        removed == nil ? "favorite_add" : "favorite_remove",
        removed.map { ["favorite_id": $0.uuidString] }
          ?? ["entry_id": entry.id.uuidString, "expected_revision": entry.currentRevision]
      ) { result in
        guard account == owner else { return }
        if let removed {
          snapshot.removeFavorite(removed)
          RecipePhotoStore.remove(removed)
          // Remis en favori ailleurs, le plat comptera comme un nouveau favori : son rappel sera retiré.
          knownFavorites.formIntersection(snapshot.entries.filter { $0.favoriteId != nil }.map(\.id))
        } else if let id = (result?["favorite_id"] as? String).flatMap(UUID.init(uuidString:)) {
          snapshot.addFavorite(id, from: entry)
        }
        cacheSnapshot()
      }
    } catch {
      await load()
      if removed != nil { return .removeFailed }
      return error as? RemoteError == .constraint(code: MenuFavorite.limitCode) ? .limitReached : .addFailed
    }
    // Plat ajouté : le rappel après la recette (#235) n'a plus lieu d'être.
    if removed == nil { RecipeFavoriteReminders.cancel(entryId: entry.id) }
    AccessibilityNotification.Announcement(removed == nil ? "Ajoutée aux favoris" : "Retirée des favoris").post()
    return .done
  }

  // MARK: - Signaler et bloquer (#173)

  /// Propriétaire du calendrier choisi, à bloquer ; `nil` si c'est moi, ou s'il n'est pas connu (cache antérieur).
  var calendarOwner: ModerationRequest.Person? {
    guard let calendar, calendar.role != "owner", let ownerId = calendar.ownerId, ownerId != account else { return nil }
    return ModerationRequest.Person(
      userId: ownerId, name: ownerNames[calendar.id] ?? ModerationRequest.Person.unnamedMember)
  }

  /// Lit le prénom du propriétaire du calendrier choisi. Sans réponse, le menu dit « Un autre membre ».
  func loadCalendarOwner() async {
    guard let gateway, calendarOwner != nil, let id = selected, ownerNames[id] == nil else { return }
    let reader = account
    guard let arguments = try? JSONSerialization.data(withJSONObject: ["calendar_id": id.uuidString]),
      let data = try? await gateway.menusRequest(action: "sharing", arguments: arguments),
      let result = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
      account == reader, let name = result["owner_name"] as? String
    else { return }
    ownerNames[id] = name
  }

  /// Réponse à afficher ; `targetLeft` : invitation, calendrier ou membre à retirer de l'écran.
  struct ModerationReply: Equatable {
    let message: String
    var targetLeft = false
  }

  /// Signale ou bloque. Ce qui part quitte l'écran et le cache aussitôt ; la réponse n'attend pas la relecture des
  /// menus (`rereading`), qui peut être longue ou échouer.
  func moderate(_ request: ModerationRequest, _ choice: ModerationChoice, center: SharingCenter) async
    -> ModerationReply
  {
    let left =
      request.kind == .calendar ? snapshot.calendars.first { $0.id == request.targetId }?.name : nil
    let reader = account
    let marker = purgeMarker()
    let outcome = await center.perform(request, choice: choice)
    // Compte quitté entre-temps : l'instantané n'est plus celui de la demande, et rien n'est réécrit.
    let isSameAccount = account == reader && !wasPurged(since: marker)
    switch outcome {
    case .failed(let message):
      return ModerationReply(message: message)
    case .done(blocked: false):
      return ModerationReply(message: ModerationTexts.reported)
    case .gone:
      if isSameAccount { forget { $0.removeModerated(request) } }
      reread()
      return ModerationReply(message: ModerationTexts.goneError, targetLeft: true)
    case .done(blocked: true):
      if isSameAccount {
        forget {
          if let userId = request.person?.userId { $0.removeOwner(userId) }
          $0.removeModerated(request)
        }
      }
      reread()
      let name = request.person?.name ?? ""
      let message =
        choice == .block
        ? ModerationTexts.blocked(name, leftList: left) : ModerationTexts.reportedAndBlocked(name, leftList: left)
      return ModerationReply(message: message, targetLeft: true)
    }
  }

  private func reread() { rereading = Task { await load() } }

  /// Retire de l'écran et du cache, sans attendre la relecture.
  private func forget(_ change: (inout MenuSnapshot) -> Void) {
    removals += 1
    change(&snapshot)
    if !snapshot.calendars.contains(where: { $0.id == selected }) { selected = snapshot.calendars.first?.id }
    cacheSnapshot()
  }

  /// Garde pour une relance hors connexion l'instantané corrigé sur l'appareil.
  private func cacheSnapshot() {
    guard let account, let data = try? JSONEncoder().encode(snapshot) else { return }
    defaults.set(data, forKey: "menus.cache.\(account)")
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
