import Foundation
import Observation
import UIKit

/// Jour en cours, observé par l'accueil et les menus (#348) : à minuit, « Aujourd'hui » et les jours passés suivent sans
/// relecture périodique. Le système prévient au changement de jour, ou au réveil de l'app s'il a eu lieu entre-temps ;
/// un changement d'heure ou de fuseau compte aussi.
@MainActor @Observable final class CurrentDay {
  static let shared = CurrentDay()

  /// Un instant du jour en cours. Ne change qu'avec le jour : rien n'est redessiné pour rien.
  private(set) var date: Date

  /// Appelé juste après le changement de jour (#285, `MonthlyThemeSettings`).
  @ObservationIgnored var onChange: (() -> Void)?
  var timeZone: TimeZone { calendar().timeZone }

  @ObservationIgnored private let now: () -> Date
  @ObservationIgnored private let calendar: () -> Calendar
  /// Jour affiché, au format des menus : il change aussi avec le fuseau.
  @ObservationIgnored private var day: String

  init(
    now: @escaping () -> Date = { .now }, calendar: @escaping () -> Calendar = { .current },
    center: NotificationCenter = .default
  ) {
    self.now = now
    self.calendar = calendar
    let date = now()
    self.date = date
    day = HomeSummary.dayString(date, calendar: calendar())
    for name in [
      Notification.Name.NSCalendarDayChanged, .NSSystemTimeZoneDidChange,
      UIApplication.significantTimeChangeNotification, UIApplication.willEnterForegroundNotification,
    ] {
      // Jamais retiré : l'instance partagée vit autant que l'app, et celles des tests se libèrent sans lui.
      center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
        MainActor.assumeIsolated { self?.refresh() }
      }
    }
  }

  private func refresh() {
    let date = now()
    let calendar = calendar()
    let day = HomeSummary.dayString(date, calendar: calendar)
    // Fuseau changé : l'instant gardé peut tomber un autre jour, alors que le jour en cours est le même.
    guard day != self.day || day != HomeSummary.dayString(self.date, calendar: calendar) else { return }
    self.day = day
    self.date = date
    onChange?()
  }
}
