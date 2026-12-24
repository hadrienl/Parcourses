import AppIntents
import Foundation
import os

/// Ce que fait l'app quand un bouton de l'alarme d'un minuteur est touché (#308). Comme `CheckNextItemHandling` : seule
/// l'app en fournit un, les intents s'exécutent dans son processus.
@MainActor protocol RecipeAlarmHandling: AnyObject {
  /// « Ouvrir la recette » : coupe l'alarme et ouvre la recette à son étape.
  func open(timerId: UUID, destination: String) async
  /// « Arrêter », bouton du système : l'alarme est déjà coupée, le widget l'oublie.
  func acknowledge(timerId: UUID)
  /// « Arrêter le minuteur » pendant le décompte : l'étape reste cochée, sans minuteur.
  func stop(timerId: UUID, accountId: UUID) async
}

@MainActor enum RecipeAlarmRouter {
  static var handler: (any RecipeAlarmHandling)?
  static let log = Logger(subsystem: "app.parcourses", category: "RecipeAlarm")
}

/// « Ouvrir la recette », second bouton de l'alarme.
struct OpenRecipeFromAlarmIntent: LiveActivityIntent {
  static let title: LocalizedStringResource = "Ouvrir la recette"
  static let isDiscoverable = false
  static let openAppWhenRun = true

  @Parameter(title: "Minuteur") var timerId: String
  /// `RecipeDestination` en JSON.
  @Parameter(title: "Recette") var destination: String

  init() {}
  init(timerId: UUID, destination: String) {
    self.timerId = timerId.uuidString
    self.destination = destination
  }

  #if compiler(>=6.4)
    @available(iOS 27.0, *)
    static var allowedExecutionTargets: IntentExecutionTargets { .main }
  #endif

  @MainActor func perform() async throws -> some IntentResult {
    guard let id = UUID(uuidString: timerId), let handler = RecipeAlarmRouter.handler else {
      RecipeAlarmRouter.log.error("« Ouvrir la recette » : identifiant illisible ou app non initialisée")
      return .result()
    }
    await handler.open(timerId: id, destination: destination)
    return .result()
  }
}

/// Exécuté quand l'alarme est arrêtée par le bouton du système.
struct AcknowledgeRecipeAlarmIntent: LiveActivityIntent {
  static let title: LocalizedStringResource = "Arrêter l'alarme"
  static let isDiscoverable = false

  @Parameter(title: "Minuteur") var timerId: String

  init() {}
  init(timerId: UUID) { self.timerId = timerId.uuidString }

  #if compiler(>=6.4)
    @available(iOS 27.0, *)
    static var allowedExecutionTargets: IntentExecutionTargets { .main }
  #endif

  @MainActor func perform() async throws -> some IntentResult {
    if let id = UUID(uuidString: timerId) { RecipeAlarmRouter.handler?.acknowledge(timerId: id) }
    return .result()
  }
}

/// « Arrêter le minuteur », bouton du décompte (écran verrouillé et Dynamic Island).
struct StopRecipeTimerIntent: LiveActivityIntent {
  static let title: LocalizedStringResource = "Arrêter le minuteur"
  static let isDiscoverable = false

  @Parameter(title: "Minuteur") var timerId: String
  @Parameter(title: "Compte") var accountId: String

  init() {}
  init(timerId: UUID, accountId: UUID) {
    self.timerId = timerId.uuidString
    self.accountId = accountId.uuidString
  }

  #if compiler(>=6.4)
    @available(iOS 27.0, *)
    static var allowedExecutionTargets: IntentExecutionTargets { .main }
  #endif

  @MainActor func perform() async throws -> some IntentResult {
    guard let id = UUID(uuidString: timerId), let account = UUID(uuidString: accountId),
      let handler = RecipeAlarmRouter.handler
    else {
      RecipeAlarmRouter.log.error("« Arrêter le minuteur » : identifiant illisible ou app non initialisée")
      return .result()
    }
    await handler.stop(timerId: id, accountId: account)
    return .result()
  }
}
