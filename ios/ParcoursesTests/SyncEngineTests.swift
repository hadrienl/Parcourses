import Foundation
import SwiftData
import Testing

@testable import Parcourses

private nonisolated let t0 = syncEpoch
nonisolated let syncEpoch = Date(timeIntervalSince1970: 1_800_000_000)

/// Horloge modifiable depuis les tests.
nonisolated final class SyncClock: @unchecked Sendable {
  private let lock = NSLock()
  private var value = t0.addingTimeInterval(3600)
  var now: Date {
    get { lock.withLock { value } }
    set { lock.withLock { value = newValue } }
  }
  func advance(_ seconds: TimeInterval) { now = now.addingTimeInterval(seconds) }
}

nonisolated final class SyncFlag: @unchecked Sendable {
  private let lock = NSLock()
  private var value: Bool
  init(_ value: Bool) { self.value = value }
  var isOn: Bool {
    get { lock.withLock { value } }
    set { lock.withLock { value = newValue } }
  }
}

nonisolated final class MemorySyncCursors: SyncCursors, @unchecked Sendable {
  var accountId: UUID?
  var lists: Date?
  var items: Date?
  var catalog: Date?
  var catalogPublished: Date?
  var catalogUnpublished: Date?
  var catalogFull: Date?
  var resolutionAttempts: [UUID: ResolutionAttempt] = [:]
  var tombstones: Date?
  var accountKind: AccountKind?
}

