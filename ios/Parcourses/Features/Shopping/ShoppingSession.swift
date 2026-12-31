import Domain
import Foundation
import Observation
import SortEngine

/// Ce que l'app sait du trajet dans ce magasin (#6).
enum RouteKnowledge: Equatable {
  /// Pas de magasin choisi.
  case noStore
  /// Aucun instantané : ordre générique.
  case unknown
  /// Graphe trop peu fiable : ordre générique. Confiance en pourcentage.
  case learning(Int)
  case learned(Int)
}

/// Une ligne du mode courses.
struct ShoppingRow: Identifiable, Equatable {
  let id: UUID
  let label: String
  let quantity: String?
  let isChecked: Bool
  /// Rayon effectif (bio compris si le magasin en a un) : celui de la section en ordre générique.
  var aisleId = ""
  /// Liste partagée (#87) : initiale et prénom d'un autre membre qui a modifié l'article en dernier (coché, souvent).
  var authorMark: String?
  var authorName: String?

  var accessibilityLabel: String {
    [label, quantity].compactMap(\.self).joined(separator: ", ")
  }
}

/// Un rayon du mode courses : titre et articles, dans l'ordre affiché.
struct ShoppingSection: Identifiable, Equatable {
  let aisleId: String
  let title: String
  let rows: [ShoppingRow]
  /// Identité stable : le rayon, suivi de « #n » pour sa n-ième reprise sur le trajet appris (un trajet peut repasser
  /// par un rayon).
  let id: String

  init(aisleId: String, title: String, rows: [ShoppingRow], occurrence: Int = 0) {
    self.aisleId = aisleId
    self.title = title
    self.rows = rows
    id = occurrence == 0 ? aisleId : "\(aisleId)#\(occurrence)"
  }
  /// Articles encore à prendre : une ligne juste cochée reste dans sa section sans compter.
  var remainingCount: Int { rows.filter { !$0.isChecked }.count }

  var accessibilityLabel: String {
    remainingCount == 1 ? "\(title), 1 article" : "\(title), \(remainingCount) articles"
  }
}

/// Dernière action, annulable 4 s.
struct ShoppingUndo: Equatable {
  enum Kind: Equatable {
    case check
    case notFound
  }

  let kind: Kind
  let itemId: UUID
  let label: String
  /// Coche locale à retirer ; `nil` sans visite.
  let checkId: UUID?
  /// Place de la ligne avant l'action.
  let index: Int

  var message: String {
    switch kind {
    case .check: "\(label) coché"
    case .notFound: "\(label) introuvable"
    }
  }
}

/// Résumé de fin de visite.
struct ShoppingSummary: Equatable {
  let checkedCount: Int
  let minutes: Int
  let storeName: String?
  let knowledge: RouteKnowledge
}

/// Mode courses (#9 §6.3) : ordre affiché, coches, introuvables, ajouts, annulation et fin.
/// Tout s'écrit d'abord en local : ni le réseau ni la session ne sont jamais attendus pour cocher.
@Observable
final class ShoppingSession: Identifiable {
  /// Sans coche depuis ce délai, la visite se termine au retour au premier plan (#9 §5.5).
  static let expiry: TimeInterval = 45 * 60

  nonisolated let id = UUID()
  private(set) var name = ""
  private(set) var storeName: String?
  /// À acheter, dans l'ordre affiché. Une ligne juste cochée y reste le temps du délai d'inactivité.
  private(set) var toBuy: [ShoppingRow] = []
  private(set) var basket: [ShoppingRow] = []
  private(set) var notFound: [ShoppingRow] = []
  private(set) var knowledge = RouteKnowledge.noStore
  private(set) var undo: ShoppingUndo?
  /// Articles tout juste ajoutés ou mis à jour (un au clavier, plusieurs à la voix), à repérer pendant 300 ms.
  private(set) var highlightedItemIds: Set<UUID> = []
  /// Le seul article mis en évidence, s'il n'y en a qu'un.
  var highlightedItemId: UUID? { highlightedItemIds.count == 1 ? highlightedItemIds.first : nil }
  /// Visite terminée d'office après 45 min : il ne reste qu'à décider des articles restants.
  private(set) var expired = false
  private(set) var summary: ShoppingSummary?
  private(set) var visitId: UUID?
  private(set) var mode = SortOutput.Mode.fallback
  /// Pourquoi les courses s'arrêtent d'office (#87 §1.5) : « Terminer » seulement.
  enum AccessEnd: Equatable {
    /// La liste a quitté l'appareil (retrait, liste supprimée).
    case removed
    /// Mon rôle est passé lecteur : ni coche ni visite (Q5). `ownerName` : prénom du propriétaire, s'il est connu.
    case readOnly(ownerName: String?)
  }

  /// Accès perdu ou rôle abaissé pendant les courses : « Terminer » seulement.
  private(set) var accessEnd: AccessEnd?
  var accessLost: Bool { accessEnd != nil }
  private var categoryLabels: [String: String] = [:]
  var input = ""
  var errorMessage: String?
  /// Recettes des articles (#181) : le cache de l'appareil, puis la réponse du serveur. `nil` : jamais chargées ici.
  private(set) var listRecipes: ListRecipes?
  /// Le cache des menus rattache la liste à un lot : sans recettes en cache, le menu le dit (« indisponibles »).
  private(set) var listFromBatch = false

