import ActivityKit
import AlarmKit
import Foundation
import SwiftUI
import UIKit
import UserNotifications
import os

/// Comment un minuteur se fera entendre, pour le dire dans la recette (#308).
nonisolated enum RecipeAlertState: Sendable {
  /// Alarme du système, ou autorisation pas encore demandée.
  case alarm
  /// Notification : iOS 18, qui n'a pas d'alarme.
  case notification
  /// Alarmes refusées : une notification, muette en mode silencieux.
  case alarmsRefused
  /// Ni alarme ni notification.
  case off
}

/// Alarme à confier au système.
nonisolated struct RecipeAlarm: Sendable {
  let timer: RecipeStepTimer
  let destination: RecipeDestination
  let sound: RecipeAlarmSound
  /// Aperçus des notifications sur « Jamais » : ni plat ni étape, dans l'alarme comme dans le décompte.
  var hidesRecipe = false

  /// Ce que l'alarme posée montre et joue : si cela change (révision de la recette, sonnerie, aperçus), elle est posée de
  /// nouveau.
  var signature: String { "\(sound.rawValue) \(destination.json)\(hidesRecipe ? " masqué" : "")" }

  /// Seul « Jamais » est un choix de ne rien montrer. « Si déverrouillé », réglage par défaut de beaucoup d'iPhone, garde
  /// le plat et l'étape : l'alarme ne sait pas les montrer au déverrouillage.
  static func hidesRecipe(for previews: UNShowPreviewsSetting) -> Bool { previews == .never }

  /// L'alarme n'affiche qu'un titre : la recette et l'étape.
  var title: String {
    if hidesRecipe { return "Minuteur terminé" }
    guard let index = destination.stepIndex else { return timer.title }
    return "\(timer.title) · étape \(index + 1)"
  }

  /// Titre du décompte, minuteur en cours.
  var countdownTitle: String { hidesRecipe ? "Minuteur de recette" : title }
  var countdownRecipe: String { hidesRecipe ? "Minuteur de recette" : timer.title }
  var countdownStep: Int? { hidesRecipe ? nil : destination.stepIndex.map { $0 + 1 } }
}

nonisolated enum RecipeAlarmAuthorization: Sendable { case notDetermined, denied, authorized }

/// Part d'AlarmKit utile aux minuteurs, remplacée dans les tests. Les appels synchrones attendent le service du système :
/// jamais sur le fil principal (#301).
nonisolated protocol RecipeAlarmCenter: Sendable {
  func authorization() async -> RecipeAlarmAuthorization
  func requestAuthorization() async -> RecipeAlarmAuthorization
  /// `nil` : liste illisible, à ne pas confondre avec « aucune alarme ».
  func scheduledIds() async -> Set<UUID>?
  /// Réglage « Aperçus » de l'iPhone pour l'app.
  func previews() async -> UNShowPreviewsSetting
  func schedule(_ alarm: RecipeAlarm) async throws
  /// Synchrone : retire l'alarme, même en train de sonner.
  func remove(_ id: UUID)
  /// Termine les décomptes affichés dont l'alarme n'existe plus.
  func endOrphanCountdowns() async
}

nonisolated extension RecipeAlarmCenter {
  /// `remove`, hors du fil principal, avant de reposer la même alarme.
  @concurrent func withdraw(_ id: UUID) async { remove(id) }
}

/// Alarmes des minuteurs (#308) : AlarmKit quand il existe et qu'il est autorisé, sinon les notifications (`fallback`).
@MainActor final class RecipeTimerAlarms: RecipeStepNotifying {
  static let shared = RecipeTimerAlarms(alarms: systemCenter, fallback: RecipeStepNotifications.shared)

  private static var systemCenter: (any RecipeAlarmCenter)? {
    #if DEBUG
      // En test, ni demande d'autorisation ni son d'AlarmKit, que l'app ne peut pas couper. Seule exception : l'essai à
      // la main qui le vise, sur un simulateur qui refuse les alarmes.
      let environment = ProcessInfo.processInfo.environment
      let isTested = TestSound.isMuted || environment["PARCOURSES_TEST_STORE"] != nil
      if isTested, environment["PARCOURSES_TEST_ALARMKIT"] != "1" { return nil }
    #endif
    if #available(iOS 26.0, *) { return SystemRecipeAlarmCenter() }
    return nil
  }

  private let alarms: (any RecipeAlarmCenter)?
  var usesSystemAlarms: Bool { alarms != nil }
  private let fallback: any RecipeStepNotifying
  private let logger = Logger(subsystem: "app.parcourses", category: "RecipeAlarm")
  /// Minuteurs en cours de pose, avec la dernière destination demandée.
  private var scheduling: [UUID: RecipeDestination] = [:]
  private var authorization: Task<Bool, Never>?
  private nonisolated static let removals = DispatchQueue(label: "app.parcourses.recipe-alarms", qos: .userInitiated)

