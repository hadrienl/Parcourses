import Foundation
import SwiftData
import SwiftUI
import Testing
import UIKit

@testable import Parcourses

/// Accueil (#202, lot 2) : salutation, date, plat du soir, semaine, courses en cours.
@MainActor
struct HomeSummaryTests {
  /// Paris, pour des jours indépendants du fuseau de la machine de test.
  private static let calendar: Calendar = {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Europe/Paris") ?? .current
    return calendar
  }()

  /// Mercredi 9 décembre 2026, 19 h, heure de Paris.
  private static let wednesday: Date = {
    calendar.date(from: DateComponents(year: 2026, month: 12, day: 9, hour: 19)) ?? .now
  }()

  private static let calendarId = UUID()

  private static func entry(_ name: String, day: String, position: Int = 0, calendar: UUID = calendarId) -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: calendar, date: day, position: position, servings: 2,
      recipe: MenuRecipe(name: name, recipeIngredient: [], recipeInstructions: []), ready: false,
      shoppingOutdated: false)
  }

  @Test func greetingFollowsTheHour() {
    #expect(HomeSummary.greeting(hour: 4) == "Bonsoir")
    #expect(HomeSummary.greeting(hour: 5) == "Bonjour")
    #expect(HomeSummary.greeting(hour: 17) == "Bonjour")
    #expect(HomeSummary.greeting(hour: 18) == "Bonsoir")
    #expect(HomeSummary.greeting(hour: 23) == "Bonsoir")
  }

  @Test func dateTitleIsCapitalizedFrench() {
    #expect(HomeSummary.dateTitle(Self.wednesday, calendar: Self.calendar) == "Mercredi 9 décembre")
    #expect(HomeSummary.dayString(Self.wednesday, calendar: Self.calendar) == "2026-12-09")
  }

  /// Plats du jour du calendrier choisi seulement, dans l'ordre du calendrier.
  @Test func tonightKeepsTheSelectedCalendarAndOrder() {
    let snapshot = MenuSnapshot(entries: [
      Self.entry("Dessert", day: "2026-12-09", position: 1),
      Self.entry("Curry", day: "2026-12-09", position: 0),
      Self.entry("Demain", day: "2026-12-10"),
      Self.entry("Autre calendrier", day: "2026-12-09", calendar: UUID()),
    ])
    let tonight = HomeSummary.tonight(in: snapshot, calendarId: Self.calendarId, day: "2026-12-09")
    #expect(tonight.map(\.recipe.name) == ["Curry", "Dessert"])
    #expect(HomeSummary.tonight(in: snapshot, calendarId: nil, day: "2026-12-09").isEmpty)
  }

  /// Semaine du lundi au dimanche, aujourd'hui marqué, jours passés, plats par jour.
  @Test func weekRunsFromMondayToSunday() {
    let snapshot = MenuSnapshot(entries: [
      Self.entry("Velouté", day: "2026-12-07"), Self.entry("Curry", day: "2026-12-09"),
      Self.entry("Quiche", day: "2026-12-13"),
    ])
    let week = HomeSummary.week(
      containing: Self.wednesday, snapshot: snapshot, calendarId: Self.calendarId, calendar: Self.calendar)
    #expect(week.map(\.id) == (7...13).map { "2026-12-\(String(format: "%02d", $0))" })
    #expect(week.map(\.letter) == ["L", "M", "M", "J", "V", "S", "D"])
    #expect(week.map(\.number) == Array(7...13))
    #expect(week.map(\.isToday) == [false, false, true, false, false, false, false])
    #expect(week.map(\.isPast) == [true, true, false, false, false, false, false])
    #expect(week.map(\.dishes) == [["Velouté"], [], ["Curry"], [], [], [], ["Quiche"]])
    #expect(week[2].fullName == "mercredi 9 décembre")
  }

  /// Dimanche : la semaine est celle qui se termine ce jour-là, pas la suivante.
  @Test func sundayBelongsToTheWeekThatEnds() {
    let sunday = Self.calendar.date(byAdding: .day, value: 4, to: Self.wednesday) ?? .now
    let week = HomeSummary.week(
      containing: sunday, snapshot: MenuSnapshot(), calendarId: nil, calendar: Self.calendar)
    #expect(week.first?.id == "2026-12-07")
    #expect(week.last?.isToday == true)
  }

  /// Courses en cours : une liste entamée d'abord, puis la plus récemment active ; une liste finie ou vide jamais.
  @Test func currentShoppingPrefersStartedThenRecentLists() {
    let old = Date(timeIntervalSince1970: 1_000)
    let recent = Date(timeIntervalSince1970: 2_000)
    let done = ListSummary(id: UUID(), name: "Finie", remaining: 0, total: 4, lastActivity: recent)
    let empty = ListSummary(id: UUID(), name: "Vide", remaining: 0, total: 0, lastActivity: recent)
    let fresh = ListSummary(id: UUID(), name: "Neuve", remaining: 3, total: 3, lastActivity: recent)
    let started = ListSummary(id: UUID(), name: "Entamée", remaining: 2, total: 3, lastActivity: old)
    #expect(HomeSummary.currentShopping([done, empty, fresh, started])?.name == "Entamée")
    #expect(HomeSummary.currentShopping([done, empty, fresh])?.name == "Neuve")
    #expect(HomeSummary.currentShopping([done, empty]) == nil)
    let older = ListSummary(id: UUID(), name: "Ancienne", remaining: 1, total: 1, lastActivity: old)
    #expect(HomeSummary.currentShopping([older, fresh])?.name == "Neuve")
  }

  /// Le résumé d'une liste porte les prochains articles à prendre, dans l'ordre, et la dernière activité.
  @Test func listSummaryCarriesUpcomingItems() throws {
    let container = try PersistenceStack.makeContainer(storage: .inMemory)
    let environment = try AppEnvironment(container: container)
    let repository = SwiftDataListRepository(context: container.mainContext)
    let start = Date(timeIntervalSince1970: 1_800_000_000)
    let list = try repository.createList(name: "Semaine", at: start)
    var ids: [UUID] = []
    for (offset, label) in ["lait", "pain", "œufs", "riz", "thé"].enumerated() {
      let item = try repository.addItem(
        listId: list.id, label: label, normalizedName: label, quantity: nil, productId: nil, categoryId: "other",
        at: start.addingTimeInterval(Double(offset)))
      ids.append(item.id)
    }
    let checkedAt = start.addingTimeInterval(60)
    try repository.setChecked(itemId: ids[1], checkedAt: checkedAt, at: checkedAt)
    let model = environment.makeListsModel()
    model.load()
    let summary = try #require(model.lists.first)
    #expect(summary.upcoming == ["lait", "œufs", "riz"])
    #expect(summary.checked == 1)
    #expect(summary.lastActivity == checkedAt)
  }

  /// #221 : la racine redemande le modèle Menus à chaque rendu. Le même modèle revient, avec l'instantané déjà chargé
  /// par l'accueil ; un modèle neuf, vide, effaçait les plats au lancement.
  @Test func menusModelSurvivesRootRerender() throws {
    let container = try PersistenceStack.makeContainer(storage: .inMemory)
    let environment = try AppEnvironment(container: container)
    let loaded = environment.makeMenusModel()
    loaded.snapshot.calendars = [MenuCalendar(id: UUID(), name: "Maison", role: "owner", suggestedStart: nil)]
    let rerendered = environment.makeMenusModel()
    #expect(rerendered === loaded)
    #expect(rerendered.snapshot.calendars.map(\.name) == ["Maison"])
  }
}