  private(set) var listId: UUID
  private var remapObserver: IdentifierRemapObserver?
  private let storeId: UUID?
  private let lists: any ListRepository
  private let visits: any VisitRepository
  private let stores: any StoreRepository
  private let categoryRepository: any CategoryRepository
  private let analyzer: EntryAnalyzer
  private let cache: GraphSnapshotCache
  private let now: () -> Date
  private let settleDelay: Duration
  private let undoDelay: Duration
  private let highlightDelay: Duration
  private let preloadTimeout: Duration
  private let sendMargin: Duration
  private let activity: (any ShoppingActivityControlling)?
  /// Mon compte : une coche d'un autre membre se reconnaît à son auteur (`updatedBy`).
  private let accountId: () -> UUID?
  private let recipes: ListRecipesStore?
  private var recipesTask: Task<Void, Never>?
  private var activityState: ShoppingActivityAttributes.ContentState?
  private var activityLastActivity: Date?
  private var isActivityStarted = false
  private var isActivityEnded = false
  /// Les attributs de l'activité sont immuables : rien ne part avant que la visite soit connue (ni expirée).
  private(set) var isActivityReady = false
  /// Liste lue et visite ouverte ou reprise : « Terminer » n'agit qu'après (#54). Avant, une fin fermerait une
  /// visite que la préparation ouvrirait ensuite.
  private(set) var isPrepared = false

  private var storeOrganicAisle = false
  private var sortCategories: [SortCategory] = []
  private var current: LoadedSnapshot?
  /// Graphe et distances de `current`, gardés d'un tri à l'autre de la visite (#30).
  @ObservationIgnored private var prepared: PreparedStore?
  /// Arrivé pendant la visite : s'applique à la coche suivante, jamais spontanément (#9 §5.4).
  private var pendingSnapshot: LoadedSnapshot?
  /// Même règle pour le rayon bio venu du serveur : la liste ne bouge pas d'elle-même.
  private var pendingOrganicAisle: Bool?
  /// Lignes cochées qui restent à leur place jusqu'au prochain tri (600 ms).
  private var settlingIds: Set<UUID> = []
  private var startedAt = Date.distantPast
  /// Fin réelle d'une visite expirée : le temps passé ailleurs ne compte pas dans le résumé.
  private var expiredAt: Date?
  private var isScrolling = false
  private var isEditing = false
  private var hasUnsettledChange = false
  private var settleTask: Task<Void, Never>?
  private var undoTask: Task<Void, Never>?
  private var highlightTask: Task<Void, Never>?
  private var refreshTask: Task<Void, Never>?
  private var refreshFinished = false
  private var refreshWaiter: CheckedContinuation<Void, Never>?
  /// Écarte le résultat d'un tri devenu périmé pendant son calcul.
  private var generation = 0

  init(
    listId: UUID, storeId: UUID?, lists: any ListRepository, visits: any VisitRepository,
    stores: any StoreRepository, categories: any CategoryRepository, analyzer: EntryAnalyzer,
    cache: GraphSnapshotCache, now: @escaping () -> Date = { .now }, settleDelay: Duration = .milliseconds(600),
    undoDelay: Duration = .seconds(4), highlightDelay: Duration = .milliseconds(300),
    preloadTimeout: Duration = .seconds(3), sendMargin: Duration = .seconds(1),
    activity: (any ShoppingActivityControlling)? = nil, accountId: @escaping () -> UUID? = { nil },
    recipes: ListRecipesStore? = nil
  ) {
    self.recipes = recipes
    self.activity = activity
    self.accountId = accountId
    self.listId = listId
    self.storeId = storeId
    self.lists = lists
    self.visits = visits
    self.stores = stores
    categoryRepository = categories
    self.analyzer = analyzer
    self.cache = cache
    self.now = now
    self.settleDelay = settleDelay
    self.undoDelay = undoDelay
    self.highlightDelay = highlightDelay
    self.preloadTimeout = preloadTimeout
    self.sendMargin = sendMargin
    remapObserver = IdentifierRemapObserver { [weak self] in self?.apply($0) }
  }

  /// Les données ont changé d'identifiants (perte de session) : la visite continue, tout le reste suit.
  /// Un tri déjà lancé porte les anciens identifiants : il est écarté.
  func apply(_ remap: IdentifierRemap) {
    listId = remap[listId]
    let previousVisitId = visitId
    visitId = visitId.map { remap[$0] }
    if visitId != previousVisitId {
      if let previousVisitId, let visitId { activity?.rekeyed(from: previousVisitId, to: visitId) }
      // Les attributs d'une Live Activity sont immuables : elle garde l'ancienne visite, et « Cocher le suivant »
      // n'y trouverait plus rien. Une activité neuve, à la nouvelle visite, la remplace à la publication suivante.
      isActivityStarted = false
      activityState = nil
    }
    settlingIds = Set(settlingIds.map { remap[$0] })
    highlightedItemIds = Set(highlightedItemIds.map { remap[$0] })
    undo = undo.map {
      ShoppingUndo(
        kind: $0.kind, itemId: remap[$0.itemId], label: $0.label, checkId: $0.checkId.map { remap[$0] }, index: $0.index
      )
    }
    let remapped: ([ShoppingRow]) -> [ShoppingRow] = { rows in
      rows.map {
        ShoppingRow(
          id: remap[$0.id], label: $0.label, quantity: $0.quantity, isChecked: $0.isChecked, aisleId: $0.aisleId)
      }
    }
    toBuy = remapped(toBuy)
    basket = remapped(basket)
    notFound = remapped(notFound)
    generation += 1
    if hasUnsettledChange { scheduleSettle() }
    publishActivity()
    // Recettes rattachées aux anciens identifiants : jetées pour tous les comptes. Les articles sont neufs côté serveur,
    // sans lien de recette : plus de recette pour cette visite (même règle qu'Android).
    if let recipes {
      recipesTask?.cancel()
      recipes.purgeAll()
      listRecipes = nil
      listFromBatch = false
    }
  }

  // MARK: - Ouverture