/// Doublure : journal des appels et erreurs programmées par nom d'appel.
actor ScriptedSyncGateway: RemoteGateway {
  func storeOrganicAisle(id: UUID) async throws -> Bool? { nil }
  func graphSnapshot(storeId: UUID, knownVersion: Int64?) async throws -> GraphSnapshotResponse { .none }
  var calls: [String] = []
  var failures: [String: [RemoteError]] = [:]
  var permanent: [String: RemoteError] = [:]
  var access: VisitAccess = .closed
  var account = UUID()
  var afterSaveList: (@Sendable () async -> Void)?
  var afterCreateVisit: (@Sendable () async -> Void)?
  var losesCheckResponses = false
  var visits: [VisitInsert] = []
  var checkBatches: [[CheckUpload]] = []
  var savedLists: [ListUpsert] = []
  var savedItems: [ListItemUpsert] = []
  var listRows: [ListRow] = []
  var itemRows: [ListItemRow] = []
  var categories: [CategoryRow] = []
  var products: [RemoteProduct] = []
  var productCursors: [Date] = []
  var listCursors: [Date?] = []
  var failingCheck: UUID?
  var failingList: UUID?
  var failingCheckError: RemoteError = .constraint(code: "23514")
  /// Comme la RLS : un article n'est accepté que si sa liste existe déjà chez le serveur (`42501` sinon).
  var itemsNeedTheirList = false
  func setItemsNeedTheirList(_ value: Bool) { itemsNeedTheirList = value }

  func fail(_ name: String, with errors: [RemoteError]) { failures[name] = errors }
  func failAlways(_ name: String, with error: RemoteError?) { permanent[name] = error }
  func setAccess(_ value: VisitAccess) { access = value }
  func setPull(lists: [ListRow] = [], items: [ListItemRow] = []) {
    listRows = lists
    itemRows = items
  }
  func setCatalog(categories: [CategoryRow], products: [RemoteProduct]) {
    self.categories = categories
    self.products = products
  }
  func setFailingCheck(_ id: UUID, error: RemoteError) {
    failingCheck = id
    failingCheckError = error
  }
  func setFailingList(_ id: UUID) { failingList = id }
  func clearCalls() { calls = [] }

  /// Menus (#235) : réponse choisie par le test, selon l'action.
  var menus: (@Sendable (String) async throws -> Data)?
  func setMenus(_ handler: @escaping @Sendable (String) async throws -> Data) { menus = handler }
  /// Calendrier visé par chaque action des menus, dans l'ordre d'envoi (#368).
  var menusTargets: [String] = []
  /// Derniers arguments envoyés, par action (#385).
  var menusArguments: [String: Data] = [:]
  func menusRequest(action: String, arguments: Data) async throws -> Data {
    menusArguments[action] = arguments
    if let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any],
      let calendar = args["calendar_id"] as? String
    {
      menusTargets.append("\(action) \(calendar)")
    }
    guard let menus else { throw RemoteError.unexpected }
    return try await menus(action)
  }

  /// Produits connus du serveur, par libellé. Hors journal `calls` : la résolution précède chaque envoi.
  var resolvable: [String: ResolvedProductRow] = [:]
  var resolveRequests: [[ProductResolutionRequest]] = []
  func setResolvable(_ rows: [String: ResolvedProductRow]) { resolvable = rows }
  func resolveProducts(_ items: [ProductResolutionRequest]) async throws -> [ResolvedProductRow] {
    try recordFailureOnly("resolveProducts")
    resolveRequests.append(items)
    return items.map {
      resolvable[$0.name]
        ?? ResolvedProductRow(normalizedName: $0.name.lowercased(), id: nil, name: nil, categorySlug: nil)
    }
  }

  private func record(_ name: String) throws {
    calls.append(name)
    if let error = permanent[name] { throw error }
    if var queued = failures[name], !queued.isEmpty {
      let error = queued.removeFirst()
      failures[name] = queued
      throw error
    }
  }

  /// Dernier compte connu, comme `SupabaseGateway.lastAccountKey`.
  var knownAccount: UUID?
  /// Heure du serveur : `nil` = en-tête absent.
  var serverNow: Date? = syncEpoch.addingTimeInterval(3600)
  /// Lignes sur lesquelles le serveur répond 500.
  var serverFailing: Set<UUID> = []
  /// Horodatages refusés au-delà de `serverNow` + 5 min, comme `guard_visit` et `guard_check`.
  var enforcesClock = false
  var closures: [Date] = []
  var deletedLists: [UUID] = []

  func loseAccount() { account = UUID() }
  func setKnownAccount(_ id: UUID?) { knownAccount = id }
  func setServerNow(_ date: Date?) { serverNow = date }
  func setServerFailing(_ ids: Set<UUID>) { serverFailing = ids }
  func setEnforcesClock(_ value: Bool) { enforcesClock = value }

  private func checkAccount() throws {
    if let knownAccount {
      guard knownAccount == account else { throw RemoteError.accountChanged }
    } else {
      knownAccount = account
    }
  }

  private func checkClock(_ date: Date) throws {
    guard enforcesClock, let serverNow, date > serverNow.addingTimeInterval(300) else { return }
    throw RemoteError.constraint(code: "23514")
  }

  private func checkServer(_ id: UUID) throws {
    if serverFailing.contains(id) { throw RemoteError.server(code: "500") }
  }

  func ensureSession(captchaToken: String?) async throws -> UUID {
    try record("ensureSession")
    try checkAccount()
    return account
  }
  /// Compte retenu par le test, comme une session à renouveler sur un réseau lent (#235).
  var accountGate: (@Sendable () async -> Void)?
  func setAccountGate(_ gate: @escaping @Sendable () async -> Void) { accountGate = gate }

  func currentAccountId() async throws -> UUID {
    await accountGate?()
    try recordFailureOnly("currentAccountId")
    try checkAccount()
    return account
  }
  func sessionAccountId() async throws -> UUID {
    try recordFailureOnly("sessionAccountId")
    return account
  }
  func acknowledgeAccount(_ id: UUID) async throws {
    try record("acknowledgeAccount")
    knownAccount = id
  }
  func deleteAccount() async throws { try record("deleteAccount") }
  func signOutLocally() async throws { try record("signOutLocally") }
  func localSessionAccountId() async throws -> UUID? { account }
  func confirmAccountDeleted() async throws -> Bool {
    try record("confirmAccountDeleted")
    return false
  }
  func serverDate() async throws -> Date? {
    try record("serverDate")
    return serverNow
  }
  /// Erreur programmable sans entrer au journal : ces lectures locales accompagnent chaque passe.
  private func recordFailureOnly(_ name: String) throws {
    if let error = permanent[name] { throw error }
  }
  func verifySession() async throws { try record("verifySession") }
  func setAfterSaveList(_ hook: (@Sendable () async -> Void)?) { afterSaveList = hook }
  func setAfterCreateVisit(_ hook: (@Sendable () async -> Void)?) { afterCreateVisit = hook }
  func setLosesCheckResponses(_ value: Bool) { losesCheckResponses = value }
  func saveList(_ list: ListUpsert) async throws {
    try record("saveList")
    try checkAccount()
    try checkServer(list.id)
    if list.id == failingList { throw RemoteError.dependencyMissing(code: "23503") }
    savedLists.append(list)
    if let hook = afterSaveList {
      afterSaveList = nil
      await hook()
    }
  }
  func deleteList(id: UUID) async throws {
    try record("deleteList")
    try checkAccount()
    deletedLists.append(id)
  }
  func insertItem(_ item: ListItemUpsert) async throws -> Bool {
    try record("insertItem")
    try checkAccount()
    try checkServer(item.id)
    if itemsNeedTheirList, !savedLists.contains(where: { $0.id == item.listId }) { throw RemoteError.forbidden }
    if refusedLists.contains(item.listId) { throw RemoteError.forbidden }
    // Comme la garde du serveur : un article enterré n'est pas recréé, sans erreur. Un doublon non plus.
    guard !tombstones.contains(where: { $0.id == item.id }), serverItems[item.id] == nil else { return false }
    savedItems.append(item)
    if losesInsertResponses {
      losesInsertResponses = false
      throw RemoteError.network
    }
    return true
  }

  /// La prochaine insertion arrive, mais sa réponse se perd.
  var losesInsertResponses = false
  func setLosesInsertResponses(_ value: Bool) { losesInsertResponses = value }

  /// Mises à jour reçues, colonnes comprises.
  var patches: [(id: UUID, columns: [String])] = []
  /// Articles que la RLS cache aux mises à jour (lecteur) : 0 ligne, sans erreur.
  var readOnlyItems: Set<UUID> = []
  /// Listes où l'insertion est refusée en `42501` (rôle abaissé).
  var refusedLists: Set<UUID> = []
  /// Listes que la RPC `accessible_list_ids` ne renvoie plus (supprimées ailleurs, accès retiré).
  var hiddenLists: Set<UUID> = []
  var tombstones: [TombstoneRow] = []
  var deletedItems: Set<UUID> = []
  var tombstoneCursors: [Date?] = []
  func setReadOnlyItems(_ ids: Set<UUID>) { readOnlyItems = ids }
  func setRefusedLists(_ ids: Set<UUID>) { refusedLists = ids }
  func setHiddenLists(_ ids: Set<UUID>) { hiddenLists = ids }
  func setTombstones(_ rows: [TombstoneRow]) { tombstones = rows }
  /// Supprimé ailleurs il y a plus de 30 jours : la pierre tombale a été purgée.
  func purgeElsewhere(_ id: UUID) { deletedItems.insert(id) }
  /// Supprimé ailleurs : la ligne disparaît et laisse sa pierre tombale.
  func deleteElsewhere(_ id: UUID, listId: UUID, at date: Date) {
    deletedItems.insert(id)
    tombstones.append(TombstoneRow(id: id, listId: listId, deletedAt: date))
  }

  /// Articles présents côté serveur, par identifiant.
  private var serverItems: [UUID: UUID] {
    var rows: [UUID: UUID] = [:]
    for row in itemRows { rows[row.id] = row.listId }
    for item in savedItems { rows[item.id] = item.listId }
    for id in deletedItems { rows.removeValue(forKey: id) }
    return rows
  }

  func updateItem(id: UUID, fields: ListItemFields) async throws -> Bool {
    try record("updateItem")
    try checkAccount()
    try checkServer(id)
    guard serverItems[id] != nil, !readOnlyItems.contains(id) else { return false }
    patches.append((id, fields.columns))
    savedItems.append(fields.values)
    return true
  }
  func deleteItem(id: UUID) async throws -> Bool {
    try record("deleteItem")
    guard serverItems[id] != nil, !readOnlyItems.contains(id) else { return false }
    deleteElsewhere(id, listId: serverItems[id] ?? UUID(), at: serverNow ?? .now)
    return true
  }
  func accessibleListIds() async throws -> [UUID] {
    try record("accessibleListIds")
    let ids = Set(listRows.map(\.id)).union(savedLists.map(\.id)).subtracting(deletedLists).subtracting(hiddenLists)
    return Array(ids)
  }
  func fetchItems(listId: UUID) async throws -> [ListItemRow] {
    try record("fetchItems(listId:)")
    return itemRows.filter { $0.listId == listId && !deletedItems.contains($0.id) }
  }
  func fetchItemIds(listId: UUID) async throws -> [UUID] {
    try record("fetchItemIds")
    return serverItems.filter { $0.value == listId }.map(\.key)
  }
  func fetchTombstones(after: Date?) async throws -> [TombstoneRow] {
    try record("fetchTombstones")
    tombstoneCursors.append(after)
    return tombstones.filter { row in after.map { row.deletedAt >= $0.addingTimeInterval(-5) } ?? true }
  }
  func fetchTombstones(ids: [UUID]) async throws -> [TombstoneRow] {
    try record("fetchTombstones(ids:)")
    return tombstones.filter { ids.contains($0.id) }
  }

  // Partage (#87, lot 87.4) : membres des listes (`list_members`), prénoms, et `list_sharing` qui en découle.
  var memberRows: [ListMemberRow] = []
  var profileRows: [ProfileRow] = []
  func setMembers(_ rows: [ListMemberRow], profiles: [ProfileRow] = []) {
    memberRows = rows
    profileRows = profiles
  }
  /// Hors journal `calls` : ces lectures accompagnent chaque descente.
  func fetchListMembers() async throws -> [ListMemberRow] {
    try recordFailureOnly("fetchListMembers")
    return memberRows
  }
  func fetchProfiles() async throws -> [ProfileRow] {
    try recordFailureOnly("fetchProfiles")
    return profileRows
  }
  /// Comme la RPC : `forbidden` si la liste n'est plus lisible ; sinon mon rôle, le propriétaire et les membres.
  func listSharing(listId: UUID) async throws -> ListSharing {
    try record("listSharing")
    let readable = Set(listRows.map(\.id)).union(savedLists.map(\.id)).subtracting(deletedLists)
      .subtracting(hiddenLists)
    guard readable.contains(listId) else { throw RemoteError.forbidden }
    let ownerId = listRows.first { $0.id == listId }?.ownerId ?? account
    let rows = memberRows.filter { $0.listId == listId }
    let names = Dictionary(profileRows.map { ($0.userId, $0.displayName) }) { first, _ in first }
    let role: ListRole =
      ownerId == account
      ? .owner : rows.first { $0.userId == account }.flatMap { ListRole(rawValue: $0.role) } ?? .editor
    return ListSharing(
      listId: listId, role: role,
      owner: ListParticipant(
        userId: ownerId, displayName: names[ownerId], role: .owner, isMe: ownerId == account, joinedAt: nil),
      members: rows.map {
        ListParticipant(
          userId: $0.userId, displayName: names[$0.userId], role: ListRole(rawValue: $0.role) ?? .viewer,
          isMe: $0.userId == account, joinedAt: $0.createdAt)
      },
      invitations: [])
  }
  func createVisit(_ visit: VisitInsert) async throws {
    try record("createVisit")
    try checkAccount()
    try checkServer(visit.id)
    try checkClock(visit.startedAt)
    visits.append(visit)
    if let hook = afterCreateVisit {
      afterCreateVisit = nil
      await hook()
    }
  }
  func insertChecks(_ checks: [CheckUpload]) async throws {
    try record("insertChecks")
    try checkAccount()
    for check in checks {
      try checkServer(check.id)
      try checkClock(check.checkedAt)
    }
    if let failingCheck, checks.contains(where: { $0.id == failingCheck }) { throw failingCheckError }
    checkBatches.append(checks)
    if losesCheckResponses {
      losesCheckResponses = false
      throw RemoteError.network
    }
  }
  func closeVisit(id: UUID, endedAt: Date) async throws {
    try record("closeVisit")
    try checkAccount()
    try checkServer(id)
    try checkClock(endedAt)
    closures.append(endedAt)
  }
  func visitAccess(id: UUID) async throws -> VisitAccess {
    try record("visitAccess")
    return access
  }
  func fetchLists(updatedAfter: Date?) async throws -> [ListRow] {
    try record("fetchLists")
    listCursors.append(updatedAfter)
    // Comme la RLS : une liste qui n'est plus lisible ne descend plus.
    return listRows.filter { !hiddenLists.contains($0.id) }
  }
  func fetchItems(updatedAfter: Date?) async throws -> [ListItemRow] {
    try record("fetchItems")
    return itemRows
  }
  func fetchCategories() async throws -> [CategoryRow] {
    try record("fetchCategories")
    return categories
  }
  func fetchProducts() async throws -> [RemoteProduct] {
    try record("fetchProducts")
    return products
  }
  func fetchProducts(publishedSince: Date?) async throws -> [RemoteProduct] {
    guard let publishedSince else { return try await fetchProducts() }
    try record("fetchProducts(since)")
    productCursors.append(publishedSince)
    return products.filter { ($0.publishedAt ?? .distantPast) >= publishedSince }
  }
  /// Produits dépubliés (#138). Comme la RPC : `unpublished_at >= p_since`, `p_since` étant calculé par le vrai
  /// `UnpublishedProductsParameters` (curseur moins le recouvrement d'une heure).
  var unpublished: [RemoteUnpublishedProduct] = []
  var unpublishedCursors: [Date?] = []
  func setUnpublished(_ rows: [RemoteUnpublishedProduct]) { unpublished = rows }
  func fetchUnpublishedProducts(since: Date?) async throws -> [RemoteUnpublishedProduct] {
    try record("fetchUnpublishedProducts")
    unpublishedCursors.append(since)
    let threshold = UnpublishedProductsParameters(since: since).pSince
    return unpublished.filter { row in threshold.map { row.unpublishedAt >= $0 } ?? true }
      .sorted { ($0.unpublishedAt, $0.id.uuidString) < ($1.unpublishedAt, $1.id.uuidString) }
  }
  func nearbyStores(lat: Double, lng: Double, radiusM: Int, maxResults: Int) async throws -> [NearbyStoreRow] { [] }
  func searchStores(query: String, limit: Int) async throws -> [StoreSearchRow] { [] }
}