/// Contrastes des jetons `kitchen.color.marche` (WCAG 2.2) : texte ≥ 4,5:1 (≥ 7:1 en Contraste augmenté), contours
/// ≥ 3:1, filets ≥ 3:1 en Contraste augmenté, en clair et en sombre, pour le thème de base et les douze mois (#285).
struct KitchenContrastTests {
  private static let appearances: [(UIUserInterfaceStyle, UIAccessibilityContrast)] = [
    (.light, .normal), (.dark, .normal), (.light, .high), (.dark, .high),
  ]

  /// Textes posés sur un fond : (nom, texte, fond). `month` : couleurs du mois (#285) ; le reste ne change pas.
  private static func textPairs(_ month: KitchenPaletteColors) -> [(String, Color, Color)] {
    [
      ("ink/canvas", Kitchen.ink, month.canvas), ("ink/card", Kitchen.ink, month.card),
      ("inkMuted/canvas", Kitchen.inkMuted, month.canvas), ("inkMuted/card", Kitchen.inkMuted, month.card),
      ("inkMuted/band", Kitchen.inkMuted, month.band), ("ink/band", Kitchen.ink, month.band),
      ("accent/canvas", month.accent, month.canvas), ("canvas/ink", month.canvas, Kitchen.ink),
      ("accent/card", month.accent, month.card), ("onAccent/accent", month.onAccent, month.accent),
      ("herb/card", Kitchen.herb, month.card), ("onHerb/herb", Kitchen.onHerb, Kitchen.herb),
      ("onAccentContainer/accentContainer", month.onAccentContainer, month.accentContainer),
      ("onHerbContainer/herbContainer", Kitchen.onHerbContainer, Kitchen.herbContainer),
      ("onSaffronContainer/saffronContainer", Kitchen.onSaffronContainer, Kitchen.saffronContainer),
    ]
  }

