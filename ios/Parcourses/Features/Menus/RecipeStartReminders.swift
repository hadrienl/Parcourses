import Foundation
import UserNotifications

/// Notifications locales « à lancer la veille » (#225). Reprogrammées à chaque calendrier reçu qui les change, par un
/// écran ou sans écran (`RecipeStartRefresh`, #364) : les rappels devenus inutiles (`recipe-start-…`) sont retirés, puis
/// ceux de `RecipeStart.startReminders` sont posés. Sans autorisation, rien n'est programmé ; le bandeau et la puce
/// restent.
@MainActor enum RecipeStartReminders {
  /// Rappels posés, avec le compte et le fuseau pour lesquels ils valent.
  private struct Plan: Equatable {
    let accountId: UUID
    let timeZone: String
    let reminders: [RecipeStart.Reminder]
  }

  /// Rappels déjà programmés dans ce lancement, par centre : on n'y touche que s'ils changent.
  private static var scheduled: [ObjectIdentifier: Plan] = [:]
  /// Date de la lecture des menus d'où viennent les rappels posés. Sous `menus.` : effacée avec eux par la purge.
  static let readAtKey = "menus.start-reminders-read-at"
  // Une purge ou une modification attend la programmation précédente avant de modifier le centre. Une file par centre :
  // l'app n'en a qu'un, mais un test ne doit pas attendre la réponse du système à la purge d'un autre test.
  private static var updates: [ObjectIdentifier: Task<Void, Never>] = [:]

  private static func enqueue(
    on center: any RecipeReminderCenter, _ operation: @escaping @MainActor () async -> Void
  ) async {
    guard !Task.isCancelled else { return }
    let key = ObjectIdentifier(center as AnyObject)
    let previous = updates[key]
    let next = Task {
      await previous?.value
      await operation()
    }
    updates[key] = next
    // Attente rendue dès l'annulation (fin du temps accordé en arrière-plan) : la mise à jour, elle, va au bout.
    let (finished, finish) = AsyncStream.makeStream(of: Void.self)
    Task {
      await next.value
      finish.finish()
    }
    for await _ in finished {}
  }
  /// Explication déjà montrée sur cet appareil : la question n'est posée qu'une fois par installation.
  static let askedKey = "recipeStart.permissionAsked"

  /// Programme les rappels des plats de tous les calendriers. `readAt` : quand ces menus ont été demandés au serveur ;
  /// plus anciens que ceux des rappels posés (menus gardés sur l'appareil, hors ligne), ils sont ignorés. `isCurrent` est
  /// vérifié juste avant ; faux, rien ne change.
  static func schedule(
    entries: [MenuEntry], accountId: UUID, readAt: Date, now: Date = .now, timeZone: TimeZone = .current,
    defaults: UserDefaults = .standard, center: any RecipeReminderCenter = UNUserNotificationCenter.current(),
    isCurrent: @escaping @MainActor () -> Bool = { true }
  ) async {
    let stamp = RecipeStart.localStamp(now)
    let dishes = entries.map(RecipeStart.Entry.init)
    let plan = makePlan(entries, accountId: accountId, now: now, timeZone: timeZone)
    let key = ObjectIdentifier(center as AnyObject)
    await enqueue(on: center) {
      guard [.authorized, .provisional, .ephemeral].contains(await center.authorizationStatus()) else {
        scheduled[key] = nil
        return
      }
      guard isCurrent(), !isOutdated(readAt, defaults: defaults) else { return }
      guard plan != scheduled[key] else {
        defaults.set(readAt, forKey: readAtKey)
        return
      }
      let pending = await center.pendingIDs()
      let wanted = Set(plan.reminders.map(\.id)).union(dueToday(stamp, dishes))
      ReminderRemovals.remove(
        pending: pending.filter { $0.hasPrefix(RecipeStart.idPrefix) && !wanted.contains($0) }, center: center)
      // Les identifiants resservent (`recipe-start-<repas>`) : un retrait en retard emporterait le nouveau rappel.
      await ReminderRemovals.done()
      var complete = true
      for reminder in plan.reminders {
        guard let request = request(reminder, accountId: accountId) else { continue }
        do {
          try await center.add(request)
        } catch {
          complete = false
        }
      }
      scheduled[key] = complete ? plan : nil
      // Seulement une fois tout posé : interrompue, la mise à jour doit pouvoir être refaite depuis les menus gardés.
      if complete { defaults.set(readAt, forKey: readAtKey) }
    }
  }

  private static func makePlan(_ entries: [MenuEntry], accountId: UUID, now: Date, timeZone: TimeZone) -> Plan {
    Plan(
      accountId: accountId, timeZone: timeZone.identifier,
      reminders: RecipeStart.startReminders(
        now: RecipeStart.localStamp(now), entries: entries.map(RecipeStart.Entry.init)))
  }

  /// Menus relus par un écran, identiques à ceux qu'il montrait : rien ne le redessine. Les rappels sont reposés si une
  /// relecture sans écran les avait remplacés entre-temps (comme `remindersInPlace` sur Android).
  static func restore(
    entries: [MenuEntry], accountId: UUID, readAt: Date, now: Date = .now, timeZone: TimeZone = .current,
    defaults: UserDefaults = .standard, center: any RecipeReminderCenter = UNUserNotificationCenter.current(),
    isCurrent: @escaping @MainActor () -> Bool = { true }
  ) async {
    guard let current = scheduled[ObjectIdentifier(center as AnyObject)],
      current != makePlan(entries, accountId: accountId, now: now, timeZone: timeZone)
    else { return }
    await schedule(
      entries: entries, accountId: accountId, readAt: readAt, now: now, timeZone: timeZone, defaults: defaults,
      center: center, isCurrent: isCurrent)
  }