private nonisolated final class TaskHolder: @unchecked Sendable {
  private let lock = NSLock()
  private var value: Task<Void, Never>?
  var task: Task<Void, Never>? {
    get { lock.withLock { value } }
    set { lock.withLock { value = newValue } }
  }
}

@MainActor
final class SyncHarness {
  let container: ModelContainer
  let gateway = ScriptedSyncGateway()
  let clock = SyncClock()
  let online = SyncFlag(true)
  let cursors = MemorySyncCursors()
  let lists: SwiftDataListRepository
  let visits: SwiftDataVisitRepository
  let categories: SwiftDataCategoryRepository
  let engine: SyncEngine
  var context: ModelContext { container.mainContext }

  init() throws {
    container = try PersistenceStack.makeContainer(storage: .inMemory)
    lists = SwiftDataListRepository(context: container.mainContext)
    visits = SwiftDataVisitRepository(context: container.mainContext)
    categories = SwiftDataCategoryRepository(context: container.mainContext)
    engine = Self.makeEngine(gateway: gateway, container: container, cursors: cursors, clock: clock, online: online)
  }

  /// Nouveau moteur sur les mêmes données : ce que voit l'app après un arrêt.
  func makeEngine() -> SyncEngine {
    Self.makeEngine(gateway: gateway, container: container, cursors: cursors, clock: clock, online: online)
  }

  private static func makeEngine(
    gateway: ScriptedSyncGateway, container: ModelContainer, cursors: MemorySyncCursors, clock: SyncClock,
    online: SyncFlag
  ) -> SyncEngine {
    SyncEngine(
      gateway: gateway, container: container, cursors: cursors,
      classify: { PulledItemClassification(normalizedName: $0.lowercased(), categoryId: "other") },
      dependencies: SyncEngine.Dependencies(
        now: { clock.now }, jitter: { 1 }, isOnline: { online.isOn },
        // Pas de réveil autonome : les tests rythment les passes.
        sleep: { _ in try await Task.sleep(for: .seconds(3600)) }))
  }

  func entries() throws -> [OutboxEntry] {
    try context.fetch(FetchDescriptor<OutboxEntry>(sortBy: [SortDescriptor(\.sequence)]))
  }

  /// Lecture sur un contexte neuf : le contexte principal reçoit les écritures du moteur plus tard.
  func fresh<Model: PersistentModel>(_ type: Model.Type = Model.self) throws -> [Model] {
    try ModelContext(container).fetch(FetchDescriptor<Model>())
  }

  func kinds() throws -> [OutboxKind?] { try entries().map(\.kind) }

  /// Liste, article, visite avec une coche, close.
  @discardableResult
  func seedVisit(checks: Int = 1) throws -> (list: ShoppingList, visit: Visit) {
    let list = try lists.createList(name: "Courses", at: t0)
    let item = try lists.addItem(
      listId: list.id, label: "Lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy",
      at: t0)
    let visit = try visits.startVisit(storeId: UUID(), listId: list.id, listWasSorted: false, at: t0)
    for index in 0..<checks {
      try visits.addCheck(
        visitId: visit.id, itemId: item.id, subject: .category("dairy"),
        checkedAt: t0.addingTimeInterval(Double(index)))
    }
    return (list, visit)
  }

  func skipBackoff() async {
    clock.advance(SyncRetryPolicy.maximumDelay * 2)
  }
}

@MainActor
@Suite struct OutboxWritesTests {
  @Test func everyListWriteEntersTheQueueWithIt() throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "A", at: t0)
    let item = try harness.lists.addItem(
      listId: list.id, label: "Lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy",
      at: t0)
    #expect(try harness.kinds() == [.upsertList, .upsertItem])

    // Fusion : la dernière valeur gagne.
    try harness.lists.renameList(id: list.id, name: "B", at: t0)
    try harness.lists.setChecked(itemId: item.id, checkedAt: t0, at: t0)
    #expect(try harness.kinds() == [.upsertList, .upsertItem])
    let upsert = try OutboxCoding.decode(ListUpsert.self, from: try #require(harness.entries().first).payload)
    #expect(upsert.name == "B")

    // Champ local : rien en file.
    let before = try harness.entries().count
    try harness.lists.setNotFound(itemId: item.id, notFoundAt: t0, at: t0)
    #expect(try harness.entries().count == before)

    try harness.lists.deleteItem(id: item.id)
    #expect(try harness.kinds() == [.upsertList, .deleteItem])
    try harness.lists.deleteList(id: list.id, at: t0)
    #expect(try harness.kinds() == [.deleteList])
  }

  @Test func aVisitWithoutCheckIsNeverQueued() throws {
    let harness = try SyncHarness()
    let visit = try harness.visits.startVisit(storeId: UUID(), listId: UUID(), listWasSorted: false, at: t0)
    #expect(try harness.entries().isEmpty)
    #expect(try harness.visits.closeVisit(id: visit.id, at: t0) == false)
    #expect(try harness.entries().isEmpty)
  }

  @Test func theCreationIsQueuedOnlyAtTheFirstCheck() throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit(checks: 2)
    #expect(try harness.kinds() == [.upsertList, .upsertItem, .createVisit, .insertChecks, .insertChecks])
    try harness.visits.closeVisit(id: visit.id, at: t0)
    #expect(try harness.kinds().last == .closeVisit)
  }
}

@MainActor
@Suite(.serialized) struct SyncEngineSendTests {
  @Test func offlineThenBackDeliversEverythingInOrder() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit(checks: 3)
    try harness.visits.closeVisit(id: visit.id, at: t0.addingTimeInterval(60))
    let count = try harness.entries().count

    // Le système annonce l'absence de réseau : aucun appel.
    harness.online.isOn = false
    await harness.engine.drain()
    #expect(await harness.gateway.calls.isEmpty)

    // Le système se trompe : l'échec ne consomme aucun essai et ne perd rien.
    harness.online.isOn = true
    await harness.gateway.failAlways("saveList", with: .network)
    await harness.engine.drain()
    #expect(try harness.entries().count == count)
    #expect(try harness.entries().allSatisfy { $0.attempts == 0 && $0.syncState == .pending })
    #expect(await harness.gateway.calls == ["saveList"])

