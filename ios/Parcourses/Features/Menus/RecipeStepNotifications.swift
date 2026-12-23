import Foundation
import UserNotifications
import os

@MainActor protocol RecipeStepNotifying {
  /// `destination` : recette et étape ouvertes en touchant l'alerte (#243).
  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination)
  func cancel(_ ids: [UUID])
  func alertsOff() async -> Bool
}

/// Part du centre de notifications utile aux minuteurs, remplacée dans les tests.
nonisolated protocol RecipeStepCenter: Sendable {
  func authorizationStatus() async -> UNAuthorizationStatus
  func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool
  func add(_ request: UNNotificationRequest) async throws
  func removePendingNotificationRequests(withIdentifiers identifiers: [String])
  func removeDeliveredNotifications(withIdentifiers identifiers: [String])
}

extension UNUserNotificationCenter: RecipeStepCenter {
  nonisolated func authorizationStatus() async -> UNAuthorizationStatus {
    #if DEBUG
      // Le simulateur partagé peut déjà avoir autorisé les notifications lors d’un autre scénario.
      let environment = ProcessInfo.processInfo.environment
      if environment["PARCOURSES_TEST_STORE"] != nil, environment["PARCOURSES_TEST_NOTIFICATIONS_DENIED"] == "1" {
        return .denied
      }
    #endif
    return await notificationSettings().authorizationStatus
  }
}

@MainActor final class RecipeStepNotifications: NSObject, RecipeStepNotifying, UNUserNotificationCenterDelegate {
  static let shared = RecipeStepNotifications()

  private let center: any RecipeStepCenter
  private let logger = Logger(subsystem: "app.parcourses", category: "RecipeStepTimer")
  private var scheduling = Set<UUID>()
  private var authorization: Task<Bool, Never>?

  init(center: any RecipeStepCenter = UNUserNotificationCenter.current()) {
    self.center = center
    super.init()
  }

  func install() { UNUserNotificationCenter.current().delegate = self }

  func alertsOff() async -> Bool { await center.authorizationStatus() == .denied }

  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination) {
    // Déjà en cours, pendant la demande d'autorisation par exemple : une seule demande par minuteur.
    guard scheduling.insert(timer.id).inserted else { return }
    Task {
      defer { scheduling.remove(timer.id) }
      guard await canNotify(), scheduling.contains(timer.id) else { return }
      let remaining = timer.endsAt.timeIntervalSinceNow
      guard remaining > 0 else { return }

      let content = UNMutableNotificationContent()
      content.title = timer.title
      content.body = timer.body
      content.sound = .default
      content.userInfo = destination.userInfo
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
    // Appels synchrones vers le service du système : s'il tarde à répondre, ils figeraient l'app sur le fil principal.
    // Sans ordre à garder avec `schedule` : un minuteur annulé n'est jamais reprogrammé sous le même identifiant.
    // L'activité déclarée laisse au retrait le temps de finir si l'app passe aussitôt en arrière-plan. Le bloc peut être
    // rappelé à l'expiration : retirer deux fois est sans effet.
    let center = center
    ProcessInfo.processInfo.performExpiringActivity(withReason: "Retrait d'un minuteur") { _ in
      center.removePendingNotificationRequests(withIdentifiers: keys)
      center.removeDeliveredNotifications(withIdentifiers: keys)
    }
  }

  private func canNotify() async -> Bool {
    if let authorization { return await authorization.value }
    let task = Task {
      switch await center.authorizationStatus() {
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
    let identifier = notification.request.identifier
    return identifier.hasPrefix("recipe-step.") || identifier.hasPrefix(RecipeFavoriteReminders.idPrefix)
      ? [.banner, .list, .sound] : []
  }

  /// Notification de recette touchée (#235) : sa destination attend que l'app l'ouvre, à froid comme à chaud.
  /// Variante à rappel, et non `async` : celle-ci rend la main hors du fil principal, ce que UIKit refuse en levant
  /// une exception. Vaut pour toutes les notifications touchées, minuteurs et rappels de début compris.
  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
    withCompletionHandler completionHandler: @escaping () -> Void
  ) {
    let destination =
      response.actionIdentifier == UNNotificationDefaultActionIdentifier
      ? RecipeDestination(userInfo: response.notification.request.content.userInfo) : nil
    // Rappelé une seule fois, sur le fil principal.
    nonisolated(unsafe) let done = completionHandler
    DispatchQueue.main.async {
      if let destination { RecipeNotificationRouter.shared.receive(destination) }
      done()
    }
  }
}
