import Foundation
import UserNotifications
import os

@MainActor protocol RecipeStepNotifying {
  /// `destination` : recette et étape ouvertes en touchant l'alerte (#243).
  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination)
  func cancel(_ ids: [UUID])
  func alertsOff() async -> Bool
  /// Notifications déjà permises : en poser une ne demande rien.
  func alertsAllowed() async -> Bool
  /// Comment un minuteur se fera entendre (#308).
  func alertState() async -> RecipeAlertState
}

extension RecipeStepNotifying {
  func alertsAllowed() async -> Bool { false }
  func alertState() async -> RecipeAlertState { await alertsOff() ? .off : .notification }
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

/// Minuteurs par notifications (#229) : iOS 18, ou alarmes refusées (#308). La sonnerie de 28 s est relancée par deux
/// rappels tant que rien ne l'a arrêtée ; app ouverte, `RecipeTimerRinger` la joue en boucle.
@MainActor final class RecipeStepNotifications: NSObject, RecipeStepNotifying, UNUserNotificationCenterDelegate {
  static let shared = RecipeStepNotifications()

  private let center: any RecipeStepCenter
  private let ringer: RecipeTimerRinger
  private let logger = Logger(subsystem: "app.parcourses", category: "RecipeStepTimer")
  /// Minuteurs en cours de pose, avec la dernière destination demandée.
  private var scheduling: [UUID: RecipeDestination] = [:]
  private var authorization: Task<Bool, Never>?

  init(
    center: any RecipeStepCenter = TestSound.stepCenter, ringer: RecipeTimerRinger = .shared
  ) {
    self.center = center
    self.ringer = ringer
    super.init()
  }

  func install() {
    UNUserNotificationCenter.current().delegate = self
    // Seule catégorie de l'app. Hors du fil principal : l'appel attend le système.
    DispatchQueue.global(qos: .userInitiated).async {
      UNUserNotificationCenter.current().setNotificationCategories([
        UNNotificationCategory(
          identifier: Self.category,
          actions: [
            UNNotificationAction(identifier: Self.stopAction, title: "Arrêter"),
            UNNotificationAction(identifier: Self.openAction, title: "Ouvrir la recette", options: .foreground),
          ], intentIdentifiers: [],
          // Aperçus masqués par l'iPhone : ni plat ni étape, même texte que sur Android.
          hiddenPreviewsBodyPlaceholder: "Minuteur terminé", options: .customDismissAction)
      ])
    }
  }

  func alertsOff() async -> Bool { await center.authorizationStatus() == .denied }
  func alertsAllowed() async -> Bool { await center.authorizationStatus() == .authorized }

  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination) {
    // Déjà en cours, pendant la demande d'autorisation par exemple : la pose suivra la dernière demande.
    guard scheduling.updateValue(destination, forKey: timer.id) == nil else { return }
    Task {
      defer { scheduling[timer.id] = nil }
      guard await canNotify() else { return }
      do {
        // Repris tant que la destination ou la sonnerie a changé pendant la pose : mêmes identifiants, remplacés.
        var placed: (destination: RecipeDestination, sound: RecipeAlarmSound)?
        while let destination = scheduling[timer.id], timer.endsAt > .now {
          let sound = RecipeAlarmSettings.sound()
          if let placed, placed == (destination, sound) { break }
          try await add(timer, destination: destination, sound: sound)
          placed = (destination, sound)
        }
        // Une décoche peut survenir pendant que le système enregistre la demande.
        if scheduling[timer.id] == nil { cancel([timer.id]) }
      } catch {
        logger.error("Programmation du minuteur impossible : \(error.localizedDescription)")
      }
    }
  }

  /// La fin, puis ses rappels : retirés ensemble dès qu'on arrête.
  private func add(_ timer: RecipeStepTimer, destination: RecipeDestination, sound: RecipeAlarmSound) async throws {
    let content = UNMutableNotificationContent()
    content.title = timer.title
    content.body = timer.body
    content.sound = UNNotificationSound(named: UNNotificationSoundName(sound.fileName))
    content.categoryIdentifier = Self.category
    content.threadIdentifier = Self.key(timer.id)
    content.userInfo = destination.userInfo
    for (key, delay) in zip(Self.keys(timer.id), [0] + RecipeAlarmDefaults.followUps) {
      try await center.add(
        UNNotificationRequest(
          identifier: key, content: content,
          trigger: UNTimeIntervalNotificationTrigger(
            timeInterval: max(1, timer.endsAt.timeIntervalSinceNow + delay), repeats: false)))
      guard scheduling[timer.id] != nil else { break }
    }
  }

