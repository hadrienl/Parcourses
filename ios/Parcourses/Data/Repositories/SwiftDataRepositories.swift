import Domain
import Foundation
import SwiftData

extension ModelContext {
  /// Enregistre, ou annule toutes les modifications en attente en cas d'échec.
  func commit() throws {
    try commit(using: save)
  }

  /// Liste en lecture seule sur cet appareil (rôle `viewer`).
  func isReadOnly(listId: UUID) throws -> Bool {
    let viewer = ListRole.viewer.rawValue
    return try fetchCount(
      FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.id == listId && $0.roleRaw == viewer })) > 0
  }

  /// Exécute des écritures et les enregistre ; toute erreur les annule, enregistrement ou mise en file.
  func atomically<Result>(_ body: () throws -> Result) throws -> Result {
    do {
      let result = try body()
      try save()
      return result
    } catch {
      rollback()
      throw error
    }
  }

  /// Variante à sauvegarde injectée : un store SwiftData sain n'échoue pas à la demande.
  func commit(using save: () throws -> Void) throws {
    do {
      try save()
    } catch {
      rollback()
      throw error
    }
  }
}

extension ModelContext {
  /// Sans enregistrer. Ne supprime ni n'ajoute aucune catégorie locale.
  nonisolated func applyRemoteCategoryIds(_ rows: [CategoryRow]) throws {
    let map = CategoryMap(rows: rows)
    for category in try fetch(FetchDescriptor<Category>()) {
      category.remoteId = map.remoteId(forSlug: category.slug)
    }
  }
}

final class SwiftDataListRepository: ListRepository {
  private let context: ModelContext
  private let onEnqueue: () -> Void
  private let author: () -> UUID?

  /// `onEnqueue` : appelé après chaque enregistrement qui allonge la file. `author` : compte de l'appareil, posé sur
  /// un article modifié ici (`updatedBy`), comme le serveur le fera à la réception (#87, lot 87.4).
  init(
    context: ModelContext,
    onEnqueue: @escaping () -> Void = {
      // Aucun moteur à réveiller.
    },
    author: @escaping () -> UUID? = { nil }
  ) {
    self.context = context
    self.onEnqueue = onEnqueue
    self.author = author
  }

  func lists() throws -> [ShoppingList] {
    try context.fetch(
      FetchDescriptor<ShoppingList>(
        predicate: #Predicate { $0.deletedAt == nil },
        sortBy: [SortDescriptor(\.updatedAt, order: .reverse), SortDescriptor(\.createdAt, order: .reverse)]))
  }

