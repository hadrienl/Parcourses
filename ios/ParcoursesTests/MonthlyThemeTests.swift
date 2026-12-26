import SwiftUI
import Testing
import UIKit

@testable import Parcourses

private final class MonthlyThemeBundleToken {}

/// Fichier de `shared/test-vectors/monthly-theme/`, copié dans le bundle de test.
nonisolated struct MonthlyThemeVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data
  var testDescription: String { name }

  static let all: [MonthlyThemeVectorFile] = {
    guard
      let directory = Bundle(for: MonthlyThemeBundleToken.self).url(forResource: "monthly-theme", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { MonthlyThemeVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// Couleurs et panier du mois (#285) : vecteurs communs avec Android, dessins, changement de mois et réglage.
@MainActor
@Suite(.serialized) struct MonthlyThemeTests {
  // MARK: - Vecteurs

  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try MonthlyThemeVectorFile.all.map { file in
      let object = try #require(JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(functions.sorted() == ["easter", "look", "palettes"])
  }

  @Test(arguments: MonthlyThemeVectorFile.all)
  func vectorFileMatches(_ file: MonthlyThemeVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let function = try #require(object["function"] as? String)
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    if function == "palettes" { #expect(cases.count == KitchenPalette.allCases.count) }
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      let expected = try #require(testCase["expected"])
      switch function {
      case "palettes":
        let id = try #require(input["palette"] as? String)
        let palette = try #require(KitchenPalette(rawValue: id))
        let values = try #require(expected as? [String: [String: String]])
        let colors = Self.tokens(palette.colors)
        #expect(Set(colors.keys) == Set(values.keys), "\(name)")
        for (token, color) in colors {
          let value = try #require(values[token])
          let light = try #require(value["light"])
          let dark = try #require(value["dark"])
          let wanted = [light, dark, value["light_high"] ?? light, value["dark_high"] ?? dark]
          #expect(Self.hex(color) == wanted, "\(name), \(token)")
        }
      case "easter":
        let year = try #require(input["year"] as? Int)
        let date = MonthlyLook.easter(year: year)
        #expect(String(format: "%04d-%02d-%02d", year, date.month, date.day) == expected as? String, "\(name)")
      case "look":
        let text = try #require(input["instant"] as? String)
        let instant = try Date(text, strategy: .iso8601)
        let identifier = try #require(input["time_zone"] as? String)
        let zone = try #require(TimeZone(identifier: identifier))
        let isEnabled = try #require(input["enabled"] as? Bool)
        let look = MonthlyLook.look(at: instant, timeZone: zone, isEnabled: isEnabled)
        let wanted = try #require(expected as? [String: Any])
        #expect(look.palette.rawValue == wanted["palette"] as? String, "\(name)")
        #expect(look.celebration?.rawValue == wanted["celebration"] as? String, "\(name)")
      default: Issue.record("fonction inconnue : \(function)")
      }
    }
  }

  private static func tokens(_ colors: KitchenPaletteColors) -> [String: Color] {
    [
      "canvas": colors.canvas, "card": colors.card, "band": colors.band, "divider": colors.divider,
      "photoBackdrop": colors.photoBackdrop, "accent": colors.accent, "onAccent": colors.onAccent,
      "accentContainer": colors.accentContainer, "onAccentContainer": colors.onAccentContainer,
    ]
  }

  /// Clair, sombre, clair et sombre en contraste augmenté.
  private static func hex(_ color: Color) -> [String] {
    let appearances: [(UIUserInterfaceStyle, UIAccessibilityContrast)] = [
      (.light, .normal), (.dark, .normal), (.light, .high), (.dark, .high),
    ]
    return appearances.map { style, contrast in
      let traits = UITraitCollection { traits in
        traits.userInterfaceStyle = style
        traits.accessibilityContrast = contrast
      }
      var red: CGFloat = 0
      var green: CGFloat = 0
      var blue: CGFloat = 0
      UIColor(color).resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: nil)
      let parts = [red, green, blue].map { Int(($0 * 255).rounded()) }
      return String(format: "#%02X%02X%02X", parts[0], parts[1], parts[2])
    }
  }

  // MARK: - Dessins

  /// Un nom d'image faux ne se verrait qu'à l'écran, le mois venu.
  @Test func everyBasketAndAccessoryHasItsDrawing() {
    for palette in KitchenPalette.allCases {
      for celebration in [nil] + Celebration.allCases.map(Optional.some) {
        for name in KitchenBasket.images(MonthlyLook(palette: palette, celebration: celebration)) {
          #expect(UIImage(named: name)?.size == CGSize(width: 120, height: 90), "\(name)")
        }
      }
    }
    #expect(KitchenBasket.images(.base) == ["kitchen.home"])
    #expect(
      KitchenBasket.images(MonthlyLook(palette: .july, celebration: .bastilleDay))
        == ["kitchen.basket.july", "kitchen.basket.bastille_day"])
  }

  // MARK: - App ouverte et réglage

  private final class Clock {
    var now: Date
    init(_ now: Date) { self.now = now }
  }

  private struct Fixture {
    let clock: Clock
    let center = NotificationCenter()
    let theme = MonthlyTheme()
    let defaults: UserDefaults
    let day: CurrentDay

    init(_ instant: String, suite: String = #function) throws {
      let clock = Clock(try Date(instant, strategy: .iso8601))
      self.clock = clock
      defaults = try #require(UserDefaults(suiteName: "monthly-theme.\(suite)"))
      defaults.removePersistentDomain(forName: "monthly-theme.\(suite)")
      // Calendrier du téléphone non grégorien : l'habillage suit quand même le mois grégorien.
      var calendar = Calendar(identifier: .islamicUmmAlQura)
      calendar.timeZone = try #require(TimeZone(identifier: "Europe/Paris"))
      let paris = calendar
      day = CurrentDay(now: { clock.now }, calendar: { paris }, center: center)
    }

    @MainActor func settings() -> MonthlyThemeSettings {
      MonthlyThemeSettings(day: day, theme: theme, defaults: defaults)
    }
  }

  /// Hors de l'app lancée à la main, rien ne suit la date : ni les autres tests, ni les captures, ni l'extension.
  @Test func testsKeepTheBaseTheme() {
    #expect(MonthlyTheme.shared.look == .base)
  }

  /// 31 janvier, 23 h 59, puis 1er février : la palette change et les vues sont prévenues, l'app restant ouverte.
  @Test func midnightChangesTheMonthWhileTheAppIsOpen() async throws {
    let fixture = try Fixture("2027-01-31T22:59:30Z")
    let settings = fixture.settings()
    #expect(settings.isEnabled)
    #expect(fixture.theme.look == MonthlyLook(palette: .january, celebration: nil))
    var isNotified = false
    withObservationTracking {
      _ = fixture.theme.colors
    } onChange: {
      MainActor.assumeIsolated { isNotified = true }
    }
    fixture.clock.now = try Date("2027-01-31T23:00:00Z", strategy: .iso8601)
    fixture.center.post(name: .NSCalendarDayChanged, object: nil)
    try await Task.sleep(for: .milliseconds(50))
    #expect(isNotified)
    #expect(fixture.theme.look == MonthlyLook(palette: .february, celebration: nil))
    withExtendedLifetime(settings) {}
  }

  /// Retour dans l'app après plusieurs jours : palette et accessoire suivent.
  @Test func returningToTheAppFollowsTheMonth() async throws {
    let fixture = try Fixture("2027-10-20T10:00:00Z")
    let settings = fixture.settings()
    #expect(fixture.theme.look == MonthlyLook(palette: .october, celebration: nil))
    fixture.clock.now = try Date("2027-10-31T10:00:00Z", strategy: .iso8601)
    fixture.center.post(name: UIApplication.willEnterForegroundNotification, object: nil)
    try await Task.sleep(for: .milliseconds(50))
    #expect(fixture.theme.look == MonthlyLook(palette: .october, celebration: .halloween))
    withExtendedLifetime(settings) {}
  }

  /// Éteint : thème et panier d'origine tout de suite, même le mois suivant, et encore après une relance.
  @Test func theSettingIsImmediateAndRemembered() async throws {
    let fixture = try Fixture("2027-07-31T10:00:00Z")
    let settings = fixture.settings()
    #expect(fixture.theme.look.palette == .july)
    settings.isEnabled = false
    #expect(fixture.theme.look == .base)
    fixture.clock.now = try Date("2027-08-01T10:00:00Z", strategy: .iso8601)
    fixture.center.post(name: .NSCalendarDayChanged, object: nil)
    try await Task.sleep(for: .milliseconds(50))
    #expect(fixture.theme.look == .base)
    withExtendedLifetime(settings) {}

    let relaunched = fixture.settings()
    #expect(!relaunched.isEnabled)
    #expect(fixture.theme.look == .base)
    relaunched.isEnabled = true
    #expect(fixture.theme.look.palette == .august)
  }

  /// Réglage de l'appareil : la déconnexion, qui efface les données du compte, le garde.
  @Test func signingOutKeepsTheSetting() throws {
    let fixture = try Fixture("2027-07-20T10:00:00Z")
    fixture.settings().isEnabled = false
    try LocalDataPurge(
      container: PersistenceStack.makeContainer(storage: .inMemory), keychain: MemorySecureStore(),
      defaults: fixture.defaults, urlCache: URLCache(memoryCapacity: 1 << 20, diskCapacity: 0)
    ).run()
    #expect(!fixture.settings().isEnabled)
    #expect(fixture.theme.look == .base)
  }
}