  func cancel(_ ids: [UUID]) {
    guard !ids.isEmpty else { return }
    for id in ids { scheduling[id] = nil }
    ringer.silence(ids)
    let keys = ids.flatMap(Self.keys)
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

  /// « Arrêter », ou alerte touchée ou écartée : plus de son ni de rappel. L'étape reste cochée, « Terminé ».
  func acknowledge(_ id: UUID) {
    cancel([id])
    RecipeTimersPublisher.shared.markStopped(id)
  }

  private func canNotify() async -> Bool {
    if let authorization { return await authorization.value }
    let task = Task {
      let status = await center.authorizationStatus()
      logger.notice("Autorisation des notifications : \(status.rawValue)")
      switch status {
      case .notDetermined:
        do {
          return try await center.requestAuthorization(options: TestSound.alertOptions)
        } catch {
          logger.error("Demande de notifications impossible : \(error.localizedDescription)")
          return false
        }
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

  nonisolated static let category = "recipe-step"
  nonisolated static let stopAction = "recipe-step.stop"
  nonisolated static let openAction = "recipe-step.open"
  private nonisolated static let prefix = "recipe-step."

  private nonisolated static func key(_ id: UUID) -> String { prefix + id.uuidString }

  /// Identifiants de la fin et de ses rappels : « recipe-step.<id> », puis « .1 », « .2 ».
  nonisolated static func keys(_ id: UUID) -> [String] {
    [key(id)] + RecipeAlarmDefaults.followUps.indices.map { "\(key(id)).\($0 + 1)" }
  }

  /// Minuteur d'une notification, fin ou rappel ; `nil` pour les autres notifications de l'app.
  nonisolated static func timerId(_ identifier: String) -> UUID? {
    guard identifier.hasPrefix(prefix) else { return nil }
    return UUID(uuidString: String(identifier.dropFirst(prefix.count).prefix(36)))
  }

  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, willPresent notification: UNNotification
  ) async -> UNNotificationPresentationOptions {
    let request = notification.request
    if let id = Self.timerId(request.identifier) {
      let timer = RingingTimer(
        id: id, title: request.content.title, body: request.content.body,
        destination: RecipeDestination(userInfo: request.content.userInfo))
      return await present(timer, isFollowUp: request.identifier != Self.key(id))
    }
    if request.identifier.hasPrefix(RecipeStart.idPrefix) {
      return await presentStartReminder(
        RecipeDestination(userInfo: request.content.userInfo), menus: RecipeStartRefresh.menus)
    }
    return request.identifier.hasPrefix(RecipeFavoriteReminders.idPrefix) ? [.banner, .list, .sound] : []
  }

  /// App ouverte à 18 h (#364) : le rappel de la veille s'affiche comme sur Android, si le plat est toujours à lancer.
  func presentStartReminder(
    _ destination: RecipeDestination?, menus: RecipeStartMenus?
  ) async -> UNNotificationPresentationOptions {
    await RecipeStartReminders.isStillDue(destination, menus: menus) ? [.banner, .list, .sound] : []
  }

  /// App ouverte : la sonnerie joue en boucle dans l'app. Un rappel ne remontre rien ; il la relance si la dictée ou un
  /// passage en arrière-plan l'avait empêchée.
  func present(_ timer: RingingTimer, isFollowUp: Bool) async -> UNNotificationPresentationOptions {
    let plays = await ringer.ring(timer)
    var options: UNNotificationPresentationOptions = isFollowUp ? [] : [.banner, .list]
    if !plays { options.insert(.sound) }
    return options
  }

  /// Notification de recette touchée (#235) : sa destination attend que l'app l'ouvre, à froid comme à chaud.
  /// Variante à rappel, et non `async` : celle-ci rend la main hors du fil principal, ce que UIKit refuse en levant
  /// une exception. Vaut pour toutes les notifications touchées, minuteurs et rappels de début compris.
  nonisolated func userNotificationCenter(
    _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
    withCompletionHandler completionHandler: @escaping () -> Void
  ) {
    let timerId = Self.timerId(response.notification.request.identifier)
    let destination =
      [UNNotificationDefaultActionIdentifier, Self.openAction].contains(response.actionIdentifier)
      ? RecipeDestination(userInfo: response.notification.request.content.userInfo) : nil
    // Rappelé une seule fois, sur le fil principal.
    nonisolated(unsafe) let done = completionHandler
    DispatchQueue.main.async {
      // « Arrêter », alerte touchée ou écartée : tout coupe la sonnerie (#308).
      if let timerId { RecipeStepNotifications.shared.acknowledge(timerId) }
      if let destination { RecipeNotificationRouter.shared.receive(destination) }
      done()
    }
  }
}