  @Test(arguments: KitchenPalette.allCases, 0..<4) func textTokensAreReadable(palette: KitchenPalette, appearance: Int)
  {
    let traits = Self.traits(appearance)
    let minimum = Self.appearances[appearance].1 == .high ? 7.0 : 4.5
    for (name, text, background) in Self.textPairs(palette.colors) {
      let ratio = Self.contrast(Self.resolve(text, traits), Self.resolve(background, traits))
      #expect(ratio >= minimum, "\(palette), \(name) : \(ratio)")
    }
  }

  /// Accent sur un bandeau, et rouge « supprimer », le même toute l'année, sur les fonds du mois : 4,5:1.
  @Test(arguments: KitchenPalette.allCases, 0..<4)
  func accentOnBandAndDestructiveAreReadable(palette: KitchenPalette, appearance: Int) {
    let traits = Self.traits(appearance)
    let month = palette.colors
    let red = ListSurfaceTheme.market.destructive
    for (name, text, background) in [
      ("accent/band", month.accent, month.band), ("destructive/canvas", red, month.canvas),
      ("destructive/card", red, month.card),
    ] {
      let ratio = Self.contrast(Self.resolve(text, traits), Self.resolve(background, traits))
      #expect(ratio >= 4.5, "\(palette), \(name) : \(ratio)")
    }
  }

  /// Quantité d'un article tout juste ajouté, sur l'accent léger de `ShoppingView.highlight` : 4,5:1, le couple le plus
  /// serré des douze mois (#285).
  @Test(arguments: KitchenPalette.allCases, 0..<4)
  func justAddedItemIsReadable(palette: KitchenPalette, appearance: Int) {
    let traits = Self.traits(appearance)
    let share = Self.appearances[appearance].1 == .high ? 0.3 : 0.15
    let background = Self.mix(
      Self.resolve(palette.colors.accent, traits), share, over: Self.resolve(palette.colors.canvas, traits))
    let ratio = Self.contrast(Self.resolve(Kitchen.inkMuted, traits), background)
    #expect(ratio >= 4.5, "\(palette), inkMuted sur un article ajouté : \(ratio)")
  }

  private static func mix(_ top: UIColor, _ share: CGFloat, over bottom: UIColor) -> UIColor {
    let mixed = zip(components(top), components(bottom)).map { $0 * share + $1 * (1 - share) }
    return UIColor(red: mixed[0], green: mixed[1], blue: mixed[2], alpha: 1)
  }

  private static func components(_ color: UIColor) -> [CGFloat] {
    var (red, green, blue): (CGFloat, CGFloat, CGFloat) = (0, 0, 0)
    color.getRed(&red, green: &green, blue: &blue, alpha: nil)
    return [red, green, blue]
  }