  /// Nouvelle visite, ou reprise de celle encore active pour cette liste et ce magasin. Elle ne reste qu'en local
  /// jusqu'à la première coche.
  func start() async {
    startedAt = now()
    await prepare()
    // Rôle relu après la préparation (jusqu'à 3 s) : passé lecteur pendant le choix du magasin, aucune visite ne
    // s'ouvre (Q5).
    guard allowsShopping() else {
      isPrepared = true
      return
    }
    guard let storeId else {
      isPrepared = true
      isActivityReady = true
      publishActivity()
      return
    }
    var isNewVisit = false
    perform {
      let previous = try visits.openVisit()?.id
      // `listWasSorted` : le mode du début de visite, celui que la personne a réellement suivi (#9 §6.3).
      // Une visite restée 45 min sans coche n'est pas reprise : close à sa dernière coche, une neuve commence.
      let visit = try visits.startVisit(
        storeId: storeId, listId: listId, listWasSorted: mode == .learned, at: startedAt, staleAfter: Self.expiry)
      visitId = visit.id
      startedAt = visit.startedAt
      isNewVisit = visit.id != previous
    }
    // Une visite neuve commence sans introuvable (`startVisit` les remet à acheter) : la liste lue plus haut en
    // montrait peut-être encore, laissés par une visite close sans décision.
    if isNewVisit && !notFound.isEmpty { await sortNow(previous: nil) }
    isPrepared = true
    isActivityReady = true
    publishActivity()
  }

  /// Reprise au lancement. La visite peut avoir expiré pendant que l'app était fermée.
  func resume(visit: Visit) async {
    startedAt = visit.startedAt
    visitId = visit.id
    await prepare()
    // Avant `foregrounded()` : une visite expirée sans article restant s'y termine d'elle-même.
    isPrepared = true
    // Rôle relu après la préparation : passé lecteur entre-temps, « Terminer » seulement, la visite se clôt avec les
    // coches déjà faites.
    guard allowsShopping() else { return }
    foregrounded()
    isActivityReady = true
    publishActivity()
  }

  private func prepare() async {
    loadRecipes()
    perform {
      name = try lists.list(id: listId)?.name ?? ""
      let categories = try categoryRepository.categories()
      sortCategories = categories.map { SortCategory(id: $0.id, rank: Int64($0.rank)) }
      categoryLabels = Dictionary(categories.map { ($0.id, $0.label) }, uniquingKeysWith: { first, _ in first })
      if let storeId, let store = try stores.store(id: storeId) {
        storeName = store.name
        storeOrganicAisle = store.organicAisle
      }
    }
    if let storeId {
      current = cache.cached(storeId: storeId)
      await preloadSnapshot(storeId: storeId)
    }
    refreshKnowledge()
    reloadRows()
    await sortNow(previous: nil)
  }

  // MARK: - Recettes (#181)

  /// Cache de l'appareil tout de suite, serveur en tâche de fond : la préparation ne l'attend pas.
  private func loadRecipes() {
    guard let recipes else { return }
    listRecipes = recipes.load(listId: listId)
    // « Recettes indisponibles » seulement après l'échec du rafraîchissement : pendant la première lecture en ligne,
    // l'entrée dirait « hors connexion » à tort (même règle qu'Android).
    listFromBatch = false
    refreshRecipes()
  }

  private func refreshRecipes() {
    guard let recipes else { return }
    recipesTask?.cancel()
    recipesTask = Task { [weak self] in
      guard let listId = self?.listId else { return }
      let outcome = await recipes.refresh(listId: listId)
      guard let self, !Task.isCancelled, listId == self.listId else { return }
      switch outcome {
      case .updated: listRecipes = recipes.load(listId: listId)
      case .denied: listRecipes = nil
      case .failed: listFromBatch = recipes.listFromBatch(listId: listId)
      }
    }
  }

  /// Attend la fin du rafraîchissement des recettes (tests).
  func recipesRefreshed() async { await recipesTask?.value }

  /// Menu d'appui long d'une ligne.
  func rowMenu(for row: ShoppingRow, status: RowStatus) -> RowMenu {
    ListRecipesDecisions.rowMenu(
      status: status, listRecipes: listRecipes, itemId: row.id, listFromBatch: listFromBatch)
  }

  /// Contenu de la feuille de recette, `nil` quand elle doit se fermer.
  func recipeSheet(_ target: RecipeSheetTarget) -> RecipeSheet? {
    ListRecipesDecisions.recipeSheet(listRecipes: listRecipes, itemId: target.itemId, entryId: target.entryId)
  }

  /// La liste a des recettes : l'astuce de l'appui long peut s'afficher.
  var hasRecipes: Bool { !(listRecipes?.uses.isEmpty ?? true) }

  /// Attend le serveur au plus `preloadTimeout`. Au-delà, la réponse attend la première coche dans `pendingSnapshot`.
  private func preloadSnapshot(storeId: UUID) async {
    let cache = cache
    let stores = stores
    refreshTask = Task {
      // Le cache peut dater : un magasin d'avant la migration V2 y est toujours « sans rayon bio ».
      if let gateway = cache.gateway, let organic = try? await gateway.storeOrganicAisle(id: storeId) {
        try? stores.updateOrganicAisle(id: storeId, organicAisle: organic)
        pendingOrganicAisle = organic
      }
      pendingSnapshot = try? await cache.refresh(storeId: storeId)
      refreshFinished = true
      resumeRefreshWaiter()
    }
    if !refreshFinished {
      await withCheckedContinuation { continuation in
        refreshWaiter = continuation
        Task { [preloadTimeout] in
          try? await Task.sleep(for: preloadTimeout)
          resumeRefreshWaiter()
        }
      }
    }
    adoptPendingSnapshot()
  }

  private func resumeRefreshWaiter() {
    refreshWaiter?.resume()
    refreshWaiter = nil
  }

  private func adoptPendingSnapshot() {
    if let pendingOrganicAisle {
      storeOrganicAisle = pendingOrganicAisle
      self.pendingOrganicAisle = nil
    }
    guard let pendingSnapshot else { return }
    current = pendingSnapshot
    self.pendingSnapshot = nil
    refreshKnowledge()
  }

  private func refreshKnowledge() {
    guard storeId != nil else {
      knowledge = .noStore
      return
    }
    guard let current, current.snapshot.confidenceQ > 0 else {
      knowledge = .unknown
      return
    }
    let percent = Int(current.snapshot.confidenceQ / 10)
    knowledge =
      current.snapshot.confidenceQ >= current.params.confThresholdQ ? .learned(percent) : .learning(percent)
  }

  // MARK: - Rayons

