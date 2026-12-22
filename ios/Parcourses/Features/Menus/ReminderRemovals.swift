import Foundation

/// Retraits des rappels de recette (« à lancer la veille », #225, et « après une recette », #235), dans l'ordre demandé
/// et jamais sur le fil principal : ces appels attendent la réponse du système. Quand il tardait, l'app entière restait
/// figée (plus de deux minutes, run 50970598586).
nonisolated enum ReminderRemovals {
  private static let queue = DispatchQueue(label: "app.parcourses.reminder-removals", qos: .userInitiated)

  /// Demande les retraits, sans les attendre. Rien à retirer : le système n'est pas appelé.
  static func remove(pending: [String] = [], delivered: [String] = [], center: any RecipeStepCenter) {
    guard !pending.isEmpty || !delivered.isEmpty else { return }
    queue.async {
      if !pending.isEmpty { center.removePendingNotificationRequests(withIdentifiers: pending) }
      if !delivered.isEmpty { center.removeDeliveredNotifications(withIdentifiers: delivered) }
    }
    // L'activité déclarée laisse au retrait le temps de finir si l'app passe aussitôt en arrière-plan.
    ProcessInfo.processInfo.performExpiringActivity(withReason: "Retrait d'un rappel de recette") { expired in
      if !expired { queue.sync {} }
    }
  }

  /// Rend la main une fois passés les retraits déjà demandés. À attendre avant de reposer un rappel sous le même
  /// identifiant : son retrait l'emporterait.
  static func done() async {
    await withCheckedContinuation { done in queue.async { done.resume() } }
  }
}