  /// Contenu et déclencheur d'un rappel ; l'appui ouvre la recette (#364). `nil` si sa date est illisible.
  static func request(_ reminder: RecipeStart.Reminder, accountId: UUID) -> UNNotificationRequest? {
    guard let components = components(reminder.fireAt) else { return nil }
    let content = UNMutableNotificationContent()
    content.title = reminder.title
    content.body = reminder.notice.body
    content.sound = TestSound.isMuted ? nil : .default
    content.threadIdentifier = "recipe-start"
    if let entryId = UUID(uuidString: reminder.notice.entryId) {
      content.userInfo =
        RecipeDestination(accountId: accountId, entryId: entryId, source: RecipeDestination.startReminder).userInfo
    }
    return UNNotificationRequest(
      identifier: reminder.id, content: content,
      trigger: UNCalendarNotificationTrigger(dateMatching: components, repeats: false))
  }

  /// Des menus plus récents ont déjà servi. Une date à venir (horloge reculée depuis) ne compte pas.
  private static func isOutdated(_ readAt: Date, defaults: UserDefaults) -> Bool {
    guard let last = defaults.object(forKey: readAtKey) as? Date, last <= .now else { return false }
    return readAt < last
  }

  /// Rappels de ce soir dont l'heure est passée : peut-être en train de s'afficher, ils ne sont plus à programmer mais pas
  /// à retirer non plus.
  private static func dueToday(_ stamp: String, _ entries: [RecipeStart.Entry]) -> Set<String> {
    guard stamp.suffix(5) >= "\(RecipeStart.reminderHour):00" else { return [] }
    return Set(
      RecipeStart.startsToday(today: String(stamp.prefix(10)), entries: entries).map {
        RecipeStart.idPrefix + $0.entryId
      })
  }

  /// App ouverte à l'heure du rappel : menus relus avant de le montrer. Faux si le plat n'est plus à lancer aujourd'hui, ou
  /// si le compte a été quitté. Sans réponse du serveur, le rappel vaut tel qu'il a été programmé. App fermée, iOS
  /// l'affiche sans lancer aucun code.
  static func isStillDue(
    _ destination: RecipeDestination?, menus: RecipeStartMenus?, now: Date = .now,
    within limit: Duration = RecipeNotificationRouter.readLimit
  ) async -> Bool {
    // Rappel d'une version antérieure, ou build sans serveur : rien à vérifier.
    guard let destination, let menus else { return true }
    switch await menus.read(within: limit, marker: menus.marker()) {
    case .fresh(let accountId, let entries, _):
      let dishes = entries.filter { $0.id == destination.entryId }.map(RecipeStart.Entry.init)
      return accountId == destination.accountId
        && !RecipeStart.startsToday(today: RecipeStart.localDay(now), entries: dishes).isEmpty
    case .noAnswer: return true
    case .closed: return false
    }
  }

  /// Déconnexion ou suppression du compte : plus aucun rappel, ni en attente ni affiché. Rend la main une fois les
  /// retraits terminés.
  static func cancelAll(
    defaults: UserDefaults = .standard, center: any RecipeReminderCenter = UNUserNotificationCenter.current()
  ) async {
    await enqueue(on: center) {
      scheduled[ObjectIdentifier(center as AnyObject)] = nil
      defaults.removeObject(forKey: readAtKey)
      let pending = await center.pendingIDs()
      ReminderRemovals.remove(pending: pending.filter { $0.hasPrefix(RecipeStart.idPrefix) }, center: center)
      let delivered = await center.deliveredIDs()
      ReminderRemovals.remove(delivered: delivered.filter { $0.hasPrefix(RecipeStart.idPrefix) }, center: center)
      await ReminderRemovals.done()
    }
  }

  /// L'explication est à montrer : un plat à lancer d'avance est à venir, la question n'a jamais été posée et le
  /// système ne l'a pas encore tranchée.
  static func shouldAsk(
    entries: [MenuEntry], now: Date = .now, defaults: UserDefaults = .standard,
    center: UNUserNotificationCenter = .current()
  ) async -> Bool {
    guard !defaults.bool(forKey: askedKey) else { return false }
    let pending = RecipeStart.startReminders(
      now: RecipeStart.localStamp(now), entries: entries.map(RecipeStart.Entry.init))
    guard !pending.isEmpty else { return false }
    return await center.notificationSettings().authorizationStatus == .notDetermined
  }

  /// Réponse à l'explication : « Autoriser » ouvre la demande du système.
  static func answer(
    allow: Bool, defaults: UserDefaults = .standard, center: UNUserNotificationCenter = .current()
  ) async {
    defaults.set(true, forKey: askedKey)
    if allow { _ = try? await center.requestAuthorization(options: TestSound.alertOptions) }
  }

  /// `YYYY-MM-DDTHH:MM` en composantes de date locale, grégoriennes quel que soit le calendrier de l'appareil.
  nonisolated static func components(_ stamp: String) -> DateComponents? {
    let numbers = stamp.split(whereSeparator: { "-T:".contains($0) }).compactMap { Int($0) }
    guard numbers.count == 5 else { return nil }
    return DateComponents(
      calendar: Calendar(identifier: .gregorian), year: numbers[0], month: numbers[1], day: numbers[2],
      hour: numbers[3], minute: numbers[4])
  }
}
