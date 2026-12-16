import Foundation
import Testing
import UserNotifications
import os

@testable import Parcourses

@Test func independentStepDeadlinesAndStaleDelivery() throws {
  let now = Date(timeIntervalSince1970: 1000)
  let baking = RecipeStepTimer(durationSeconds: 2700, now: now)
  let resting = RecipeStepTimer(durationSeconds: 600, now: now.addingTimeInterval(60))
  let restDeadline = now.addingTimeInterval(660)
  let restored = try JSONDecoder().decode(RecipeStepTimer.self, from: JSONEncoder().encode(baking))
  #expect(restored.remainingSeconds(at: restDeadline) == 2040)
  #expect(!RecipeStepTimer.isDue(baking.id, current: restored, at: restDeadline))
  #expect(resting.elapsedFraction(at: restDeadline) == 1)
  #expect(RecipeStepTimer.isDue(resting.id, current: resting, at: restDeadline))
  #expect(!RecipeStepTimer.isDue(resting.id, current: nil, at: restDeadline))
  let restarted = RecipeStepTimer(durationSeconds: 600, now: restDeadline)
  #expect(!RecipeStepTimer.isDue(resting.id, current: restarted, at: restarted.endsAt))
  #expect(RecipeStepTimer.isDue(baking.id, current: restored, at: restored.endsAt))
}

/// Minuteur enregistré par une version d'essai, sans ses textes : toujours lisible.
@Test func timerWithoutTextsIsStillRead() throws {
  let json = #"{"id":"00000000-0229-4000-8000-000000000001","durationSeconds":60,"endsAt":0}"#
  let timer = try JSONDecoder().decode(RecipeStepTimer.self, from: Data(json.utf8))
  #expect(timer.durationSeconds == 60)
  #expect(timer.step.isEmpty)
}

@MainActor struct RecipeStepNotificationsTests {
  private let center = FakeStepCenter()

  private func timer() -> RecipeStepTimer {
    RecipeStepTimer(durationSeconds: 600, now: .now, title: "Gâteau", body: "Étape 1 terminée", step: "Repos 10 min")
  }

  /// Laisse passer les autres tâches jusqu'à la condition, au plus 10 s.
  private func wait(until condition: () -> Bool) async {
    for _ in 0..<1_000 where !condition() { try? await Task.sleep(for: .milliseconds(10)) }
  }

  /// Le retrait d'une alerte attend le service du système : il ne doit jamais retenir le fil principal.
  @Test func cancellingNeverWaitsForTheSystemOnTheMainThread() async {
    let notifications = RecipeStepNotifications(center: center)
    notifications.cancel([UUID()])
    await wait { !center.removed.isEmpty }
    #expect(center.removedOnMainThread == false)
  }

  @Test func cancellingDuringThePermissionRequestSchedulesNothing() async {
    let notifications = RecipeStepNotifications(center: center)
    let cancelled = timer()
    let kept = timer()
    notifications.schedule(cancelled)
    notifications.schedule(kept)
    // Retour dans l'app pendant la demande : pas de seconde programmation.
    notifications.schedule(kept)
    await wait { center.isAsking }
    #expect(center.added.isEmpty)
    notifications.cancel([cancelled.id])
    center.answer(true)
    await wait { !center.added.isEmpty }
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.added == ["recipe-step.\(kept.id.uuidString)"])
    #expect(center.requests == 1)
  }

  @Test func refusalSchedulesNothingAndIsReported() async {
    let notifications = RecipeStepNotifications(center: center)
    #expect(await !notifications.alertsOff())
    notifications.schedule(timer())
    await wait { center.isAsking }
    center.answer(false)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.added.isEmpty)
    #expect(await notifications.alertsOff())
  }

  /// Les rappels de la veille (#225) se retirent par préfixe : celui des minuteurs ne doit pas y répondre.
  @Test func timersAndEveRemindersNeverShareAnIdentifier() async {
    let notifications = RecipeStepNotifications(center: center)
    let running = timer()
    notifications.schedule(running)
    await wait { center.isAsking }
    center.answer(true)
    await wait { !center.added.isEmpty }
    #expect(center.added.allSatisfy { !$0.hasPrefix(RecipeStart.idPrefix) })
    notifications.cancel([running.id])
    await wait { !center.removed.isEmpty }
    #expect(center.removed.allSatisfy { !$0.hasPrefix(RecipeStart.idPrefix) })
    #expect(Set(center.removed) == Set(center.added))
  }
}

/// Centre de notifications dont la demande d'autorisation attend `answer`.
nonisolated private final class FakeStepCenter: RecipeStepCenter {
  private struct State {
    var status = UNAuthorizationStatus.notDetermined
    var pending: CheckedContinuation<Bool, Never>?
    var requests = 0
    var added: [String] = []
    var removed: [String] = []
    var removedOnMainThread: Bool?
  }
  private let state = OSAllocatedUnfairLock(initialState: State())

  var isAsking: Bool { state.withLock { $0.pending != nil } }
  var requests: Int { state.withLock { $0.requests } }
  var added: [String] { state.withLock { $0.added } }
  var removed: [String] { state.withLock { $0.removed } }
  var removedOnMainThread: Bool? { state.withLock { $0.removedOnMainThread } }

  func answer(_ allowed: Bool) {
    let pending = state.withLock { state in
      defer { state.pending = nil }
      state.status = allowed ? .authorized : .denied
      return state.pending
    }
    pending?.resume(returning: allowed)
  }

  func authorizationStatus() async -> UNAuthorizationStatus { state.withLock { $0.status } }

  func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool {
    await withCheckedContinuation { continuation in
      state.withLock {
        $0.requests += 1
        $0.pending = continuation
      }
    }
  }

  func add(_ request: UNNotificationRequest) async throws {
    let id = request.identifier
    state.withLock { $0.added.append(id) }
  }

  func removePendingNotificationRequests(withIdentifiers identifiers: [String]) {
    let isMain = Thread.isMainThread
    state.withLock {
      $0.removed += identifiers
      $0.removedOnMainThread = isMain
    }
  }

  func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {}
}
