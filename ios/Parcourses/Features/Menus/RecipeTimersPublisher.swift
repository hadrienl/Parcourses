import Foundation
import WidgetKit

/// Lien du widget suivi par l'app (#308). La recette d'un minuteur passe par `RecipeNotificationRouter`, comme son alerte.
@MainActor @Observable final class RecipeTimersWidgetRouter {
  static let shared = RecipeTimersWidgetRouter()
  /// Widget vide touché : Menus à ouvrir dès que la racine est prête.
  var opensMenus = false

  static func open(_ link: RecipeTimersLink) {
    switch link {
    case .menus: shared.opensMenus = true
    case .timer(let id): Task { await RecipeAlarmActions.shared.openFromWidget(id) }
    }
  }
}

/// Écrit le résumé des minuteurs pour le widget (#308) à chaque changement des coches. Lecture, écriture et rechargement
/// passent par une file, jamais par le fil principal.
nonisolated final class RecipeTimersPublisher: Sendable {
  static let shared = RecipeTimersPublisher(file: .shared) {
    WidgetCenter.shared.reloadTimelines(ofKind: RecipeTimersSnapshot.widgetKind)
  }

  private let file: RecipeTimersFile
  private let reload: @Sendable () -> Void
  private let queue = DispatchQueue(label: "app.parcourses.recipe-timers-widget", qos: .utility)

  init(file: RecipeTimersFile, reload: @escaping @Sendable () -> Void) {
    self.file = file
    self.reload = reload
  }

  func publish(_ timers: [RecipeTimerSummary]) {
    update { snapshot in
      snapshot.timers = timers
      snapshot.stopped.formIntersection(timers.map(\.id))
    }
  }

  /// Alarme arrêtée : le widget n'affiche plus « Terminé ».
  func markStopped(_ id: UUID) {
    update { snapshot in
      if snapshot.timers.contains(where: { $0.id == id }) { snapshot.stopped.insert(id) }
    }
  }

  /// Destination du minuteur touché dans le widget.
  func destination(of id: UUID) async -> RecipeDestination? {
    await withCheckedContinuation { done in
      queue.async { [file] in
        let timer = file.read().timers.first { $0.id == id }
        done.resume(returning: timer.flatMap { RecipeDestination(json: $0.destination) })
      }
    }
  }

  func isFinished(_ id: UUID) async -> Bool {
    await withCheckedContinuation { done in
      queue.async { [file] in
        done.resume(returning: file.read().timers.contains { $0.id == id && $0.isFinished(at: .now) })
      }
    }
  }

  private func update(_ change: @escaping @Sendable (inout RecipeTimersSnapshot) -> Void) {
    queue.async { [file, reload] in
      let before = file.read()
      var after = before
      change(&after)
      guard after != before else { return }
      file.write(after)
      reload()
    }
    // Laisse à l'écriture le temps de finir si l'app passe aussitôt en arrière-plan.
    ProcessInfo.processInfo.performExpiringActivity(withReason: "Résumé des minuteurs") { [queue] expired in
      if !expired { queue.sync {} }
    }
  }
}
