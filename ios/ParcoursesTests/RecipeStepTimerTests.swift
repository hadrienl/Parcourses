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
  private let destination = RecipeDestination(
    accountId: UUID(), calendarId: UUID(), entryId: UUID(), revision: 2, source: RecipeDestination.stepTimer,
    stepIndex: 0)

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
    notifications.schedule(cancelled, destination: destination)
    notifications.schedule(kept, destination: destination)
    // Retour dans l'app pendant la demande : pas de seconde programmation.
    notifications.schedule(kept, destination: destination)
    await wait { center.isAsking }
    #expect(center.added.isEmpty)
    notifications.cancel([cancelled.id])
    center.answer(true)
    await wait { !center.added.isEmpty }
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.added == RecipeStepNotifications.keys(kept.id))
    #expect(center.requests == 1)
  }

  /// Décoche pendant que le système enregistre l'alerte : le premier retrait arrive trop tôt, un second la retire.
  @Test func cancellingWhileTheAlertIsBeingAddedRemovesItAfterwards() async {
    let center = FakeStepCenter(status: .authorized, holdsAdd: true)
    let notifications = RecipeStepNotifications(center: center)
    let running = timer()
    let key = "recipe-step.\(running.id.uuidString)"
    notifications.schedule(running, destination: destination)
    await wait { center.isAdding }
    notifications.cancel([running.id])
    await wait { !center.removed.isEmpty }
    #expect(center.added.isEmpty)
    center.finishAdd()
    await wait { !center.removedAfterAdd.isEmpty }
    #expect(center.added == [key])
    #expect(center.removedAfterAdd == [key])
  }

  @Test func refusalSchedulesNothingAndIsReported() async {
    let notifications = RecipeStepNotifications(center: center)
    #expect(await !notifications.alertsOff())
    notifications.schedule(timer(), destination: destination)
    await wait { center.isAsking }
    center.answer(false)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.added.isEmpty)
    #expect(await notifications.alertsOff())
  }

  /// L'alerte porte sa recette et son étape (#243) : la toucher les ouvre.
  @Test func alertCarriesItsRecipeAndStep() async {
    let center = FakeStepCenter(status: .authorized)
    RecipeStepNotifications(center: center).schedule(timer(), destination: destination)
    await wait { center.added.count == 3 }
    #expect(center.destinations == [destination, destination, destination])
  }

  /// Sans AlarmKit : la fin, puis deux rappels à 30 et 60 s, chacun avec la sonnerie choisie et ses boutons.
  @Test func theEndAndItsFollowUpsRing() async throws {
    let center = FakeStepCenter(status: .authorized)
    let running = timer()
    RecipeStepNotifications(center: center).schedule(running, destination: destination)
    await wait { center.alerts.count == 3 }
    let alerts = center.alerts
    #expect(alerts.count == 3)
    let end = try #require(alerts.first?.delay)
    #expect(abs(end - 600) < 5)
    for (alert, followUp) in zip(alerts, [0.0, 30, 60]) {
      #expect(abs(alert.delay - end - followUp) < 2)
      #expect(alert.sound == UNNotificationSound(named: .init(RecipeAlarmSettings.sound().fileName)))
      #expect(alert.category == RecipeStepNotifications.category)
    }
  }

  /// Les rappels de la veille (#225) se retirent par préfixe : celui des minuteurs ne doit pas y répondre.
  @Test func timersAndEveRemindersNeverShareAnIdentifier() async {
    let notifications = RecipeStepNotifications(center: center)
    let running = timer()
    notifications.schedule(running, destination: destination)
    await wait { center.isAsking }
    center.answer(true)
    await wait { center.added.count == 3 }
    #expect(center.added.allSatisfy { !$0.hasPrefix(RecipeStart.idPrefix) })
    notifications.cancel([running.id])
    await wait { !center.removed.isEmpty }
    #expect(center.removed.allSatisfy { !$0.hasPrefix(RecipeStart.idPrefix) })
    #expect(Set(center.removed) == Set(center.added))
  }
}

/// Centre de notifications dont la demande d'autorisation attend `answer` et, au choix, l'ajout attend `finishAdd`.
nonisolated private final class FakeStepCenter: RecipeStepCenter {
  struct Alert {
    let delay: TimeInterval
    let sound: UNNotificationSound?
    let category: String
  }
  private struct State {
    var status: UNAuthorizationStatus
    var holdsAdd: Bool
    var adding: CheckedContinuation<Void, Never>?
    var pending: CheckedContinuation<Bool, Never>?
    var requests = 0
    var added: [String] = []
    var destinations: [RecipeDestination] = []
    var alerts: [Alert] = []
    var removed: [String] = []
    var removedAfterAdd: [String] = []
    var removedOnMainThread: Bool?
  }
  private let state: OSAllocatedUnfairLock<State>

  init(status: UNAuthorizationStatus = .notDetermined, holdsAdd: Bool = false) {
    state = OSAllocatedUnfairLock(uncheckedState: State(status: status, holdsAdd: holdsAdd))
  }

  var alerts: [Alert] { state.withLockUnchecked { $0.alerts } }
  var destinations: [RecipeDestination] { state.withLock { $0.destinations } }
  var isAdding: Bool { state.withLock { $0.adding != nil } }
  var removedAfterAdd: [String] { state.withLock { $0.removedAfterAdd } }

  func finishAdd() {
    let adding = state.withLock { state in
      defer { state.adding = nil }
      return state.adding
    }
    adding?.resume()
  }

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
    if state.withLock({ $0.holdsAdd }) {
      await withCheckedContinuation { continuation in state.withLock { $0.adding = continuation } }
    }
    let destination = RecipeDestination(userInfo: request.content.userInfo)
    let alert = Alert(
      delay: (request.trigger as? UNTimeIntervalNotificationTrigger)?.timeInterval ?? 0, sound: request.content.sound,
      category: request.content.categoryIdentifier)
    state.withLockUnchecked {
      $0.alerts.append(alert)
      $0.added.append(id)
      if let destination { $0.destinations.append(destination) }
    }
  }

  func removePendingNotificationRequests(withIdentifiers identifiers: [String]) {
    let isMain = Thread.isMainThread
    state.withLock {
      $0.removed += identifiers
      $0.removedAfterAdd += identifiers.filter($0.added.contains)
      $0.removedOnMainThread = isMain
    }
  }

  func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {}
}
