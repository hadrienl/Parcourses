import Foundation
import Testing
import os

@testable import Parcourses

/// Résumé des minuteurs lu par le widget (#308).
struct RecipeTimersWidgetTests {
  private let now = Date(timeIntervalSince1970: 1_000_000)

  private func summary(endsIn seconds: TimeInterval) -> RecipeTimerSummary {
    RecipeTimerSummary(
      id: UUID(), recipe: "Gâteau", stepNumber: 1, step: "Repos", startedAt: now,
      endsAt: now.addingTimeInterval(seconds),
      destination: "")
  }

  @Test func nearestEndComesFirstAndFinishedTimersLeave() {
    let late = summary(endsIn: 900)
    let soon = summary(endsIn: 60)
    let finished = summary(endsIn: -60)
    let stopped = summary(endsIn: -30)
    let old = summary(endsIn: -601)
    let snapshot = RecipeTimersSnapshot(timers: [late, soon, finished, stopped, old], stopped: [stopped.id])
    #expect(snapshot.visible(at: now) == [finished, soon, late])
    // Chaque fin, puis son retrait dix minutes après.
    #expect(snapshot.changes(after: now).map { $0.timeIntervalSince(now) } == [60, 540, 570, 660, 900, 1_500])
    #expect(snapshot.visible(at: now.addingTimeInterval(1_500)).isEmpty)
  }

  /// « Suivant » vaut jusqu'à la prochaine fin.
  @Test func theNextEndTakesOverTheSelection() {
    let soon = summary(endsIn: 60)
    let late = summary(endsIn: 900)
    let selection = RecipeTimerSelection(id: late.id, at: now)
    #expect(selection.index(in: [soon, late], at: now.addingTimeInterval(30)) == 1)
    #expect(selection.index(in: [soon, late], at: now.addingTimeInterval(60)) == 0)
    #expect(selection.index(in: [soon], at: now) == 0)
  }

  @Test func linksOpenOnlyTimersAndMenus() throws {
    let id = UUID()
    let link = try #require(RecipeTimersLink.timer(id).url)
    #expect(RecipeTimersLink(url: link) == .timer(id))
    #expect(RecipeTimersLink(url: try #require(RecipeTimersLink.menus.url)) == .menus)
    for other in ["parcourses://invitation#abc", "parcourses://recipe-timers/abc", "https://recipe-timers/\(id)"] {
      #expect(RecipeTimersLink(url: try #require(URL(string: other))) == nil)
    }
  }

  @Test @MainActor func publisherFollowsTheChecksAndForgetsAtSignOut() async throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let file = RecipeTimersFile(folder: folder)
    let reloads = OSAllocatedUnfairLock(initialState: 0)
    let publisher = RecipeTimersPublisher(file: file) { reloads.withLock { $0 += 1 } }
    let defaults = try #require(UserDefaults(suiteName: "RecipeTimersWidget"))
    defaults.removePersistentDomain(forName: "RecipeTimersWidget")
    let account = UUID()
    let store = RecipeProgressStore(
      accountId: account, defaults: defaults, notifications: StepNotificationSpy(), widget: publisher)
    let meal = try JSONDecoder().decode(
      MenuEntry.self,
      from: Data(
        """
        {"id":"\(UUID())","calendar_id":"\(UUID())","date":"2026-12-22","position":0,"servings":2,"ready":true,
        "shopping_outdated":false,"revision":1,"recipe":{"name":"Gâteau","recipeIngredient":[],
        "recipeInstructions":[{"text":"Repos 10 min"},{"text":"Servir"}]}}
        """.utf8))
    let timer = try #require(store.toggleStep(0, in: meal).stepTimers?[0])
    let destination = try #require(await publisher.destination(of: timer.id))
    #expect(destination.entryId == meal.id)
    #expect(destination.stepIndex == 0)
    #expect(file.read().timers.map(\.id) == [timer.id])
    #expect(file.read().timers.first?.stepNumber == 1)

    // Cocher une étape sans durée ne recharge pas le widget.
    let before = reloads.withLock { $0 }
    store.toggleStep(1, in: meal)
    _ = await publisher.isFinished(timer.id)
    #expect(reloads.withLock { $0 } == before)

    // Minuteur lancé avant l'arrivée du widget : la reprise des alarmes écrit son résumé.
    publisher.publish([])
    #expect(await publisher.destination(of: timer.id) == nil)
    store.rearmFuture()
    #expect(await publisher.destination(of: timer.id) != nil)

    publisher.markStopped(timer.id)
    #expect(await !publisher.isFinished(timer.id))
    #expect(file.read().stopped == [timer.id])

    store.cancelAllTimers()
    #expect(await publisher.destination(of: timer.id) == nil)
    #expect(file.read() == RecipeTimersSnapshot())
  }
}