  /// Ordre non appris (aucun instantané, graphe en apprentissage, repli) : les articles sont regroupés par rayon,
  /// dans l'ordre des rangs. En mode appris, l'ordre du tri est gardé et les rayons se lisent le long du trajet
  /// (`routeSections`).
  var groupsByAisle: Bool { mode != .learned }

  /// Rayons dans l'ordre des rangs de catégories, articles dans l'ordre affiché. Une ligne juste cochée reste dans
  /// son rayon jusqu'au tri suivant, comme dans `toBuy`.
  var sections: [ShoppingSection] {
    let indices = Dictionary(
      sortCategories.sorted { ($0.rank, $0.id) < ($1.rank, $1.id) }.enumerated().map { ($1.id, $0) },
      uniquingKeysWith: { first, _ in first })
    let fallback = indices["other"] ?? max(0, sortCategories.count - 1)
    let grouped = Dictionary(grouping: toBuy, by: \.aisleId)
    return grouped.keys.sorted { (indices[$0] ?? fallback, $0) < (indices[$1] ?? fallback, $1) }.map { aisle in
      ShoppingSection(aisleId: aisle, title: categoryLabels[aisle] ?? aisle, rows: grouped[aisle] ?? [])
    }
  }

  /// Rayons dans l'ordre du trajet appris : chaque suite d'articles consécutifs du même rayon forme un rayon, sans
  /// rien déplacer (B3, #6). Le tri garde la main sur l'ordre ; le ticket ne fait que poser les rayons sur le fil.
  var routeSections: [ShoppingSection] {
    Self.runs(of: toBuy, titles: categoryLabels)
  }

  /// Rayons affichés : par rang hors ordre appris, le long du trajet en ordre appris.
  var displayedSections: [ShoppingSection] {
    groupsByAisle ? sections : routeSections
  }

  /// Suites d'articles consécutifs du même rayon, dans l'ordre donné.
  static func runs(of rows: [ShoppingRow], titles: [String: String]) -> [ShoppingSection] {
    var result: [ShoppingSection] = []
    var occurrences: [String: Int] = [:]
    var start = rows.startIndex
    while start < rows.endIndex {
      let aisle = rows[start].aisleId
      let end = rows[start...].firstIndex { $0.aisleId != aisle } ?? rows.endIndex
      let occurrence = occurrences[aisle, default: 0]
      occurrences[aisle] = occurrence + 1
      result.append(
        ShoppingSection(
          aisleId: aisle, title: titles[aisle] ?? aisle, rows: Array(rows[start..<end]), occurrence: occurrence))
      start = end
    }
    return result
  }

  // MARK: - Actions

  func toggle(_ row: ShoppingRow) {
    if row.isChecked { uncheck(row) } else { check(row) }
  }

  private func check(_ row: ShoppingRow) {
    guard let item = item(row.id), let index = toBuy.firstIndex(where: { $0.id == row.id }) else { return }
    // Double événement (double appui, balayage puis appui), ou coché entre-temps par « Cocher le suivant » de la
    // Live Activity : un article déjà coché ne l'est pas deux fois, l'écran se met à jour sans erreur.
    guard item.checkedAt == nil else {
      checkedElsewhere()
      return
    }
    let date = now()
    var checkId: UUID?
    var alreadyChecked = false
    let succeeded = perform {
      if let visitId {
        do {
          checkId =
            try visits.checkItem(
              visitId: visitId, itemId: row.id, subject: Self.subject(of: item, analyzer: analyzer), checkedAt: date,
              // Marge : l'envoi ne doit pas partir pendant que la bannière « Annuler » est encore affichée.
              sendAfter: Self.sendDelay(undoDelay: undoDelay, sendMargin: sendMargin)
            ).id
        } catch RepositoryError.alreadyChecked(_) {
          alreadyChecked = true
        }
      } else {
        try lists.setChecked(itemId: row.id, checkedAt: date, at: date)
      }
    }
    if alreadyChecked { checkedElsewhere() }
    guard succeeded, !alreadyChecked else { return }
    // La ligne reste à sa place jusqu'au prochain tri : elle ne bouge jamais sous le doigt.
    settlingIds.insert(row.id)
    toBuy[index] = ShoppingRow(
      id: row.id, label: row.label, quantity: row.quantity, isChecked: true, aisleId: row.aisleId)
    adoptPendingSnapshot()
    offerUndo(ShoppingUndo(kind: .check, itemId: row.id, label: row.label, checkId: checkId, index: index))
    scheduleSettle()
    publishActivity()
  }

  /// Retenue d'envoi d'une coche : la durée de « Annuler » et sa marge. « Cocher le suivant » de la Live Activity
  /// garde la même, comme Android.
  static func sendDelay(undoDelay: Duration = .seconds(4), sendMargin: Duration = .seconds(1)) -> TimeInterval {
    (undoDelay + sendMargin).timeInterval
  }

  /// L'article a été coché ailleurs (Live Activity, ou double événement) : la ligne rejoint le panier, sans erreur
  /// ni « Annuler ».
  func checkedElsewhere() {
    guard summary == nil, !expired else { return }
    // Comme une coche à l'écran : un instantané arrivé pendant la visite s'applique maintenant.
    adoptPendingSnapshot()
    reloadRows()
    scheduleSettle()
    publishActivity()
  }

  /// Ce que désigne la coche : le produit, sinon la catégorie du classifieur, jamais le rayon bio (#28).
  static func subject(of item: ListItem, analyzer: EntryAnalyzer) -> CheckSubject {
    if let productId = item.productId { return .product(productId) }
    if item.categoryId == organicCategoryId { return .category(analyzer.classify(label: item.label).categoryId) }
    return .category(item.categoryId)
  }