    // Délai global : un nouveau déclenchement n'insiste pas.
    await harness.engine.drain()
    #expect(await harness.gateway.calls == ["saveList"])

    // Retour du réseau.
    await harness.gateway.failAlways("saveList", with: nil)
    await harness.gateway.clearCalls()
    await harness.engine.drain(pull: true)
    #expect(
      await harness.gateway.calls.prefix(5).elementsEqual([
        "saveList", "insertItem", "createVisit", "insertChecks", "closeVisit",
      ]))
    #expect(try harness.entries().isEmpty)
    #expect(await harness.gateway.checkBatches.map(\.count) == [3])
    #expect(try harness.visits.visit(id: visit.id)?.syncState == .synced)
    #expect(try harness.visits.visit(id: visit.id)?.endSyncState == .synced)
    #expect(try harness.visits.checks(visitId: visit.id).allSatisfy { $0.syncState == .synced })
    #expect(try harness.lists.lists().allSatisfy { $0.syncState == .synced })
  }

  @Test func replayAfterAnInterruptedRunStaysIdempotent() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit()
    await harness.gateway.fail("insertChecks", with: [.network])
    await harness.engine.drain()
    #expect(try harness.kinds() == [.insertChecks])
    await harness.skipBackoff()
    await harness.engine.drain()
    #expect(try harness.entries().isEmpty)
    #expect(await harness.gateway.visits.count == 1)
  }

  @Test func checksAreBatchedByTwoHundred() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit(checks: 205)
    await harness.engine.drain()
    #expect(await harness.gateway.checkBatches.map(\.count) == [200, 5])
  }

  @Test func aClosureNeverOvertakesItsChecks() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit()
    try harness.visits.closeVisit(id: visit.id, at: t0.addingTimeInterval(1))
    await harness.gateway.failAlways("insertChecks", with: .dependencyMissing(code: "23503"))
    await harness.engine.drain()
    #expect(await !harness.gateway.calls.contains("closeVisit"))
    #expect(try harness.kinds() == [.insertChecks, .closeVisit])
  }

  @Test func aMissingDependencyIsCappedThenFails() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "A", at: t0)
    let other = try harness.lists.createList(name: "B", at: t0)
    await harness.gateway.setFailingList(list.id)
    for _ in 0..<SyncRetryPolicy.maxDependencyAttempts {
      await harness.engine.drain()
      await harness.skipBackoff()
    }
    let failed = try harness.entries().filter { $0.syncState == .failed }
    #expect(failed.count == 1)
    #expect(failed.first?.entityId == list.id)
    #expect(try harness.lists.list(id: list.id)?.syncState == .failed)
    // L'autre liste n'a pas été bloquée.
    #expect(try harness.lists.list(id: other.id)?.syncState == .synced)
  }

  @Test func anUnknownCategoryNeverFails() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit()
    await harness.gateway.failAlways("insertChecks", with: .unknownCategory("dairy"))
    for _ in 0..<60 {
      await harness.engine.drain()
      harness.clock.advance(SyncRetryPolicy.unknownCategoryDelay * 2)
    }
    #expect(try harness.entries().first?.syncState == .pending)
    #expect(await harness.gateway.visits.count == 1)
  }

  @Test func aRefusedBatchIsSplitToIsolateTheBadCheck() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit(checks: 3)
    let bad = try harness.visits.checks(visitId: visit.id)[1]
    await harness.gateway.setFailingCheck(bad.id, error: .constraint(code: "23514"))
    await harness.engine.drain()
    #expect(await harness.gateway.checkBatches.map(\.count) == [1, 1])
    #expect(try harness.visits.checks(visitId: visit.id)[1].syncState == .failed)
    #expect(try harness.entries().count == 1)
  }

  @Test func aDeletedListSendsTheVisitAgainWithoutList() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit()
    await harness.gateway.fail("createVisit", with: [.forbidden])
    await harness.engine.drain()
    let visits = await harness.gateway.visits
    #expect(visits.count == 1)
    #expect(visits.first?.listId == nil)
    #expect(try harness.entries().isEmpty)
  }

  @Test func aVisitRefusedWithoutListFailsWithItsChecks() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit()
    await harness.gateway.failAlways("createVisit", with: .forbidden)
    await harness.engine.drain()
    #expect(try harness.visits.visit(id: visit.id)?.syncState == .failed)
    #expect(await harness.gateway.calls.contains("verifySession"))
    #expect(await !harness.gateway.calls.contains("insertChecks"))
    #expect(try harness.entries().filter { $0.syncState == .pending }.isEmpty)
  }

  @Test func aLateCheckInOurClosedVisitCountsAsReceived() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit()
    await harness.gateway.fail("insertChecks", with: [.forbidden])
    await harness.gateway.setAccess(.closed)
    await harness.engine.drain()
    #expect(try harness.entries().isEmpty)
    #expect(try harness.visits.checks(visitId: visit.id).first?.syncState == .synced)
    #expect(await harness.gateway.checkBatches.isEmpty)
  }

  @Test func aCheckInAnotherAccountsVisitStaysLocalWithoutBlockingTheQueue() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit()
    await harness.gateway.failAlways("insertChecks", with: .forbidden)
    await harness.gateway.setAccess(.notVisible)
    await harness.engine.drain()
    #expect(try harness.visits.checks(visitId: visit.id).allSatisfy { $0.syncState == .failed })
    #expect(try harness.entries().allSatisfy { $0.syncState == .failed })
    #expect(try harness.visits.visit(id: visit.id) != nil)
    let list = try harness.lists.createList(name: "Suite", at: t0)
    let id = list.id
    await harness.engine.drain()
    #expect(try harness.lists.list(id: id)?.syncState == .synced)
  }

  /// Revue #40 : le découpage du lot ne doit jamais tourner en boucle sur un `42501` en visite ouverte.
  @Test func aRefusalInAnOpenVisitWithSeveralChecksDoesNotSpin() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit(checks: 3)
    await harness.gateway.failAlways("insertChecks", with: .forbidden)
    await harness.gateway.setAccess(.open)
    let engine = harness.engine
    let drain = Task { await engine.drain() }
    try await Task.sleep(for: .seconds(2))
    drain.cancel()
    await drain.value
    #expect(await harness.gateway.calls.filter { $0 == "insertChecks" }.count == 1)
    #expect(try harness.entries().allSatisfy { $0.syncState == .pending && $0.attempts <= 1 })
  }

  @Test func aRefusalInAnOpenVisitIsCapped() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit(checks: 3)
    await harness.gateway.failAlways("insertChecks", with: .forbidden)
    await harness.gateway.setAccess(.open)
    for _ in 0..<SyncRetryPolicy.maxDependencyAttempts {
      await harness.engine.drain()
      await harness.skipBackoff()
    }
    #expect(try harness.entries().allSatisfy { $0.syncState == .failed })
  }

  @Test func aLostSessionNeverProducesAFailedEntry() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit()
    await harness.gateway.failAlways("createVisit", with: .forbidden)
    await harness.gateway.failAlways("verifySession", with: .unauthorized)
    await harness.engine.drain()
    #expect(await harness.engine.isWaitingForSession)
    #expect(try harness.entries().allSatisfy { $0.syncState == .pending })
    #expect(try harness.visits.visit(id: visit.id)?.syncState == .pending)
  }

  @Test func aSessionLostOnAForbiddenCheckPausesToo() async throws {
    let harness = try SyncHarness()
    try harness.seedVisit()
    await harness.gateway.fail("insertChecks", with: [.forbidden])
    await harness.gateway.setAccess(.notVisible)
    await harness.gateway.failAlways("verifySession", with: .unauthorized)
    await harness.engine.drain()
    #expect(await harness.engine.isWaitingForSession)
    #expect(try harness.entries().allSatisfy { $0.syncState == .pending })
  }

  @Test func anUncodedClientErrorIsCapped() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "A", at: t0)
    let id = list.id
    await harness.gateway.failAlways("saveList", with: .server(code: "404"))
    for _ in 0..<SyncRetryPolicy.maxDependencyAttempts {
      await harness.engine.drain()
      await harness.skipBackoff()
    }
    #expect(try harness.lists.list(id: id)?.syncState == .failed)
  }

  /// Les coches ne s'attendent pas : une ligne en attente ne retient que la clôture.
  @Test func aPostponedCheckHoldsOnlyTheClosure() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit(checks: 3)
    try harness.visits.closeVisit(id: visit.id, at: t0.addingTimeInterval(10))
    let checks = try harness.visits.checks(visitId: visit.id)
    await harness.gateway.setFailingCheck(checks[0].id, error: .dependencyMissing(code: "23503"))
    await harness.engine.drain()
    #expect(await harness.gateway.checkBatches.flatMap { $0 }.count == 2)
    #expect(await !harness.gateway.calls.contains("closeVisit"))
    #expect(try harness.kinds() == [.insertChecks, .closeVisit])
  }

  /// Envoyé, reçu par le serveur, puis appli tuée avant `complete` : un nouveau moteur renvoie les mêmes lignes.
  @Test func sentThenKilledBeforeCompleteResendsTheSameIds() async throws {
    let harness = try SyncHarness()
    let (_, visit) = try harness.seedVisit(checks: 2)
    await harness.gateway.setLosesCheckResponses(true)
    await harness.engine.drain()
    #expect(try harness.kinds() == [.insertChecks, .insertChecks])

    let clock = harness.clock
    let restarted = SyncEngine(
      gateway: harness.gateway, container: harness.container, cursors: harness.cursors,
      classify: { PulledItemClassification(normalizedName: $0, categoryId: "other") },
      dependencies: SyncEngine.Dependencies(
        now: { clock.now }, jitter: { 1 }, sleep: { _ in try await Task.sleep(for: .seconds(3600)) }))
    await restarted.drain()
    #expect(try harness.entries().isEmpty)
    let batches = await harness.gateway.checkBatches
    #expect(batches.count == 2)
    #expect(batches[0].map(\.id) == batches[1].map(\.id))
    #expect(try harness.visits.checks(visitId: visit.id).allSatisfy { $0.syncState == .synced })
  }

  @Test func anEntryReplacedDuringTheSendKeepsTheNewValue() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "Avant", at: t0)
    let id = list.id
    let repository = harness.lists
    let renamed = SyncFlag(false)
    await harness.gateway.setAfterSaveList {
      await MainActor.run {
        try? repository.renameList(id: id, name: "Après", at: t0)
        renamed.isOn = true
      }
    }
    await harness.engine.drain()
    #expect(renamed.isOn)
    #expect(try harness.lists.list(id: id)?.syncState != .failed)
    await harness.skipBackoff()
    await harness.engine.drain()
    #expect(await harness.gateway.savedLists.map(\.name) == ["Avant", "Après"])
    #expect(try harness.entries().isEmpty)
    #expect(try harness.lists.list(id: id)?.syncState == .synced)
  }

  @Test func aKickDuringCancellationIsNotLost() async throws {
    let harness = try SyncHarness()
    let first = try harness.lists.createList(name: "A", at: t0)
    _ = first
    try harness.lists.createList(name: "B", at: t0)
    let engine = harness.engine
    let holder = TaskHolder()
    await harness.gateway.setAfterSaveList {
      holder.task?.cancel()
      await engine.kick()
    }
    let drain = Task { await engine.drain() }
    holder.task = drain
    await drain.value
    for _ in 0..<40 where try harness.entries().isEmpty == false {
      try await Task.sleep(for: .milliseconds(50))
    }
    #expect(try harness.entries().isEmpty)
  }

  @Test func theStoreDoesNotRunOnTheMainThread() async throws {
    let harness = try SyncHarness()
    #expect(await harness.engine.storeIsOnMainThread() == false)
  }

  @Test func aDeletionFinishesLocallyOnceAcknowledged() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "A", at: t0)
    let id = list.id
    try harness.lists.addItem(
      listId: id, label: "Lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy", at: t0)
    try harness.lists.deleteList(id: id, at: t0)
    await harness.engine.drain()
    #expect(await harness.gateway.calls.first == "deleteList")
    #expect(try harness.context.fetchCount(FetchDescriptor<ShoppingList>()) == 0)
    #expect(try harness.context.fetchCount(FetchDescriptor<ListItem>()) == 0)
  }
}