  /// Légende de l'en-tête de recette (#202, lot 3) : sur `photoBackdrop` en clair, sur `band` en sombre.
  @Test(arguments: KitchenPalette.allCases, 0..<4)
  func recipeHeaderCaptionIsReadable(palette: KitchenPalette, appearance: Int) {
    let traits = Self.traits(appearance)
    let minimum = Self.appearances[appearance].1 == .high ? 7.0 : 4.5
    let background = traits.userInterfaceStyle == .dark ? palette.colors.band : palette.colors.photoBackdrop
    let ratio = Self.contrast(Self.resolve(Kitchen.inkMuted, traits), Self.resolve(background, traits))
    #expect(ratio >= minimum, "\(palette), inkMuted sous la vignette : \(ratio)")
  }

  /// Contours : flèches de semaine et « Soirée libre » (canvas), cartes (card), jour d'aujourd'hui vide de la bande
  /// de la semaine (pointillé `onAccent` sur `accent`, #202 lot 3), coches et fil (`herb`).
  @Test(arguments: KitchenPalette.allCases, 0..<4) func outlinesAreVisible(palette: KitchenPalette, appearance: Int) {
    let traits = Self.traits(appearance)
    let month = palette.colors
    let today = Self.contrast(Self.resolve(month.onAccent, traits), Self.resolve(month.accent, traits))
    #expect(today >= 3, "\(palette), onAccent/accent : \(today)")
    for background in [month.canvas, month.card] {
      for (name, color) in [("outline", Kitchen.outline), ("herb", Kitchen.herb)] {
        let ratio = Self.contrast(Self.resolve(color, traits), Self.resolve(background, traits))
        #expect(ratio >= 3, "\(palette), \(name) : \(ratio)")
      }
    }
  }

  @Test(arguments: KitchenPalette.allCases) func dividersAreVisibleWithIncreasedContrast(palette: KitchenPalette) {
    for appearance in [2, 3] {
      let traits = Self.traits(appearance)
      let ratio = Self.contrast(
        Self.resolve(palette.colors.divider, traits), Self.resolve(palette.colors.card, traits))
      #expect(ratio >= 3, "\(palette), divider : \(ratio)")
    }
  }

  /// Thème de base, celui des tests : valeurs claires et sombres reprises telles quelles de `design/202-tokens-proposition.json`.
  @Test func tokensMatchTheProposal() {
    #expect(Self.hex(Kitchen.canvas, Self.traits(0)) == 0xFBF3E6)
    #expect(Self.hex(Kitchen.accent, Self.traits(0)) == 0xB93A12)
    #expect(Self.hex(Kitchen.canvas, Self.traits(1)) == 0x1B1512)
    #expect(Self.hex(Kitchen.accent, Self.traits(1)) == 0xFF9468)
    #expect(Self.hex(Kitchen.photoBackdrop, Self.traits(0)) == 0xFDF4E6)
  }

  private static func traits(_ index: Int) -> UITraitCollection {
    let (style, contrast) = appearances[index]
    return UITraitCollection { traits in
      traits.userInterfaceStyle = style
      traits.accessibilityContrast = contrast
    }
  }

  private static func resolve(_ color: Color, _ traits: UITraitCollection) -> UIColor {
    UIColor(color).resolvedColor(with: traits)
  }

  private static func hex(_ color: Color, _ traits: UITraitCollection) -> Int {
    var red: CGFloat = 0
    var green: CGFloat = 0
    var blue: CGFloat = 0
    resolve(color, traits).getRed(&red, green: &green, blue: &blue, alpha: nil)
    return Int((red * 255).rounded()) << 16 | Int((green * 255).rounded()) << 8 | Int((blue * 255).rounded())
  }

  private static func luminance(_ color: UIColor) -> Double {
    var red: CGFloat = 0
    var green: CGFloat = 0
    var blue: CGFloat = 0
    color.getRed(&red, green: &green, blue: &blue, alpha: nil)
    func channel(_ value: CGFloat) -> Double {
      let v = Double(value)
      return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channel(red) + 0.7152 * channel(green) + 0.0722 * channel(blue)
  }

  private static func contrast(_ a: UIColor, _ b: UIColor) -> Double {
    let (l1, l2) = (luminance(a), luminance(b))
    return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
  }
}
