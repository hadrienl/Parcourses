import SwiftUI
import Testing
import UIKit

@testable import Parcourses

/// Minuit pendant que l'app est à l'écran (#348) : « Aujourd'hui » suit le changement de jour, et lui seul.
@MainActor
@Suite(.serialized) struct CurrentDayTests {
  private final class Clock {
    var now: Date
    init(_ now: Date) { self.now = now }
  }

  private static func date(_ day: String, hour: Int, minute: Int = 0) throws -> Date {
    let start = try #require(MenuWeek.date(day))
    return try #require(Calendar.current.date(bySettingHour: hour, minute: minute, second: 0, of: start))
  }

  /// Notification livrée sur la file principale : la laisser passer.
  private func post(_ name: Notification.Name, on center: NotificationCenter) async throws {
    center.post(name: name, object: nil)
    try await Task.sleep(for: .milliseconds(50))
  }

  /// Dimanche 13 décembre 2026, 23 h 59, puis lundi : les jours et la semaine changent, l'écran est prévenu une fois.
  @Test func midnightMovesTodayFromSundayToMonday() async throws {
    let clock = Clock(try Self.date("2026-12-13", hour: 23, minute: 59))
    let center = NotificationCenter()
    let model = MenusModel(gateway: nil, day: CurrentDay(now: { clock.now }, center: center))
    let sunday = MenuWeek.start(of: model.today)
    #expect(MenuWeek.title(start: sunday, today: model.today) == "Cette semaine")
    var changes = 0
    withObservationTracking {
      _ = model.today
    } onChange: {
      MainActor.assumeIsolated { changes += 1 }
    }

    // Même jour : rien n'est redessiné.
    try await post(.NSCalendarDayChanged, on: center)
    #expect(changes == 0)

    clock.now = try Self.date("2026-12-14", hour: 0)
    try await post(.NSCalendarDayChanged, on: center)
    #expect(changes == 1)
    #expect(HomeSummary.dayString(model.today) == "2026-12-14")
    #expect(MenuWeek.start(of: model.today) != sunday)
    // La semaine affichée ne change pas toute seule : elle devient la semaine dernière.
    #expect(MenuWeek.title(start: sunday, today: model.today) == "Semaine dernière")
    let days = MenuWeek.days(from: sunday, snapshot: MenuSnapshot(), calendarId: nil, today: model.today)
    #expect(days.allSatisfy { !$0.isToday })
  }

  /// Jour changé pendant que l'app était suspendue : le retour au premier plan suffit.
  @Test func returningToTheAppFollowsTheDay() async throws {
    let clock = Clock(try Self.date("2026-12-15", hour: 22))
    let center = NotificationCenter()
    let day = CurrentDay(now: { clock.now }, center: center)
    clock.now = try Self.date("2026-12-16", hour: 8)
    try await post(UIApplication.willEnterForegroundNotification, on: center)
    #expect(HomeSummary.dayString(day.date) == "2026-12-16")
  }

  /// Vers l'ouest, l'instant gardé (minuit à Paris) tombe la veille à Londres ; vers l'est, le jour avance.
  @Test func changingTimeZoneKeepsTheRightDay() async throws {
    let paris = try Self.calendar("Europe/Paris")
    let clock = Clock(try #require(paris.date(from: DateComponents(year: 2026, month: 12, day: 24))))
    let zone = Zone(paris)
    let center = NotificationCenter()
    let day = CurrentDay(now: { clock.now }, calendar: { zone.calendar }, center: center)
    clock.now += 12 * 3600
    zone.calendar = try Self.calendar("Europe/London")
    try await post(.NSSystemTimeZoneDidChange, on: center)
    #expect(HomeSummary.dayString(day.date, calendar: zone.calendar) == "2026-12-24")

    clock.now += 6 * 3600
    zone.calendar = try Self.calendar("Asia/Tokyo")
    try await post(.NSSystemTimeZoneDidChange, on: center)
    #expect(HomeSummary.dayString(day.date, calendar: zone.calendar) == "2026-12-25")
  }

  private final class Zone {
    var calendar: Calendar
    init(_ calendar: Calendar) { self.calendar = calendar }
  }

  private static func calendar(_ zone: String) throws -> Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = try #require(TimeZone(identifier: zone))
    return calendar
  }

  /// L'écran Menus affiché à minuit se redessine de lui-même, sans autre notification.
  @Test func theMenusScreenIsRedrawnAtMidnight() async throws {
    let clock = Clock(try Self.date("2026-12-15", hour: 23, minute: 59))
    let center = NotificationCenter()
    let model = MenusModel(gateway: nil, day: CurrentDay(now: { clock.now }, center: center))
    let calendar = MenuCalendar(id: UUID(), name: "Menus du foyer", role: "owner", suggestedStart: nil)
    model.snapshot = MenuSnapshot(calendars: [calendar])
    model.selected = calendar.id
    let navigation = AppNavigation()
    navigation.menusWeek = MenuWeek.start(of: clock.now)
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(
      rootView: MenusView(model: model, navigation: navigation).environment(navigation).environment(RootChrome()))
    window.makeKeyAndVisible()
    defer {
      window.isHidden = true
      window.rootViewController = nil
    }
    func image() -> Data? {
      UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
        window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
      }.pngData()
    }
    /// Écran au repos : trois images identiques de suite, 15 s au plus.
    func settledImage() async throws -> Data? {
      var last = image()
      var same = 1
      for _ in 0..<60 where same < 3 {
        try await Task.sleep(for: .milliseconds(250))
        let next = image()
        same = next == last ? same + 1 : 1
        last = next
      }
      try #require(same == 3, "écran jamais stable")
      return last
    }
    let before = try await settledImage()
    try await post(.NSCalendarDayChanged, on: center)
    #expect(try await settledImage() == before, "même jour : même écran")

    clock.now = try Self.date("2026-12-16", hour: 0)
    try await post(.NSCalendarDayChanged, on: center)
    #expect(try await settledImage() != before, "« Aujourd'hui » a changé de jour")
  }
}