@MainActor
@Suite(.serialized) struct SyncSessionTests {
  @Test func aLostSessionPausesThenResumesWhenItReturns() async throws {
    let harness = try SyncHarness()
    try harness.lists.createList(name: "A", at: t0)
    await harness.gateway.failAlways("saveList", with: .unauthorized)
    await harness.engine.drain()
    #expect(await harness.engine.isWaitingForSession)
    #expect(try harness.entries().first?.attempts == 0)

    // Une nouvelle écriture n'insiste pas.
    await harness.gateway.clearCalls()
    await harness.engine.drain()
    #expect(await harness.gateway.calls.isEmpty)

    // Passe forcée (premier plan) : pas de session, on reste en pause, sans toucher à la file.
    await harness.gateway.failAlways("ensureSession", with: .unauthorized)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls == ["ensureSession"])
    #expect(await harness.engine.isWaitingForSession)

    await harness.gateway.failAlways("ensureSession", with: nil)
    await harness.gateway.failAlways("saveList", with: nil)
    await harness.engine.drain(pull: true)
    #expect(await !harness.engine.isWaitingForSession)
    #expect(try harness.entries().isEmpty)
  }

  @Test func aLockedKeychainIsNotALostSession() async throws {
    let harness = try SyncHarness()
    try harness.lists.createList(name: "A", at: t0)
    await harness.gateway.fail("saveList", with: [.keychainLocked])
    await harness.engine.drain()
    #expect(await !harness.engine.isWaitingForSession)
    #expect(try harness.entries().count == 1)
  }

  @Test func aPullDetectsTheLostSession() async throws {
    let harness = try SyncHarness()
    await harness.gateway.failAlways("fetchLists", with: .unauthorized)
    await harness.engine.drain(pull: true)
    #expect(await harness.engine.isWaitingForSession)
  }
}

private func listRow(_ id: UUID, name: String, updatedAt: Date) -> ListRow {
  ListRow(id: id, ownerId: UUID(), name: name, createdAt: t0, updatedAt: updatedAt)
}

private func itemRow(_ id: UUID, listId: UUID, label: String, updatedAt: Date) -> ListItemRow {
  ListItemRow(
    id: id, listId: listId, productId: nil, label: label, quantity: "2", checkedAt: nil, createdAt: t0,
    updatedAt: updatedAt)
}