  func list(id: UUID) throws -> ShoppingList? {
    try context.fetch(FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.id == id && $0.deletedAt == nil }))
      .first
  }

  func createList(name: String, at date: Date) throws -> ShoppingList {
    let list = try context.atomically {
      let list = ShoppingList(name: name, createdAt: date, updatedAt: date)
      context.insert(list)
      try context.enqueueUpsert(of: list, at: date)
      return list
    }
    onEnqueue()
    return list
  }

  func renameList(id: UUID, name: String, at date: Date) throws {
    let list = try requireActiveList(id, writing: true)
    try context.atomically {
      list.name = name
      list.updatedAt = date
      list.syncState = .pending
      try context.enqueueUpsert(of: list, at: date)
    }
    onEnqueue()
  }

  func deleteList(id: UUID, at date: Date) throws {
    let list = try requireActiveList(id, writing: true)
    try context.atomically {
      list.deletedAt = date
      list.updatedAt = date
      list.syncState = .pending
      try context.enqueueDeletion(ofList: id, at: date)
    }
    onEnqueue()
  }

  func item(id: UUID) throws -> ListItem? {
    try context.fetch(FetchDescriptor<ListItem>(predicate: #Predicate { $0.id == id })).first
  }

  func items(listId: UUID) throws -> [ListItem] {
    guard try !isDeleted(listId) else { return [] }
    return try context.fetch(
      FetchDescriptor<ListItem>(predicate: #Predicate { $0.listId == listId }, sortBy: [SortDescriptor(\.position)]))
  }

  func addItem(
    listId: UUID, label: String, normalizedName: String, quantity: String?, productId: UUID?, categoryId: String,
    chosenCategoryId: String?, at date: Date
  ) throws -> ListItem {
    _ = try requireActiveList(listId, writing: true)
    // Le choix retenu est recopié avec sa date : il suit l'article vers les autres membres et appareils.
    let choice =
      try chosenCategoryId.map { CategoryChoice(categoryId: $0, chosenAt: date) }
      ?? context.rememberedChoice(normalizedName: normalizedName)
    let resolved = try context.resolvedCategoryId(
      chosen: choice?.categoryId, remembered: nil, productId: productId, label: label, normalizedName: normalizedName,
      classified: categoryId)
    let position = (try items(listId: listId).last?.position ?? -1) + 1
    let item = try context.atomically {
      let item = ListItem(
        listId: listId, label: label, normalizedName: normalizedName, quantity: quantity, productId: productId,
        categoryId: resolved, position: position, updatedAt: date, updatedBy: author(),
        chosenCategoryId: choice?.categoryId, chosenCategoryAt: choice?.chosenAt)
      context.insert(item)
      try context.enqueueUpsert(of: item, at: date, changedFields: ListItemFields.all)
      return item
    }
    onEnqueue()
    return item
  }

  func setChecked(itemId: UUID, checkedAt: Date?, at date: Date) throws {
    let item = try requireWritableItem(itemId, shared: true)
    try context.atomically {
      item.checkedAt = checkedAt
      item.updatedAt = date
      item.updatedBy = author()
      item.syncState = .pending
      try context.enqueueUpsert(of: item, at: date, changedFields: [ListItemFields.checkedAt])
    }
    onEnqueue()
  }

  func updateItem(
    itemId: UUID, label: String, normalizedName: String, categoryId: String, chosenCategoryId: String?,
    quantity: String?, at date: Date
  ) throws {
    let item = try requireWritableItem(itemId, shared: true)
    var fields: [String] = []
    if item.quantity != quantity { fields.append(ListItemFields.quantity) }
    let renamed = item.label != label
    if renamed { fields.append(ListItemFields.label) }
    // Forme normalisée changée : le produit (celui de l'ancien libellé) part à `null`, même s'il est déjà nul ici, le
    // serveur pouvant en avoir posé un que la descente n'a pas encore apporté.
    let forgetsProduct = renamed && item.normalizedName != normalizedName
    if forgetsProduct { fields.append(ListItemFields.productId) }
    let remembered = try renamed ? context.rememberedChoice(normalizedName: normalizedName) : nil
    let current = item.chosenCategoryId.map { CategoryChoice(categoryId: $0, chosenAt: item.chosenCategoryAt) }
    let picked = chosenCategoryId.map { CategoryChoice(categoryId: $0, chosenAt: date) }
    let choice = ChosenCategory.choiceAfterEdit(
      current: current, picked: picked, sameForm: !forgetsProduct, remembered: remembered)
    // Comme le produit : le choix de l'ancien mot part même nul, le serveur pouvant en avoir un que la descente n'a pas
    // encore apporté.
    if picked != nil || forgetsProduct {
      fields += [ListItemFields.chosenCategorySlug, ListItemFields.chosenCategoryAt]
    }
    guard !fields.isEmpty else { return }
    try context.atomically {
      item.quantity = quantity
      if renamed {
        // Reclassé comme à l'ajout : forme normalisée et rayon suivent le libellé (catégorie locale).
        item.label = label
        item.normalizedName = normalizedName
      }
      if forgetsProduct { item.productId = nil }
      item.chosenCategoryId = choice?.categoryId
      item.chosenCategoryAt = choice?.chosenAt
      if renamed || picked != nil {
        item.categoryId = try context.resolvedCategoryId(
          chosen: choice?.categoryId, remembered: remembered?.categoryId, productId: item.productId, label: label,
          normalizedName: normalizedName, classified: categoryId)
      }
      item.updatedAt = date
      item.updatedBy = author()
      item.syncState = .pending
      try context.enqueueUpsert(of: item, at: date, changedFields: fields.sorted())
    }
    onEnqueue()
  }

  func rememberedChoice(normalizedName: String) throws -> CategoryChoice? {
    try context.rememberedChoice(normalizedName: normalizedName)
  }

  func automaticCategoryId(
    label: String, normalizedName: String, productId: UUID?, classified: String
  ) throws -> String {
    try context.resolvedCategoryId(
      chosen: nil, remembered: try context.rememberedChoice(normalizedName: normalizedName)?.categoryId,
      productId: productId, label: label, normalizedName: normalizedName, classified: classified)
  }

  func setNotFound(itemId: UUID, notFoundAt: Date?, at _: Date) throws {
    let item = try requireWritableItem(itemId)
    // Champ purement local (#9 question 4) : ni envoi, ni `updatedAt`, qui suit l'état partagé.
    item.notFoundAt = notFoundAt
    try context.commit()
  }

  func deleteItem(id: UUID) throws {
    let item = try requireWritableItem(id, shared: true)
    try context.atomically {
      try context.enqueueDeletion(ofItem: id, listId: item.listId, isOnServer: item.isOnServer, at: .now)
      context.delete(item)
    }
    onEnqueue()
  }

  func forgetList(id: UUID) throws {
    try context.atomically {
      for entry in try context.fetch(FetchDescriptor<OutboxEntry>()) {
        let touches =
          switch entry.kind {
          case .upsertList, .deleteList: entry.entityId == id
          case .upsertItem, .deleteItem: OutboxDependencies.listId(of: entry) == id
          default: false
          }
        if touches { context.delete(entry) }
      }
      try context.fetch(FetchDescriptor<ListItem>(predicate: #Predicate { $0.listId == id })).forEach(context.delete)
      try context.fetch(FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.id == id })).forEach(context.delete)
    }
  }

  func itemHistory() throws -> [ListItem] {
    let active = Set(try lists().map(\.id))
    return try context.fetch(FetchDescriptor<ListItem>()).filter { active.contains($0.listId) }
  }

  /// `writing` : une écriture partagée (envoyée au serveur), refusée sur une liste en lecture seule.
  private func requireActiveList(_ id: UUID, writing: Bool = false) throws -> ShoppingList {
    guard let list = try context.fetch(FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.id == id })).first
    else { throw RepositoryError.notFound(id) }
    guard list.deletedAt == nil else { throw RepositoryError.listDeleted(id) }
    guard !writing || list.role != .viewer else { throw RepositoryError.readOnly(id) }
    return list
  }

  private func isDeleted(_ listId: UUID) throws -> Bool {
    let descriptor = FetchDescriptor<ShoppingList>(
      predicate: #Predicate { $0.id == listId && $0.deletedAt != nil })
    return try context.fetchCount(descriptor) > 0
  }

  /// `shared` : écriture envoyée au serveur, refusée sur une liste en lecture seule. `setNotFound`, champ local, reste
  /// permis (les introuvables remis à acheter en fin de courses).
  private func requireWritableItem(_ id: UUID, shared: Bool = false) throws -> ListItem {
    guard let item = try context.fetch(FetchDescriptor<ListItem>(predicate: #Predicate { $0.id == id })).first else {
      throw RepositoryError.notFound(id)
    }
    guard try !isDeleted(item.listId) else { throw RepositoryError.listDeleted(item.listId) }
    if shared, try context.isReadOnly(listId: item.listId) { throw RepositoryError.readOnly(item.listId) }
    return item
  }
}

final class SwiftDataProductRepository: ProductRepository {
  private let context: ModelContext

  init(context: ModelContext) {
    self.context = context
  }

  func products() throws -> [Product] {
    try context.fetch(FetchDescriptor<Product>())
  }
}

final class SwiftDataStoreRepository: StoreRepository {
  private let context: ModelContext

  init(context: ModelContext) {
    self.context = context
  }

  func store(id: UUID) throws -> Store? {
    try context.fetch(FetchDescriptor<Store>(predicate: #Predicate { $0.id == id })).first
  }

  func recentStores(limit: Int) throws -> [Store] {
    var descriptor = FetchDescriptor<Store>(
      predicate: #Predicate { $0.lastUsedAt != nil }, sortBy: [SortDescriptor(\.lastUsedAt, order: .reverse)])
    descriptor.fetchLimit = limit
    return try context.fetch(descriptor)
  }

  func upsertStore(
    id: UUID, name: String, chain: String?, address: String?, lastDistanceM: Double?, organicAisle: Bool?
  ) throws {
    if let store = try store(id: id) {
      store.name = name
      store.chain = chain
      store.address = address
      store.lastDistanceM = lastDistanceM
      if let organicAisle { store.organicAisle = organicAisle }
    } else {
      context.insert(
        Store(
          id: id, name: name, chain: chain, address: address, lastDistanceM: lastDistanceM,
          organicAisle: organicAisle ?? false))
    }
    try context.commit()
  }

  func updateOrganicAisle(id: UUID, organicAisle: Bool) throws {
    guard let store = try store(id: id), store.organicAisle != organicAisle else { return }
    store.organicAisle = organicAisle
    try context.commit()
  }

  func markUsed(id: UUID, at date: Date) throws {
    guard let store = try store(id: id) else { throw RepositoryError.notFound(id) }
    store.lastUsedAt = date
    try context.commit()
  }
}

final class SwiftDataVisitRepository: VisitRepository {
  private let context: ModelContext
  private let onEnqueue: () -> Void
  private let author: () -> UUID?

  /// `onEnqueue` : appelé après chaque enregistrement qui allonge la file. `author` : voir `SwiftDataListRepository`.
  init(
    context: ModelContext,
    onEnqueue: @escaping () -> Void = {
      // Aucun moteur à réveiller.
    },
    author: @escaping () -> UUID? = { nil }
  ) {
    self.context = context
    self.onEnqueue = onEnqueue
    self.author = author
  }

  func visit(id: UUID) throws -> Visit? {
    try context.fetch(FetchDescriptor<Visit>(predicate: #Predicate { $0.id == id })).first
  }

  func openVisit() throws -> Visit? {
    var descriptor = FetchDescriptor<Visit>(
      predicate: #Predicate { $0.endedAt == nil }, sortBy: [SortDescriptor(\.startedAt, order: .reverse)])
    descriptor.fetchLimit = 1
    return try context.fetch(descriptor).first
  }

  func startVisit(
    storeId: UUID, listId: UUID, listWasSorted: Bool, at date: Date, staleAfter: TimeInterval
  ) throws -> Visit {
    var enqueued = false
    let visit = try context.atomically {
      var reused: Visit?
      for open in try openVisits() {
        let same = open.storeId == storeId && open.listId == listId
        let fresh = date.timeIntervalSince(try activity(of: open)) < staleAfter
        if same && reused == nil && fresh {
          reused = open
        } else {
          enqueued = try abandon(open) || enqueued
        }
      }
      if let reused { return reused }
      // Introuvables laissés par une visite close sans décision (expirée puis app tuée avant la feuille).
      try clearNotFound(listId: listId)
      // Rien en file : la création part avec la première coche (#9 §5.5).
      let visit = Visit(storeId: storeId, listId: listId, listWasSorted: listWasSorted, startedAt: date)
      context.insert(visit)
      return visit
    }
    if enqueued { onEnqueue() }
    return visit
  }

  func lastActivity(visitId: UUID) throws -> Date? {
    try visit(id: visitId).map { try activity(of: $0) }
  }

  func abandonVisit(id: UUID, at date: Date, staleAfter: TimeInterval) throws -> Bool {
    var abandoned = false
    let enqueued = try context.atomically {
      // Relue ici : une visite redevenue active entre-temps (coche depuis la Live Activity) reste ouverte.
      guard let open = try visit(id: id), open.endedAt == nil else { return false }
      if staleAfter > 0, date.timeIntervalSince(try activity(of: open)) < staleAfter { return false }
      abandoned = true
      return try abandon(open)
    }
    if enqueued { onEnqueue() }
    return abandoned
  }

  private func openVisits() throws -> [Visit] {
    try context.fetch(
      FetchDescriptor<Visit>(
        predicate: #Predicate { $0.endedAt == nil }, sortBy: [SortDescriptor(\.startedAt, order: .reverse)]))
  }

  /// Dernière coche, sinon début de la visite : c'est d'elle que part la péremption de 45 min.
  private func activity(of visit: Visit) throws -> Date {
    try checks(visitId: visit.id).last?.checkedAt ?? visit.startedAt
  }

  /// Sans enregistrer. Clôture sans décision, à la dernière coche : « garder » par défaut, donc les introuvables de
  /// la liste reviennent à acheter (#54, M3). `true` si une clôture a été mise en file.
  private func abandon(_ visit: Visit) throws -> Bool {
    guard visit.endedAt == nil else { return false }
    try clearNotFound(listId: visit.listId)
    return try close(visit, at: try activity(of: visit))
  }

  /// Sans enregistrer. `true` si une clôture a été mise en file.
  ///
  /// Une visite sans coche n'est supprimée que si le serveur ne l'a jamais reçue. Reçue, puis vidée de ses coches
  /// pas encore parties (#62), elle est close à sa dernière activité, donc à son début : supprimée en local, elle
  /// resterait ouverte chez lui.
  private func close(_ visit: Visit, at date: Date) throws -> Bool {
    guard visit.endedAt == nil else { return false }
    let isEmpty = try checks(visitId: visit.id).isEmpty
    if try isEmpty && !wasReceived(visit) {
      context.delete(visit)
      return false
    }
    let endedAt = isEmpty ? try activity(of: visit) : date
    visit.endedAt = endedAt
    visit.endSyncState = .pending
    try context.enqueueClosure(ofVisit: visit.id, endedAt: endedAt, at: date)
    return true
  }

  /// Création reçue par le serveur. Lu sur un contexte neuf : le principal reçoit les écritures du moteur plus tard,
  /// et un état `pending` périmé supprimerait une visite déjà reçue.
  private func wasReceived(_ visit: Visit) throws -> Bool {
    let id = visit.id
    let synced = SyncState.synced.rawValue
    let received = FetchDescriptor<Visit>(predicate: #Predicate { $0.id == id && $0.syncStateRaw == synced })
    return try ModelContext(context.container).fetchCount(received) > 0
  }

  /// Sans enregistrer. Champ purement local (#9 question 4) : ni envoi, ni `updatedAt`. Un article coché garde
  /// sa date d'introuvable, sans effet tant qu'il l'est.
  private func clearNotFound(listId: UUID) throws {
    let descriptor = FetchDescriptor<ListItem>(
      predicate: #Predicate { $0.listId == listId && $0.notFoundAt != nil && $0.checkedAt == nil })
    for item in try context.fetch(descriptor) { item.notFoundAt = nil }
  }

  func addCheck(
    visitId: UUID, itemId: UUID, subject: CheckSubject, checkedAt: Date, sendAfter: TimeInterval
  ) throws -> Check {
    let check = try context.atomically {
      try insertCheck(visitId: visitId, itemId: itemId, subject: subject, checkedAt: checkedAt, sendAfter: sendAfter)
    }
    onEnqueue()
    return check
  }

  func checkItem(
    visitId: UUID, itemId: UUID, subject: CheckSubject, checkedAt: Date, sendAfter: TimeInterval
  ) throws -> Check {
    let item = try requireWritableItem(itemId)
    guard item.checkedAt == nil else { throw RepositoryError.alreadyChecked(itemId) }
    let check = try context.atomically {
      let check = try insertCheck(
        visitId: visitId, itemId: itemId, subject: subject, checkedAt: checkedAt, sendAfter: sendAfter)
      try write(checkedAt: checkedAt, to: item, at: checkedAt)
      return check
    }
    onEnqueue()
    return check
  }

  func uncheckItem(itemId: UUID, checkId: UUID?, at date: Date) throws {
    let item = try requireWritableItem(itemId)
    try context.atomically {
      if let checkId { _ = try deleteUnsentCheck(id: checkId) }
      try write(checkedAt: nil, to: item, at: date)
    }
    onEnqueue()
  }

  func removeCheck(id: UUID) throws -> Bool {
    try context.atomically { try deleteUnsentCheck(id: id) }
  }

  /// Sans enregistrer. Comme une entrée remplacée, une entrée en cours d'envoi peut disparaître ici :
  /// `SyncStore.complete` et `postpone` l'ignorent alors, et la coche reçue reste au serveur.
  private func deleteUnsentCheck(id: UUID) throws -> Bool {
    guard let check = try context.fetch(FetchDescriptor<Check>(predicate: #Predicate { $0.id == id })).first else {
      return false
    }
    // Plus d'entrée en attente : la coche est partie, ou abandonnée. Le serveur ne sait pas la retirer.
    guard try context.cancelPendingOutboxEntries(entityId: id, kinds: [.insertChecks]) != nil else { return false }
    let visitId = check.visitId
    // Sans autre coche, la visite ne doit pas partir : elle ne partirait que vide. Déjà partie, elle sera close
    // à son début (`close`, #62).
    if try checks(visitId: visitId).allSatisfy({ $0.id == id }) {
      try context.cancelPendingOutboxEntries(entityId: visitId, kinds: [.createVisit])
    }
    context.delete(check)
    return true
  }

  private func insertCheck(
    visitId: UUID, itemId: UUID, subject: CheckSubject, checkedAt: Date, sendAfter: TimeInterval
  ) throws -> Check {
    guard let visit = try visit(id: visitId) else { throw RepositoryError.notFound(visitId) }
    guard visit.endedAt == nil else { throw RepositoryError.visitClosed(visitId) }
    // Lecteur : aucune coche ne part (Q5), même par `addCheck`.
    guard try !context.isReadOnly(listId: visit.listId) else { throw RepositoryError.readOnly(visit.listId) }
    let check: Check
    switch subject {
    case .product(let productId):
      check = Check(visitId: visitId, itemId: itemId, productId: productId, categoryId: nil, checkedAt: checkedAt)
    case .category(let categoryId):
      check = Check(visitId: visitId, itemId: itemId, productId: nil, categoryId: categoryId, checkedAt: checkedAt)
    }
    let isFirstCheck = try checks(visitId: visitId).isEmpty
    context.insert(check)
    let notBefore = sendAfter > 0 ? checkedAt.addingTimeInterval(sendAfter) : nil
    if isFirstCheck {
      try context.enqueueCreation(of: visit, listId: visit.listId, at: checkedAt, notBefore: notBefore)
    }
    try context.enqueueInsertion(of: check, at: checkedAt, notBefore: notBefore)
    return check
  }

  private func write(checkedAt: Date?, to item: ListItem, at date: Date) throws {
    item.checkedAt = checkedAt
    item.updatedAt = date
    item.updatedBy = author()
    item.syncState = .pending
    try context.enqueueUpsert(of: item, at: date, changedFields: [ListItemFields.checkedAt])
  }

  private func requireWritableItem(_ id: UUID) throws -> ListItem {
    guard let item = try context.fetch(FetchDescriptor<ListItem>(predicate: #Predicate { $0.id == id })).first else {
      throw RepositoryError.notFound(id)
    }
    let listId = item.listId
    let deleted = FetchDescriptor<ShoppingList>(predicate: #Predicate { $0.id == listId && $0.deletedAt != nil })
    guard try context.fetchCount(deleted) == 0 else { throw RepositoryError.listDeleted(listId) }
    // Lecteur : ni coche ni visite (Q5).
    guard try !context.isReadOnly(listId: listId) else { throw RepositoryError.readOnly(listId) }
    return item
  }

  func checks(visitId: UUID) throws -> [Check] {
    try context.fetch(
      FetchDescriptor<Check>(predicate: #Predicate { $0.visitId == visitId }, sortBy: [SortDescriptor(\.checkedAt)]))
  }

  func closeVisit(id: UUID, at date: Date) throws -> Bool {
    guard let visit = try visit(id: id) else { throw RepositoryError.notFound(id) }
    guard visit.endedAt == nil else { return true }
    let enqueued = try context.atomically { try close(visit, at: date) }
    if enqueued { onEnqueue() }
    return enqueued
  }
}

final class SwiftDataGraphRepository: GraphRepository {
  /// Nombre de magasins dont on garde l'instantané (#9 §4.2).
  static let maxSnapshots = 5

  private let context: ModelContext

  init(context: ModelContext) {
    self.context = context
  }

  func snapshot(storeId: UUID) throws -> GraphSnapshot? {
    try context.fetch(FetchDescriptor<GraphSnapshot>(predicate: #Predicate { $0.storeId == storeId })).first
  }

  func touch(storeId: UUID, at date: Date) throws {
    guard let existing = try snapshot(storeId: storeId), existing.fetchedAt < date else { return }
    existing.fetchedAt = date
    try context.commit()
  }

  func saveSnapshot(
    storeId: UUID, snapshotVersion: Int64, paramsVersion: Int64, confidenceQ: Int64, payload: Data, at date: Date
  ) throws {
    if let existing = try snapshot(storeId: storeId) {
      existing.snapshotVersion = snapshotVersion
      existing.paramsVersion = paramsVersion
      existing.confidenceQ = confidenceQ
      existing.fetchedAt = date
      existing.payload = payload
    } else {
      context.insert(
        GraphSnapshot(
          storeId: storeId, snapshotVersion: snapshotVersion, paramsVersion: paramsVersion, confidenceQ: confidenceQ,
          fetchedAt: date, payload: payload))
    }
    // Le fetch inclut l'insertion ci-dessus : remplacement et éviction partent dans la même sauvegarde.
    let snapshots = try context.fetch(
      FetchDescriptor<GraphSnapshot>(sortBy: [SortDescriptor(\.fetchedAt, order: .reverse)]))
    for stale in snapshots.dropFirst(Self.maxSnapshots) {
      context.delete(stale)
    }
    try context.commit()
  }
}

/// Référentiel de catégories à appliquer au store.
struct CategorySeed {
  /// Identifiants renommés depuis les versions précédentes de `categories.json` (ancien → nouveau).
  /// À compléter en même temps que le fichier, avec une hausse de sa `version`.
  static let renamedIds: [String: String] = [:]

  let version: Int
  let categories: [ItemCategory]
  var renamedIds: [String: String] = CategorySeed.renamedIds

  /// Référentiel embarqué dans `Domain`.
  static func bundled() throws -> CategorySeed {
    CategorySeed(version: try CategoryResources.categoriesVersion(), categories: try CategoryResources.categories())
  }
}

final class SwiftDataCategoryRepository: CategoryRepository {
  private let context: ModelContext
  private let seedSource: @MainActor () throws -> CategorySeed

  init(context: ModelContext, seedSource: @escaping @MainActor () throws -> CategorySeed = CategorySeed.bundled) {
    self.context = context
    self.seedSource = seedSource
  }

  func categories() throws -> [Category] {
    try context.fetch(FetchDescriptor<Category>(sortBy: [SortDescriptor(\.rank), SortDescriptor(\.id)]))
  }

  func applyRemoteIds(_ rows: [CategoryRow]) throws {
    try context.applyRemoteCategoryIds(rows)
    try context.commit()
  }

  func seedIfNeeded() throws {
    let seed = try seedSource()
    let state = try context.fetch(FetchDescriptor<CategorySeedState>()).first
    guard seed.version > (state?.version ?? 0) else { return }

    var existing = Dictionary(uniqueKeysWithValues: try context.fetch(FetchDescriptor<Category>()).map { ($0.id, $0) })
    for category in seed.categories {
      if let row = existing.removeValue(forKey: category.id) {
        row.rank = category.rank
        row.label = category.labelFr
      } else {
        // Le fichier embarqué n'a pas de slug distinct : l'identifiant de Domain en tient lieu.
        context.insert(Category(id: category.id, slug: category.id, rank: category.rank, label: category.labelFr))
      }
    }
    // Ce qui reste n'est plus dans le fichier.
    existing.values.forEach(context.delete)
    try remapReferences(seed: seed)

    if let state {
      state.version = seed.version
    } else {
      context.insert(CategorySeedState(version: seed.version))
    }
    try context.commit()
  }

  /// Applique les renommages. Une référence vers un id disparu sans successeur passe en `other`,
  /// pour qu'aucun article ne pointe vers une catégorie absente.
  private func remapReferences(seed: CategorySeed) throws {
    let known = Set(seed.categories.map(\.id))
    func target(of id: String) -> String {
      let renamed = seed.renamedIds[id] ?? id
      return known.contains(renamed) ? renamed : CategoryClassifier.otherCategoryId
    }
    for item in try context.fetch(FetchDescriptor<ListItem>()) {
      item.categoryId = target(of: item.categoryId)
      // Un choix fait sur une version plus récente de l'app reste tel quel ; seul un renommage le suit.
      if let id = item.chosenCategoryId, let renamed = seed.renamedIds[id] { item.chosenCategoryId = renamed }
    }
    for product in try context.fetch(FetchDescriptor<Product>()) {
      if let id = product.categoryId { product.categoryId = target(of: id) }
    }
    for check in try context.fetch(FetchDescriptor<Check>()) {
      if let id = check.categoryId { check.categoryId = target(of: id) }
    }
  }
}
