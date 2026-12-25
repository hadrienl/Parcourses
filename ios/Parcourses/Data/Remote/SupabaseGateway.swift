import Foundation
import Supabase

/// Session `supabase-swift` persistée dans le Keychain, jamais dans `UserDefaults`.
nonisolated struct KeychainAuthStorage: AuthLocalStorage {
  let store: any SecureStore

  func store(key: String, value: Data) throws { try store.set(value, forKey: key) }
  func retrieve(key: String) throws -> Data? { try store.data(forKey: key) }
  func remove(key: String) throws { try store.removeValue(forKey: key) }
}

/// Seul type de l'app à importer Supabase.
actor SupabaseGateway: RemoteGateway {
  /// Clé du dernier compte connu, à côté de la session.
  static let lastAccountKey = "last-account-id"
  /// Recouvrement du curseur : deux transactions proches peuvent valider dans le désordre.
  static let cursorOverlap: TimeInterval = 5
  /// Recouvrement du curseur du catalogue (#47) : une publication nocturne peut tenir une transaction plus longue.
  static let catalogOverlap: TimeInterval = 3600
  /// `max_rows` côté serveur. La pagination avance du nombre de lignes reçues : un plafond plus bas passe aussi.
  private static let pageSize = 1000

  /// Filtre `in` des pierres tombales : au-delà, l'URL deviendrait trop longue.
  private static let idsPerRequest = 100

  let client: SupabaseClient
  let rest: PostgrestClient
  let restURL: URL
  let publishableKey: String
  private let store: any SecureStore
  /// Suppression de compte en cours : `ensureSession` ne crée plus de compte (#68 §5.3).
  private let deletionFlags: any AccountDeletionFlagStore
  /// Compte e-mail dont la session a disparu : pas de compte anonyme recréé (vecteur `009`).
  private let accountKinds: any AccountKindStore
  /// Connexion en cours : l'acteur est réentrant, deux appels ne doivent pas créer deux comptes.
  private var signIn: Task<UUID, any Error>?
  private var categoryMap: CategoryMap?
  /// Edge Function `send-invitation` (#87) ; les tests d'intégration la lancent avec Deno, ailleurs que la pile.
  let sendInvitationURL: URL
  /// Edge Function `report-content` (#173).
  let reportContentURL: URL
  /// Edge Function `attest-device` (#137).
  let attestDeviceURL: URL
  /// Edge Function `review-sign-in` (#149), connexion du compte de revue des stores.
  let reviewSignInURL: URL
  /// Liens construits pour « Copier le lien ».
  let invitationLinks: InvitationLinks
  /// Compte de la session ouverte suspendu (#336). Posé par un refus de la session, levé par une session ouverte.
  private var accountSuspended = false
  /// Canal temps réel `user:<uid>` ouvert, `nil` en arrière-plan ou pour un compte anonyme.
  var signalChannel: RealtimeChannelV2?
  /// Tâche qui relaie les événements de ce canal.
  var signalRelay: Task<Void, Never>?
  /// Flux rendu à `RealtimeSignals`, terminé à la fermeture.
  var signalContinuation: AsyncStream<RealtimeEvent>.Continuation?

  init(
    configuration: SupabaseConfiguration, store: any SecureStore = KeychainStore(),
    deletionFlags: any AccountDeletionFlagStore = UserDefaultsAccountDeletionFlagStore(),
    accountKinds: any AccountKindStore = UserDefaultsAccountKindStore(),
    sendInvitationURL: URL? = nil, invitationLinks: InvitationLinks = InvitationLinks()
  ) {
    self.sendInvitationURL =
      sendInvitationURL ?? configuration.url.appending(path: "functions/v1/send-invitation")
    reportContentURL = configuration.url.appending(path: "functions/v1/report-content")
    attestDeviceURL = configuration.url.appending(path: "functions/v1/attest-device")
    reviewSignInURL = configuration.url.appending(path: "functions/v1/review-sign-in")
    self.invitationLinks = invitationLinks
    self.store = store
    self.deletionFlags = deletionFlags
    self.accountKinds = accountKinds
    publishableKey = configuration.publishableKey
    restURL = configuration.url.appending(path: "rest/v1")
    let client = SupabaseClient(
      supabaseURL: configuration.url,
      supabaseKey: configuration.publishableKey,
      options: SupabaseClientOptions(
        auth: .init(
          storage: KeychainAuthStorage(store: store),
          // Codes à 6 chiffres seulement, jamais de lien ni de redirection : PKCE n'a rien à protéger.
          flowType: .implicit,
          emitLocalSessionAsInitialSession: true
        )
      )
    )
    self.client = client
    let auth = client.auth
    // Client dédié plutôt que `client.from` : celui-ci retomberait sur la clé publique seule si le jeton
    // manque, et le `42501` obtenu ferait passer une coche non reçue pour reçue. Il perdrait aussi le statut
    // HTTP d'une réponse sans `code`.
    rest = PostgrestClient(
      url: configuration.url.appending(path: "rest/v1"),
      headers: ["apikey": configuration.publishableKey],
      fetch: { request in
        var request = request
        let token = try await auth.session.accessToken
        request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
        let (data, response) = try await URLSession.shared.data(for: request)
        if let http = response as? HTTPURLResponse,
          let failure = RemoteError.uncodedFailure(status: http.statusCode, body: data)
        {
          throw failure
        }
        return (data, response)
      }
    )
  }

  // MARK: - Session

  @discardableResult
  func ensureSession(captchaToken: String? = nil) async throws -> UUID {
    try await mapped { try await self.resolveSession(captchaToken: captchaToken) }
  }

  func currentAccountId() async throws -> UUID {
    try await mapped { try await self.resolveExistingSession() }
  }

  func verifySession() async throws {
    try await mapped {
      _ = try await self.resolveExistingSession()
      _ = try await self.client.auth.user()
    }
    accountSuspended = false
  }

  func isAccountSuspended() async -> Bool { accountSuspended }

  func sessionAccountId() async throws -> UUID {
    try await mapped { try await self.existingSessionUser() }
  }

  func acknowledgeAccount(_ id: UUID) async throws {
    try await mapped { try self.store.set(Data(id.uuidString.utf8), forKey: Self.lastAccountKey) }
  }

  func menuImageData(path: String, account: UUID) async throws -> Data {
    guard try await existingSessionUser() == account else { throw RemoteError.unauthorized }
    let token = try await client.auth.session.accessToken
    let url = restURL.deletingLastPathComponent().deletingLastPathComponent()
      .appending(path: "storage/v1/object/authenticated/menu-images/" + path)
    var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
    request.setValue(publishableKey, forHTTPHeaderField: "apikey")
    request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
    let (data, response) = try await URLSession.shared.data(for: request)
    guard let http = response as? HTTPURLResponse else { throw RemoteError.unexpected }
    if [401, 403, 404].contains(http.statusCode) { throw RemoteError.forbidden }
    guard http.statusCode == 200 else { throw RemoteError.unexpected }
    return data
  }

  func menusEndpoint() async -> URL? {
    restURL.deletingLastPathComponent().deletingLastPathComponent().appending(path: "functions/v1/menus-mcp")
  }

  func menusRequest(action: String, arguments: Data) async throws -> Data {
    _ = try await existingSessionUser()
    if action == "invite" {
      let token = try await client.auth.session.accessToken
      let url = sendInvitationURL.deletingLastPathComponent().appending(path: "send-calendar-invitation")
      var request = URLRequest(url: url)
      request.httpMethod = "POST"
      request.timeoutInterval = 20
      request.setValue(publishableKey, forHTTPHeaderField: "apikey")
      request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
      request.httpBody = arguments
      let (data, response) = try await URLSession.shared.data(for: request)
      guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
        throw SharingRequestError(error: "rpc_failed")
      }
      return data
    }
    let args = try JSONDecoder().decode([String: AnyJSON].self, from: arguments)
    do {
      return try await rest.rpc(
        "menus_execute", params: ["p_action": AnyJSON.string(action), "p_args": AnyJSON.object(args)]
      ).execute().data
    } catch let error as PostgrestError where error.message == MenuFavorite.limitCode {
      // Seul refus que l'app explique à part (#235) ; les autres erreurs gardent leur forme.
      throw RemoteError.constraint(code: MenuFavorite.limitCode)
    }
  }

  func pairingRequest(_ body: Data) async throws -> Data {
    _ = try await existingSessionUser()
    let token = try await client.auth.session.accessToken
    let url = sendInvitationURL.deletingLastPathComponent().appending(path: "oauth-pairing")
    var request = URLRequest(url: url)
    request.httpMethod = "POST"
    request.timeoutInterval = 30
    request.setValue(publishableKey, forHTTPHeaderField: "apikey")
    request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = body
    // Un refus garde son corps : son code dit quoi afficher.
    let (data, _) = try await URLSession.shared.data(for: request)
    return data
  }

  func listRecipes(listId: UUID) async throws -> Data {
    try await mapped {
      _ = try await self.existingSessionUser()
      return try await self.rest.rpc(
        "menus_execute",
        params: [
          "p_action": AnyJSON.string("list_recipes"),
          "p_args": AnyJSON.object(["list_id": AnyJSON.string(listId.uuidString.lowercased())]),
        ]
      ).execute().data
    }
  }

  func deleteAccount() async throws {
    do {
      // Le compte de la session, même s'il diffère du dernier connu : c'est celui que la personne utilise.
      _ = try await existingSessionUser()
      // Nouvel essai après une réponse perdue : le compte a peut-être déjà disparu. Le jeton d'accès en cours le
      // prouve (403 `user_not_found`) ; le rafraîchir d'abord effacerait la session sans livrer cette preuve.
      if await deletionProofWithCurrentToken() == true {
        throw RemoteError.accountGone(code: ErrorCode.userNotFound.rawValue)
      }
      // Jeton neuf, valable une heure : un nouvel essai après une réponse perdue passe avec le même compte.
      // Refusé (`refresh_token_not_found`) : le compte a déjà été supprimé.
      _ = try await client.auth.refreshSession()
      // Réponse 204 sans corps. Idempotente : rejouée après succès, elle ne trouve plus rien et réussit.
      _ = try await rest.rpc("delete_my_account").execute()
    } catch {
      noteSuspension(error)
      throw Self.classifyForDeletion(error)
    }
  }

  func signOutLocally() async throws {
    categoryMap = nil
    accountSuspended = false
    try await mapped {
      // `LocalDataPurge` a déjà vidé le Keychain : sans session lisible, `signOut` ne contacte pas le serveur.
      // S'il en restait une, le SDK la retire avant d'appeler `logout`, dont l'échec ne change rien.
      try? await self.client.auth.signOut(scope: .local)
      guard self.client.auth.currentSession == nil else { throw RemoteError.unexpected }
    }
  }

  func localSessionAccountId() async throws -> UUID? {
    do {
      guard let session = client.auth.currentSession else {
        // Keychain verrouillé : `currentSession` est nil alors que la session existe peut-être.
        try store.verifyAvailable()
        return nil
      }
      return session.user.id
    } catch {
      throw Self.classify(error)
    }
  }

  func confirmAccountDeleted() async throws -> Bool {
    do {
      guard client.auth.currentSession != nil else {
        try store.verifyAvailable()
        // Pas de session sur l'appareil : le serveur ne peut rien prouver.
        throw RemoteError.unauthorized
      }
      // D'abord le jeton d'accès en cours, sans rafraîchir : 403 `user_not_found` prouve la suppression, une
      // réponse positive prouve que le compte existe. Le SDK change `refresh_token_not_found` en `sessionMissing`
      // et efface la session : le rafraîchissement ne vient qu'ensuite, pour un jeton expiré ou refusé.
      if let proof = await deletionProofWithCurrentToken() { return proof }
      _ = try await client.auth.refreshSession()
      _ = try await client.auth.user()
      return false
    } catch let error as AuthError where Self.deletionProofCode(error) != nil {
      return true
    } catch {
      noteSuspension(error)
      throw Self.classifyForDeletion(error)
    }
  }

  /// Interroge `/user` avec le jeton d'accès en cours, sans le rafraîchir ni toucher à la session.
  /// `true` : suppression prouvée ; `false` : le compte existe ; `nil` : rien de sûr (jeton expiré, réseau…).
  private func deletionProofWithCurrentToken() async -> Bool? {
    guard let token = client.auth.currentSession?.accessToken else { return nil }
    do {
      _ = try await client.auth.user(jwt: token)
      return false
    } catch let error as AuthError where Self.deletionProofCode(error) != nil {
      return true
    } catch {
      return nil
    }
  }

  func serverDate() async throws -> Date? {
    try await authorized {
      // Lecture minimale : seul l'en-tête compte, et il prouve que PostgREST répond.
      let response = try await self.rest.from(CategoryRow.table).select("id").limit(1).execute().response
      return response.value(forHTTPHeaderField: "Date").flatMap(ServerClock.parseHTTPDate)
    }
  }

  private func resolveSession(captchaToken: String?) async throws -> UUID {
    let id = try await currentOrNewUser(captchaToken: captchaToken)
    let known = try store.data(forKey: Self.lastAccountKey).flatMap { String(bytes: $0, encoding: .utf8) }
    if let known {
      guard known == id.uuidString else { throw RemoteError.accountChanged }
    } else {
      try store.set(Data(id.uuidString.utf8), forKey: Self.lastAccountKey)
    }
    return id
  }

  func resolveExistingSession() async throws -> UUID {
    let id = try await existingSessionUser()
    let known = try store.data(forKey: Self.lastAccountKey).flatMap { String(bytes: $0, encoding: .utf8) }
    if let known {
      guard known == id.uuidString else { throw RemoteError.accountChanged }
    } else {
      try store.set(Data(id.uuidString.utf8), forKey: Self.lastAccountKey)
    }
    return id
  }

  private func existingSessionUser() async throws -> UUID {
    guard client.auth.currentSession != nil else {
      // Keychain verrouillé : `currentSession` est nil alors que la session existe.
      try store.verifyAvailable()
      throw RemoteError.unauthorized
    }
    return try await client.auth.session.user.id
  }

  private func currentOrNewUser(captchaToken: String?) async throws -> UUID {
    let auth = client.auth
    // Suppression en cours : un compte créé maintenant recevrait toutes les données locales (`AccountRekey`).
    if deletionFlags.isDeletionPending { return try await existingSessionUser() }
    if auth.currentSession != nil {
      do {
        return try await auth.session.user.id
      } catch let error as AuthError where Self.isSessionGone(error) {
        // Le SDK garde la session sur certains échecs : on ne crée un compte que si elle a disparu.
        guard auth.currentSession == nil else { throw error }
      }
    }
    if let signIn { return try await signIn.value }
    // Compte e-mail sans session : la synchro attend la reconnexion, jamais un compte anonyme de plus (vecteur `009`).
    if SyncDecisions.sessionLossAction(accountKind: accountKinds.kind) == .waitForSignIn {
      try store.verifyAvailable()
      throw RemoteError.unauthorized
    }
    // Keychain verrouillé (arrière-plan avant le premier déverrouillage) : `currentSession` est nil alors
    // que la session existe. On échoue ici pour ne pas créer un second compte.
    try store.verifyAvailable()
    let task = Task {
      let id = try await auth.signInAnonymously(captchaToken: captchaToken).user.id
      guard auth.currentSession != nil else { throw RemoteError.unauthorized }
      return id
    }
    signIn = task
    defer { signIn = nil }
    return try await task.value
  }

  // MARK: - Listes et articles

  func saveList(_ list: ListUpsert) async throws {
    try await authorized {
      let updated: [IdentifierRow] =
        try await self.rest.from(ListUpsert.table)
        .update(ListPatch(name: list.name))
        .eq("id", value: list.id)
        .select("id")
        .execute().value
      if updated.isEmpty { try await self.insertIgnoringDuplicates(list, into: ListUpsert.table) }
    }
  }

  func deleteList(id: UUID) async throws {
    try await authorized { _ = try await self.rest.from(ListUpsert.table).delete().eq("id", value: id).execute() }
  }

  func insertItem(_ item: ListItemUpsert) async throws -> Bool {
    try await authorized {
      // `on conflict do nothing` ne renvoie que les lignes insérées : rien si l'article existait déjà (insertion
      // précédente dont la réponse s'est perdue) ou s'il est enterré (pierre tombale).
      let inserted: [IdentifierRow] =
        try await self.rest.from(ListItemUpsert.table)
        .upsert(item, onConflict: "id", returning: .representation, ignoreDuplicates: true)
        .select("id")
        .execute().value
      return !inserted.isEmpty
    }
  }

  func updateItem(id: UUID, fields: ListItemFields) async throws -> Bool {
    guard !Set(fields.columns).isDisjoint(with: ListItemFields.all) else { return true }
    return try await authorized {
      let updated: [IdentifierRow] =
        try await self.rest.from(ListItemUpsert.table)
        .update(fields)
        .eq("id", value: id)
        .select("id")
        .execute().value
      return !updated.isEmpty
    }
  }

  func deleteItem(id: UUID) async throws -> Bool {
    try await authorized {
      let deleted: [IdentifierRow] =
        try await self.rest.from(ListItemUpsert.table).delete().eq("id", value: id).select("id").execute().value
      return !deleted.isEmpty
    }
  }

  // MARK: - Visites et coches

  func createVisit(_ visit: VisitInsert) async throws {
    try await authorized { try await self.insertIgnoringDuplicates(visit, into: VisitInsert.table) }
  }

  func insertChecks(_ checks: [CheckUpload]) async throws {
    guard !checks.isEmpty else { return }
    try await authorized {
      let rows = try await self.wireChecks(checks)
      try await self.insertIgnoringDuplicates(rows, into: CheckInsert.table)
    }
  }

  private func wireChecks(_ checks: [CheckUpload]) async throws -> [CheckInsert] {
    var map = try await currentCategoryMap()
    var rows: [CheckInsert] = []
    for check in checks {
      switch check.target {
      case .product(let productId):
        rows.append(
          .init(id: check.id, visitId: check.visitId, target: .product(productId), checkedAt: check.checkedAt))
      case .category(let slug):
        if map.shouldReload(forSlug: slug, now: .now) {
          map = try await reloadCategoryMap()
          if map.remoteId(forSlug: slug) == nil {
            map.markMissing(slug, at: .now)
            categoryMap = map
          }
        }
        guard let remoteId = map.remoteId(forSlug: slug) else { throw RemoteError.unknownCategory(slug) }
        rows.append(
          .init(id: check.id, visitId: check.visitId, target: .category(remoteId), checkedAt: check.checkedAt))
      }
    }
    return rows
  }

  /// Sans effet si la visite est déjà close : la RLS ne laisse voir que les visites ouvertes.
  func closeVisit(id: UUID, endedAt: Date) async throws {
    try await authorized {
      _ = try await self.rest.from(VisitInsert.table)
        .update(VisitClose(endedAt: endedAt))
        .eq("id", value: id)
        .is("ended_at", value: nil)
        .execute()
    }
  }

  func visitAccess(id: UUID) async throws -> VisitAccess {
    try await authorized {
      let rows: [VisitEndRow] =
        try await self.rest.from(VisitInsert.table).select("ended_at").eq("id", value: id).execute().value
      guard let row = rows.first else { return .notVisible }
      return row.endedAt == nil ? .open : .closed
    }
  }

  // MARK: - Lecture

  func fetchLists(updatedAfter: Date?) async throws -> [ListRow] {
    try await fetchUpdated(ListRow.self, updatedAfter: updatedAfter)
  }

  func fetchItems(updatedAfter: Date?) async throws -> [ListItemRow] {
    try await fetchUpdated(ListItemRow.self, updatedAfter: updatedAfter)
  }

  func fetchItems(listId: UUID) async throws -> [ListItemRow] {
    try await authorized {
      try await self.fetchAllPages { from, to in
        try await self.rest.from(ListItemRow.table).select(Self.selection(of: ListItemRow.self))
          .eq("list_id", value: listId).order("id").range(from: from, to: to).execute().value
      }
    }
  }

  func fetchItemIds(listId: UUID) async throws -> [UUID] {
    try await authorized {
      let rows: [IdentifierRow] = try await self.fetchAllPages { from, to in
        try await self.rest.from(ListItemRow.table).select("id")
          .eq("list_id", value: listId).order("id").range(from: from, to: to).execute().value
      }
      return rows.map(\.id)
    }
  }

  func accessibleListIds() async throws -> [UUID] {
    try await authorized {
      let rows: [IdentifierRow] = try await self.rest.rpc("accessible_list_ids").execute().value
      return rows.map(\.id)
    }
  }

  func fetchTombstones(after: Date?) async throws -> [TombstoneRow] {
    try await authorized {
      try await self.fetchAllPages { from, to in
        var query = self.rest.from(TombstoneRow.table).select(Self.selection(of: TombstoneRow.self))
        if let after { query = query.gte("deleted_at", value: after.addingTimeInterval(-Self.cursorOverlap)) }
        return try await query.order("deleted_at").order("id").range(from: from, to: to).execute().value
      }
    }
  }

  func fetchTombstones(ids: [UUID]) async throws -> [TombstoneRow] {
    guard !ids.isEmpty else { return [] }
    return try await authorized {
      var rows: [TombstoneRow] = []
      for start in stride(from: 0, to: ids.count, by: Self.idsPerRequest) {
        let chunk = ids[start..<min(start + Self.idsPerRequest, ids.count)].map(\.uuidString)
        rows += try await self.rest.from(TombstoneRow.table).select(Self.selection(of: TombstoneRow.self))
          .in("id", values: chunk).execute().value
      }
      return rows
    }
  }

  func fetchCategories() async throws -> [CategoryRow] {
    try await authorized { try await self.loadCategories() }
  }

  func fetchProducts() async throws -> [RemoteProduct] {
    try await fetchProducts(publishedSince: nil)
  }

  /// `publishedSince` : produits publiés depuis cette date (#47), avec un recouvrement d'une heure (une publication
  /// datée du début de sa transaction peut valider après la lecture). `nil` : tout le catalogue publié.
  func fetchProducts(publishedSince: Date?) async throws -> [RemoteProduct] {
    try await authorized {
      let rows: [ProductRow] = try await self.fetchAllPages { from, to in
        var query = self.rest.from(ProductRow.table).select(Self.selection(of: ProductRow.self))
        if let publishedSince {
          query = query.gte("published_at", value: publishedSince.addingTimeInterval(-Self.catalogOverlap))
        }
        return try await query.order("id").range(from: from, to: to).execute().value
      }
      var map = try await self.currentCategoryMap()
      if rows.contains(where: { row in row.categoryId.map { map.slug(forRemoteId: $0) == nil } ?? false }) {
        map = try await self.reloadCategoryMap()
      }
      return try rows.map { row in
        var slug: String?
        if let categoryId = row.categoryId {
          guard let known = map.slug(forRemoteId: categoryId) else {
            throw RemoteError.unknownCategory(String(categoryId))
          }
          slug = known
        }
        return RemoteProduct(
          id: row.id, name: row.name, normalizedName: row.normalizedName, categorySlug: slug,
          offCode: row.offCode, createdAt: row.createdAt, publishedAt: row.publishedAt)
      }
    }
  }

  /// `since` : produits dépubliés depuis cette date (#138), avec le même recouvrement d'une heure que les
  /// publications. `nil` : tous. La RPC trie par `unpublished_at, id`, ce qui rend la pagination stable.
  func fetchUnpublishedProducts(since: Date?) async throws -> [RemoteUnpublishedProduct] {
    let parameters = UnpublishedProductsParameters(since: since)
    return try await authorized {
      try await self.fetchAllPages { from, to in
        try await self.rest.rpc("unpublished_products", params: parameters).range(from: from, to: to).execute().value
      }
    }
  }

  func resolveProducts(_ items: [ProductResolutionRequest]) async throws -> [ResolvedProductRow] {
    guard !items.isEmpty else { return [] }
    let parameters = ResolveProductsParameters(pItems: items)
    return try await authorized {
      try await self.rest.rpc("resolve_products", params: parameters).execute().value
    }
  }

  func nearbyStores(lat: Double, lng: Double, radiusM: Int, maxResults: Int) async throws -> [NearbyStoreRow] {
    let parameters = NearbyStoresParameters(lat: lat, lng: lng, radiusM: radiusM, maxResults: maxResults)
    return try await authorized {
      try await self.rest.rpc("nearby_stores", params: parameters).execute().value
    }
  }

  func searchStores(query: String, limit: Int) async throws -> [StoreSearchRow] {
    let parameters = SearchStoresParameters(q: query, maxResults: limit)
    return try await authorized {
      try await self.rest.rpc("search_stores", params: parameters).execute().value
    }
  }

  func storeOrganicAisle(id: UUID) async throws -> Bool? {
    try await authorized {
      let rows: [StoreOrganicAisleRow] =
        try await self.rest.from("stores").select("organic_aisle").eq("id", value: id).execute().value
      return rows.first?.organicAisle
    }
  }

  func graphSnapshot(storeId: UUID, knownVersion: Int64?) async throws -> GraphSnapshotResponse {
    let parameters = GraphSnapshotParameters(storeId: storeId, knownVersion: knownVersion)
    return try await authorized {
      GraphSnapshotResponse.parse(try await self.rest.rpc("store_graph_snapshot", params: parameters).execute().data)
    }
  }

  // MARK: - Comptes e-mail

  func accountEmail() async throws -> String? {
    do {
      guard let session = client.auth.currentSession else {
        try store.verifyAvailable()
        return nil
      }
      return session.user.isAnonymous ? nil : session.user.email
    } catch {
      throw Self.classify(error)
    }
  }

  func linkEmail(_ email: String) async throws {
    try await mappedAuth {
      // Le compte anonyme de l'appareil, créé s'il manque (premier lancement hors ligne) : c'est lui qui reçoit l'adresse.
      _ = try await self.currentOrNewUser(captchaToken: nil)
      _ = try await self.client.auth.update(user: UserAttributes(email: email))
    }
  }

  func signInWithEmail(_ email: String) async throws {
    try await mappedAuth {
      try await self.client.auth.signInWithOTP(email: email, shouldCreateUser: false)
    }
  }

  func verifyCode(email: String, code: String, purpose: EmailCodePurpose) async throws -> VerifiedCode {
    let verified = try await mappedAuth {
      let auth = self.client.auth
      // Gardé avant la vérification : la session change de compte quand l'adresse en a déjà un.
      var previous: KeptAnonymousSession?
      if let session = auth.currentSession {
        previous = await Self.anonymousSessionToKeep(
          accountId: session.user.id, isAnonymous: session.user.isAnonymous, accessToken: session.accessToken,
          expiresAt: session.expiresAt, now: Date.now.timeIntervalSince1970,
          refresh: { try await auth.refreshSession().accessToken })
      }
      switch purpose {
      case .review:
        // Compte de revue (#149) : la session vient de `review-sign-in`, jamais de `verifyOTP`.
        let granted = try await self.reviewSignIn(email: email, code: code)
        let installed = try await auth.setSession(accessToken: granted.accessToken, refreshToken: granted.refreshToken)
        // Comme Android : une session d'un autre compte que celui accordé n'est jamais gardée.
        guard installed.user.id == granted.userId else {
          try? await auth.signOut(scope: .local)
          throw RemoteError.unexpected
        }
      case .link, .signIn:
        let type: EmailOTPType = purpose == .link ? .emailChange : .email
        let response = try await auth.verifyOTP(email: email, token: code, type: type)
        // Sans session dans la réponse, le jeton en cours porte encore `is_anonymous` : on le renouvelle.
        if response.session == nil { _ = try await auth.refreshSession() }
      }
      guard let session = auth.currentSession else { throw RemoteError.unauthorized }
      let left = previous.flatMap { $0.accountId != session.user.id ? $0.accessToken : nil }
      return VerifiedCode(accountId: session.user.id, previousAnonymousToken: left)
    }
    categoryMap = nil
    accountSuspended = false
    return verified
  }

  func displayName() async throws -> String? {
    try await mapped {
      let id = try await self.resolveExistingSession()
      let rows: [DisplayNameRow] =
        try await self.rest.from(ProfileRow.table).select("display_name").eq("user_id", value: id).execute().value
      return rows.first?.displayName
    }
  }

  func setDisplayName(_ name: String) async throws {
    try await mapped {
      let id = try await self.resolveExistingSession()
      let updated: [UserIdentifierRow] =
        try await self.rest.from(ProfileRow.table)
        .update(ProfilePatch(displayName: name))
        .eq("user_id", value: id)
        .select("user_id")
        .execute().value
      // `user_id` vaut `auth.uid()` par défaut : seule la colonne accordée part.
      if updated.isEmpty {
        try await self.rest.from(ProfileRow.table).insert(ProfilePatch(displayName: name), returning: .minimal)
          .execute()
      }
    }
  }

  /// Même chemin que `signOutLocally` : le SDK retire la session de l'appareil, puis appelle `logout` (révocation du
  /// jeton de rafraîchissement de cette session). Un échec réseau n'y change rien, le jeton expirera de lui-même.
  func signOut() async throws {
    try await signOutLocally()
  }

  func deleteAccount(accessToken: String) async throws {
    // Jamais le compte de la session : seul un compte quitté est supprimé ici.
    guard accessToken != client.auth.currentSession?.accessToken else { throw RemoteError.rejected(code: "current") }
    var request = URLRequest(url: restURL.appending(path: "rpc/delete_my_account"))
    request.httpMethod = "POST"
    request.setValue(publishableKey, forHTTPHeaderField: "apikey")
    request.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = Data("{}".utf8)
    do {
      let (data, response) = try await URLSession.shared.data(for: request)
      guard let http = response as? HTTPURLResponse else { throw RemoteError.unexpected }
      if let failure = RemoteError.uncodedFailure(status: http.statusCode, body: data) { throw failure }
      guard (200..<300).contains(http.statusCode) else {
        let body = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        throw RemoteError.fromPostgrest(code: body?["code"] as? String)
      }
    } catch {
      throw Self.classify(error)
    }
  }

  /// Le jeton gardé sert après la reprise, quelques minutes plus tard au plus : il doit lui rester au moins 10 min.
  static let keptTokenMinimumLifetime: TimeInterval = 600

  static func needsRefreshBeforeKeeping(expiresAt: TimeInterval, now: TimeInterval) -> Bool {
    expiresAt - now < keptTokenMinimumLifetime
  }

  /// Compte anonyme quitté et son jeton, gardés avant `verifyOTP` pour `deleteAccount(accessToken:)`.
  nonisolated struct KeptAnonymousSession: Sendable, Equatable {
    let accountId: UUID
    let accessToken: String
  }

  /// Session anonyme à garder : son jeton, rafraîchi d'abord s'il lui reste moins de 10 min. Un rafraîchissement en
  /// échec donne `nil` (aucun jeton, l'ancien compte sera purgé pour inactivité, #68) : jamais d'erreur, un code valide
  /// ne doit pas échouer pour ça. `nil` aussi pour une session non anonyme.
  static func anonymousSessionToKeep(
    accountId: UUID, isAnonymous: Bool, accessToken: String, expiresAt: TimeInterval, now: TimeInterval,
    refresh: @Sendable () async throws -> String
  ) async -> KeptAnonymousSession? {
    guard isAnonymous else { return nil }
    guard needsRefreshBeforeKeeping(expiresAt: expiresAt, now: now) else {
      return KeptAnonymousSession(accountId: accountId, accessToken: accessToken)
    }
    guard let refreshed = try? await refresh() else { return nil }
    return KeptAnonymousSession(accountId: accountId, accessToken: refreshed)
  }

  /// Refus de GoTrue gardé tel quel (statut et `error_code`) : l'écran de connexion en tire son message. Un refus de
  /// `review-sign-in`, déjà traduit, passe tel quel.
  private func mappedAuth<T: Sendable>(_ operation: @Sendable () async throws -> T) async throws -> T {
    do {
      return try await operation()
    } catch let AuthError.api(_, code, _, response) {
      throw AuthRequestError(status: response.statusCode, code: code.rawValue)
    } catch let error as AuthRequestError {
      throw error
    } catch {
      throw Self.classify(error)
    }
  }

  // MARK: - Outils

  private func loadCategories() async throws -> [CategoryRow] {
    let rows: [CategoryRow] =
      try await rest.from(CategoryRow.table).select(Self.selection(of: CategoryRow.self))
      .order("default_rank").execute().value
    categoryMap = CategoryMap(rows: rows, missingSlugs: categoryMap?.missingSlugs ?? [:])
    return rows
  }

  private func currentCategoryMap() async throws -> CategoryMap {
    if let categoryMap { return categoryMap }
    return try await reloadCategoryMap()
  }

  private func reloadCategoryMap() async throws -> CategoryMap {
    let rows = try await loadCategories()
    return categoryMap ?? CategoryMap(rows: rows)
  }

  private func fetchUpdated<Row: TableDTO>(_ type: Row.Type, updatedAfter: Date?) async throws -> [Row] {
    try await authorized {
      try await self.fetchAllPages { from, to in
        var query = self.rest.from(Row.table).select(Self.selection(of: Row.self))
        if let updatedAfter {
          query = query.gte("updated_at", value: updatedAfter.addingTimeInterval(-Self.cursorOverlap))
        }
        // `id` départage les lignes de même date : sans lui, une page pourrait en sauter.
        return try await query.order("updated_at").order("id").range(from: from, to: to).execute().value
      }
    }
  }

  func fetchAllPages<Row: Sendable>(
    _ page: @Sendable (_ from: Int, _ to: Int) async throws -> [Row]
  ) async throws -> [Row] {
    var rows: [Row] = []
    while true {
      let next = try await page(rows.count, rows.count + Self.pageSize - 1)
      if next.isEmpty { return rows }
      rows += next
    }
  }

  static func selection<Row: TableDTO>(of type: Row.Type) -> String {
    Row.columns.joined(separator: ",")
  }

  /// `on conflict (id) do nothing` : un renvoi après une perte de réseau ne crée pas de doublon.
  private func insertIgnoringDuplicates(_ values: some Encodable & Sendable, into table: String) async throws {
    try await rest.from(table)
      .upsert(values, onConflict: "id", returning: .minimal, ignoreDuplicates: true)
      .execute()
  }

  /// Toute requête passe par une session valide du même compte, puis ses erreurs sont classées.
  func authorized<T: Sendable>(_ operation: @Sendable () async throws -> T) async throws -> T {
    try await mapped {
      // Jamais de compte créé ici : sans session, l'appelant reçoit `unauthorized` et attend.
      _ = try await self.resolveExistingSession()
      return try await operation()
    }
  }

  func mapped<T: Sendable>(_ operation: @Sendable () async throws -> T) async throws -> T {
    do {
      return try await operation()
    } catch {
      noteSuspension(error)
      throw Self.classify(error)
    }
  }

  /// Seules la session ouverte et sa lecture passent par ici : un code refusé (`mappedAuth`) n'y vient jamais.
  private func noteSuspension(_ error: any Error) {
    guard let error = error as? AuthError, Self.isSuspension(error), !accountSuspended else { return }
    accountSuspended = true
    Task { @MainActor in NotificationCenter.default.post(name: .accountDidGetSuspended, object: nil) }
  }

  static func isSuspension(_ error: AuthError) -> Bool {
    guard case .api(_, .userBanned, _, _) = error else { return false }
    return true
  }

  static func classify(_ error: any Error) -> RemoteError {
    switch error {
    case let error as RemoteError: return error
    case let error as PostgrestError: return .fromPostgrest(code: error.code)
    case let error as HTTPError: return .fromHTTP(status: error.response.statusCode)
    case let error as AuthError: return classify(error)
    case is URLError, is CancellationError: return .network
    case let error as KeychainError:
      let isLocked = error.status == errSecInteractionNotAllowed || error.status == errSecDataNotAvailable
      return isLocked ? .keychainLocked : .unauthorized
    default: return .unexpected
    }
  }

  static func classify(_ error: AuthError) -> RemoteError {
    if isSessionGone(error) { return .unauthorized }
    guard case .api(_, let code, _, let response) = error else { return .unauthorized }
    // Côté Auth, 401 et 403 signifient une session refusée, jamais une donnée refusée.
    let status = response.statusCode
    if status == 401 || status == 403 || code == .userNotFound || code == .userBanned { return .unauthorized }
    return .server(code: String(status))
  }

  /// Codes GoTrue qui prouvent qu'un compte ou sa session n'existent plus (#68) : rien d'autre ne le prouve.
  static let deletionProofCodes: [ErrorCode] = [.userNotFound, .refreshTokenNotFound, .sessionNotFound]

  /// Code GoTrue d'une preuve de suppression, `nil` sinon.
  static func deletionProofCode(_ error: AuthError) -> String? {
    guard case .api(_, let code, _, _) = error, deletionProofCodes.contains(code) else { return nil }
    return code.rawValue
  }

  /// Erreurs d'URLSession où la requête n'a pas quitté l'appareil. Un délai dépassé ou une connexion perdue
  /// laissent un doute : la requête a pu arriver.
  static let notSentURLErrors: Set<URLError.Code> = [
    .notConnectedToInternet, .cannotFindHost, .cannotConnectToHost, .dnsLookupFailed, .dataNotAllowed,
    .internationalRoamingOff,
  ]

  /// Classement propre à la suppression du compte : garde le code GoTrue d'une preuve (`accountGone`) et distingue
  /// une requête jamais partie (`notSent`). Le reste suit `classify`.
  static func classifyForDeletion(_ error: any Error) -> RemoteError {
    switch error {
    case let error as AuthError:
      if let code = deletionProofCode(error) { return .accountGone(code: code) }
      return isSuspension(error) ? .accountSuspended : classify(error)
    case let error as URLError where notSentURLErrors.contains(error.code):
      return .notSent
    default:
      return classify(error)
    }
  }

  /// La session ne reviendra pas : seul un nouveau compte anonyme permet de continuer.
  static func isSessionGone(_ error: AuthError) -> Bool {
    switch error {
    case .sessionMissing:
      return true
    case .api(_, let code, _, _):
      return [.refreshTokenNotFound, .refreshTokenAlreadyUsed, .sessionNotFound].contains(code)
    default:
      return false
    }
  }
}