  /// Nouvel appui sur une ligne cochée. Une coche déjà partie reste au serveur, qui ne retient que la première
  /// de chaque produit : seule la liste change alors.
  private func uncheck(_ row: ShoppingRow) {
    let date = now()
    let succeeded = perform {
      if let visitId {
        let check = try visits.checks(visitId: visitId).last { $0.itemId == row.id }
        try visits.uncheckItem(itemId: row.id, checkId: check?.id, at: date)
      } else {
        try lists.setChecked(itemId: row.id, checkedAt: nil, at: date)
      }
    }
    guard succeeded else { return }
    settlingIds.remove(row.id)
    if undo?.itemId == row.id { clearUndo() }
    reloadRows()
    scheduleSettle()
    publishActivity()
  }

  func markNotFound(_ row: ShoppingRow) {
    let index = toBuy.firstIndex { $0.id == row.id } ?? 0
    let date = now()
    guard perform({ try lists.setNotFound(itemId: row.id, notFoundAt: date, at: date) }) else { return }
    reloadRows()
    offerUndo(ShoppingUndo(kind: .notFound, itemId: row.id, label: row.label, checkId: nil, index: index))
    scheduleSettle()
    publishActivity()
  }

  /// Remet un article introuvable dans ce qu'il reste à acheter.
  func restore(_ row: ShoppingRow) {
    let date = now()
    guard perform({ try lists.setNotFound(itemId: row.id, notFoundAt: nil, at: date) }) else { return }
    reloadRows()
    scheduleSettle()
    publishActivity()
  }

  /// Panneau de l'article (#110) : libellé et quantité. Un libellé reclassé change de rayon au tri suivant. La
  /// modification porte sur la liste, pas sur la visite : elle s'écrit même si les courses ont expiré entre-temps.
  func save(_ edit: ItemEdit, for itemId: UUID) {
    let date = now()
    guard perform({ try lists.apply(edit, to: itemId, analyzer: analyzer, at: date) }) else { return }
    guard summary == nil, !expired else { return }
    reloadRows()
    scheduleSettle()
    publishActivity()
  }

  /// Ajout en route : l'article prend sa place estimée sans déplacer les autres, le temps de la saisie. Une saisie
  /// avec quantité sur un article non coché de même nom et de même unité, ou sans quantité, met à jour sa quantité
  /// (#110, #166, vecteur `quantity/005`) : il est mis en évidence à sa place.
  func submit() async {
    let entry = analyzer.analyze(input)
    guard !entry.label.isEmpty else { return }
    let items = (try? lists.items(listId: listId)) ?? []
    let mergeId = ItemQuantity.entryMergeTarget(
      label: entry.label, quantity: entry.quantity, items: items.map(\.mergeCandidate),
      normalizer: analyzer.normalizer)
    if let mergeId, let target = items.first(where: { $0.id == mergeId }) {
      let succeeded = perform {
        try lists.updateItem(
          itemId: target.id, label: target.label, normalizedName: target.normalizedName,
          categoryId: target.categoryId, quantity: entry.quantity, at: now())
      }
      guard succeeded else { return }
      input = ""
      reloadRows()
      highlight(target.id)
      publishActivity()
      return
    }
    var added: UUID?
    let succeeded = perform {
      added =
        try lists.addItem(
          listId: listId, label: entry.label, normalizedName: entry.normalizedName, quantity: entry.quantity,
          productId: nil, categoryId: entry.categoryId, at: now()
        ).id
    }
    guard succeeded, let added else { return }
    input = ""
    // Lignes juste cochées comprises : elles gardent leur place.
    let previous = toBuy.map(\.id)
    reloadRows()
    let estimated = await computeOrder(previous: previous)
    let predecessors = Set(estimated.prefix { $0 != added })
    var order = previous
    order.insert(added, at: (order.lastIndex { predecessors.contains($0) } ?? -1) + 1)
    arrange(order)
    highlight(added)
    publishActivity()
  }

  /// Articles dictés et relus (#166, §6.2), même effet que le clavier pour chacun : place estimée sans déplacer les
  /// autres, mise en évidence, Live Activity. Les saisies d'une même phrase ne fusionnent jamais entre elles, et un
  /// article présent avant la phrase ne sert de cible qu'une fois (`ItemQuantity.entryMergeTargets`). La saisie en
  /// cours au clavier n'est pas touchée. Rend le nombre d'articles écrits.
  @discardableResult func submit(entries: [AnalyzedEntry]) async -> Int {
    guard !entries.isEmpty, !accessLost, summary == nil, !expired else { return 0 }
    let items = (try? lists.items(listId: listId)) ?? []
    let targets = ItemQuantity.entryMergeTargets(
      entries: entries.map { ($0.label, $0.quantity) }, items: items.map(\.mergeCandidate),
      normalizer: analyzer.normalizer)
    let date = now()
    var updated: [UUID] = []
    var added: [UUID] = []
    for (entry, targetId) in zip(entries, targets) {
      if let targetId, let target = items.first(where: { $0.id == targetId }) {
        let succeeded = perform {
          try lists.updateItem(
            itemId: target.id, label: target.label, normalizedName: target.normalizedName,
            categoryId: target.categoryId, quantity: entry.quantity, at: date)
        }
        if succeeded { updated.append(target.id) }
      } else {
        var id: UUID?
        perform {
          id =
            try lists.addItem(
              listId: listId, label: entry.label, normalizedName: entry.normalizedName, quantity: entry.quantity,
              productId: nil, categoryId: entry.categoryId, at: date
            ).id
        }
        if let id { added.append(id) }
      }
    }
    guard !(updated.isEmpty && added.isEmpty) else { return 0 }
    // Lignes juste cochées comprises : elles gardent leur place. Chaque ajout se place derrière ses prédécesseurs dans
    // l'ordre estimé, ceux de la liste comme ceux de la même phrase.
    let previous = toBuy.map(\.id)
    reloadRows()
    if !added.isEmpty {
      let estimated = await computeOrder(previous: previous)
      var order = previous
      for id in estimated where added.contains(id) {
        let predecessors = Set(estimated.prefix { $0 != id })
        order.insert(id, at: (order.lastIndex { predecessors.contains($0) } ?? -1) + 1)
      }
      arrange(order)
    }
    highlight(Set(updated + added))
    publishActivity()
    return updated.count + added.count
  }

