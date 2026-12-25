import Foundation
import OSLog
import UserNotifications

/// Ce que dit une relecture des menus faite sans écran (#364). Mêmes cas qu'Android.
enum RecipeStartReading {
  /// Menus du serveur, de tous les calendriers que `accountId` peut lire, demandés à `readAt`.
  case fresh(accountId: UUID, entries: [MenuEntry], readAt: Date)
  /// Pas de réponse utilisable.
  case noAnswer
  /// Pas de compte e-mail, ou compte en train d'être quitté : aucun rappel à poser ni à montrer.
  case closed
}

/// Menus relus sans écran, pour les rappels « à lancer la veille » (#364). Rien n'est gardé : le cache des menus et ses
/// photos restent à `MenusModel`.
struct RecipeStartMenus {
  private static let logger = Logger(subsystem: "app.parcourses", category: "RecipeStart")

  let gateway: any RemoteGateway
  var defaults = UserDefaults.standard

  /// Compte e-mail, sans suppression, déconnexion ni changement en cours.
  private var isAccountOpen: Bool {
    UserDefaultsAccountKindStore(defaults: defaults).kind == .email
      && !UserDefaultsAccountDeletionFlagStore(defaults: defaults).isDeletionPending
      && !UserDefaultsAccountSignOutFlagStore(defaults: defaults).isPending
      && !UserDefaultsAccountSwitchFlagStore(defaults: defaults).isPending
  }

  /// Témoin à prendre avant une lecture, puis à vérifier avant d'en suivre la réponse.
  func marker() -> String { defaults.menusPurgeMarker() }

  func isCurrent(_ marker: String) -> Bool { !defaults.wereMenusPurged(since: marker) && isAccountOpen }

  /// Relit les menus en attendant `limit` au plus, ou jusqu'à l'annulation de la tâche. `.closed` si le compte a été
  /// quitté depuis que `marker` a été pris.
  func read(within limit: Duration, marker: String) async -> RecipeStartReading {
    guard isCurrent(marker) else { return .closed }
    let (answers, answer) = AsyncStream.makeStream(of: RecipeStartReading.self)
    // Pas de groupe de tâches : il attendrait la fin d'une lecture qui ne s'annule pas (comme `MenusModel`).
    let reading = Task {
      answer.yield(await fetch())
      answer.finish()
    }
    let timeout = Task {
      try? await Task.sleep(for: limit)
      answer.finish()
    }
    var result = RecipeStartReading.noAnswer
    for await value in answers { result = value }
    reading.cancel()
    timeout.cancel()
    return isCurrent(marker) ? result : .closed
  }

  private func fetch() async -> RecipeStartReading {
    let readAt = Date.now
    do {
      let accountId = try await gateway.currentAccountId()
      let data = try await gateway.menusRequest(action: "snapshot", arguments: Data("{}".utf8))
      // Une réponse sans plats lisibles lève : ce n'est pas un calendrier vide, elle retirerait tous les rappels.
      let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: data)
      return .fresh(accountId: accountId, entries: snapshot.entries, readAt: readAt)
    } catch {
      let code = String(describing: SupabaseGateway.classify(error))
      Self.logger.notice("Menus non relus : \(code, privacy: .public)")
      return .noAnswer
    }
  }
}

/// Rappels « à lancer la veille » tenus à jour sans écran (#364) : à l'ouverture de l'app, à la connexion, et à chaque
/// actualisation en arrière-plan accordée par iOS. Celle-ci est commune avec la synchro (`SyncRuntime`) : le système
/// n'accepte qu'une demande en attente par app, donc pas d'heure fixe comme les 17 h 30 d'Android.
enum RecipeStartRefresh {
  enum Outcome {
    case updated
    case noAnswer
    case closed
  }

  /// Une actualisation en arrière-plan dure 30 s au plus.
  static let readLimit = Duration.seconds(20)

  /// `nil` sans serveur : rien n'est relu.
  private(set) static var menus: RecipeStartMenus?

  /// Au lancement. Pendant les tests UI (Debug, `PARCOURSES_TEST_STORE`), rien n'est relu : leur serveur factice compte
  /// les lectures des menus.
  static func configure(gateway: (any RemoteGateway)?) {
    menus = gateway.map { RecipeStartMenus(gateway: $0) }
    #if DEBUG
      if ProcessInfo.processInfo.environment["PARCOURSES_TEST_STORE"] != nil { menus = nil }
    #endif
  }

  /// Relit les menus sans faire attendre l'appelant.
  static func start() {
    Task { await refresh() }
  }

  static func refresh() async {
    guard let menus else { return }
    _ = await run(menus)
  }

  /// Relit les menus et met les rappels à jour. `now` : l'heure après la lecture, sauf dans les tests.
  static func run(
    _ menus: RecipeStartMenus, within limit: Duration = readLimit, now: Date? = nil,
    center: any RecipeReminderCenter = UNUserNotificationCenter.current()
  ) async -> Outcome {
    let marker = menus.marker()
    switch await menus.read(within: limit, marker: marker) {
    case .fresh(let accountId, let entries, let readAt):
      // Compte quitté avant que la mise à jour ne passe : elle nommerait ses plats.
      await RecipeStartReminders.schedule(
        entries: entries, accountId: accountId, readAt: readAt, now: now ?? .now, defaults: menus.defaults,
        center: center
      ) { menus.isCurrent(marker) }
      return menus.isCurrent(marker) ? .updated : .closed
    case .noAnswer: return .noAnswer
    case .closed: return .closed
    }
  }
}