  /// Signatures des alarmes posées, par minuteur. Sous le préfixe `menus.` : effacées avec les menus.
  private static let signaturesKey = "menus.alarmSignatures"
  private let defaults: UserDefaults

  init(
    alarms: (any RecipeAlarmCenter)?, fallback: any RecipeStepNotifying, defaults: UserDefaults = .standard
  ) {
    self.alarms = alarms
    self.fallback = fallback
    self.defaults = defaults
  }

  func alertsOff() async -> Bool { await alertState() == .off }

  func alertState() async -> RecipeAlertState {
    guard let alarms else { return await fallback.alertState() }
    switch await alarms.authorization() {
    case .authorized, .notDetermined: return .alarm
    case .denied: return await fallback.alertsOff() ? .off : .alarmsRefused
    }
  }

  func schedule(_ timer: RecipeStepTimer, destination: RecipeDestination) {
    guard let alarms else { return fallback.schedule(timer, destination: destination) }
    // Déjà en cours, pendant la demande d'autorisation par exemple : la pose suivra la dernière demande.
    guard scheduling.updateValue(destination, forKey: timer.id) == nil else { return }
    let isRunning = timer.endsAt > .now
    Task {
      defer { scheduling[timer.id] = nil }
      let isCovered = await coverWhileAsking(timer, alarms)
      guard await canAlarm(alarms) else {
        // Alarmes coupées depuis la pose : la notification la remplace, sans dépendre de ce qu'iOS en a fait.
        if signatures[timer.id.uuidString] != nil { await withdraw(timer.id, from: alarms) }
        if let destination = scheduling[timer.id] { fallback.schedule(timer, destination: destination) }
        return
      }
      // L'app peut passer en arrière-plan entre le retrait et la nouvelle pose : elle a le temps de finir.
      let background = BackgroundTime("Pose de l'alarme d'un minuteur")
      defer { background.end() }
      do {
        // Repris tant que la demande a changé pendant la pose.
        var placed: String?
        // Fini pendant la demande d'autorisation, sans alarme ni notification posée : elle sonne tout de suite.
        let ringsLate = isRunning && !isCovered && signatures[timer.id.uuidString] == nil
        while let alarm = await pending(timer, ringsLate: ringsLate && placed == nil, in: alarms),
          alarm.signature != placed
        {
          try await place(alarm, in: alarms)
          placed = alarm.signature
        }
        // Une décoche peut survenir pendant que le système enregistre l'alarme.
        guard scheduling[timer.id] != nil else { return remove([timer.id], from: alarms) }
        // Notification posée par une version antérieure, ou avant l'autorisation : l'alarme la remplace. Aucune alarme
        // posée, minuteur fini entre-temps : la notification reste la seule à le dire.
        guard placed != nil else { return }
        fallback.cancel([timer.id])
      } catch {
        logger.error("Alarme impossible, repli sur la notification : \(error.localizedDescription)")
        if let destination = scheduling[timer.id] { fallback.schedule(timer, destination: destination) }
      }
    }
  }

  /// La demande d'autorisation peut rester sans réponse jusqu'à la fin du minuteur : si les notifications sont déjà
  /// permises, l'une d'elles la signale en attendant. L'alarme la remplace une fois posée.
  private func coverWhileAsking(_ timer: RecipeStepTimer, _ alarms: any RecipeAlarmCenter) async -> Bool {
    guard await alarms.authorization() == .notDetermined, await fallback.alertsAllowed(), timer.endsAt > .now,
      let destination = scheduling[timer.id]
    else { return false }
    fallback.schedule(timer, destination: destination)
    return true
  }

  /// Aperçus relus à chaque pose : au retour dans l'app, un réglage changé repose les alarmes en cours.
  private func pending(
    _ timer: RecipeStepTimer, ringsLate: Bool, in alarms: any RecipeAlarmCenter
  ) async -> RecipeAlarm? {
    let hidesRecipe = RecipeAlarm.hidesRecipe(for: await alarms.previews())
    guard ringsLate || timer.endsAt > .now, let destination = scheduling[timer.id] else { return nil }
    return RecipeAlarm(
      timer: timer, destination: destination, sound: RecipeAlarmSettings.sound(defaults), hidesRecipe: hidesRecipe)
  }