  /// Analyseur de saisie, pour la dictée (#166).
  var entryAnalyzer: EntryAnalyzer { analyzer }

  /// Libellés que la dictée ne coupe jamais sur « et » (#166, §6.1 règle 2) : articles de la liste et historique.
  var knownLabels: [String] {
    let current = (try? lists.items(listId: listId)) ?? []
    let history = (try? lists.itemHistory()) ?? []
    var seen = Set<String>()
    return (current + history).map(\.label).filter { seen.insert($0).inserted }
  }

  func performUndo() {
    guard let undo else { return }
    clearUndo()
    let date = now()
    let succeeded = perform {
      switch undo.kind {
      case .check:
        if undo.checkId != nil {
          try visits.uncheckItem(itemId: undo.itemId, checkId: undo.checkId, at: date)
        } else {
          try lists.setChecked(itemId: undo.itemId, checkedAt: nil, at: date)
        }
      case .notFound:
        try lists.setNotFound(itemId: undo.itemId, notFoundAt: nil, at: date)
      }
    }
    guard succeeded else { return }
    settlingIds.remove(undo.itemId)
    // La ligne reprend sa place : l'annulation n'est pas un nouveau trajet.
    var order = toBuy.map(\.id).filter { $0 != undo.itemId }
    order.insert(undo.itemId, at: min(undo.index, order.count))
    reloadRows()
    arrange(order)
    // Le tri attendu par une autre coche reste dû ; s'il n'y en a pas, l'annulation ne déclenche aucun trajet.
    if settlingIds.isEmpty {
      settleTask?.cancel()
      generation += 1
      hasUnsettledChange = false
    } else {
      scheduleSettle()
    }
    publishActivity()
  }

  // MARK: - Tri

  func setScrolling(_ value: Bool) {
    isScrolling = value
    interactionChanged()
  }

  func setEditing(_ value: Bool) {
    isEditing = value
    interactionChanged()
  }

  /// Une interaction suspend un tri en attente ; le délai repart de zéro à sa fin.
  private func interactionChanged() {
    if hasUnsettledChange { scheduleSettle() }
  }

  /// Rien ne bouge pendant un défilement ou une saisie : le tri attend 600 ms d'inactivité (#6).
  private func scheduleSettle() {
    hasUnsettledChange = true
    settleTask?.cancel()
    settleTask = nil
    // Un tri déjà lancé ne connaît pas ce changement : son résultat est écarté.
    generation += 1
    // Un clavier resté ouvert sans texte ne doit pas figer la liste : seule une saisie en cours suspend le tri.
    guard !isScrolling, !(isEditing && !input.isEmpty) else { return }
    settleTask = Task { [settleDelay] in
      try? await Task.sleep(for: settleDelay)
      guard !Task.isCancelled else { return }
      await sortNow(previous: toBuy.filter { !$0.isChecked }.map(\.id))
    }
  }

  /// Attend la fin du tri en cours : pour les tests.
  func waitUntilSettled() async {
    await settleTask?.value
  }

  private func sortNow(previous: [UUID]?) async {
    generation += 1
    let mine = generation
    let order = await computeOrder(previous: previous)
    guard mine == generation else { return }
    hasUnsettledChange = false
    settlingIds.removeAll()
    reloadRows()
    arrange(order)
    publishActivity()
  }

  /// Calcul hors du fil principal (#9 §3.3). Une entrée refusée laisse l'ordre actuel, sans jamais bloquer la coche.
  private func computeOrder(previous: [UUID]?) async -> [UUID] {
    let items = (try? remainingItems()) ?? []
    let input = sortInput(items: items, previous: previous)
    do {
      let before = prepared
      let (store, output) = try await Self.runSort(input, prepared: before)
      // Un tri plus récent a pu installer son magasin entre-temps : on ne le remplace pas.
      if prepared === before { prepared = store }
      mode = output.mode
      return output.order.compactMap(UUID.init(uuidString:))
    } catch {
      mode = .fallback
      return previous ?? items.map(\.id)
    }
  }

  /// Un nouvel instantané (ou de nouveaux paramètres) remplace le magasin préparé.
  @concurrent private nonisolated static func runSort(
    _ input: SortInput, prepared: PreparedStore?
  ) async throws -> (PreparedStore?, SortOutput) {
    var store = prepared.flatMap { $0.matches(input) ? $0 : nil }
    if store == nil, let snapshot = input.snapshot {
      store = try PreparedStore(snapshot: snapshot, params: input.params)
    }
    return (store, try sortItems(input, prepared: store))
  }

  /// Rayon effectif d'un article pour ce magasin (#28) : celui du tri et des titres de section.
  private func aisle(of item: ListItem) -> String {
    effectiveCategory(
      categoryId: item.categoryId, organic: analyzer.classify(label: item.label).organic,
      storeOrganicAisle: storeOrganicAisle)
  }

  private func sortInput(items: [ListItem], previous: [UUID]?) -> SortInput {
    SortInput(
      params: current?.params ?? .default, categories: sortCategories, snapshot: current?.snapshot,
      items: items.map { item in
        // Le rayon bio n'existe que pour le tri, et seulement si le magasin en a un (#28).
        SortItem(
          id: item.id.sortId, productId: item.productId?.sortId, categoryId: aisle(of: item),
          normalizedName: item.normalizedName)
      }, start: resolvedStart(), previousOrder: previous?.map(\.sortId))
  }

  /// Dernier article coché de cette visite ayant un produit, sinon l'entrée du magasin.
  private func resolvedStart() -> SortStart {
    let items = (try? lists.items(listId: listId)) ?? []
    let last =
      items
      .filter { $0.productId != nil && ($0.checkedAt ?? .distantPast) >= startedAt }
      .max { ($0.checkedAt ?? .distantPast) < ($1.checkedAt ?? .distantPast) }
    return last?.productId.map { .product($0.sortId) } ?? .entry
  }