private nonisolated struct IdentifierRow: Decodable, Sendable {
  let id: UUID
}

private nonisolated struct UserIdentifierRow: Decodable, Sendable {
  let userId: UUID

  enum CodingKeys: String, CodingKey {
    case userId = "user_id"
  }
}

private nonisolated struct DisplayNameRow: Decodable, Sendable {
  let displayName: String

  enum CodingKeys: String, CodingKey {
    case displayName = "display_name"
  }
}

private nonisolated struct VisitEndRow: Decodable, Sendable {
  let endedAt: Date?

  enum CodingKeys: String, CodingKey {
    case endedAt = "ended_at"
  }
}

private nonisolated struct StoreOrganicAisleRow: Decodable, Sendable {
  let organicAisle: Bool

  enum CodingKeys: String, CodingKey {
    case organicAisle = "organic_aisle"
  }
}

private nonisolated struct GraphSnapshotParameters: Encodable, Sendable {
  let storeId: UUID
  let knownVersion: Int64?

  enum CodingKeys: String, CodingKey {
    case storeId = "p_store_id"
    case knownVersion = "p_known_version"
  }
}

/// Paramètres de `unpublished_products` (#138). Le recouvrement est appliqué ici ; `p_since` absent vaut nul côté
/// serveur (tous les produits dépubliés).
nonisolated struct UnpublishedProductsParameters: Encodable, Sendable, Equatable {
  let pSince: Date?

  init(since: Date?) {
    pSince = since?.addingTimeInterval(-SupabaseGateway.catalogOverlap)
  }

  enum CodingKeys: String, CodingKey {
    case pSince = "p_since"
  }
}

private nonisolated struct ResolveProductsParameters: Encodable, Sendable {
  let pItems: [ProductResolutionRequest]

  enum CodingKeys: String, CodingKey {
    case pItems = "p_items"
  }
}

private nonisolated struct SearchStoresParameters: Encodable, Sendable {
  let q: String
  let maxResults: Int

  enum CodingKeys: String, CodingKey {
    case q
    case maxResults = "max_results"
  }
}

private nonisolated struct NearbyStoresParameters: Encodable, Sendable {
  let lat: Double
  let lng: Double
  let radiusM: Int
  let maxResults: Int

  enum CodingKeys: String, CodingKey {
    case lat, lng
    case radiusM = "radius_m"
    case maxResults = "max_results"
  }
}