  /// Pose l'alarme, sauf si elle l'est déjà à l'identique. Liste illisible : la signature gardée fait foi.
  private func place(_ alarm: RecipeAlarm, in alarms: any RecipeAlarmCenter) async throws {
    let id = alarm.timer.id
    let known = signatures[id.uuidString]
    if await alarms.scheduledIds()?.contains(id) ?? (known != nil) {
      if known == alarm.signature { return }
      await withdraw(id, from: alarms)
      guard scheduling[id] != nil else { return }
    }
    try await alarms.schedule(alarm)
    // Annulée pendant la pose, à la déconnexion par exemple : rien n'est gardé d'elle.
    if scheduling[id] != nil { signatures[id.uuidString] = alarm.signature }
  }

  /// Retire l'alarme et sa signature : si la pose suivante échoue, rien ne la fait croire encore là.
  private func withdraw(_ id: UUID, from alarms: any RecipeAlarmCenter) async {
    await alarms.withdraw(id)
    signatures[id.uuidString] = nil
  }

  private var signatures: [String: String] {
    get { defaults.dictionary(forKey: Self.signaturesKey) as? [String: String] ?? [:] }
    set {
      newValue.isEmpty
        ? defaults.removeObject(forKey: Self.signaturesKey) : defaults.set(newValue, forKey: Self.signaturesKey)
    }
  }

  func cancel(_ ids: [UUID]) {
    guard !ids.isEmpty else { return }
    for id in ids { scheduling[id] = nil }
    let kept = signatures.filter { !ids.map(\.uuidString).contains($0.key) }
    if kept.count != signatures.count { signatures = kept }
    fallback.cancel(ids)
    if let alarms { remove(ids, from: alarms) }
  }

  /// Retire les alarmes absentes de `known`, puis les décomptes restés sans alarme (#412). `known` est lu après les
  /// alarmes : un minuteur lancé entre-temps y figure déjà. Liste ou coches illisibles : rien n'est retiré.
  @discardableResult func removeOrphans(keeping known: @escaping () -> Set<UUID>?) -> Task<Void, Never>? {
    guard let alarms else { return nil }
    return Task {
      guard let scheduled = await alarms.scheduledIds(), let timers = known() else { return }
      for id in scheduled.subtracting(timers) { await withdraw(id, from: alarms) }
      await alarms.endOrphanCountdowns()
    }
  }

  private func remove(_ ids: [UUID], from alarms: any RecipeAlarmCenter) {
    Self.removals.async { ids.forEach(alarms.remove) }
    // Laisse au retrait le temps de finir si l'app passe aussitôt en arrière-plan.
    ProcessInfo.processInfo.performExpiringActivity(withReason: "Retrait de l'alarme d'un minuteur") { expired in
      if !expired { Self.removals.sync {} }
    }
  }

  /// Une seule demande d'autorisation, même pour plusieurs minuteurs lancés d'affilée.
  private func canAlarm(_ alarms: any RecipeAlarmCenter) async -> Bool {
    if let authorization { return await authorization.value }
    let task = Task {
      let state = await alarms.authorization()
      return await (state == .notDetermined ? alarms.requestAuthorization() : state) == .authorized
    }
    authorization = task
    defer { authorization = nil }
    return await task.value
  }
}

/// Temps accordé par le système pour finir en arrière-plan ; rendu par `end`, ou à l'expiration.
@MainActor private final class BackgroundTime {
  private var id = UIBackgroundTaskIdentifier.invalid

  init(_ name: String) {
    id = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in
      MainActor.assumeIsolated { self?.end() }
    }
  }

  func end() {
    guard id != .invalid else { return }
    UIApplication.shared.endBackgroundTask(id)
    id = .invalid
  }
}

