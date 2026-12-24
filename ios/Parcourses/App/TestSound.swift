import Foundation
import UserNotifications

/// Son coupé pendant les tests sur simulateur (#308) : une sonnerie en boucle sortirait des haut-parleurs du Mac.
/// Lecture, boucle et arrêt restent les vrais. Une app Debug lancée à la main, ou sur un iPhone, sonne normalement.
nonisolated enum TestSound {
  static let isMuted: Bool = {
    #if DEBUG && targetEnvironment(simulator)
      return ProcessInfo.processInfo.environment.keys.contains {
        $0.hasPrefix("PARCOURSES_TEST_") || $0 == "XCTestConfigurationFilePath" || $0 == "XCTestBundlePath"
      }
    #else
      return false
    #endif
  }()

  /// Sans `.sound`, le système ne joue le son d'aucune notification de l'app.
  static var alertOptions: UNAuthorizationOptions { isMuted ? [.alert] : [.alert, .sound] }

  /// Centre des minuteurs. En test, leurs demandes partent sans son : l'accord d'un essai précédent a pu le permettre.
  static var stepCenter: any RecipeStepCenter {
    #if DEBUG
      if isMuted { return MutedStepCenter(center: .current()) }
    #endif
    return UNUserNotificationCenter.current()
  }
}

#if DEBUG
  nonisolated struct MutedStepCenter: RecipeStepCenter {
    let center: UNUserNotificationCenter

    static func muted(_ request: UNNotificationRequest) -> UNNotificationRequest {
      guard let content = request.content.mutableCopy() as? UNMutableNotificationContent else { return request }
      content.sound = nil
      return UNNotificationRequest(identifier: request.identifier, content: content, trigger: request.trigger)
    }

    func authorizationStatus() async -> UNAuthorizationStatus { await center.authorizationStatus() }
    func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool {
      try await center.requestAuthorization(options: options)
    }
    func add(_ request: UNNotificationRequest) async throws { try await center.add(Self.muted(request)) }
    func removePendingNotificationRequests(withIdentifiers identifiers: [String]) {
      center.removePendingNotificationRequests(withIdentifiers: identifiers)
    }
    func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {
      center.removeDeliveredNotifications(withIdentifiers: identifiers)
    }
  }
#endif