@MainActor
@Suite(.serialized) struct SyncPullTests {
  @Test func newRowsAreCreatedAndTheCursorAdvances() async throws {
    let harness = try SyncHarness()
    let listId = UUID()
    let later = t0.addingTimeInterval(100)
    await harness.gateway.setPull(
      lists: [listRow(listId, name: "Serveur", updatedAt: t0)],
      items: [itemRow(UUID(), listId: listId, label: "Beurre", updatedAt: later)])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.list(id: listId)?.name == "Serveur")
    let item = try #require(try harness.lists.items(listId: listId).first)
    #expect(item.normalizedName == "beurre")
    #expect(item.categoryId == "other")
    #expect(item.syncState == .synced)
    #expect(harness.cursors.lists == t0)
    #expect(harness.cursors.items == later)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.listCursors == [nil, t0])
  }

  @Test func aPendingLocalWriteWinsOverTheServer() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "Local", at: t0)
    await harness.gateway.failAlways("saveList", with: .dependencyMissing(code: "23503"))
    await harness.gateway.setPull(lists: [listRow(list.id, name: "Serveur", updatedAt: t0.addingTimeInterval(500))])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.list(id: list.id)?.name == "Local")
  }

  /// Revue #40 : sans entrée en attente, la ligne serveur s'applique, sans comparer deux horloges.
  @Test func theServerRowAppliesWithoutPendingEntryWhateverTheClocks() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "Local", at: t0)
    let id = list.id
    await harness.engine.drain()
    await harness.gateway.setPull(lists: [listRow(id, name: "Autre appareil", updatedAt: t0.addingTimeInterval(-10))])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.list(id: id)?.name == "Autre appareil")
  }

  /// Revue #40 : un champ local ne doit ni toucher `updatedAt`, ni masquer une modification distante.
  @Test func notFoundDoesNotHideARemoteChange() async throws {
    let harness = try SyncHarness()
    let (list, _) = try harness.seedVisit()
    let item = try #require(try harness.lists.items(listId: list.id).first)
    await harness.engine.drain()
    let before = item.updatedAt
    let id = item.id
    try harness.lists.setNotFound(itemId: id, notFoundAt: t0.addingTimeInterval(500), at: t0.addingTimeInterval(500))
    #expect(item.updatedAt == before)
    await harness.gateway.setPull(items: [
      itemRow(id, listId: list.id, label: "Lait", updatedAt: t0.addingTimeInterval(10))
    ])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.items(listId: list.id).first?.quantity == "2")
  }

  @Test func aPulledItemKeepsItsLocalFields() async throws {
    let harness = try SyncHarness()
    let (list, _) = try harness.seedVisit()
    let item = try #require(try harness.lists.items(listId: list.id).first)
    try harness.lists.setNotFound(itemId: item.id, notFoundAt: t0, at: t0)
    await harness.engine.drain()
    await harness.gateway.setPull(items: [
      itemRow(item.id, listId: list.id, label: "Lait", updatedAt: t0.addingTimeInterval(10))
    ])
    await harness.engine.drain(pull: true)
    let pulled = try #require(try harness.lists.items(listId: list.id).first)
    #expect(pulled.quantity == "2")
    #expect(pulled.categoryId == "dairy")
    #expect(pulled.notFoundAt == t0)
  }

  @Test func catalogNeverDeletesACategoryAndRefreshesDaily() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let before = Set(try harness.categories.categories().map(\.id))
    let slug = try #require(before.first)
    let product = RemoteProduct(
      id: UUID(), name: "Lait", normalizedName: "lait", categorySlug: slug, offCode: nil, createdAt: t0)
    let unknown = RemoteProduct(
      id: UUID(), name: "X", normalizedName: "x", categorySlug: "inconnue", offCode: nil, createdAt: t0)
    await harness.gateway.setCatalog(
      categories: [CategoryRow(id: 7, slug: slug, name: "n", defaultRank: 1)], products: [product, unknown])
    await harness.engine.drain(pull: true)
    #expect(Set(try harness.categories.categories().map(\.id)) == before)
    #expect(try harness.categories.categories().first { $0.id == slug }?.remoteId == 7)
    let cached = try harness.context.fetch(FetchDescriptor<Product>())
    #expect(cached.first { $0.id == product.id }?.categoryId == slug)
    #expect(cached.first { $0.id == unknown.id }?.categoryId == nil)

    // Réponse vide sans catégories (catalogue illisible) : cache intact. Pas de nouvel appel dans la journée.
    await harness.gateway.setCatalog(categories: [], products: [])
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 1)
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 2)
    #expect(Set(try harness.categories.categories().map(\.id)) == before)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 2)

    // Le produit disparu du catalogue quitte le cache.
    await harness.gateway.setCatalog(categories: [], products: [product])
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 1)
  }

  /// #47 : après un catalogue complet, la descente du lendemain ne lit que les produits publiés depuis, et ne retire
  /// rien. Le catalogue complet revient une fois par semaine.
  @Test func catalogDownloadsOnlyNewlyPublishedProductsUntilTheWeeklyFullRefresh() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let slug = try #require(try harness.categories.categories().first).id
    let categories = [CategoryRow(id: 7, slug: slug, name: "n", defaultRank: 1)]
    let old = RemoteProduct(
      id: UUID(), name: "Lait", normalizedName: "lait", categorySlug: slug, offCode: nil, createdAt: t0,
      publishedAt: t0)
    await harness.gateway.setCatalog(categories: categories, products: [old])
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 1)
    #expect(harness.cursors.catalogPublished == t0)

    // Le lendemain : un produit publié depuis ; l'ancien, absent de la réponse, reste dans le cache.
    let fresh = RemoteProduct(
      id: UUID(), name: "Kéfir", normalizedName: "kefir", categorySlug: slug, offCode: nil, createdAt: t0,
      publishedAt: t0.addingTimeInterval(3600))
    await harness.gateway.setCatalog(categories: categories, products: [fresh])
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts(since)" }.count == 1)
    #expect(await harness.gateway.productCursors == [t0])
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 2)
    #expect(harness.cursors.catalogPublished == t0.addingTimeInterval(3600))

    // Une semaine après le catalogue complet, il est relu en entier : le produit absent quitte le cache.
    for _ in 0..<6 {
      harness.clock.advance(SyncRetryPolicy.catalogInterval)
      await harness.engine.drain(pull: true)
    }
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 2)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 1)
  }

  /// #138 : la descente incrémentale lit les dépublications depuis `catalogUnpublished`, avec une heure de
  /// recouvrement. Le produit dépublié quitte le cache, l'article qui le portait reste intact, le curseur avance.
  @Test func incrementalCatalogPullRemovesUnpublishedProducts() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let slug = try #require(try harness.categories.categories().first).id
    let categories = [CategoryRow(id: 7, slug: slug, name: "n", defaultRank: 1)]
    func product(_ name: String) -> RemoteProduct {
      RemoteProduct(
        id: UUID(), name: name, normalizedName: name.lowercased(), categorySlug: slug, offCode: nil, createdAt: t0,
        publishedAt: t0)
    }
    let kept = product("Lait")
    let banned = product("Injure")
    let late = product("Retard")
    let old = product("Ancien")
    await harness.gateway.setCatalog(categories: categories, products: [kept, banned, late, old])
    await harness.engine.drain(pull: true)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 4)
    let list = try harness.lists.createList(name: "Courses", at: t0)
    let item = try harness.lists.addItem(
      listId: list.id, label: "Injure", normalizedName: "injure", quantity: "2", productId: banned.id,
      categoryId: slug, at: t0)

    // Le lendemain : une dépublication, lue sans curseur (aucune encore reçue).
    let unpublishedAt = t0.addingTimeInterval(7200)
    await harness.gateway.setCatalog(categories: categories, products: [])
    await harness.gateway.setUnpublished([RemoteUnpublishedProduct(id: banned.id, unpublishedAt: unpublishedAt)])
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts(since)" }.count == 1)
    #expect(await harness.gateway.unpublishedCursors == [nil])
    let cached = Set(try harness.context.fetch(FetchDescriptor<Product>()).map(\.id))
    #expect(cached == [kept.id, late.id, old.id])
    #expect(harness.cursors.catalogUnpublished == unpublishedAt)
    // L'article garde son produit, son libellé, sa quantité et sa catégorie : aucune liste n'est cassée.
    let itemAfter = try #require(
      try harness.context.fetch(FetchDescriptor<ListItem>()).first { $0.id == item.id })
    #expect(itemAfter.productId == banned.id)
    #expect(itemAfter.label == "Injure")
    #expect(itemAfter.quantity == "2")
    #expect(itemAfter.categoryId == slug)

    // Recouvrement : une dépublication validée en retard, datée de 30 min avant le curseur, est relue ; une autre,
    // datée de 2 h avant, sort de la fenêtre. Le curseur ne recule pas.
    await harness.gateway.setUnpublished([
      RemoteUnpublishedProduct(id: old.id, unpublishedAt: unpublishedAt.addingTimeInterval(-7200)),
      RemoteUnpublishedProduct(id: late.id, unpublishedAt: unpublishedAt.addingTimeInterval(-1800)),
      RemoteUnpublishedProduct(id: banned.id, unpublishedAt: unpublishedAt),
    ])
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.unpublishedCursors == [nil, unpublishedAt])
    let remaining = Set(try harness.context.fetch(FetchDescriptor<Product>()).map(\.id))
    #expect(remaining == [kept.id, old.id])
    #expect(harness.cursors.catalogUnpublished == unpublishedAt)
  }

  /// #138 : le rechargement complet (premier, puis hebdomadaire) ne lit pas les dépublications ; il les exclut déjà
  /// (RLS), et le curseur `catalogUnpublished` reste tel quel.
  @Test func fullCatalogPullNeverReadsUnpublishedProducts() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let slug = try #require(try harness.categories.categories().first).id
    let categories = [CategoryRow(id: 7, slug: slug, name: "n", defaultRank: 1)]
    let lait = RemoteProduct(
      id: UUID(), name: "Lait", normalizedName: "lait", categorySlug: slug, offCode: nil, createdAt: t0,
      publishedAt: t0)
    await harness.gateway.setCatalog(categories: categories, products: [lait])
    await harness.gateway.setUnpublished([RemoteUnpublishedProduct(id: UUID(), unpublishedAt: t0)])
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 1)
    #expect(await !harness.gateway.calls.contains("fetchUnpublishedProducts"))
    #expect(harness.cursors.catalogUnpublished == nil)

    // Six descentes incrémentales, puis le rechargement de la semaine : aucun appel de plus pour celui-ci.
    for _ in 0..<6 {
      harness.clock.advance(SyncRetryPolicy.catalogInterval)
      await harness.engine.drain(pull: true)
    }
    #expect(await harness.gateway.calls.filter { $0 == "fetchUnpublishedProducts" }.count == 6)
    #expect(harness.cursors.catalogUnpublished == t0)
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.filter { $0 == "fetchProducts" }.count == 2)
    #expect(await harness.gateway.calls.filter { $0 == "fetchUnpublishedProducts" }.count == 6)
    #expect(harness.cursors.catalogUnpublished == t0)
  }

  /// #138 : le recouvrement d'une heure est appliqué au paramètre de la RPC ; sans curseur, `p_since` est absent.
  @Test func unpublishedProductsParametersApplyTheCatalogOverlap() throws {
    #expect(UnpublishedProductsParameters(since: t0).pSince == t0.addingTimeInterval(-3600))
    #expect(UnpublishedProductsParameters(since: nil).pSince == nil)
    let encoded = try JSONEncoder().encode(UnpublishedProductsParameters(since: nil))
    #expect(String(decoding: encoded, as: UTF8.self) == "{}")
  }

  /// #138 : le passage à un autre compte e-mail purge les préférences ; `catalogUnpublished` part avec les autres
  /// curseurs du catalogue, et la suppression du compte (même purge) aussi.
  @Test func anAccountSwitchForgetsTheUnpublishedCursor() throws {
    let harness = try SyncHarness()
    let defaults = try #require(UserDefaults(suiteName: "tests.unpublished.\(UUID().uuidString)"))
    let cursors = UserDefaultsSyncCursors(defaults: defaults)
    cursors.catalogPublished = t0
    cursors.catalogUnpublished = t0
    #expect(UserDefaultsSyncCursors.keys.contains("sync.cursor.catalogUnpublished"))
    #expect(UserDefaultsSyncCursors(defaults: defaults).catalogUnpublished == t0)
    try LocalDataPurge(
      container: harness.container, keychain: MemorySecureStore(), defaults: defaults,
      urlCache: URLCache(memoryCapacity: 1 << 20, diskCapacity: 0)
    ).run(keepingSession: true)
    #expect(cursors.catalogPublished == nil)
    #expect(cursors.catalogUnpublished == nil)
  }

  /// #69 : un catalogue vide mais lisible (catégories reçues) vide le cache. Les noms d'autres comptes téléchargés
  /// avant ne sont plus proposés ; l'historique de l'utilisateur, lui, reste proposé.
  @Test func aReadableEmptyCatalogClearsTheCacheAndItsSuggestions() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let slug = try #require(try harness.categories.categories().first?.id)
    let category = CategoryRow(id: 7, slug: slug, name: "n", defaultRank: 1)
    let foreign = RemoteProduct(
      id: UUID(), name: "Médicament de Paul", normalizedName: "medicament de paul", categorySlug: slug, offCode: nil,
      createdAt: t0)
    await harness.gateway.setCatalog(categories: [category], products: [foreign])
    await harness.engine.drain(pull: true)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 1)
    #expect(try Self.suggestions("medic", harness).map(\.label) == ["Médicament de Paul"])

    let list = try harness.lists.createList(name: "Courses", at: t0)
    try harness.lists.addItem(
      listId: list.id, label: "Mâche", normalizedName: "mache", quantity: nil, productId: nil, categoryId: slug, at: t0)
    // Plus aucun produit publié : le cache est vidé, l'historique reste proposé.
    await harness.gateway.setCatalog(categories: [category], products: [])
    harness.clock.advance(SyncRetryPolicy.catalogInterval)
    await harness.engine.drain(pull: true)
    #expect(try harness.context.fetchCount(FetchDescriptor<Product>()) == 0)
    #expect(try Self.suggestions("medic", harness).isEmpty)
    #expect(try Self.suggestions("mach", harness).map(\.label) == ["Mâche"])
  }

  /// `replaceProducts` dit si le cache a changé : l'écran Liste ouvert reconstruit alors ses suggestions.
  @Test func replaceProductsReportsWhetherTheCacheChanged() async throws {
    let harness = try SyncHarness()
    try harness.categories.seedIfNeeded()
    let slug = try #require(try harness.categories.categories().first?.id)
    let store = SyncStore(modelContainer: harness.container)
    let lait = RemoteProduct(
      id: UUID(), name: "Lait", normalizedName: "lait", categorySlug: slug, offCode: nil, createdAt: t0)
    #expect(try await store.replaceProducts([lait], catalogReadable: true))
    #expect(try await !store.replaceProducts([lait], catalogReadable: true))
    #expect(try await !store.replaceProducts([], catalogReadable: false))
    #expect(try await store.replaceProducts([], catalogReadable: true))
    #expect(try await !store.replaceProducts([], catalogReadable: true))
  }

  /// Suggestions telles que l'écran Liste les construit : historique et cache du catalogue.
  private static func suggestions(_ form: String, _ harness: SyncHarness) throws -> [ItemSuggestion] {
    ItemSuggestionIndex(
      history: try harness.lists.itemHistory(), products: try harness.context.fetch(FetchDescriptor<Product>()),
      normalizeFallback: { $0 }
    ).suggestions(forms: [form], excluding: [])
  }

  @Test func aFailedPullKeepsTheCursorAndRetriesOncePerMinute() async throws {
    let harness = try SyncHarness()
    await harness.gateway.fail("fetchItems", with: [.network])
    await harness.gateway.setPull(lists: [listRow(UUID(), name: "A", updatedAt: t0)])
    await harness.engine.drain(pull: true)
    #expect(harness.cursors.lists == nil)
    await harness.gateway.clearCalls()
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.calls.isEmpty)
    harness.clock.advance(SyncRetryPolicy.pullRetryInterval)
    await harness.engine.drain(pull: true)
    #expect(harness.cursors.lists == t0)
  }

  @Test func aFailedPullDoesNotBlockSending() async throws {
    let harness = try SyncHarness()
    await harness.gateway.failAlways("fetchLists", with: .server(code: "503"))
    await harness.engine.drain(pull: true)
    let list = try harness.lists.createList(name: "A", at: t0)
    let id = list.id
    await harness.engine.drain()
    #expect(try harness.lists.list(id: id)?.syncState == .synced)
  }

  @Test func anItemWithoutParentHoldsTheCursor() async throws {
    let harness = try SyncHarness()
    let listId = UUID()
    let itemId = UUID()
    let row = itemRow(itemId, listId: listId, label: "Beurre", updatedAt: t0)
    let later = itemRow(UUID(), listId: listId, label: "Lait", updatedAt: t0.addingTimeInterval(50))
    await harness.gateway.setPull(items: [row, later])
    await harness.engine.drain(pull: true)
    #expect(harness.cursors.items == t0)
    #expect(try harness.context.fetchCount(FetchDescriptor<ListItem>()) == 0)

    // Le parent arrive : les lignes sont relues.
    await harness.gateway.setPull(lists: [listRow(listId, name: "L", updatedAt: t0)], items: [row, later])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.items(listId: listId).count == 2)
    #expect(harness.cursors.items == t0.addingTimeInterval(50))
  }

  @Test func aPendingRowHoldsTheCursor() async throws {
    let harness = try SyncHarness()
    let list = try harness.lists.createList(name: "Local", at: t0)
    await harness.gateway.failAlways("saveList", with: .dependencyMissing(code: "23503"))
    await harness.gateway.setPull(lists: [
      listRow(list.id, name: "S", updatedAt: t0), listRow(UUID(), name: "Autre", updatedAt: t0.addingTimeInterval(50)),
    ])
    await harness.engine.drain(pull: true)
    #expect(harness.cursors.lists == t0)
  }

  @Test func cursorsOfAnotherAccountAreIgnored() async throws {
    let harness = try SyncHarness()
    await harness.gateway.setPull(lists: [listRow(UUID(), name: "A", updatedAt: t0)])
    await harness.engine.drain(pull: true)
    await harness.gateway.loseAccount()
    await harness.gateway.setPull()
    await harness.engine.drain(pull: true)
    #expect(await harness.gateway.listCursors == [nil, nil])
  }
}

