import Foundation
import Testing

@testable import Parcourses

private final class RecipeProgressBundleToken {}

/// Fichier de `shared/test-vectors/recipe-progress/`, copié dans le bundle de test.
nonisolated struct RecipeProgressVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data
  var testDescription: String { name }

  static let all: [RecipeProgressVectorFile] = {
    guard
      let directory = Bundle(for: RecipeProgressBundleToken.self).url(
        forResource: "recipe-progress", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { RecipeProgressVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// Cases de recette (#184) : vecteurs communs avec Android, dépôt `RecipeProgressStore`, règle de l'écran allumé.
@MainActor struct RecipeProgressTests {
  private let defaults: UserDefaults
  private let account = UUID()

  init() throws {
    let suite = "RecipeProgressTests.\(UUID())"
    defaults = try #require(UserDefaults(suiteName: suite))
    defaults.removePersistentDomain(forName: suite)
  }

  private func entry(
    id: UUID = UUID(), revision: Int? = 1, ingredients: Int = 3, steps: Int = 3,
    instructions: [String]? = nil
  ) -> MenuEntry {
    MenuEntry(
      id: id, calendarId: UUID(), date: "2026-12-09", position: 0, servings: 2,
      recipe: MenuRecipe(
        name: "Spaghetti bolognaise",
        recipeIngredient: (0..<ingredients).map {
          MenuIngredient(name: "Ingrédient \($0)", value: 100, unitCode: "GRM")
        },
        recipeInstructions: (instructions ?? (0..<steps).map { "Étape \($0)" }).map { MenuStep(text: $0) }),
      ready: false, shoppingOutdated: false, revision: revision)
  }

  private func store() -> RecipeProgressStore { RecipeProgressStore(accountId: account, defaults: defaults) }

  // MARK: - Vecteurs

  /// Toutes les fonctions des vecteurs sont prises en charge : un fichier ajouté doit l'être des deux côtés.
  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try RecipeProgressVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(Set(functions) == ["recipeProgress", "pruneProgress", "cookedLast", "nextDish"])
  }

  @Test(arguments: RecipeProgressVectorFile.all)
  func vectorFileMatches(_ file: RecipeProgressVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      switch object["function"] as? String {
      case "recipeProgress": try replayProgress(name, input, try #require(testCase["expected"] as? [String: Any]))
      case "pruneProgress": try replayPrune(name, input, try #require(testCase["expected"] as? [String]))
      case "cookedLast": try replayCookedLast(name, input, try #require(testCase["expected"] as? [String]))
      case "nextDish": try replayNextDish(name, input, try #require(testCase["expected"]) as? String)
      default: Issue.record("fonction inconnue dans \(file.name)")
      }
    }
  }

  /// `recipeProgress` : actions rejouées par le dépôt, comme la feuille de recette. « Annuler » garde l'état d'avant
  /// « Recommencer » tant que la feuille reste ouverte ; une réouverture (`open`) le perd.
  private func replayProgress(_ name: String, _ input: [String: Any], _ expected: [String: Any]) throws {
    let stepCount = try #require(input["stepCount"] as? Int)
    let actions = try #require(input["actions"] as? [[String: Any]])
    let id = UUID()
    let store = RecipeProgressStore(accountId: UUID(), defaults: defaults)
    var current = entry(id: id, revision: try #require(input["revision"] as? Int), ingredients: 10, steps: stepCount)
    var progress = store.progress(for: current)
    var undo: RecipeProgress?
    for action in actions {
      switch action["action"] as? String {
      case "toggleIngredient": progress = store.toggleIngredient(try #require(action["index"] as? Int), in: current)
      case "toggleStep": progress = store.toggleStep(try #require(action["index"] as? Int), in: current)
      case "reset":
        undo = store.reset(current)
        progress = store.progress(for: current)
      case "undoReset":
        if let undo { store.restore(undo) }
        undo = nil
        progress = store.progress(for: current)
      case "open":
        undo = nil
        current = entry(
          id: id, revision: try #require(action["revision"] as? Int), ingredients: 10, steps: stepCount)
        progress = store.progress(for: current)
      default: Issue.record("action inconnue : \(action) (\(name))")
      }
    }
    #expect(progress.revision == expected["revision"] as? Int, "\(name)")
    #expect(progress.checkedIngredients == expected["checkedIngredients"] as? [Int], "\(name)")
    #expect(progress.checkedSteps == expected["checkedSteps"] as? [Int], "\(name)")
    #expect(progress.currentStepIndex(stepCount: stepCount) == expected["currentStepIndex"] as? Int, "\(name)")
    #expect(progress.isFinished(stepCount: stepCount) == expected["isFinished"] as? Bool, "\(name)")
  }

  /// `pruneProgress` : repas désignés par des noms, un identifiant par nom ; ceux qui gardent leurs coches, triés.
  private func replayPrune(_ name: String, _ input: [String: Any], _ expected: [String]) throws {
    let stored = try #require(input["stored"] as? [String])
    let keeping = try #require(input["keeping"] as? [String])
    var ids: [String: UUID] = [:]
    for meal in Set(stored + keeping) { ids[meal] = UUID() }
    let store = RecipeProgressStore(accountId: UUID(), defaults: defaults)
    let meals = Dictionary(uniqueKeysWithValues: ids.map { ($0.key, entry(id: $0.value)) })
    for meal in stored { if let m = meals[meal] { store.toggleStep(0, in: m) } }
    store.prune(keeping: Set(keeping.compactMap { ids[$0] }))
    let left = meals.filter { !store.progress(for: $0.value).isEmpty }.keys.sorted()
    #expect(left == expected, "\(name)")
  }

  /// `cookedLast` (#392) : plats désignés par des noms, un identifiant par nom.
  private func replayCookedLast(_ name: String, _ input: [String: Any], _ expected: [String]) throws {
    let dishes = try #require(input["dishes"] as? [String])
    let cooked = try #require(input["cooked"] as? [String])
    let meals = Dictionary(uniqueKeysWithValues: Set(dishes + cooked).map { ($0, entry()) })
    let names = Dictionary(uniqueKeysWithValues: meals.map { ($0.value.id, $0.key) })
    let result = HomeSummary.cookedLast(
      dishes.compactMap { meals[$0] }, cooked: Set(cooked.compactMap { meals[$0]?.id }))
    #expect(result.map { names[$0.id] } == expected, "\(name)")
  }

  /// `nextDish` (#408) : plats et calendriers désignés par des noms.
  private func replayNextDish(_ name: String, _ input: [String: Any], _ expected: String?) throws {
    var calendars: [String: UUID] = [:]
    var meals: [String: MenuEntry] = [:]
    for dish in try #require(input["dishes"] as? [[String: Any]]) {
      let id = try #require(dish["id"] as? String)
      let calendar = try #require(dish["calendar"] as? String)
      let calendarId = calendars[calendar] ?? UUID()
      calendars[calendar] = calendarId
      meals[id] = MenuEntry(
        id: UUID(), calendarId: calendarId, date: try #require(dish["date"] as? String),
        position: try #require(dish["position"] as? Int), servings: 2,
        recipe: MenuRecipe(name: id, recipeIngredient: [], recipeInstructions: []), ready: false,
        shoppingOutdated: false, revision: 1)
    }
    let after = try #require((input["after"] as? String).flatMap { meals[$0] })
    let cooked = try #require(input["cooked"] as? [String])
    let next = MenuWeek.next(
      after: after, in: MenuSnapshot(entries: Array(meals.values)), today: try #require(input["today"] as? String),
      cooked: Set(cooked.compactMap { meals[$0]?.id }))
    #expect(next?.recipe.name == expected, "\(name)")
  }

  // MARK: - Plat suivant (#408)

  /// « Plat suivant » saute les plats cuisinés, coches lues à l'instant ; tous cuisinés, rien à proposer.
  @Test func theNextDishSkipsTheCookedOnes() async throws {
    let calendar = UUID()
    // Jour figé : les plats restent « aujourd'hui » même à minuit.
    let now = Date.now
    let today = HomeSummary.dayString(now)
    let dishes = (0..<3).map { position in
      MenuEntry(
        id: UUID(), calendarId: calendar, date: today, position: position, servings: 2,
        recipe: MenuRecipe(
          name: "Plat \(position)", recipeIngredient: [], recipeInstructions: [MenuStep(text: "Cuire.")]),
        ready: false, shoppingOutdated: false, revision: 1)
    }
    let data = try JSONEncoder().encode(MenuSnapshot(entries: dishes))
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in data }
    let day = CurrentDay(now: { now }, center: NotificationCenter())
    let model = MenusModel(gateway: gateway, defaults: defaults, day: day)
    await model.load()
    let store = try #require(model.progressStore)
    #expect(model.upNext(after: dishes[0])?.id == dishes[1].id)
    store.toggleStep(0, in: dishes[0])
    #expect(model.upNext(after: dishes[0])?.id == dishes[1].id, "plat courant terminé")
    store.toggleStep(0, in: dishes[1])
    #expect(model.upNext(after: dishes[0])?.id == dishes[2].id)
    store.toggleStep(0, in: dishes[2])
    #expect(model.upNext(after: dishes[0]) == nil)
  }

  // MARK: - Dépôt

  @Test func checksSurviveANewStoreInstance() {
    let meal = entry()
    store().toggleIngredient(2, in: meal)
    store().toggleStep(0, in: meal)
    let reopened = store().progress(for: meal)
    #expect(reopened.checkedIngredients == [2])
    #expect(reopened.checkedSteps == [0])
    #expect(reopened.currentStepIndex(stepCount: 3) == 1)
  }

  @Test func timersSurviveReopenAndCancelIndependently() throws {
    let sink = StepNotificationSpy()
    let start = Date(timeIntervalSince1970: 1_000)
    let meal = entry(instructions: ["Enfourner 45 min", "Laisser reposer 10 min", "Servir"])
    func open(at time: Date) -> RecipeProgressStore {
      RecipeProgressStore(accountId: account, defaults: defaults, now: { time }, notifications: sink)
    }

    let baking = try #require(open(at: start).toggleStep(0, in: meal).stepTimers?[0])
    let later = open(at: start.addingTimeInterval(60))
    let resting = try #require(later.toggleStep(1, in: meal).stepTimers?[1])
    let resumed = later.progress(for: meal)
    #expect(resumed.stepTimers?[0] == baking)
    #expect(resumed.stepTimers?[1] == resting)
    #expect(baking.remainingSeconds(at: resting.endsAt) == 2_040)
    #expect(sink.pending == Set([baking.id, resting.id]))

    #expect(later.toggleStep(1, in: meal).stepTimers == [0: baking])
    #expect(sink.pending == [baking.id])
    let replacement = try #require(later.toggleStep(1, in: meal).stepTimers?[1])
    #expect(replacement.id != resting.id)
    #expect(later.toggleStep(2, in: meal).checkedSteps == [0, 1, 2])

    let checks = later.reset(meal)
    #expect(later.progress(for: meal).stepTimers == nil)
    #expect(sink.pending.isEmpty)
    later.restore(checks)
    #expect(later.progress(for: meal).checkedSteps == [0, 1, 2])
    #expect(later.progress(for: meal).stepTimers == nil)
    #expect(sink.pending.isEmpty)
  }

  /// Parts ou date changées par un proche (#229) : le minuteur d'une étape inchangée continue, avec sa coche.
  @Test func modifiedMealKeepsTheTimersOfUnchangedSteps() throws {
    let sink = StepNotificationSpy()
    let start = Date(timeIntervalSince1970: 1_000)
    let store = RecipeProgressStore(accountId: account, defaults: defaults, now: { start }, notifications: sink)
    let id = UUID()
    let steps = ["Enfourner 45 min.", "Laisser reposer 10 min.", "Servir."]
    let meal = entry(id: id, instructions: steps)
    store.toggleIngredient(0, in: meal)
    store.toggleStep(2, in: meal)
    let baking = try #require(store.toggleStep(0, in: meal).stepTimers?[0])
    let resting = try #require(store.toggleStep(1, in: meal).stepTimers?[1])

    #expect(store.prune(keeping: [id], revisions: [id: 2], steps: [id: steps]).isEmpty)
    let moved = store.progress(for: entry(id: id, revision: 2, instructions: steps))
    #expect(moved.stepTimers == [0: baking, 1: resting])
    #expect(moved.checkedSteps == [0, 1])
    #expect(moved.checkedIngredients.isEmpty)
    #expect(sink.pending == [baking.id, resting.id])
    // Les alertes suivent la révision : touchées, elles ouvrent encore leur étape (#243).
    #expect(sink.destinations[baking.id]?.revision == 2)
    #expect(sink.destinations[resting.id]?.revision == 2)
    #expect(sink.destinations[resting.id]?.stepIndex == 1)

    let edited = [steps[0], "Laisser reposer 20 min.", steps[2]]
    #expect(
      store.prune(keeping: [id], revisions: [id: 3], steps: [id: edited]) == [
        RecipeStoppedTimer(id: resting.id, recipe: meal.recipe.name, stepNumber: 2, removed: false)
      ])
    #expect(sink.pending == [baking.id])

    #expect(
      store.prune(keeping: []) == [
        RecipeStoppedTimer(id: baking.id, recipe: meal.recipe.name, stepNumber: 1, removed: true)
      ])
    #expect(sink.pending.isEmpty)
    #expect(defaults.data(forKey: RecipeProgressStore.key(accountId: account)) == nil)
  }

  /// Copie retirée des favoris pendant son minuteur (#325) : le message parle des favoris, pas du menu.
  @Test func aTimerOfARemovedFavoriteNamesTheFavorites() throws {
    let recipe = MenuRecipe(
      name: "Gâteau", recipeIngredient: [], recipeInstructions: [MenuStep(text: "Enfourner 45 min.")])
    let copy = MenuFavorite(id: UUID(), recipe: recipe, servings: 2, createdAt: "2026-12-20T10:00:00+00:00")
    // Plat du calendrier dont la recette est aussi en favori : il reste « au menu ».
    let dish = MenuEntry(
      id: UUID(), calendarId: UUID(), date: "2026-12-24", position: 0, servings: 2, recipe: recipe, ready: false,
      shoppingOutdated: false, revision: 1, favoriteId: copy.id)
    // Un magasin neuf à chaque fois, comme après une relance de l'app.
    let sink = StepNotificationSpy()
    let relaunched = { RecipeProgressStore(accountId: self.account, defaults: self.defaults, notifications: sink) }
    relaunched().toggleStep(0, in: copy.menuEntry)
    relaunched().toggleStep(0, in: dish)

    #expect(
      relaunched().prune(keeping: [dish.id]).map(\.message) == [
        "Gâteau, étape 1 : cette recette n’est plus dans vos favoris."
      ])
    #expect(relaunched().prune(keeping: []).map(\.message) == ["Gâteau, étape 1 : ce plat n’est plus au menu."])

    // Cache antérieur à #184, sans révision : toujours un plat du calendrier.
    relaunched().toggleStep(0, in: entry(revision: nil, instructions: ["Enfourner 45 min."]))
    #expect(
      relaunched().prune(keeping: []).map(\.message) == [
        "Spaghetti bolognaise, étape 1 : ce plat n’est plus au menu."
      ])
  }

  /// Recette ouverte avant tout nettoyage : même règle que `prune`.
  @Test func openingAModifiedMealKeepsOnlyTheTimersOfUnchangedSteps() throws {
    let sink = StepNotificationSpy()
    let store = RecipeProgressStore(accountId: account, defaults: defaults, notifications: sink)
    let id = UUID()
    let meal = entry(id: id, instructions: ["Cuire 1 min", "Reposer 1 min"])
    let kept = try #require(store.toggleStep(0, in: meal).stepTimers?[0])
    store.toggleStep(1, in: meal)
    let opened = store.progress(for: entry(id: id, revision: 2, instructions: ["Cuire 1 min"]))
    #expect(opened.stepTimers?.mapValues(\.id) == [0: kept.id])
    #expect(sink.pending == [kept.id])
    #expect(sink.destinations[kept.id]?.revision == 2)
  }

  /// Un minuteur déjà terminé n'est pas annoncé comme arrêté ; seuls les minuteurs à venir sont reprogrammés.
  @Test func expiredTimersAreNeitherAnnouncedNorRearmed() throws {
    let sink = StepNotificationSpy()
    let start = Date(timeIntervalSince1970: 1_000)
    let meal = entry(instructions: ["Cuire 1 min", "Reposer 10 min"])
    let first = RecipeProgressStore(accountId: account, defaults: defaults, now: { start }, notifications: sink)
    first.toggleStep(0, in: meal)
    let resting = try #require(first.toggleStep(1, in: meal).stepTimers?[1])
    sink.forget()
    let later = RecipeProgressStore(
      accountId: account, defaults: defaults, now: { start.addingTimeInterval(120) }, notifications: sink)
    later.rearmFuture()
    #expect(sink.pending == [resting.id])
    #expect(later.prune(keeping: []).map(\.id) == [resting.id])
  }

  /// Minuteur lancé notifications refusées, app arrêtée, accord donné dans les réglages : la recette rouverte le
  /// programme, sans avoir vu elle-même le refus.
  @Test func reopeningAfterPermissionIsGrantedSchedulesTheRunningTimer() async throws {
    let sink = StepNotificationSpy()
    let meal = entry(instructions: ["Enfourner 45 min"])
    let timer = try #require(
      RecipeProgressStore(accountId: account, defaults: defaults, notifications: sink)
        .toggleStep(0, in: meal).stepTimers?[0])
    sink.forget()
    sink.isOff = true
    let reopened = RecipeProgressStore(accountId: account, defaults: defaults, notifications: sink)
    #expect(await reopened.refreshAlerts() == .off)
    #expect(sink.pending.isEmpty)
    sink.isOff = false
    #expect(await reopened.refreshAlerts() == .notification)
    #expect(sink.pending == [timer.id])
  }

  /// L'alerte ouvre sa recette à l'étape terminée (#243), quel que soit l'écran ; reprogrammée, elle vise la révision
  /// à jour.
  @Test func timerAlertPointsToItsStep() throws {
    let sink = StepNotificationSpy()
    let store = RecipeProgressStore(accountId: account, defaults: defaults, notifications: sink)
    let id = UUID()
    let steps = ["Couper.", "Enfourner 45 min"]
    let meal = entry(id: id, revision: 4, instructions: steps)
    let timer = try #require(store.toggleStep(1, in: meal).stepTimers?[1])
    #expect(
      sink.destinations[timer.id]
        == RecipeDestination(
          accountId: account, calendarId: meal.calendarId, entryId: id, revision: 4, source: "step_timer", stepIndex: 1)
    )
    store.prune(keeping: [id], revisions: [id: 5], steps: [id: steps])
    sink.forget()
    store.rearmFuture()
    #expect(sink.destinations[timer.id]?.revision == 5)
    #expect(sink.destinations[timer.id]?.stepIndex == 1)
    #expect(sink.destinations[timer.id]?.calendarId == meal.calendarId)
  }

  /// Copie cuisinée depuis « Favoris » : l'alerte ouvre la copie, pas un plat du calendrier.
  @Test func favoriteTimerAlertPointsToTheCopy() throws {
    let sink = StepNotificationSpy()
    let store = RecipeProgressStore(accountId: account, defaults: defaults, notifications: sink)
    let copy = MenuFavorite(
      id: UUID(), recipe: entry(instructions: ["Enfourner 45 min"]).recipe, servings: 2, createdAt: "2026-12-20")
    let timer = try #require(store.toggleStep(0, in: copy.menuEntry).stepTimers?[0])
    let destination = try #require(sink.destinations[timer.id])
    #expect(destination.favoriteId == copy.id)
    #expect(destination.entryId == nil)
    #expect(destination.calendarId == nil)
    let target = try #require(RecipeStepTarget(destination, recipeId: copy.id))
    #expect(target.step(in: copy.menuEntry) == 0)
  }

  /// Déconnexion ou suppression du compte : les alertes programmées partent avec les coches, pour tous les comptes.
  @Test func accountPurgeCancelsEveryTimer() throws {
    let sink = StepNotificationSpy()
    let other = UUID()
    for id in [account, other] {
      RecipeProgressStore(accountId: id, defaults: defaults, notifications: sink)
        .toggleStep(0, in: entry(instructions: ["Enfourner 45 min"]))
    }
    #expect(sink.pending.count == 2)
    try LocalDataPurge(
      container: try PersistenceStack.makeContainer(storage: .inMemory), keychain: MemorySecureStore(),
      defaults: defaults, urlCache: URLCache(memoryCapacity: 1 << 20, diskCapacity: 0), timers: sink
    ).run()
    #expect(sink.pending.isEmpty)
    #expect(defaults.data(forKey: RecipeProgressStore.key(accountId: account)) == nil)
    #expect(defaults.data(forKey: RecipeProgressStore.key(accountId: other)) == nil)
  }

  @Test func checksBelongToTheMealNotTheRecipe() {
    let monday = entry()
    let tuesday = entry()
    store().toggleStep(0, in: monday)
    #expect(store().progress(for: tuesday).isEmpty)
  }

  @Test func checksAreStoredPerAccountUnderTheMenusPrefix() throws {
    store().toggleStep(0, in: entry())
    let key = RecipeProgressStore.key(accountId: account)
    #expect(key == "menus.progress.\(account)")
    let data = try #require(defaults.data(forKey: key))
    let json = try #require(try JSONSerialization.jsonObject(with: data) as? [String: [String: Any]])
    let row = try #require(json.values.first)
    #expect(Set(row.keys) == ["entryId", "revision", "checkedIngredients", "checkedSteps", "updatedAt"])
    #expect(RecipeProgressStore(accountId: UUID(), defaults: defaults).progress(for: entry()).isEmpty)
  }

  @Test func modifiedRecipeClearsTheStoredChecks() {
    let id = UUID()
    store().toggleStep(1, in: entry(id: id, revision: 1))
    #expect(store().progress(for: entry(id: id, revision: 2)).isEmpty)
    // Effacées pour de bon : revenir à la revision 1 ne les ramène pas.
    #expect(store().progress(for: entry(id: id, revision: 1)).isEmpty)
  }

  @Test func resetReturnsThePreviousStateForUndo() {
    let meal = entry()
    store().toggleIngredient(0, in: meal)
    store().toggleStep(0, in: meal)
    let previous = store().reset(meal)
    #expect(store().progress(for: meal).isEmpty)
    store().restore(previous)
    #expect(store().progress(for: meal) == previous)
  }

  @Test func pruneKeepsOnlyMealsOfTheSnapshotWithoutTimeLimit() {
    let old = Date.now.addingTimeInterval(-30 * 86_400)
    let kept = entry()
    let removed = entry()
    let stale = RecipeProgressStore(accountId: account, defaults: defaults, now: { old })
    stale.toggleStep(0, in: kept)
    stale.toggleStep(0, in: removed)
    store().prune(keeping: [kept.id])
    #expect(store().progress(for: kept).checkedSteps == [0])
    #expect(store().progress(for: removed).isEmpty)
  }

  @Test func uncheckingEverythingRemovesTheRow() {
    let meal = entry()
    store().toggleStep(0, in: meal)
    store().toggleStep(0, in: meal)
    #expect(defaults.data(forKey: RecipeProgressStore.key(accountId: account)) == nil)
  }

  // MARK: - Modèle et écran

  @Test func entryDecodesRevisionAndToleratesOldCaches() throws {
    let base = """
      {"id":"00000000-0184-4000-8000-000000000001","calendar_id":"00000000-0184-4000-8000-000000000002",
      "date":"2026-12-09","position":0,"servings":4,"ready":false,"shopping_outdated":false,
      "recipe":{"name":"Soupe","recipeIngredient":[],"recipeInstructions":[]}
      """
    let fresh = try JSONDecoder().decode(MenuEntry.self, from: Data((base + #","revision":3}"#).utf8))
    #expect(fresh.currentRevision == 3)
    let cached = try JSONDecoder().decode(MenuEntry.self, from: Data((base + "}").utf8))
    #expect(cached.revision == nil)
    #expect(cached.currentRevision == 0)
  }

  @Test func screenStaysOnWhileCookingInForegroundUntilFinished() {
    #expect(RecipeDetail.keepsScreenOn(mode: .cooking, isActive: true, isFinished: false))
    #expect(!RecipeDetail.keepsScreenOn(mode: .cooking, isActive: false, isFinished: false))
    #expect(!RecipeDetail.keepsScreenOn(mode: .cooking, isActive: true, isFinished: true))
    #expect(!RecipeDetail.keepsScreenOn(mode: .shopping, isActive: true, isFinished: false))
  }
}

@MainActor final class StepNotificationSpy: RecipeStepNotifying {
  private(set) var pending = Set<UUID>()

  var isOff = false
  var isAllowed = false

  func alertsOff() async -> Bool { isOff }
  func alertsAllowed() async -> Bool { isAllowed }

  /// Dernière destination de chaque minuteur.
  private(set) var destinations: [UUID: RecipeDestination] = [:]

  func forget() {
    pending = []
    destinations = [:]
  }

  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination) {
    destinations[timer.id] = destination
    pending.insert(timer.id)
  }

  func cancel(_ ids: [UUID]) {
    pending.subtract(ids)
  }
}