  private func remainingItems() throws -> [ListItem] {
    try lists.items(listId: listId).filter { $0.checkedAt == nil && $0.notFoundAt == nil }
  }

  /// Applique un ordre aux lignes déjà lues. Ce qui n'y figure pas garde sa place relative, à la fin.
  private func arrange(_ order: [UUID]) {
    toBuy = Self.ordered(toBuy, by: order)
  }

  private static func ordered(_ rows: [ShoppingRow], by order: [UUID]) -> [ShoppingRow] {
    let rank = Dictionary(order.enumerated().map { ($1, $0) }, uniquingKeysWith: { first, _ in first })
    return rows.enumerated()
      .sorted { (rank[$0.element.id] ?? order.count + $0.offset) < (rank[$1.element.id] ?? order.count + $1.offset) }
      .map(\.element)
  }

  /// Relit la liste en gardant l'ordre affiché. Une ligne juste cochée ne passe au panier qu'au tri suivant.
  private func reloadRows() {
    let items = (try? lists.items(listId: listId)) ?? []
    let access = currentAccess()
    let rows = items.map {
      (
        item: $0,
        row: ShoppingRow(
          id: $0.id, label: $0.label, quantity: $0.quantity, isChecked: $0.checkedAt != nil, aisleId: aisle(of: $0),
          authorMark: access.authorMark(updatedBy: $0.updatedBy), authorName: access.otherName($0.updatedBy))
      )
    }
    let settling = settlingIds
    toBuy = Self.ordered(
      rows.filter { settling.contains($0.row.id) || ($0.item.checkedAt == nil && $0.item.notFoundAt == nil) }.map(
        \.row),
      by: toBuy.map(\.id))
    basket = rows.filter { $0.item.checkedAt != nil && !settling.contains($0.row.id) }
      .sorted { ($0.item.checkedAt ?? .distantPast) > ($1.item.checkedAt ?? .distantPast) }.map(\.row)
    notFound = rows.filter { $0.item.checkedAt == nil && $0.item.notFoundAt != nil }.map(\.row)
  }

  /// Après une descente : les changements venus d'ailleurs, sans toucher à une ligne en attente. Un article coché par
  /// un autre membre (#87 §7) se coche à sa place, puis glisse au panier au tri suivant, sans coche de visite ici : la
  /// visite reste celle de qui a coché.
  func syncDidChange() {
    guard summary == nil, !expired else { return }
    // Liste retirée de l'appareil, ou passée lecteur : les courses s'arrêtent, plus aucune coche ni visite (Q5) ; les
    // coches déjà faites restent les miennes.
    guard allowsShopping() else { return }
    let access = currentAccess()
    guard !hasUnsettledChange else { return }
    let shown = Dictionary(toBuy.map { ($0.id, $0) }) { first, _ in first }
    let items = (try? lists.items(listId: listId)) ?? []
    let checkedElsewhere = items.filter { $0.checkedAt != nil && shown[$0.id]?.isChecked == false }
    let inBasket = Set(basket.map(\.id))
    let returned = items.filter { $0.checkedAt == nil && inBasket.contains($0.id) }
    settlingIds.formUnion(checkedElsewhere.map(\.id))
    reloadRows()
    scheduleSettle()
    publishActivity()
    announce(
      checked: checkedElsewhere.map { (name: access.otherName($0.updatedBy), label: $0.label) },
      returned: returned.map { (name: access.otherName($0.updatedBy), label: $0.label) })
  }

  /// Accès relu dans le stockage local : liste disparue ou passée en lecture seule, les courses s'arrêtent d'office.
  private func allowsShopping() -> Bool {
    guard let list = try? lists.list(id: listId) else {
      endForAccess(.removed)
      return false
    }
    let access = ListAccess(list: list, me: accountId())
    guard access.capabilities.canShop else {
      endForAccess(.readOnly(ownerName: access.ownerName))
      return false
    }
    return true
  }

  /// Courses arrêtées d'office : la Live Activity se termine tout de suite (« Cocher le suivant » n'a plus d'effet) et
  /// ne réapparaît pas, `publishActivity` ne publiant plus après `endActivity`.
  private func endForAccess(_ end: AccessEnd) {
    accessEnd = end
    endActivity()
  }

  /// Annonces polies de la maquette : « Léa a pris Lait entier. 5 restants. », « Léa a remis Pâtes dans la liste. ».
  private func announce(checked: [(name: String?, label: String)], returned: [(name: String?, label: String)]) {
    var sentences: [String] = []
    let named: [(String, String)] = checked.compactMap { entry in entry.name.map { ($0, entry.label) } }
    if !named.isEmpty {
      let left = remainingCount
      let rest = left == 1 ? "1 restant." : "\(left) restants."
      if named.count == 1, let first = named.first {
        sentences.append("\(first.0) a pris \(first.1). \(rest)")
      } else if Set(named.map(\.0)).count == 1, let first = named.first {
        sentences.append("\(first.0) a pris \(named.count) articles. \(rest)")
      } else {
        sentences.append("\(named.count) articles pris par d'autres membres. \(rest)")
      }
    }
    for entry in returned {
      guard let name = entry.name else { continue }
      sentences.append("\(name) a remis \(entry.label) dans la liste.")
    }
    guard !sentences.isEmpty else { return }
    lastAnnouncement = sentences.joined(separator: " ")
    ReorderAnnouncement.post(lastAnnouncement ?? "")
  }

  /// Dernière annonce d'un changement venu d'un autre membre : pour les tests.
  private(set) var lastAnnouncement: String?

  private func currentAccess() -> ListAccess {
    guard let list = try? lists.list(id: listId) else { return ListAccess() }
    return ListAccess(list: list, me: accountId())
  }

  // MARK: - Annulation

  private func offerUndo(_ action: ShoppingUndo) {
    undoTask?.cancel()
    undo = action
    undoTask = Task { [undoDelay] in
      try? await Task.sleep(for: undoDelay)
      guard !Task.isCancelled else { return }
      undo = nil
    }
  }

  private func clearUndo() {
    undoTask?.cancel()
    undo = nil
  }

