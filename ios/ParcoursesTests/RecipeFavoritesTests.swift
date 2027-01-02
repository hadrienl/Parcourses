import Foundation
import Supabase
import Testing
import UIKit
import UserNotifications
import os

@testable import Parcourses

/// Recettes favorites (#235) : instantané, carnet, rappel après la recette et destination des notifications.
@Suite(.serialized)
@MainActor
struct RecipeFavoritesTests {
  private static let account = UUID()
  private static let calendar = UUID()

  private static func recipe(_ name: String, _ ingredients: [String]) -> MenuRecipe {
    MenuRecipe(
      name: name, recipeIngredient: ingredients.map { MenuIngredient(name: $0, value: 100, unitCode: "GRM") },
      recipeInstructions: [MenuStep(text: "Cuire.")], prepTime: "PT10M", cookTime: "PT20M", totalTime: "PT30M")
  }

  private static func entry(_ name: String, favorite: UUID? = nil) -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: calendar, date: "2027-01-04", position: 0, servings: 4,
      recipe: recipe(name, ["pommes de terre"]), ready: false, shoppingOutdated: false, revision: 3,
      favoriteId: favorite)
  }

  private static func defaults() -> UserDefaults {
    let name = "RecipeFavoritesTests.\(UUID().uuidString)"
    let defaults = UserDefaults(suiteName: name) ?? .standard
    defaults.removePersistentDomain(forName: name)
    return defaults
  }

  // MARK: - Instantané

  @Test func snapshotDecodesFavoritesAndHearts() throws {
    let favorite = UUID()
    let json = """
      {"calendars":[],"batches":[],"invitations":[],
       "entries":[{"id":"\(UUID())","calendar_id":"\(Self.calendar)","date":"2027-01-04","position":0,"servings":2,
         "recipe":{"name":"Raclette","recipeIngredient":[],"recipeInstructions":[]},"ready":false,
         "shopping_outdated":false,"revision":1,"favorite_id":"\(favorite)"}],
       "favorites":[{"id":"\(favorite)","servings":2,"created_at":"2026-12-20T10:00:00+00:00",
         "recipe":{"name":"Raclette","recipeIngredient":[],"recipeInstructions":[],"image":{"identifier":"x"}}}]}
      """
    let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: Data(json.utf8))
    #expect(snapshot.entries.first?.favoriteId == favorite)
    #expect(snapshot.favorite(favorite)?.recipe.name == "Raclette")
  }

  @Test func cacheWithoutFavoritesStaysReadable() throws {
    let json = #"{"calendars":[],"entries":[],"batches":[],"invitations":[]}"#
    let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: Data(json.utf8))
    #expect(snapshot.favorites.isEmpty)
  }

  @Test func favoriteOpensAsItsOwnDishWithoutCalendar() {
    let favorite = MenuFavorite(
      id: UUID(), recipe: Self.recipe("Raclette", []), servings: 4, createdAt: "2026-12-20T10:00:00+00:00")
    let entry = favorite.menuEntry
    #expect(entry.id == favorite.id)
    #expect(entry.favoriteId == favorite.id)
    #expect(entry.calendarId == MenuFavorite.noCalendar)
    #expect(entry.currentRevision == 0)
    #expect(entry.servings == 4)
  }

  /// Recette gardée en entier : ses photos survivent au retrait du plat du calendrier, celles d'un plat disparu non.
  @Test func favoriteKeepsItsPhotosWithoutItsCalendarDish() async throws {
    let account = UUID()
    let kept = String(repeating: "a", count: 64)
    let gone = String(repeating: "b", count: 64)
    // Dossier propre au test : une purge d'un autre test vide celui de l'app.
    let root = URL.temporaryDirectory.appending(path: "menu-images-\(account)", directoryHint: .isDirectory)
    let directory = root.appending(path: account.uuidString, directoryHint: .isDirectory)
    try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: root) }
    let photo = UIGraphicsImageRenderer(size: CGSize(width: 2, height: 2)).pngData {
      $0.fill(CGRect(x: 0, y: 0, width: 2, height: 2))
    }
    for hash in [kept, gone] { try photo.write(to: directory.appending(path: "\(hash)-thumb.webp")) }
    let json = """
      {"calendars":[],"entries":[],"batches":[],"invitations":[],
       "favorites":[{"id":"\(UUID())","servings":2,"created_at":"2026-12-20T10:00:00+00:00",
         "recipe":{"name":"Raclette","recipeIngredient":[],"recipeInstructions":[],
           "image":{"identifier":"sha256:\(kept)","width":2,"height":2,"creditText":"Test"}}}]}
      """
    let defaults = Self.defaults()
    defaults.set(Data(json.utf8), forKey: "menus.cache." + account.uuidString)
    let cache = MenuImageCache(root: root)
    cache.activate(account: account, gateway: ScriptedSyncGateway())
    cache.reconcile(account: account, defaults: defaults)
    let image = { (hash: String) in MenuImage(identifier: "sha256:" + hash, width: 2, height: 2, creditText: "Test") }
    #expect(await cache.image(image(kept), variant: .thumb) != nil)
    #expect(await cache.image(image(gone), variant: .thumb) == nil)
    #expect(try FileManager.default.contentsOfDirectory(atPath: directory.path) == ["\(kept)-thumb.webp"])
  }

  /// Écriture confirmée, relecture en échec : le cœur et la copie suivent la réponse, y compris une fois mis en cache.
  @Test func confirmedFavoriteIsAppliedWithoutRereading() throws {
    let favorite = UUID()
    let dish = Self.entry("Raclette")
    var snapshot = MenuSnapshot(entries: [dish, Self.entry("Raclette"), Self.entry("Soupe")])
    snapshot.addFavorite(favorite, from: dish)
    snapshot.addFavorite(favorite, from: dish)
    #expect(snapshot.entries.map(\.favoriteId) == [favorite, favorite, nil])
    #expect(snapshot.favorites.map(\.id) == [favorite])
    let cached = try JSONDecoder().decode(MenuSnapshot.self, from: JSONEncoder().encode(snapshot))
    #expect(cached.favorites == snapshot.favorites)
    #expect(cached.entries.map(\.favoriteId) == [favorite, favorite, nil])
    snapshot.removeFavorite(favorite)
    #expect(snapshot.entries.allSatisfy { $0.favoriteId == nil })
    #expect(snapshot.favorites.isEmpty)
  }

  // MARK: - Carnet

  @Test func favoritesFilterKeepsCalendarDishesInFavorites() {
    let liked = Self.entry("Raclette", favorite: UUID())
    let other = Self.entry("Soupe")
    let items = RecipeBookIndex.items([liked, other], cooked: [], today: "2027-01-01")
    let shown = RecipeBookIndex.filter(items, .favorites, weekStart: "2027-01-04", weekEnd: "2027-01-10")
    #expect(shown.map(\.entry.recipe.name) == ["Raclette"])
    #expect(RecipeBookFilter.allCases.first == .favorites)
  }

  @Test func favoriteTextsTellVariantsApart() {
    let favorite = MenuFavorite(
      id: UUID(), recipe: Self.recipe("Raclette", ["pommes de terre", "raclette", "jambon", "cornichons"]),
      servings: 4, createdAt: "2026-12-20")
    #expect(RecipeFavoriteText.ingredients(favorite.recipe) == "pommes de terre, raclette, jambon…")
    #expect(RecipeFavoriteText.meta(favorite) == "30 min · 4 parts")
    #expect(
      RecipeFavoriteText.spoken(favorite) == "Raclette, 30 min · 4 parts, avec pommes de terre, raclette, jambon…")
    #expect(RecipeFavoriteText.search([favorite], "JAMBON").count == 1)
    #expect(RecipeFavoriteText.search([favorite], "réglisse").isEmpty)
  }

  // MARK: - Destination des notifications

  @Test func destinationRoundTripsThroughUserInfo() {
    let destination = RecipeDestination(
      accountId: Self.account, calendarId: Self.calendar, entryId: UUID(), revision: 3, source: "favorite_reminder",
      stepIndex: 2)
    #expect(RecipeDestination(userInfo: destination.userInfo) == destination)
  }

  @Test func destinationWithoutRecipeOrAccountIsIgnored() {
    #expect(RecipeDestination(userInfo: [:]) == nil)
    let noTarget = RecipeDestination(accountId: Self.account, source: "favorite_reminder").userInfo
    #expect(RecipeDestination(userInfo: noTarget) == nil)
    var other = RecipeDestination(accountId: Self.account, entryId: UUID(), source: "x").userInfo
    other[RecipeDestination.key] = ["kind": "list"]
    #expect(RecipeDestination(userInfo: other) == nil)
  }

  @Test func destinationOpensOnlyForTheSameAccountAndAnExistingDish() {
    let dish = Self.entry("Raclette")
    let favorite = MenuFavorite(id: UUID(), recipe: Self.recipe("Soupe", []), servings: nil, createdAt: "2026-12-20")
    let snapshot = MenuSnapshot(entries: [dish], favorites: [favorite])
    let toDish = RecipeDestination(accountId: Self.account, entryId: dish.id, source: "favorite_reminder")
    #expect(
      RecipeDestinationOutcome.resolve(toDish, accountId: Self.account, snapshot: snapshot) == .openEntry(dish.id))
    #expect(RecipeDestinationOutcome.resolve(toDish, accountId: UUID(), snapshot: snapshot) == .unavailable)
    let gone = RecipeDestination(accountId: Self.account, entryId: UUID(), source: "favorite_reminder")
    #expect(RecipeDestinationOutcome.resolve(gone, accountId: Self.account, snapshot: snapshot) == .unavailable)
    let toFavorite = RecipeDestination(accountId: Self.account, favoriteId: favorite.id, source: "step_timer")
    #expect(
      RecipeDestinationOutcome.resolve(toFavorite, accountId: Self.account, snapshot: snapshot)
        == .openFavorite(favorite.id))
  }

  /// Session perdue ou compte quitté (#243) : les menus gardés sur l'appareil ne s'ouvrent pas.
  @Test func lostSessionNeverOpensTheDeviceCopy() {
    let dish = Self.entry("Raclette")
    let destination = RecipeDestination(accountId: Self.account, entryId: dish.id, source: "step_timer")
    for isFresh in [true, false] {
      #expect(
        RecipeDestinationOutcome.resolve(
          destination, accountId: Self.account, snapshot: MenuSnapshot(entries: [dish]), isFresh: isFresh,
          sessionLost: true) == .unavailable)
    }
  }

  /// Étape de l'alerte d'un minuteur (#243) : visée seulement si la recette n'a pas changé depuis.
  @Test func stepIsShownOnlyForTheSameRevision() throws {
    let dish = Self.entry("Raclette")
    func step(revision: Int?, index: Int?) -> Int? {
      let destination = RecipeDestination(
        accountId: Self.account, entryId: dish.id, revision: revision, source: "step_timer", stepIndex: index)
      return RecipeStepTarget(destination, recipeId: dish.id)?.step(in: dish)
    }
    #expect(step(revision: 3, index: 0) == 0)
    #expect(step(revision: 2, index: 0) == nil, "recette modifiée")
    #expect(step(revision: 3, index: 1) == nil, "étape disparue")
    #expect(step(revision: nil, index: 0) == nil)
    #expect(step(revision: 3, index: nil) == nil, "rappel sans étape")
    let destination = RecipeDestination(
      accountId: Self.account, entryId: dish.id, revision: 3, source: "step_timer", stepIndex: 0)
    #expect(RecipeStepTarget(destination, recipeId: dish.id)?.step(in: Self.entry("Soupe")) == nil)
  }

  /// Alerte programmée par une version antérieure, sans contexte : elle n'ouvre aucune recette au hasard.
  @Test func alertWithoutContextOpensNothing() {
    #expect(RecipeDestination(userInfo: ["aps": ["alert": "Étape 1 terminée"]]) == nil)
  }

  /// Sans réponse du serveur, une recette absente de l'appareil n'est pas annoncée comme disparue.
  @Test func missingDishIsOnlyUnavailableOnAFreshSnapshot() {
    let dish = Self.entry("Raclette")
    let snapshot = MenuSnapshot(entries: [dish])
    let known = RecipeDestination(accountId: Self.account, entryId: dish.id, source: "favorite_reminder")
    let missing = RecipeDestination(accountId: Self.account, entryId: UUID(), source: "favorite_reminder")
    let resolve = { (destination: RecipeDestination, account: UUID?, fresh: Bool) in
      RecipeDestinationOutcome.resolve(destination, accountId: account, snapshot: snapshot, isFresh: fresh)
    }
    #expect(resolve(known, Self.account, false) == .openEntry(dish.id))
    #expect(resolve(missing, Self.account, false) == .notLoaded)
    #expect(resolve(known, nil, false) == .notLoaded)
    #expect(resolve(missing, Self.account, true) == .unavailable)
    #expect(resolve(known, UUID(), false) == .unavailable, "autre compte : elle n'arrivera jamais ici")
  }

  @Test func menusAreReadAgainAfterAWait() async {
    var checks = 0
    var reads = 0
    let read = {
      reads += 1
      return reads == 2
    }
    let isFresh = await RecipeNotificationRouter.readAndWait(
      isBlocked: {
        checks += 1
        return checks <= 3
      }, read: read, pause: .milliseconds(1))
    #expect(reads == 2, "relus après l'attente")
    #expect(isFresh, "la seconde lecture fait foi")
    reads = 0
    _ = await RecipeNotificationRouter.readAndWait(isBlocked: { false }, read: read)
    #expect(reads == 1, "sans attente, une seule lecture")
  }

  /// Saisie reprise pendant la relecture : la recette attend de nouveau, puis les menus sont relus.
  @Test func aNewBlockDuringTheReadIsWaitedToo() async {
    var isBlocked = true
    var reads = 0
    _ = await RecipeNotificationRouter.readAndWait(
      isBlocked: {
        defer { isBlocked = false }
        return isBlocked
      },
      read: {
        reads += 1
        if reads <= 2 { isBlocked = true }
        return true
      }, pause: .milliseconds(1))
    #expect(reads == 3)
  }

  // MARK: - Lecture des menus

  private static func snapshotData(_ dish: MenuEntry) throws -> Data {
    try JSONEncoder().encode(MenuSnapshot(entries: [dish]))
  }

  /// Réseau lent : l'attente est bornée, et la recette gardée sur l'appareil est là, même à froid.
  @Test func slowServerFallsBackToTheDeviceCopy() async throws {
    let gateway = ScriptedSyncGateway()
    let account = await gateway.account
    let defaults = Self.defaults()
    let dish = Self.entry("Raclette")
    defaults.set(try Self.snapshotData(dish), forKey: "menus.cache.\(account)")
    let release = Gate()
    let empty = try JSONEncoder().encode(MenuSnapshot())
    // Le compte lui-même attend le réseau : seule la session de l'appareil dit quel cache lire.
    await gateway.setAccountGate { await release.wait() }
    await gateway.setMenus { _ in empty }
    let model = MenusModel(gateway: gateway, defaults: defaults)
    let clock = ContinuousClock()
    let start = clock.now
    #expect(await model.load(within: .milliseconds(200)) == false)
    #expect(clock.now - start < .seconds(5))
    #expect(model.accountId == account)
    #expect(model.snapshot.entries.map(\.id) == [dish.id])
    await release.open()
    #expect(await model.load(within: .seconds(20)), "réponse arrivée à temps")
    #expect(model.snapshot.entries.isEmpty)
  }

  /// Session absente ou refusée : la relecture le dit, une panne de réseau non (#243).
  @Test func aRefusedSessionIsToldFromAnOutage() async throws {
    let gateway = ScriptedSyncGateway()
    let empty = try JSONEncoder().encode(MenuSnapshot())
    let model = MenusModel(gateway: gateway, defaults: Self.defaults())
    await gateway.setMenus { _ in throw RemoteError.unauthorized }
    #expect(await model.load(within: .seconds(20)) == false)
    #expect(model.sessionRefused)
    // Formes brutes de la vraie passerelle : jeton refusé par PostgREST, puis panne du serveur.
    await gateway.setMenus { _ in throw PostgrestError(code: "PGRST301", message: "JWT expired") }
    #expect(await model.load(within: .seconds(20)) == false)
    #expect(model.sessionRefused)
    await gateway.setMenus { _ in throw PostgrestError(code: "XX000", message: "boom") }
    #expect(await model.load(within: .seconds(20)) == false)
    #expect(!model.sessionRefused)
    await gateway.setMenus { _ in throw RemoteError.network }
    #expect(await model.load(within: .seconds(20)) == false)
    #expect(!model.sessionRefused)
    await gateway.setMenus { _ in empty }
    #expect(await model.load(within: .seconds(20)))
    #expect(!model.sessionRefused)
  }

  // MARK: - Déconnexion pendant une requête

  /// Efface les données comme une déconnexion, pendant que la requête `action` attend sa réponse.
  private static func purge(_ defaults: UserDefaults) throws {
    try LocalDataPurge(
      container: PersistenceStack.makeContainer(storage: .inMemory), keychain: MemorySecureStore(), defaults: defaults,
      urlCache: URLCache(memoryCapacity: 1 << 20, diskCapacity: 0)
    ).run()
  }

  private static func cachedMenus(_ defaults: UserDefaults) -> [String] {
    defaults.dictionaryRepresentation().keys.filter { $0.hasPrefix("menus.") && $0 != "menus.purge-marker" }
  }

  @Test func signingOutDuringAReadLeavesNoRecipe() async throws {
    let gateway = ScriptedSyncGateway()
    let defaults = Self.defaults()
    let data = try Self.snapshotData(Self.entry("Raclette"))
    let started = Gate()
    let release = Gate()
    let answered = OSAllocatedUnfairLock(initialState: false)
    await gateway.setMenus { _ in
      // Après la déconnexion, plus de session.
      if answered.withLock({ $0 }) { throw RemoteError.unauthorized }
      await started.open()
      await release.wait()
      answered.withLock { $0 = true }
      return data
    }
    let model = MenusModel(gateway: gateway, defaults: defaults)
    let reading = Task { await model.load() }
    await started.wait()
    try Self.purge(defaults)
    await release.open()
    await reading.value
    #expect(Self.cachedMenus(defaults).isEmpty)
    #expect(model.snapshot.entries.isEmpty)
  }

  @Test func signingOutWhileAddingAFavoriteLeavesNoRecipe() async throws {
    let gateway = ScriptedSyncGateway()
    let defaults = Self.defaults()
    let dish = Self.entry("Raclette")
    let data = try Self.snapshotData(dish)
    let started = Gate()
    let release = Gate()
    let answered = OSAllocatedUnfairLock(initialState: false)
    await gateway.setMenus { action in
      if answered.withLock({ $0 }) { throw RemoteError.unauthorized }
      guard action == "favorite_add" else { return data }
      await started.open()
      await release.wait()
      answered.withLock { $0 = true }
      return Data(#"{"favorite_id":"99999999-9999-4999-8999-999999999999"}"#.utf8)
    }
    let model = MenusModel(gateway: gateway, defaults: defaults)
    await model.load()
    #expect(!Self.cachedMenus(defaults).isEmpty)
    let adding = Task { await model.toggleFavorite(dish) }
    await started.wait()
    try Self.purge(defaults)
    await release.open()
    #expect(await adding.value == .addFailed)
    #expect(Self.cachedMenus(defaults).isEmpty)
  }

  /// Recette lue sur une photo (#423) : favori sans plat ; son retrait efface aussi la photo gardée sur l'appareil.
  @Test func importedRecipeBecomesAFavoriteAndItsRemovalDropsThePhoto() async throws {
    let gateway = ScriptedSyncGateway()
    let favorite = UUID()
    let recipe = RecipePhotoResult(
      name: "Gratin", servings: 4, ingredients: [.init(name: "courgettes", value: 250, unit: "GRM")], steps: ["Cuire."])
    let without = try JSONEncoder().encode(MenuSnapshot())
    let with = try JSONEncoder().encode(
      MenuSnapshot(favorites: [
        MenuFavorite(id: favorite, recipe: recipe.entry.recipe, servings: 4, createdAt: "2027-01-01")
      ]))
    let stored = OSAllocatedUnfairLock(initialState: false)
    let refused = OSAllocatedUnfairLock<(any Error)?>(initialState: URLError(.notConnectedToInternet))
    await gateway.setMenus { action in
      if action == "favorite_import", let error = refused.withLock({ $0 }) { throw error }
      if action == "snapshot" { return stored.withLock { $0 } ? with : without }
      stored.withLock { $0 = action == "favorite_import" }
      return Data(#"{"favorite_id":"\#(favorite.uuidString)"}"#.utf8)
    }
    let model = MenusModel(gateway: gateway, defaults: Self.defaults())
    await model.load()
    #expect(await model.importFavorite(recipe) == .failed)
    refused.withLock { $0 = RemoteError.network }
    #expect(await model.importFavorite(recipe) == .failed)
    // Serveur sans `favorite_import` (migration absente) : il répond, la connexion n'est pas en cause.
    refused.withLock { $0 = RemoteError.constraint(code: "unknown_action") }
    let outcome = await model.importFavorite(recipe)
    #expect(outcome == .refused)
    #expect(!outcome.alertMessage.contains("connexion"))
    refused.withLock { $0 = RemoteError.constraint(code: MenuFavorite.limitCode) }
    #expect(await model.importFavorite(recipe) == .limitReached)
    refused.withLock { $0 = nil }
    #expect(await model.importFavorite(recipe) == .saved(favorite))
    let copy = try #require(model.snapshot.favorite(favorite)?.menuEntry)
    #expect(copy.recipe.name == "Gratin")
    #expect(copy.servings == 4)

    let photo = UIGraphicsImageRenderer(size: CGSize(width: 4, height: 3)).image {
      $0.fill(CGRect(x: 0, y: 0, width: 4, height: 3))
    }
    try RecipePhotoStore.save(photo, id: favorite)
    defer { RecipePhotoStore.remove(favorite) }
    #expect(RecipePhotoStore.image(favorite) != nil)
    #expect(await model.toggleFavorite(copy) == .done)
    #expect(RecipePhotoStore.image(favorite) == nil)
    #expect(model.snapshot.favorites.isEmpty)
  }

  @Test func routerOpensANotificationOnlyOnce() {
    let router = RecipeNotificationRouter()
    router.receive(RecipeDestination(accountId: Self.account, entryId: UUID(), source: "favorite_reminder"))
    #expect(router.consume() != nil)
    #expect(router.consume() == nil)
  }

  // MARK: - Rappel après la recette

  @Test func reminderAsksToLikeTheDishInOneHour() throws {
    let dish = Self.entry("Raclette")
    let request = RecipeFavoriteReminders.request(entry: dish, accountId: Self.account)
    #expect(request.identifier == "recipe-favorite.\(dish.id.uuidString)")
    #expect(request.content.title == "C’était bon ?")
    #expect(request.content.body == "Ajoutez « Raclette » à vos favoris si elle vous a plu.")
    let trigger = try #require(request.trigger as? UNTimeIntervalNotificationTrigger)
    #expect(trigger.timeInterval == 3600)
    let destination = try #require(RecipeDestination(userInfo: request.content.userInfo))
    #expect(destination.entryId == dish.id)
    #expect(destination.revision == 3)
    #expect(destination.source == "favorite_reminder")
  }

  @Test func reminderIsScheduledOnceAllowedAndNotAlreadyFavorite() async {
    let center = FakeFavoriteCenter(status: .authorized)
    let defaults = Self.defaults()
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette"), accountId: Self.account, defaults: defaults, center: center)
    #expect(center.added.count == 1)
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette", favorite: UUID()), accountId: Self.account, defaults: defaults, center: center)
    #expect(center.added.count == 1, "déjà en favori : pas de rappel")
    defaults.set(false, forKey: RecipeFavoriteReminders.enabledKey)
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Soupe"), accountId: Self.account, defaults: defaults, center: center)
    #expect(center.added.count == 1, "réglage coupé : pas de rappel")
  }

  /// Une purge d'un autre test annule tous les rappels du centre du système pendant cette programmation : elle emportait
  /// aussi celui-ci, et `reminderIsScheduledOnceAllowedAndNotAlreadyFavorite` échouait de temps en temps.
  @Test func cancellingEverythingInAnotherCenterKeepsThisReminder() async {
    let center = FakeFavoriteCenter(status: .authorized)
    let other = FakeFavoriteCenter(status: .authorized)
    center.onStatus = { await RecipeFavoriteReminders.cancelAll(center: other) }
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette"), accountId: Self.account, defaults: Self.defaults(), center: center)
    #expect(center.added.count == 1)
    center.onStatus = { await RecipeFavoriteReminders.cancelAll(center: center) }
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Soupe"), accountId: Self.account, defaults: Self.defaults(), center: center)
    #expect(center.added.count == 1, "tout annulé dans son propre centre : pas de rappel")
  }

  @Test func reminderAsksPermissionInContextAndNeverAfterRefusal() async {
    let undecided = FakeFavoriteCenter(status: .notDetermined, grants: false)
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette"), accountId: Self.account, defaults: Self.defaults(), center: undecided)
    #expect(undecided.requests == 1)
    #expect(undecided.added.isEmpty)
    let denied = FakeFavoriteCenter(status: .denied)
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette"), accountId: Self.account, defaults: Self.defaults(), center: denied)
    #expect(denied.requests == 0)
    #expect(denied.added.isEmpty)
  }

  @Test func favoriteCopyNeverGetsAReminder() async {
    let center = FakeFavoriteCenter(status: .authorized)
    var copy = MenuFavorite(id: UUID(), recipe: Self.recipe("Raclette", []), servings: 2, createdAt: "2026-12-20")
      .menuEntry
    copy.favoriteId = nil
    await RecipeFavoriteReminders.schedule(
      entry: copy, accountId: Self.account, defaults: Self.defaults(), center: center)
    #expect(center.added.isEmpty)
  }

  @Test func reminderIsCancelledByItsDish() async {
    let center = FakeFavoriteCenter(status: .authorized)
    let id = UUID()
    RecipeFavoriteReminders.cancel(entryId: id, center: center)
    // Rappel en attente ou déjà affiché : retirés tous deux, hors du fil principal.
    for _ in 0..<500 where center.deliveredRemoved.isEmpty { try? await Task.sleep(for: .milliseconds(10)) }
    #expect(center.removed == ["recipe-favorite.\(id.uuidString)"])
    #expect(center.deliveredRemoved == ["recipe-favorite.\(id.uuidString)"])
    #expect(!center.touchedMainThread)
  }

  /// Service de notifications qui ne répond pas : l'appui sur le cœur ne fige pas l'app, et le rappel reposé ensuite
  /// attend ce retrait, qui l'emporterait (même identifiant).
  @Test(.timeLimit(.minutes(1))) func aStalledSystemNeverFreezesTheAppNorDropsTheNextReminder() async {
    let center = FakeFavoriteCenter(status: .authorized)
    let dish = Self.entry("Raclette")
    let key = "recipe-favorite.\(dish.id.uuidString)"
    center.stall()
    RecipeFavoriteReminders.cancel(entryId: dish.id, center: center)
    #expect(center.removed.isEmpty, "rendu sans attendre le système")
    let next = Task { @MainActor in
      await RecipeFavoriteReminders.schedule(
        entry: dish, accountId: Self.account, defaults: Self.defaults(), center: center)
    }
    try? await Task.sleep(for: .milliseconds(200))
    #expect(center.added.isEmpty)
    center.release()
    await next.value
    #expect(center.removed == [key])
    #expect(center.added == [key])
    #expect(!center.touchedMainThread)
  }

  @Test func aCancelWhileSchedulingWins() async {
    let dish = Self.entry("Raclette")
    let center = FakeFavoriteCenter(status: .authorized)
    center.onStatus = { await MainActor.run { RecipeFavoriteReminders.cancel(entryId: dish.id, center: center) } }
    await RecipeFavoriteReminders.schedule(
      entry: dish, accountId: Self.account, defaults: Self.defaults(), center: center)
    #expect(center.added.isEmpty, "étape décochée pendant la programmation : pas de rappel")
  }

  @Test func disablingCancelsPendingAndInFlightRemindersOnly() async {
    let center = FakeFavoriteCenter(status: .authorized)
    let defaults = Self.defaults()
    center.onStatus = { @MainActor in
      await RecipeFavoriteReminders.setEnabled(false, defaults: defaults, center: center)
    }
    await RecipeFavoriteReminders.schedule(
      entry: Self.entry("Raclette"), accountId: Self.account, defaults: defaults, center: center)
    center.onStatus = nil
    #expect(!RecipeFavoriteReminders.isEnabled(defaults))
    #expect(center.added.isEmpty)
    #expect(center.removed == ["recipe-favorite.pending"])
    #expect(center.deliveredRemoved == ["recipe-favorite.shown"])
    #expect(!center.touchedMainThread)
  }

  @Test func reminderIsSilent() {
    #expect(
      RecipeFavoriteReminders.request(entry: Self.entry("Raclette"), accountId: Self.account).content.sound == nil)
  }

  @Test func settingIsOnByDefault() {
    #expect(RecipeFavoriteReminders.isEnabled(Self.defaults()))
  }
}

