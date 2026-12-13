import Foundation
import UserNotifications
import os

@MainActor protocol RecipeStepNotifying {
  func schedule(_ timer: RecipeStepTimer, recipe: String, step: String)
  func cancel(_ ids: [UUID])
}

@MainActor final class RecipeStepNotifications: NSObject, RecipeStepNotifying, UNUserNotificationCenterDelegate {
  static let shared = RecipeStepNotifications()

  private let center = UNUserNotificationCenter.current()
  private let logger = Logger(subsystem: "app.parcourses", category: "RecipeStepTimer")
  private var scheduling = Set<UUID>()
  private var authorization: Task<Bool, Never>?

  func install() { center.delegate = self }

  func schedule(_ timer: RecipeStepTimer, recipe: String, step: String) {
    scheduling.insert(timer.id)
    Task {
      defer { scheduling.remove(timer.id) }
      guard await canNotify(), scheduling.contains(timer.id) else { return }
      let remaining = timer.endsAt.timeIntervalSinceNow
      guard remaining > 0 else { return }

      let content = UNMutableNotificationContent()
      content.title = recipe
      content.body = step
      content.sound = .default
      let request = UNNotificationRequest(
        identifier: Self.key(timer.id), content: content,
        trigger: UNTimeIntervalNotificationTrigger(timeInterval: max(1, remaining), repeats: false))
      do {
        try await center.add(request)
        // Une décoche peut survenir pendant que le système enregistre la demande.
        if !scheduling.contains(timer.id) { cancel([timer.id]) }
      } catch {
        logger.error("Programmation du minuteur impossible : \(error.localizedDescription)")
      }
    }
  }

  func cancel(_ ids: [UUID]) {
    guard !ids.isEmpty else { return }
    scheduling.subtract(ids)
    let keys = ids.map(Self.key)
    center.removePendingNotificationRequests(withIdentifiers: keys)
    center.removeDeliveredNotifications(withIdentifiers: keys)
  }

  private func canNotify() async -> Bool {
    if let authorization { return await authorization.value }
    let task = Task {
      switch await center.notificationSettings().authorizationStatus {
      case .notDetermined:
        return (try? await center.requestAuthorization(options: [.alert, .sound])) ?? false
      case .authorized, .provisional, .ephemeral:
        return true
      default:
        return false
      }
    }
    authorization = task
    defer { authorization = nil }
    return await task.value
  }

  private nonisolated static func key(_ id: UUID) -> String { "recipe-step.\(id.uuidString)" }

  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, willPresent notification: UNNotification
  ) async -> UNNotificationPresentationOptions {
    notification.request.identifier.hasPrefix("recipe-step.") ? [.banner, .list, .sound] : []
  }
}
