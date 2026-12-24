import Foundation
import UserNotifications

/// Notifications locales « à lancer la veille » (#225). Reprogrammées à chaque calendrier reçu qui les change : les
/// rappels devenus inutiles (`recipe-start-…`) sont retirés, puis ceux de `RecipeStart.startReminders` sont posés. Sans
/// autorisation, rien n'est programmé ; le bandeau et la puce restent.
@MainActor enum RecipeStartReminders {
  /// Rappels déjà programmés dans ce lancement : on ne touche au centre de notifications que s'ils changent.
  private static var scheduled: [RecipeStart.Reminder]?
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
    await next.value
  }
  /// Explication déjà montrée sur cet appareil : la question n'est posée qu'une fois par installation.
  static let askedKey = "recipeStart.permissionAsked"

  /// Programme les rappels des plats de tous les calendriers.
  static func schedule(
    entries: [MenuEntry], now: Date = .now,
    center: any RecipeReminderCenter = UNUserNotificationCenter.current()
  ) async {
    let reminders = RecipeStart.startReminders(
      now: RecipeStart.localStamp(now), entries: entries.map(RecipeStart.Entry.init))
    await enqueue(on: center) {
      guard [.authorized, .provisional, .ephemeral].contains(await center.authorizationStatus()) else {
        scheduled = nil
        return
      }
      guard reminders != scheduled else { return }
      let pending = await center.pendingIDs()
      let wanted = Set(reminders.map(\.id))
      ReminderRemovals.remove(
        pending: pending.filter { $0.hasPrefix(RecipeStart.idPrefix) && !wanted.contains($0) }, center: center)
      // Les identifiants resservent (`recipe-start-<repas>`) : un retrait en retard emporterait le nouveau rappel.
      await ReminderRemovals.done()
      var complete = true
      for reminder in reminders {
        let content = UNMutableNotificationContent()
        content.title = reminder.title
        content.body = reminder.notice.body
        content.sound = TestSound.isMuted ? nil : .default
        content.threadIdentifier = "recipe-start"
        guard let components = components(reminder.fireAt) else { continue }
        let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
        do {
          try await center.add(UNNotificationRequest(identifier: reminder.id, content: content, trigger: trigger))
        } catch {
          complete = false
        }
      }
      scheduled = complete ? reminders : nil
    }
  }

  /// Déconnexion ou suppression du compte : plus aucun rappel, ni en attente ni affiché. Rend la main une fois les
  /// retraits terminés.
  static func cancelAll(center: any RecipeReminderCenter = UNUserNotificationCenter.current()) async {
    await enqueue(on: center) {
      scheduled = nil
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
