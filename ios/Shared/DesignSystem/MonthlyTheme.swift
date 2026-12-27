import Foundation
import Observation

/// Accessoire posé sur le panier autour d'une fête (#285). Noël fait partie du panier de décembre.
nonisolated enum Celebration: String, CaseIterable, Sendable {
  case epiphany
  case valentine
  case easter
  case bastilleDay = "bastille_day"
  case halloween
}

/// Habillage d'un jour (#285) : palette et panier du mois, qui portent le même nom, et accessoire de fête. Mêmes règles
/// qu'Android, vérifiées par `shared/test-vectors/monthly-theme/`.
nonisolated struct MonthlyLook: Equatable, Sendable {
  var palette: KitchenPalette
  var celebration: Celebration?

  /// Couleurs et panier d'origine : réglage éteint, widgets, tests.
  static let base = MonthlyLook(palette: .base, celebration: nil)

  /// Mois grégorien de `date` dans `timeZone`, quel que soit le calendrier du téléphone.
  static func look(at date: Date, timeZone: TimeZone, isEnabled: Bool = true) -> MonthlyLook {
    guard isEnabled else { return .base }
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = timeZone
    let day = calendar.dateComponents([.year, .month, .day], from: date)
    guard let year = day.year, let month = day.month, let dayOfMonth = day.day else { return .base }
    return MonthlyLook(
      palette: KitchenPalette(month: month), celebration: celebration(year: year, month: month, day: dayOfMonth))
  }

  private static func celebration(year: Int, month: Int, day: Int) -> Celebration? {
    switch (month, day) {
    case (1, 1...8): return .epiphany
    case (2, 7...14): return .valentine
    case (7, 7...14): return .bastilleDay
    case (10, 24...31): return .halloween
    case (3...4, _):
      // Jours comptés depuis le 1er mars : la semaine de Pâques peut enjamber les deux mois.
      let easterDate = easter(year: year)
      let sunday = marchDay(month: easterDate.month, day: easterDate.day)
      return (sunday - 7...sunday + 1).contains(marchDay(month: month, day: day)) ? .easter : nil
    default: return nil
    }
  }

  private static func marchDay(month: Int, day: Int) -> Int { month == 3 ? day : day + 31 }

  /// Dimanche de Pâques grégorien (algorithme de Meeus) : en mars ou en avril.
  static func easter(year: Int) -> (month: Int, day: Int) {
    let a = year % 19
    let (b, c) = year.quotientAndRemainder(dividingBy: 100)
    let (d, e) = b.quotientAndRemainder(dividingBy: 4)
    let g = (b - (b + 8) / 25 + 1) / 3
    let h = (19 * a + b - d - g + 15) % 30
    let (i, k) = c.quotientAndRemainder(dividingBy: 4)
    let l = (32 + 2 * e + 2 * i - h - k) % 7
    let m = (a + 11 * h + 22 * l) / 451
    let n = h + l - 7 * m + 114
    return (n / 31, n % 31 + 1)
  }
}

/// Habillage en cours, lu par les jetons de `Kitchen` : SwiftUI redessine les vues qui s'en servent quand il change.
/// Seule l'app le fait suivre le mois (`MonthlyThemeSettings`) ; l'extension garde celui d'origine.
@MainActor @Observable final class MonthlyTheme {
  static let shared = MonthlyTheme()

  var look = MonthlyLook.base

  var colors: KitchenPaletteColors { look.palette.colors }
}