  private func highlight(_ id: UUID) {
    highlight(Set([id]))
  }

  private func highlight(_ ids: Set<UUID>) {
    highlightedItemIds = ids
    highlightTask?.cancel()
    highlightTask = Task { [highlightDelay] in
      try? await Task.sleep(for: highlightDelay)
      guard !Task.isCancelled else { return }
      highlightedItemIds = []
    }
  }

  // MARK: - Fin

  /// Articles ni cochés ni décidés : la sheet de fin demande s'il faut les garder.
  var remainingCount: Int {
    toBuy.filter { !$0.isChecked }.count + notFound.count
  }

  var isEverythingChecked: Bool {
    remainingCount == 0 && !(toBuy.isEmpty && basket.isEmpty)
  }

  /// Au retour au premier plan : 45 min sans coche terminent la visite. La date de fin est celle de la dernière
  /// coche, pas celle du retour, qui allongerait la visite de tout le temps passé ailleurs.
  func foregrounded() {
    activity?.retryIfNeeded()
    guard let visitId, !expired, summary == nil else { return }
    let lastActivity = (try? visits.checks(visitId: visitId).last?.checkedAt) ?? startedAt
    guard now().timeIntervalSince(lastActivity) >= Self.expiry else { return }
    guard perform({ try visits.closeVisit(id: visitId, at: lastActivity) }) else { return }
    self.visitId = nil
    expiredAt = lastActivity
    expired = true
    settlingIds.removeAll()
    clearUndo()
    reloadRows()
    if remainingCount == 0 {
      finish(keepRemaining: true)
    } else {
      endActivity()
    }
  }

  /// Termine les courses. `keepRemaining` : les articles restants attendent la prochaine fois, sinon ils
  /// quittent la liste.
  func finish(keepRemaining: Bool) {
    guard isPrepared, summary == nil else { return }
    let date = now()
    settleTask?.cancel()
    refreshTask?.cancel()
    generation += 1
    settlingIds.removeAll()
    clearUndo()
    reloadRows()
    let succeeded = perform {
      if keepRemaining {
        for row in notFound { try lists.setNotFound(itemId: row.id, notFoundAt: nil, at: date) }
      } else {
        for row in toBuy + notFound { try lists.deleteItem(id: row.id) }
      }
      if let visitId { try visits.closeVisit(id: visitId, at: date) }
    }
    guard succeeded else { return }
    visitId = nil
    let checked = ((try? lists.items(listId: listId)) ?? []).filter { ($0.checkedAt ?? .distantPast) >= startedAt }
    let end = expiredAt ?? date
    summary = ShoppingSummary(
      checkedCount: checked.count, minutes: max(1, Int((end.timeIntervalSince(startedAt) / 60).rounded())),
      storeName: storeName, knowledge: knowledge)
    endActivity()
  }

  // MARK: - Live Activity

  private func activityContentState(isFinished: Bool = false) -> ShoppingActivityAttributes.ContentState {
    .make(
      toBuy: toBuy, basket: basket, categoryLabel: { [categoryLabels] in categoryLabels[$0] }, isFinished: isFinished)
  }

  /// Dernière coche de la visite, sinon son début : la Live Activity devient « inactive » 45 min après, comme la
  /// visite expire (#52). Sans visite, la dernière coche faite depuis le début du mode courses.
  private var lastActivity: Date {
    if let visitId { return (try? visits.lastActivity(visitId: visitId)) ?? startedAt }
    let checked = ((try? lists.items(listId: listId)) ?? []).compactMap(\.checkedAt).filter { $0 >= startedAt }
    return checked.max() ?? startedAt
  }

  /// Envoie l'état courant à la Live Activity (local, jamais attendu). Sans changement, rien ne part.
  private func publishActivity() {
    guard let activity, isActivityReady, !isActivityEnded, !expired, summary == nil else { return }
    let state = activityContentState()
    let last = lastActivity
    guard state != activityState || last != activityLastActivity else { return }
    activityState = state
    activityLastActivity = last
    if isActivityStarted {
      activity.update(state: state, lastActivity: last)
    } else {
      // Retirée faute de coche (#412) : elle ne revient qu'avec la coche suivante.
      guard now().timeIntervalSince(last) < Self.expiry else {
        activityState = nil
        return
      }
      isActivityStarted = true
      activity.start(
        attributes: ShoppingActivityAttributes(visitId: visitId, listName: name, storeName: storeName), state: state,
        lastActivity: last)
    }
  }

  /// La Live Activity a une raison d'être affichée à `date` : courses en cours, une coche depuis moins de 45 min (#412).
  func hasLiveActivity(at date: Date) -> Bool {
    isActivityStarted && !isActivityEnded && date.timeIntervalSince(lastActivity) < Self.expiry
  }

  /// L'activité oubliée a été retirée de l'écran, pas les courses : la coche suivante en démarre une neuve (#412).
  func activityWasRemoved() {
    isActivityStarted = false
    activityState = nil
  }

  /// Fin de visite (terminée ou expirée) : message final, puis l'activité disparaît.
  private func endActivity() {
    guard let activity, !isActivityEnded else { return }
    isActivityEnded = true
    activity.end(state: activityContentState(isFinished: true))
  }

  // MARK: - Outils

  private func item(_ id: UUID) -> ListItem? {
    (try? lists.items(listId: listId))?.first { $0.id == id }
  }

  @discardableResult private func perform(_ work: () throws -> Void) -> Bool {
    do {
      try work()
      return true
    } catch {
      errorMessage = "L'opération a échoué : \(error.localizedDescription)"
      return false
    }
  }
}

extension UUID {
  /// Le tri n'accepte que des identifiants en minuscules, et `uuidString` est en majuscules.
  fileprivate var sortId: String { uuidString.lowercased() }
}

extension Duration {
  fileprivate var timeInterval: TimeInterval {
    let (seconds, attoseconds) = components
    return TimeInterval(seconds) + TimeInterval(attoseconds) / 1e18
  }
}
