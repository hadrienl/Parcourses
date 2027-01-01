import Foundation

/// Sonneries des minuteurs (#308), dans l'ordre du réglage ; mêmes noms qu'Android. Sons synthétisés par
/// `design/308/generer_sons.py`, sans droit de tiers.
nonisolated enum RecipeAlarmSound: String, CaseIterable, Identifiable, Sendable {
  case minuterie, clochette, triangle, bouilloire, casserole, verres

  var id: Self { self }

  var title: String {
    switch self {
    case .minuterie: "Minuterie"
    case .clochette: "Clochette du passe"
    case .triangle: "Triangle du dîner"
    case .bouilloire: "Bouilloire"
    case .casserole: "Casserole"
    case .verres: "Verres"
    }
  }

  /// Fichier du bundle : 28 s, sous la limite de 30 s des notifications.
  var fileName: String { "\(rawValue).caf" }
}

/// Choix de l'alarme des minuteurs (#308), validés le 22 décembre 2026 ; mêmes noms que `RecipeAlarmDefaults` sur
/// Android.
nonisolated enum RecipeAlarmDefaults {
  static let sound = RecipeAlarmSound.minuterie
  /// Sans AlarmKit (iOS 18, ou alarmes refusées) : rappels après la fin, en secondes.
  static let followUps: [TimeInterval] = [30, 60]
  /// Sans AlarmKit, app ouverte : la sonnerie en boucle s'arrête d'elle-même. Avec AlarmKit, le système décide.
  static let autoStop: TimeInterval = 5 * 60
}

/// Réglage de cet appareil, gardé à la déconnexion : il ne dit rien du compte.
@MainActor enum RecipeAlarmSettings {
  nonisolated static let soundKey = "recipeAlarm.sound"

  nonisolated static func sound(_ defaults: UserDefaults = .standard) -> RecipeAlarmSound {
    defaults.string(forKey: soundKey).flatMap(RecipeAlarmSound.init) ?? RecipeAlarmDefaults.sound
  }

  /// Vaut aussi pour les minuteurs en cours : leur alarme est posée de nouveau avec ce son.
  static func setSound(
    _ sound: RecipeAlarmSound, defaults: UserDefaults = .standard,
    notifications: any RecipeStepNotifying = RecipeTimerAlarms.shared
  ) {
    guard sound != self.sound(defaults) else { return }
    defaults.set(sound.rawValue, forKey: soundKey)
    rearmRunningTimers(defaults: defaults, notifications: notifications)
  }

  /// Pose de nouveau les alertes des minuteurs en cours : sonnerie changée, mise à jour de l'app, ou alarmes coupées
  /// dans Réglages. Celles qui sont déjà bonnes restent.
  static func rearmRunningTimers(
    defaults: UserDefaults = .standard, notifications: any RecipeStepNotifying = RecipeTimerAlarms.shared
  ) {
    let prefix = "menus.progress."
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(prefix) {
      guard let account = UUID(uuidString: String(key.dropFirst(prefix.count))) else { continue }
      RecipeProgressStore(accountId: account, defaults: defaults, notifications: notifications).rearmFuture()
    }
  }

  /// Alarmes et décomptes du système qui ne suivent plus aucun minuteur gardé sur l'iPhone (#412) : retirés. Un minuteur
  /// en cours ou qui sonne est encore dans les coches, son alarme reste.
  @discardableResult static func removeOrphanAlarms(
    defaults: UserDefaults = .standard, alarms: RecipeTimerAlarms = .shared
  ) -> Task<Void, Never>? {
    alarms.removeOrphans {
      var known: Set<UUID> = []
      for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("menus.progress.") {
        // Coches illisibles : dans le doute, aucune alarme n'est retirée.
        guard let ids = RecipeProgressStore.timerIds(forKey: key, in: defaults) else { return nil }
        known.formUnion(ids)
      }
      return known
    }
  }
}