/// Porte ouverte par le test : retient une réponse du serveur.
private actor Gate {
  private var isOpen = false
  private var waiting: [CheckedContinuation<Void, Never>] = []

  func open() {
    isOpen = true
    for continuation in waiting { continuation.resume() }
    waiting = []
  }

  func wait() async {
    guard !isOpen else { return }
    await withCheckedContinuation { waiting.append($0) }
  }
}

/// Centre de notifications enregistreur : statut d'autorisation fixe, réponse à la demande choisie.
nonisolated final class FakeFavoriteCenter: RecipeReminderCenter {
  private struct State {
    var status: UNAuthorizationStatus
    var grants: Bool
    var requests = 0
    var added: [String] = []
    var removed: [String] = []
    var deliveredRemoved: [String] = []
    var touchedMainThread = false
    var stalled = false
    /// Retraits et ajouts en attente, dans l'ordre reçu : « -id », « +id ».
    var events: [String] = []
  }
  private let state: OSAllocatedUnfairLock<State>

  private let pending: [String]
  private let delivered: [String]

  init(
    status: UNAuthorizationStatus, grants: Bool = true, pending: [String] = ["recipe-favorite.pending", "timer"],
    delivered: [String] = ["recipe-favorite.shown", "timer"]
  ) {
    self.pending = pending
    self.delivered = delivered
    state = OSAllocatedUnfairLock(uncheckedState: State(status: status, grants: grants))
  }

  /// Appelé pendant la lecture du statut, pour simuler une annulation concurrente.
  nonisolated(unsafe) var onStatus: (@Sendable () async -> Void)?

  var requests: Int { state.withLock { $0.requests } }
  var added: [String] { state.withLock { $0.added } }
  var removed: [String] { state.withLock { $0.removed } }

  func authorizationStatus() async -> UNAuthorizationStatus {
    await onStatus?()
    return state.withLock { $0.status }
  }

  func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool {
    state.withLock { state in
      state.requests += 1
      state.status = state.grants ? .authorized : .denied
      return state.grants
    }
  }

  func add(_ request: UNNotificationRequest) async throws {
    let identifier = request.identifier
    state.withLock {
      $0.added.append(identifier)
      $0.events.append("+" + identifier)
    }
  }

  /// Un retrait a eu lieu sur le fil principal.
  var touchedMainThread: Bool { state.withLock { $0.touchedMainThread } }
  /// Le système ne répond plus aux retraits, jusqu'à `release`.
  func stall() { state.withLock { $0.stalled = true } }
  func release() { state.withLock { $0.stalled = false } }

  func removePendingNotificationRequests(withIdentifiers identifiers: [String]) {
    let isMain = Thread.isMainThread
    state.withLock { $0.touchedMainThread = $0.touchedMainThread || isMain }
    // Sur le fil principal, l'attente ne finirait jamais : on la refuse, le témoin suffit à l'échec.
    while !isMain, state.withLock({ $0.stalled }) { Thread.sleep(forTimeInterval: 0.01) }
    state.withLock {
      $0.removed += identifiers
      $0.events += identifiers.map { "-" + $0 }
    }
  }

  var deliveredRemoved: [String] { state.withLock { $0.deliveredRemoved } }
  var events: [String] { state.withLock { $0.events } }
  func pendingIDs() async -> [String] { pending }
  func deliveredIDs() async -> [String] { delivered }

  func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {
    let isMain = Thread.isMainThread
    state.withLock { state in
      state.touchedMainThread = state.touchedMainThread || isMain
      state.deliveredRemoved += identifiers
    }
  }
}
