import Foundation
import SwiftData
import Testing

@testable import Parcourses

private final class ListRecipesBundleToken {}

/// Fichier de `shared/test-vectors/list-recipes/`, copié dans le bundle de test.
nonisolated struct ListRecipesVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data
  var testDescription: String { name }

  static let all: [ListRecipesVectorFile] = {
    guard
      let directory = Bundle(for: ListRecipesBundleToken.self).url(forResource: "list-recipes", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { ListRecipesVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// Passerelle dont seules les recettes de liste répondent.
private actor RecipesGateway: RemoteGateway {
  var response: Result<Data, RemoteError>
  private(set) var calls: [UUID] = []

  init(_ response: Result<Data, RemoteError>) { self.response = response }
  func set(_ response: Result<Data, RemoteError>) { self.response = response }

  func listRecipes(listId: UUID) async throws -> Data {
    calls.append(listId)
    return try response.get()
  }

  func storeOrganicAisle(id: UUID) async throws -> Bool? { nil }
  func graphSnapshot(storeId: UUID, knownVersion: Int64?) async throws -> GraphSnapshotResponse {
    throw RemoteError.network
  }
  func ensureSession(captchaToken: String?) async throws -> UUID { throw RemoteError.unauthorized }
  func currentAccountId() async throws -> UUID { throw RemoteError.unauthorized }
  func verifySession() async throws { throw RemoteError.unauthorized }
  func resolveProducts(_ items: [ProductResolutionRequest]) async throws -> [ResolvedProductRow] {
    throw RemoteError.unauthorized
  }
  func sessionAccountId() async throws -> UUID { throw RemoteError.unauthorized }
  func acknowledgeAccount(_ id: UUID) async throws { throw RemoteError.unauthorized }
  func deleteAccount() async throws { throw RemoteError.unauthorized }
  func signOutLocally() async throws {}
  func localSessionAccountId() async throws -> UUID? { nil }
  func confirmAccountDeleted() async throws -> Bool { throw RemoteError.unauthorized }
  func serverDate() async throws -> Date? { throw RemoteError.unauthorized }
  func saveList(_ list: ListUpsert) async throws { throw RemoteError.unauthorized }
  func deleteList(id: UUID) async throws { throw RemoteError.unauthorized }
  func saveItem(_ item: ListItemUpsert) async throws { throw RemoteError.unauthorized }
  func deleteItem(id: UUID) async throws { throw RemoteError.unauthorized }
  func createVisit(_ visit: VisitInsert) async throws { throw RemoteError.unauthorized }
  func insertChecks(_ checks: [CheckUpload]) async throws { throw RemoteError.unauthorized }
  func closeVisit(id: UUID, endedAt: Date) async throws { throw RemoteError.unauthorized }
  func visitAccess(id: UUID) async throws -> VisitAccess { throw RemoteError.unauthorized }
  func fetchLists(updatedAfter: Date?) async throws -> [ListRow] { throw RemoteError.unauthorized }
  func fetchItems(updatedAfter: Date?) async throws -> [ListItemRow] { throw RemoteError.unauthorized }
  func fetchCategories() async throws -> [CategoryRow] { throw RemoteError.unauthorized }
  func fetchProducts() async throws -> [RemoteProduct] { throw RemoteError.unauthorized }
  func nearbyStores(lat: Double, lng: Double, radiusM: Int, maxResults: Int) async throws -> [NearbyStoreRow] {
    throw RemoteError.unauthorized
  }
  func searchStores(query: String, limit: Int) async throws -> [StoreSearchRow] { throw RemoteError.unauthorized }
}

/// Réponse `list_recipes` : deux recettes pour `item`, une pour `other`.
private func response(listId: UUID, item: UUID, other: UUID, ratatouille: UUID, salad: UUID) -> Data {
  let json: [String: Any] = [
    "list_id": listId.uuidString.lowercased(),
    "recipes": [
      [
        "entry_id": salad.uuidString.lowercased(), "date": "2026-12-11", "position": 0, "servings": 2,
        "revision": 1,
        "recipe": [
          "name": "Salade niçoise", "image": "https://example.invalid/s.jpg",
          "recipeIngredient": [["name": "Tomates", "value": 150, "unitCode": "GRM"]],
          "recipeInstructions": [["text": "Couper."]],
        ],
      ],
      [
        "entry_id": ratatouille.uuidString.lowercased(), "date": "2026-12-09", "position": 1, "servings": 4,
        "revision": 3,
        "recipe": [
          "name": "Ratatouille",
          "recipeIngredient": [
            ["name": "Courgettes", "value": 100, "unitCode": "GRM"],
            ["name": "Tomates", "value": 125, "unitCode": "GRM"],
          ],
          "recipeInstructions": [["text": "Mijoter."]],
        ],
      ],
    ],
    "uses": [
      [
        "item_id": item.uuidString.lowercased(), "entry_id": ratatouille.uuidString.lowercased(),
        "ingredient_indexes": [1], "amount": 500, "unit": "g", "quantity": "500 g",
      ],
      [
        "item_id": item.uuidString.lowercased(), "entry_id": salad.uuidString.lowercased(),
        "ingredient_indexes": [0], "amount": 300, "unit": "g", "quantity": "300 g",
      ],
      [
        "item_id": other.uuidString.lowercased(), "entry_id": ratatouille.uuidString.lowercased(),
        "ingredient_indexes": [0], "amount": 400, "unit": "g", "quantity": "400 g",
      ],
    ],
  ]
  return (try? JSONSerialization.data(withJSONObject: json)) ?? Data()
}

/// Recettes d'un article depuis la liste (#181) : vecteurs communs avec Android, cache `ListRecipesStore`, mode courses.
@MainActor @Suite(.serialized) struct ListRecipesTests {
  private let defaults: UserDefaults
  private let suite: String
  private let account = UUID()

  init() throws {
    suite = "ListRecipesTests.\(UUID())"
    defaults = try #require(UserDefaults(suiteName: suite))
    defaults.removePersistentDomain(forName: suite)
  }

  // MARK: - Vecteurs

  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try ListRecipesVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(Set(functions) == ["recipeMenu", "rowMenu", "recipeSheet"])
  }

  @Test(arguments: ListRecipesVectorFile.all)
  func vectorFileMatches(_ file: ListRecipesVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      let listRecipes = try Self.listRecipes(input["listRecipes"])
      let itemId = try #require(UUID(uuidString: input["itemId"] as? String ?? ""))
      let expected = testCase["expected"]
      switch object["function"] as? String {
      case "recipeMenu":
        let menu = ListRecipesDecisions.recipeMenu(
          listRecipes: listRecipes, itemId: itemId, listFromBatch: input["listFromBatch"] as? Bool ?? false)
        #expect(Self.json(menu) == Self.normalized(expected), "\(name)")
      case "rowMenu":
        let status = try #require(RowStatus(rawValue: input["status"] as? String ?? ""), "\(name)")
        let menu = ListRecipesDecisions.rowMenu(
          status: status, listRecipes: listRecipes, itemId: itemId,
          listFromBatch: input["listFromBatch"] as? Bool ?? false)
        #expect(Self.json(menu) == Self.normalized(expected), "\(name)")
      case "recipeSheet":
        let entryId = try #require(UUID(uuidString: input["entryId"] as? String ?? ""))
        let sheet = ListRecipesDecisions.recipeSheet(listRecipes: listRecipes, itemId: itemId, entryId: entryId)
        #expect(Self.json(sheet) == Self.normalized(expected), "\(name)")
      default:
        Issue.record("fonction inconnue dans \(file.name)")
      }
    }
  }

  private static func listRecipes(_ value: Any?) throws -> ListRecipes? {
    guard let value, !(value is NSNull) else { return nil }
    let data = try JSONSerialization.data(withJSONObject: value)
    return try JSONDecoder().decode(ListRecipes.self, from: data)
  }

  /// Forme JSON des vecteurs, clés triées, nombres et identifiants normalisés.
  private static func normalized(_ value: Any?) -> String {
    guard let value, !(value is NSNull) else { return "null" }
    let data =
      (try? JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed])) ?? Data()
    return String(decoding: data, as: UTF8.self)
  }

  private static func entry(_ e: RecipeMenuEntry) -> [String: Any] {
    [
      "entryId": e.entryId.uuidString.lowercased(), "name": e.name, "quantity": e.quantity, "date": e.date,
      "servings": e.servings.map { $0 as Any } ?? NSNull(), "ingredientIndexes": e.ingredientIndexes,
    ]
  }

  private static func item(_ item: RowMenuItem) -> [String: Any] {
    switch item {
    case .notFound: ["kind": "not_found"]
    case .quantity: ["kind": "quantity"]
    case .recipe(let id): ["kind": "recipe", "entryId": id.uuidString.lowercased()]
    case .recipes(let count, let id): ["kind": "recipes", "count": count, "entryId": id.uuidString.lowercased()]
    case .unavailable: ["kind": "unavailable"]
    }
  }

  private static func json(_ menu: RecipeMenu) -> String {
    normalized(["kind": menu.kind.rawValue, "count": menu.count, "entries": menu.entries.map(entry)])
  }

  private static func json(_ menu: RowMenu) -> String {
    normalized([
      "hasMenu": menu.hasMenu, "items": menu.items.map(item),
      "accessibilityActions": menu.accessibilityActions.map(item),
    ])
  }

  private static func json(_ sheet: RecipeSheet?) -> String {
    guard let sheet else { return "null" }
    return normalized(["entry": entry(sheet.entry), "others": sheet.others.map(entry)])
  }

  // MARK: - Cache

  private func store(_ gateway: (any RemoteGateway)?, account: UUID? = nil) -> ListRecipesStore {
    let id = account ?? self.account
    return ListRecipesStore(gateway: gateway, accountId: { id }, defaults: defaults)
  }

  @Test func aRefreshIsKeptAndReadOffline() async throws {
    let listId = UUID()
    let item = UUID()
    let ratatouille = UUID()
    let gateway = RecipesGateway(
      .success(response(listId: listId, item: item, other: UUID(), ratatouille: ratatouille, salad: UUID())))
    #expect(store(gateway).load(listId: listId) == nil)
    #expect(await store(gateway).refresh(listId: listId) == .updated)
    #expect(await gateway.calls == [listId])

    // Hors ligne : la réponse gardée sert encore, inchangée.
    await gateway.set(.failure(.network))
    #expect(await store(gateway).refresh(listId: listId) == .failed)
    let cached = try #require(store(nil).load(listId: listId))
    #expect(cached.uses(forItem: item).map(\.name) == ["Ratatouille", "Salade niçoise"])
    #expect(cached.recipe(entryId: ratatouille)?.recipe.recipeIngredient.count == 2)
    // Autre compte : rien.
    #expect(store(nil, account: UUID()).load(listId: listId) == nil)
  }

  @Test func aResponseArrivingAfterAnAccountChangeIsNotWritten() async throws {
    final class Box { var calls = 0 }
    let box = Box()
    let first = account
    let second = UUID()
    let listId = UUID()
    // Lu au départ de la requête, puis relu à la réponse : le compte a changé entre-temps.
    let switching = ListRecipesStore(
      gateway: RecipesGateway(
        .success(response(listId: listId, item: UUID(), other: UUID(), ratatouille: UUID(), salad: UUID()))),
      accountId: {
        box.calls += 1
        return box.calls <= 2 ? first : second
      }, defaults: defaults)
    #expect(await switching.refresh(listId: listId) == .failed)
    #expect(store(nil).load(listId: listId) == nil)
    #expect(store(nil, account: second).load(listId: listId) == nil)
  }

  @Test func aDeniedListLosesItsCache() async throws {
    let listId = UUID()
    let gateway = RecipesGateway(
      .success(response(listId: listId, item: UUID(), other: UUID(), ratatouille: UUID(), salad: UUID())))
    await store(gateway).refresh(listId: listId)
    await gateway.set(.failure(.forbidden))
    #expect(await store(gateway).refresh(listId: listId) == .denied)
    #expect(store(nil).load(listId: listId) == nil)
  }

  @Test func anUnreadableResponseKeepsTheCache() async throws {
    let listId = UUID()
    let gateway = RecipesGateway(
      .success(response(listId: listId, item: UUID(), other: UUID(), ratatouille: UUID(), salad: UUID())))
    await store(gateway).refresh(listId: listId)
    await gateway.set(.success(Data("{\"oops\":1}".utf8)))
    #expect(await store(gateway).refresh(listId: listId) == .failed)
    #expect(store(nil).load(listId: listId) != nil)
  }

  @Test func aManualListGivesEmptyArrays() async throws {
    let listId = UUID()
    let empty = Data("{\"list_id\":\"\(listId.uuidString.lowercased())\",\"recipes\":[],\"uses\":[]}".utf8)
    await store(RecipesGateway(.success(empty))).refresh(listId: listId)
    let cached = try #require(store(nil).load(listId: listId))
    #expect(cached.uses.isEmpty)
    #expect(
      ListRecipesDecisions.rowMenu(status: .checked, listRecipes: cached, itemId: UUID(), listFromBatch: true).hasMenu
        == false)
  }

  @Test func pruneKeepsOnlyListsStillOnTheDeviceAndOtherAccountsAreDropped() async throws {
    let kept = UUID()
    let gone = UUID()
    let data = { (id: UUID) in
      Data("{\"list_id\":\"\(id.uuidString.lowercased())\",\"recipes\":[],\"uses\":[]}".utf8)
    }
    await store(RecipesGateway(.success(data(kept)))).refresh(listId: kept)
    await store(RecipesGateway(.success(data(gone)))).refresh(listId: gone)
    store(nil).prune(keeping: [kept])
    #expect(store(nil).load(listId: kept) != nil)
    #expect(store(nil).load(listId: gone) == nil)

    // Un autre compte écrit : celui d'avant ne garde rien.
    let other = UUID()
    await store(RecipesGateway(.success(data(kept))), account: other).refresh(listId: kept)
    #expect(store(nil).load(listId: kept) == nil)
    #expect(store(nil, account: other).load(listId: kept) != nil)
    store(nil).purgeAll()
    #expect(store(nil, account: other).load(listId: kept) == nil)
  }

  @Test func theCacheUsesTheMenusPrefixPurgedWithTheAccount() async throws {
    let listId = UUID()
    let data = Data("{\"list_id\":\"\(listId.uuidString.lowercased())\",\"recipes\":[],\"uses\":[]}".utf8)
    await store(RecipesGateway(.success(data))).refresh(listId: listId)
    let keys = defaults.dictionaryRepresentation().keys.filter { $0.hasPrefix(ListRecipesStore.prefix) }
    #expect(keys.count == 1)
    // `LocalDataPurge` efface toutes les clés `menus.` à la déconnexion et à la suppression du compte.
    #expect(keys.allSatisfy { $0.hasPrefix("menus.") })
  }

  @Test func aListFromABatchIsKnownFromTheMenusCache() throws {
    let listId = UUID()
    let snapshot: [String: Any] = [
      "calendars": [], "entries": [], "invitations": [],
      "batches": [
        [
          "id": UUID().uuidString, "calendar_id": UUID().uuidString, "list_id": listId.uuidString,
          "start_date": "2026-12-08", "end_date": "2026-12-14",
        ]
      ],
    ]
    defaults.set(try JSONSerialization.data(withJSONObject: snapshot), forKey: "menus.cache.\(account)")
    #expect(store(nil).listFromBatch(listId: listId))
    #expect(!store(nil).listFromBatch(listId: UUID()))
  }

  // MARK: - Textes

  @Test func textsOfTheMenuAndTheSheet() {
    let entry = RecipeMenuEntry(
      entryId: UUID(), name: "Ratatouille", quantity: "500 g", date: "2026-12-09", servings: 4, ingredientIndexes: [])
    #expect(RecipeFormat.menuSubtitle(entry) == "500 g · mercredi 9 déc. · 4 parts")
    #expect(RecipeFormat.sheetMeta(date: "2026-12-09", servings: 4) == "Mercredi 9 déc. · 4 parts")
    #expect(RecipeFormat.sheetMeta(date: "2026-12-11", servings: nil) == "Vendredi 11 déc.")
    #expect(RecipeFormat.longDay("2026-12-09") == "mercredi 9 décembre")
    #expect(RecipeFormat.servings(1) == "1 part")
    #expect(RecipeFormat.servings(1.5) == "1,5 parts")
    #expect(RecipeFormat.ofLabel("Tomates") == "de tomates")
    #expect(RecipeFormat.ofLabel("Huile d'olive") == "d’huile d'olive")
    #expect(RecipeFormat.ofLabel("Épinards") == "d’épinards")
    let salad = RecipeMenuEntry(
      entryId: UUID(), name: "Salade niçoise", quantity: "300 g", date: "2026-12-11", servings: 2,
      ingredientIndexes: [])
    #expect(
      RecipeUseCard.accessibilityText(quantity: "500 g", itemLabel: "Tomates", itemQuantity: "800 g", others: [salad])
        == "Pour cette recette : 500 g de tomates, sur 800 g dans la liste, le reste : Salade niçoise")
    #expect(RecipeUseCard.lineText(itemQuantity: nil, others: []) == nil)
  }

  // MARK: - Mode courses

  @Test func shoppingShowsTheCacheAtOnceThenTheServerWithoutWaitingForIt() async throws {
    let container = try PersistenceStack.makeContainer(storage: .inMemory)
    let context = container.mainContext
    let lists = SwiftDataListRepository(context: context)
    let categories = SwiftDataCategoryRepository(context: context)
    try categories.seedIfNeeded()
    let analyzer = try EntryAnalyzer()
    let listId = try lists.createList(name: "Semaine", at: .now).id
    let tomatoes = try lists.addItem(
      listId: listId, label: "Tomates", normalizedName: "tomate", quantity: "800 g", productId: nil,
      categoryId: analyzer.analyze("Tomates").categoryId, at: .now
    ).id
    let ratatouille = UUID()
    let salad = UUID()
    let gateway = RecipesGateway(.failure(.network))
    let recipes = store(gateway)
    let session = ShoppingSession(
      listId: listId, storeId: nil, lists: lists, visits: SwiftDataVisitRepository(context: context),
      stores: SwiftDataStoreRepository(context: context), categories: categories, analyzer: analyzer,
      cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
      recipes: recipes)

    // Hors ligne, rien en cache, liste faite à la main : menu d'aujourd'hui.
    await session.start()
    await session.recipesRefreshed()
    let row = try #require(session.toBuy.first { $0.label == "Tomates" })
    #expect(session.rowMenu(for: row, status: .toBuy).items == [.notFound, .quantity])
    #expect(!session.hasRecipes)

    // En ligne : le mode courses suivant lit le serveur, et le menu propose les deux recettes, dans l'ordre du menu.
    await gateway.set(
      .success(response(listId: listId, item: tomatoes, other: UUID(), ratatouille: ratatouille, salad: salad)))
    let next = ShoppingSession(
      listId: listId, storeId: nil, lists: lists, visits: SwiftDataVisitRepository(context: context),
      stores: SwiftDataStoreRepository(context: context), categories: categories, analyzer: analyzer,
      cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
      recipes: recipes)
    await next.start()
    await next.recipesRefreshed()
    #expect(next.hasRecipes)
    #expect(
      next.rowMenu(for: row, status: .toBuy).items == [
        .notFound, .quantity, .recipe(entryId: ratatouille), .recipe(entryId: salad),
      ])
    #expect(next.rowMenu(for: row, status: .checked).accessibilityActions.count == 2)
    let sheet = try #require(next.recipeSheet(RecipeSheetTarget(itemId: tomatoes, entryId: salad)))
    #expect(sheet.entry.quantity == "300 g")
    #expect(sheet.others.map(\.name) == ["Ratatouille"])

    // Recette retirée du calendrier, relue au mode courses suivant : la feuille ne s'ouvre plus dessus.
    await gateway.set(
      .success(response(listId: listId, item: UUID(), other: UUID(), ratatouille: ratatouille, salad: salad)))
    let later = ShoppingSession(
      listId: listId, storeId: nil, lists: lists, visits: SwiftDataVisitRepository(context: context),
      stores: SwiftDataStoreRepository(context: context), categories: categories, analyzer: analyzer,
      cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
      recipes: recipes)
    await later.start()
    await later.recipesRefreshed()
    #expect(later.recipeSheet(RecipeSheetTarget(itemId: tomatoes, entryId: salad)) == nil)

    // Hors ligne, sans cache, liste issue d'un lot : entrée inactive.
    recipes.purgeAll()
    let snapshot: [String: Any] = [
      "calendars": [], "entries": [], "invitations": [],
      "batches": [
        [
          "id": UUID().uuidString, "calendar_id": UUID().uuidString, "list_id": listId.uuidString,
          "start_date": "2026-12-08", "end_date": "2026-12-14",
        ]
      ],
    ]
    defaults.set(try JSONSerialization.data(withJSONObject: snapshot), forKey: "menus.cache.\(account)")
    await gateway.set(.failure(.network))
    let offline = ShoppingSession(
      listId: listId, storeId: nil, lists: lists, visits: SwiftDataVisitRepository(context: context),
      stores: SwiftDataStoreRepository(context: context), categories: categories, analyzer: analyzer,
      cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
      recipes: recipes)
    await offline.start()
    await offline.recipesRefreshed()
    #expect(offline.rowMenu(for: row, status: .notFound).items == [.unavailable])
    #expect(offline.rowMenu(for: row, status: .notFound).accessibilityActions.isEmpty)
  }

  @Test func readingARecipeWritesNothingAndTheVisitGoesOn() async throws {
    // La consultation ne passe que par `rowMenu` et `recipeSheet`, en lecture seule : aucune écriture dans l'outbox.
    let container = try PersistenceStack.makeContainer(storage: .inMemory)
    let context = container.mainContext
    let lists = SwiftDataListRepository(context: context)
    let categories = SwiftDataCategoryRepository(context: context)
    try categories.seedIfNeeded()
    let stores = SwiftDataStoreRepository(context: context)
    let storeId = UUID()
    try stores.upsertStore(
      id: storeId, name: "Leclerc Auch", chain: nil, address: nil, lastDistanceM: nil, organicAisle: false)
    let analyzer = try EntryAnalyzer()
    let listId = try lists.createList(name: "Semaine", at: .now).id
    let tomatoes = try lists.addItem(
      listId: listId, label: "Tomates", normalizedName: "tomate", quantity: "800 g", productId: nil,
      categoryId: analyzer.analyze("Tomates").categoryId, at: .now
    ).id
    let ratatouille = UUID()
    let gateway = RecipesGateway(
      .success(response(listId: listId, item: tomatoes, other: UUID(), ratatouille: ratatouille, salad: UUID())))
    let session = ShoppingSession(
      listId: listId, storeId: storeId, lists: lists, visits: SwiftDataVisitRepository(context: context),
      stores: stores, categories: categories, analyzer: analyzer,
      cache: GraphSnapshotCache(graphs: SwiftDataGraphRepository(context: context), gateway: nil),
      recipes: store(gateway))
    await session.start()
    await session.recipesRefreshed()
    let visit = session.visitId
    let outbox = try context.fetchCount(FetchDescriptor<OutboxEntry>())
    let row = try #require(session.toBuy.first)
    _ = session.rowMenu(for: row, status: .toBuy)
    _ = session.recipeSheet(RecipeSheetTarget(itemId: tomatoes, entryId: ratatouille))
    #expect(session.visitId == visit)
    #expect(try context.fetchCount(FetchDescriptor<OutboxEntry>()) == outbox)
    #expect(session.toBuy.first { !$0.isChecked }?.id == tomatoes)
  }

  @Test func theSheetShowsTheCurrentRecipeWithItsHighlightedIngredient() throws {
    let listId = UUID()
    let item = UUID()
    let ratatouille = UUID()
    let recipes = try JSONDecoder().decode(
      ListRecipes.self,
      from: response(listId: listId, item: item, other: UUID(), ratatouille: ratatouille, salad: UUID()))
    let recipe = try #require(recipes.recipe(entryId: ratatouille))
    let entry = recipe.menuEntry
    #expect(entry.id == ratatouille)
    #expect(entry.recipe.name == "Ratatouille")
    #expect(entry.currentRevision == 3)
    #expect(entry.servings == 4)
    let sheet = try #require(
      ListRecipesDecisions.recipeSheet(listRecipes: recipes, itemId: item, entryId: ratatouille))
    #expect(sheet.entry.ingredientIndexes == [1])
    #expect(entry.recipe.recipeIngredient[1].name == "Tomates")
  }
}
