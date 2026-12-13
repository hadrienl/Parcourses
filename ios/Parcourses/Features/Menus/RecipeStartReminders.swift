import Foundation
import UserNotifications

/// Notifications locales « à lancer la veille » (#225). Reprogrammées à chaque calendrier reçu qui les change : les
/// rappels précédents (`recipe-start-…`) sont retirés, puis ceux de `RecipeStart.startReminders` posés. Sans
/// autorisation, rien n'est programmé ; le bandeau et la puce restent.
@MainActor enum RecipeStartReminders {
  /// Rappels déjà programmés dans ce lancement : on ne touche au centre de notifications que s'ils changent.
  private static var scheduled: [RecipeStart.Reminder]?
  /// Explication déjà montrée sur cet appareil : la question n'est posée qu'une fois par installation.
  static let askedKey = "recipeStart.permissionAsked"

  /// Programme les rappels des plats de tous les calendriers.
  static func schedule(
    entries: [MenuEntry], now: Date = .now, center: UNUserNotificationCenter = .current()
  ) async {
    let reminders = RecipeStart.startReminders(
      now: RecipeStart.localStamp(now), entries: entries.map(RecipeStart.Entry.init))
    guard reminders != scheduled else { return }
    let settings = await center.notificationSettings()
    guard [.authorized, .provisional, .ephemeral].contains(settings.authorizationStatus) else { return }
    scheduled = reminders
    let pending = await center.pendingNotificationRequests().map(\.identifier)
    center.removePendingNotificationRequests(withIdentifiers: pending.filter { $0.hasPrefix(RecipeStart.idPrefix) })
    for reminder in reminders {
      let content = UNMutableNotificationContent()
      content.title = reminder.title
      content.body = reminder.notice.body
      content.sound = .default
      content.threadIdentifier = "recipe-start"
      guard let components = components(reminder.fireAt) else { continue }
      let trigger = UNCalendarNotificationTrigger(dateMatching: components, repeats: false)
      try? await center.add(UNNotificationRequest(identifier: reminder.id, content: content, trigger: trigger))
    }
  }

  /// Déconnexion ou suppression du compte : plus aucun rappel, ni en attente ni affiché.
  static func cancelAll(center: UNUserNotificationCenter = .current()) async {
    scheduled = nil
    let pending = await center.pendingNotificationRequests().map(\.identifier)
    center.removePendingNotificationRequests(withIdentifiers: pending.filter { $0.hasPrefix(RecipeStart.idPrefix) })
    let delivered = await center.deliveredNotifications().map(\.request.identifier)
    center.removeDeliveredNotifications(withIdentifiers: delivered.filter { $0.hasPrefix(RecipeStart.idPrefix) })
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

  /// Réponse à l'explication : « Autoriser » ouvre la demande du système, puis programme les rappels si elle aboutit.
  static func answer(
    allow: Bool, entries: [MenuEntry], defaults: UserDefaults = .standard,
    center: UNUserNotificationCenter = .current()
  ) async {
    defaults.set(true, forKey: askedKey)
    guard allow, (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return }
    await schedule(entries: entries, center: center)
  }

  /// `YYYY-MM-DDTHH:MM` en composantes de date locale.
  nonisolated static func components(_ stamp: String) -> DateComponents? {
    let numbers = stamp.split(whereSeparator: { "-T:".contains($0) }).compactMap { Int($0) }
    guard numbers.count == 5 else { return nil }
    return DateComponents(
      year: numbers[0], month: numbers[1], day: numbers[2], hour: numbers[3], minute: numbers[4])
  }
}