/// Visite reçue par le serveur, puis vidée de ses coches pas encore parties : close et clôture envoyée, jamais
/// supprimée en local, sinon elle resterait ouverte chez lui (#62). Jamais envoyée, elle est toujours supprimée.
@MainActor
@Suite(.serialized) struct SentThenEmptiedVisitTests {
  private struct Seed {
    let visit: Visit
    let item: ListItem
    let check: Check
  }

  /// Liste, article, visite commencée à `t0` et une coche ; `sendAfter` retient la coche (et la création).
  private func seed(_ harness: SyncHarness, sendAfter: TimeInterval = 0) throws -> Seed {
    let list = try harness.lists.createList(name: "Courses", at: t0)
    let item = try harness.lists.addItem(
      listId: list.id, label: "Lait", normalizedName: "lait", quantity: nil, productId: nil, categoryId: "dairy",
      at: t0)
    let visit = try harness.visits.startVisit(storeId: UUID(), listId: list.id, listWasSorted: false, at: t0)
    let check = try harness.visits.checkItem(
      visitId: visit.id, itemId: item.id, subject: .category("dairy"), checkedAt: t0.addingTimeInterval(30),
      sendAfter: sendAfter)
    return Seed(visit: visit, item: item, check: check)
  }

  /// `createVisit` part, `insertChecks` est retenu (`23503`), puis l'article est décoché : la coche disparaît.
  private func sentThenUnchecked(_ harness: SyncHarness) async throws -> Seed {
    let seed = try seed(harness)
    await harness.gateway.failAlways("insertChecks", with: .dependencyMissing(code: "23503"))
    await harness.engine.drain()
    #expect(await harness.gateway.visits.map(\.id) == [seed.visit.id])
    #expect(try harness.kinds() == [.insertChecks])

    try harness.visits.uncheckItem(itemId: seed.item.id, checkId: seed.check.id, at: t0.addingTimeInterval(60))
    #expect(try harness.visits.checks(visitId: seed.visit.id).isEmpty)
    #expect(try harness.kinds() == [.upsertItem])
    await harness.gateway.failAlways("insertChecks", with: nil)
    return seed
  }