/// AlarmKit. Hors de l'acteur principal : ses méthodes `async` quittent le fil principal avant d'appeler le système.
@available(iOS 26.0, *)
nonisolated struct SystemRecipeAlarmCenter: RecipeAlarmCenter {
  @concurrent func authorization() async -> RecipeAlarmAuthorization {
    Self.map(AlarmManager.shared.authorizationState)
  }

  @concurrent func requestAuthorization() async -> RecipeAlarmAuthorization {
    (try? await AlarmManager.shared.requestAuthorization()).map(Self.map) ?? .denied
  }

  @concurrent func scheduledIds() async -> Set<UUID>? {
    (try? AlarmManager.shared.alarms).map { Set($0.map(\.id)) }
  }

  @concurrent func previews() async -> UNShowPreviewsSetting {
    await UNUserNotificationCenter.current().notificationSettings().showPreviewsSetting
  }

  @concurrent func schedule(_ alarm: RecipeAlarm) async throws {
    let title: LocalizedStringResource = "\(alarm.title)"
    let open = AlarmButton(text: "Ouvrir la recette", textColor: .white, systemImageName: "book")
    let alert: AlarmPresentation.Alert
    if #available(iOS 26.1, *) {
      alert = .init(title: title, secondaryButton: open, secondaryButtonBehavior: .custom)
    } else {
      alert = .init(
        title: title, stopButton: AlarmButton(text: "Arrêter", textColor: .white, systemImageName: "stop.fill"),
        secondaryButton: open, secondaryButtonBehavior: .custom)
    }
    let attributes = AlarmAttributes(
      presentation: AlarmPresentation(alert: alert, countdown: .init(title: "\(alarm.countdownTitle)")),
      metadata: RecipeAlarmMetadata(
        accountId: alarm.destination.accountId, recipe: alarm.countdownRecipe, stepNumber: alarm.countdownStep,
        startedAt: alarm.timer.endsAt.addingTimeInterval(-Double(alarm.timer.durationSeconds))),
      tintColor: Color(red: 0.725, green: 0.227, blue: 0.071))
    _ = try await AlarmManager.shared.schedule(
      id: alarm.timer.id,
      configuration: .timer(
        duration: max(1, alarm.timer.endsAt.timeIntervalSinceNow), attributes: attributes,
        stopIntent: AcknowledgeRecipeAlarmIntent(timerId: alarm.timer.id),
        secondaryIntent: OpenRecipeFromAlarmIntent(timerId: alarm.timer.id, destination: alarm.destination.json),
        sound: .named(alarm.sound.fileName)))
  }

  func remove(_ id: UUID) {
    // `stop` coupe une alarme qui sonne, `cancel` retire celle qui attend ; l'autre appel échoue sans effet.
    try? AlarmManager.shared.stop(id: id)
    try? AlarmManager.shared.cancel(id: id)
  }

  @concurrent func endOrphanCountdowns() async {
    // Activités lues avant les alarmes : un décompte posé entre les deux garde la sienne.
    let activities = Activity<AlarmAttributes<RecipeAlarmMetadata>>.activities
    guard !activities.isEmpty, let ids = await scheduledIds() else { return }
    for activity in activities where !ids.contains(activity.content.state.alarmID) {
      await activity.end(nil, dismissalPolicy: .immediate)
    }
  }

  private static func map(_ state: AlarmManager.AuthorizationState) -> RecipeAlarmAuthorization {
    switch state {
    case .notDetermined: .notDetermined
    case .authorized: .authorized
    default: .denied
    }
  }
}

/// Boutons de l'alarme et du décompte, exécutés dans l'app.
@MainActor final class RecipeAlarmActions: RecipeAlarmHandling {
  static let shared = RecipeAlarmActions()
  /// Minuteurs changés hors de l'écran : la recette ouverte relit ses coches.
  nonisolated static let timersChanged = Notification.Name("app.parcourses.recipeTimersChanged")

  private let defaults: UserDefaults
  private let notifications: any RecipeStepNotifying
  private let router: RecipeNotificationRouter
  private let widget: RecipeTimersPublisher

  init(
    defaults: UserDefaults = .standard, notifications: any RecipeStepNotifying = RecipeTimerAlarms.shared,
    router: RecipeNotificationRouter = .shared, widget: RecipeTimersPublisher = .shared
  ) {
    self.widget = widget
    self.defaults = defaults
    self.notifications = notifications
    self.router = router
  }

  func open(timerId: UUID, destination: String) async {
    acknowledge(timerId: timerId)
    if let destination = RecipeDestination(json: destination) { router.receive(destination) }
  }

  func acknowledge(timerId: UUID) {
    notifications.cancel([timerId])
    widget.markStopped(timerId)
  }

  /// Widget touché : la recette du minuteur, sans rien arrêter tant qu'il court. Fini, il est arrêté.
  func openFromWidget(_ id: UUID) async {
    guard let destination = await widget.destination(of: id) else { return }
    router.receive(destination)
    if await widget.isFinished(id) { acknowledge(timerId: id) }
  }

  func stop(timerId: UUID, accountId: UUID) async {
    RecipeProgressStore(accountId: accountId, defaults: defaults, notifications: notifications).stopTimer(timerId)
    NotificationCenter.default.post(name: Self.timersChanged, object: nil)
  }
}

nonisolated extension RecipeDestination {
  /// Même contenu que `userInfo`, en texte : un paramètre d'App Intents n'accepte pas de dictionnaire.
  var json: String {
    (try? JSONSerialization.data(withJSONObject: userInfo, options: .sortedKeys)).map {
      String(decoding: $0, as: UTF8.self)
    }
      ?? ""
  }

  init?(json: String) {
    guard let object = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { return nil }
    self.init(userInfo: object)
  }
}
