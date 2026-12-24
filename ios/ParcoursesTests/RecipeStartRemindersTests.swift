import Foundation
import Testing

@testable import Parcourses

/// Rappels « à lancer la veille » (#225) : retraits hors du fil principal, avant les ajouts, et attendus (#245).
@Suite(.serialized)
@MainActor
struct RecipeStartRemindersTests {
  /// 14/12/2026, avant tout déclenchement.
  private static let now = Date(timeIntervalSince1970: 1_797_206_400)

  /// Plat à lancer la veille : 12 h avant de passer à table.
  private static func dish() -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: UUID(), date: "2026-12-18", position: 0, servings: 4,
      recipe: MenuRecipe(
        name: "Bœuf mariné", recipeIngredient: [], recipeInstructions: [MenuStep(text: "Mariner.")],
        prepTime: "PT20M", cookTime: "PT15M", totalTime: "PT12H35M"),
      ready: false, shoppingOutdated: false, revision: 1, favoriteId: nil)
  }

  private static func key(_ dish: MenuEntry) throws -> String {
    try #require(
      RecipeStart.startReminders(now: RecipeStart.localStamp(now), entries: [RecipeStart.Entry(dish)]).first?.id)
  }

  /// Service de notifications qui ne répond pas : l'app n'est pas figée, et le nouveau rappel attend le retrait.
  @Test(.timeLimit(.minutes(1))) func aStalledSystemNeverFreezesTheAppAndRemovalsComeFirst() async throws {
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old", "timer"], delivered: [])
    let dish = Self.dish()
    let key = try Self.key(dish)
    center.stall()
    let scheduling = Task { await RecipeStartReminders.schedule(entries: [dish], now: Self.now, center: center) }
    try? await Task.sleep(for: .milliseconds(300))
    #expect(center.events.isEmpty, "aucun ajout avant la fin du retrait")
    center.release()
    await scheduling.value
    #expect(center.events == ["-recipe-start-old", "+\(key)"])
    #expect(!center.touchedMainThread)
  }

  @Test(.timeLimit(.minutes(1))) func cancelAllWaitsForItsRemovals() async {
    let center = FakeFavoriteCenter(
      status: .authorized, pending: ["recipe-start-a", "timer"], delivered: ["recipe-start-b", "timer"])
    center.stall()
    var isDone = false
    let cancelling = Task {
      await RecipeStartReminders.cancelAll(center: center)
      isDone = true
    }
    try? await Task.sleep(for: .milliseconds(300))
    #expect(!isDone, "les retraits ne sont pas terminés")
    center.release()
    await cancelling.value
    #expect(center.removed == ["recipe-start-a"])
    #expect(center.deliveredRemoved == ["recipe-start-b"])
    #expect(!center.touchedMainThread)
  }

  /// Déconnexion pendant une programmation retenue par le système : elle passe après, et rien ne reste.
  @Test(.timeLimit(.minutes(1))) func cancelAllFollowsAStalledSchedule() async throws {
    let dish = Self.dish()
    let key = try Self.key(dish)
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old", key], delivered: [])
    center.stall()
    let scheduling = Task { await RecipeStartReminders.schedule(entries: [dish], now: Self.now, center: center) }
    try? await Task.sleep(for: .milliseconds(100))
    let cancelling = Task { await RecipeStartReminders.cancelAll(center: center) }
    center.release()
    await scheduling.value
    await cancelling.value
    #expect(center.events == ["-recipe-start-old", "+\(key)", "-recipe-start-old", "-\(key)"])
  }

  /// Les purges des autres tests appellent le vrai centre de notifications. S'il ne répond pas, cette suite n'attend pas
  /// derrière elles (run 51453375666).
  @Test(.timeLimit(.minutes(1))) func anotherCenterWithoutAnswerHoldsNothingBack() async throws {
    let (answer, answering) = AsyncStream.makeStream(of: Void.self)
    let silent = FakeFavoriteCenter(status: .denied, pending: [], delivered: [])
    silent.onStatus = { for await _ in answer {} }
    let dish = Self.dish()
    let waiting = Task { await RecipeStartReminders.schedule(entries: [dish], now: Self.now, center: silent) }
    try? await Task.sleep(for: .milliseconds(100))
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    await RecipeStartReminders.cancelAll(center: center)
    #expect(center.events == ["-recipe-start-old"])
    answering.finish()
    await waiting.value
  }

  /// Premier calendrier après un lancement, sans rappel devenu inutile : aucun retrait n'est demandé au système.
  @Test func nothingToRemoveNeverCallsTheSystem() async throws {
    let center = FakeFavoriteCenter(status: .authorized, pending: ["timer"], delivered: [])
    let dish = Self.dish()
    let key = try Self.key(dish)
    await RecipeStartReminders.schedule(entries: [dish], now: Self.now, center: center)
    #expect(center.events == ["+\(key)"])
  }

  @Test func withoutPermissionNothingIsScheduled() async {
    let center = FakeFavoriteCenter(status: .denied, pending: [], delivered: [])
    await RecipeStartReminders.schedule(entries: [Self.dish()], now: Self.now, center: center)
    #expect(center.events.isEmpty)
  }
}