  private func visit(_ harness: SyncHarness, _ id: UUID) throws -> Visit? {
    try harness.fresh(Visit.self).first { $0.id == id }
  }

  /// La clôture part, à la date du début de visite, et rien d'autre ne concerne la visite.
  private func expectClosureSent(_ harness: SyncHarness, _ id: UUID) async throws {
    let closed = try #require(try visit(harness, id))
    #expect(closed.endedAt == t0)
    #expect(closed.syncState == .synced)
    #expect(closed.endSyncState == .pending)
    #expect(try harness.kinds().contains(.closeVisit))

    await harness.skipBackoff()
    await harness.engine.drain()
    #expect(try harness.entries().isEmpty)
    #expect(await harness.gateway.calls.filter { $0 == "closeVisit" }.count == 1)
    #expect(await harness.gateway.checkBatches.isEmpty)
    #expect(try visit(harness, id)?.endSyncState == .synced)
  }

  @Test func closingASentVisitWithoutChecksSendsItsClosure() async throws {
    let harness = try SyncHarness()
    let seed = try await sentThenUnchecked(harness)
    #expect(try harness.visits.closeVisit(id: seed.visit.id, at: t0.addingTimeInterval(600)))
    try await expectClosureSent(harness, seed.visit.id)
  }

  @Test func abandoningASentVisitWithoutChecksSendsItsClosure() async throws {
    let harness = try SyncHarness()
    let seed = try await sentThenUnchecked(harness)
    #expect(
      try harness.visits.abandonVisit(
        id: seed.visit.id, at: t0.addingTimeInterval(3 * 3600), staleAfter: ShoppingSession.expiry))
    try await expectClosureSent(harness, seed.visit.id)
  }

  /// Une visite neuve abandonne l'ancienne de la même façon.
  @Test func startingAnotherVisitClosesTheSentOneWithoutChecks() async throws {
    let harness = try SyncHarness()
    let seed = try await sentThenUnchecked(harness)
    let other = try harness.visits.startVisit(
      storeId: seed.visit.storeId, listId: seed.item.listId, listWasSorted: false, at: t0.addingTimeInterval(600),
      staleAfter: 60)
    #expect(other.id != seed.visit.id)
    try await expectClosureSent(harness, seed.visit.id)
  }

  /// Création annulée pendant son envoi (coche retirée entre-temps) : le serveur l'a reçue, elle le sait.
  @Test func aCreationCancelledDuringItsSendStillCountsAsReceived() async throws {
    let harness = try SyncHarness()
    let seed = try seed(harness)
    await harness.gateway.failAlways("insertChecks", with: .dependencyMissing(code: "23503"))
    let visits = harness.visits
    let (itemId, checkId) = (seed.item.id, seed.check.id)
    await harness.gateway.setAfterCreateVisit {
      await MainActor.run {
        try? visits.uncheckItem(itemId: itemId, checkId: checkId, at: t0.addingTimeInterval(60))
      }
    }
    await harness.engine.drain()
    #expect(try harness.visits.checks(visitId: seed.visit.id).isEmpty)
    #expect(try visit(harness, seed.visit.id)?.syncState == .synced)
    await harness.gateway.failAlways("insertChecks", with: nil)

    #expect(try harness.visits.closeVisit(id: seed.visit.id, at: t0.addingTimeInterval(600)))
    try await expectClosureSent(harness, seed.visit.id)
  }

  /// Clôture perdue : la réconciliation la remet en file, même sans coche.
  @Test func reconciliationRequeuesTheClosureOfASentVisitWithoutChecks() async throws {
    let harness = try SyncHarness()
    let seed = try await sentThenUnchecked(harness)
    try harness.visits.closeVisit(id: seed.visit.id, at: t0.addingTimeInterval(600))
    for entry in try harness.entries() where entry.kind == .closeVisit { harness.context.delete(entry) }
    try harness.context.save()
    #expect(try !harness.kinds().contains(.closeVisit))

    try OutboxReconciliation.run(in: harness.context, now: t0.addingTimeInterval(700))
    #expect(try harness.kinds().filter { $0 == .closeVisit }.count == 1)
    #expect(try !harness.kinds().contains(.createVisit))
  }

  /// Non-régression : jamais envoyée et sans coche, la visite est supprimée et rien ne part.
  @Test(arguments: [false, true])
  func aVisitNeverSentAndWithoutChecksIsStillDeleted(abandoning: Bool) async throws {
    let harness = try SyncHarness()
    let seed = try seed(harness, sendAfter: 5)
    try harness.visits.uncheckItem(itemId: seed.item.id, checkId: seed.check.id, at: t0.addingTimeInterval(31))
    #expect(try !harness.kinds().contains(.createVisit))
    if abandoning {
      #expect(try harness.visits.abandonVisit(id: seed.visit.id, at: t0.addingTimeInterval(3 * 3600), staleAfter: 0))
    } else {
      #expect(try !harness.visits.closeVisit(id: seed.visit.id, at: t0.addingTimeInterval(600)))
    }
    #expect(try harness.visits.visit(id: seed.visit.id) == nil)
    #expect(try !harness.kinds().contains(.closeVisit))

    await harness.skipBackoff()
    await harness.engine.drain()
    #expect(await harness.gateway.visits.isEmpty)
    #expect(await !harness.gateway.calls.contains("closeVisit"))
  }
}
