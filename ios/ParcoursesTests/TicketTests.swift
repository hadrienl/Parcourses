import Domain
import Foundation
import SwiftUI
import Testing
import UIKit

@testable import Parcourses

/// Habillage B3 « Ticket filé » (lot 9.11) : lignes du ticket, rayons, jetons de couleur. Le fil : `ThreadTrackTests`.
struct TicketThreadTests {
  @Test func counterHasTwoDigits() {
    #expect(ShoppingView.counter(0) == "00")
    #expect(ShoppingView.counter(5) == "05")
    #expect(ShoppingView.counter(12) == "12")
  }
}

struct TicketLineTests {
  private func row(_ label: String, _ aisle: String) -> ShoppingRow {
    ShoppingRow(id: UUID(), label: label, quantity: nil, isChecked: false, aisleId: aisle)
  }

  /// Ordre appris : les rayons se posent sur le trajet sans rien déplacer ; un rayon repris garde une identité
  /// distincte.
  @Test func runsFollowTheRouteWithoutMovingItems() {
    let rows = [row("lait", "dairy"), row("yaourts", "dairy"), row("pâtes", "savory-grocery"), row("beurre", "dairy")]
    let sections = ShoppingSession.runs(of: rows, titles: ["dairy": "Crèmerie"])
    #expect(sections.map(\.id) == ["dairy", "savory-grocery", "dairy#1"])
    #expect(sections.map(\.title) == ["Crèmerie", "savory-grocery", "Crèmerie"])
    #expect(sections.flatMap(\.rows) == rows)
  }

  @Test func runsOfNothingAreEmpty() {
    #expect(ShoppingSession.runs(of: [], titles: [:]).isEmpty)
  }

  @Test func linesPutEachAisleBeforeItsItems() {
    let milk = row("lait", "dairy")
    let pasta = row("pâtes", "savory-grocery")
    let sections = ShoppingSession.runs(of: [milk, pasta], titles: [:])
    #expect(
      TicketLine.lines(of: sections).map(\.id) == [
        "aisle:dairy", milk.id.uuidString, "aisle:savory-grocery", pasta.id.uuidString,
      ])
  }

  @Test func raisedSectionsAreThoseWhoseItemsOvertakeAnotherAisle() {
    let milk = row("lait", "dairy")
    let pasta = row("pâtes", "savory-grocery")
    let soap = row("savon", "hygiene")
    let after = ShoppingSession.runs(of: [milk, soap, pasta], titles: [:])
    #expect(TicketLine.raisedSections(previous: [milk.id, pasta.id, soap.id], current: after) == ["hygiene"])
  }

  /// Reprise de rayon renumérotée : [produce, dairy, produce#1], on coche le premier article ; la suite « dairy »
  /// n'a pas bougé (cas relevé sur Android, A11).
  @Test func renumberedRunRaisesNothing() {
    let tomato = row("tomates", "produce")
    let milk = row("lait", "dairy")
    let apple = row("pommes", "produce")
    let after = ShoppingSession.runs(of: [milk, apple], titles: [:])
    #expect(after.map(\.id) == ["dairy", "produce"])
    #expect(TicketLine.raisedSections(previous: [tomato.id, milk.id, apple.id], current: after).isEmpty)
  }

  /// Un article ajouté en route, ou un article retiré, ne fait rien remonter.
  @Test func additionOrRemovalRaisesNothing() {
    let milk = row("lait", "dairy")
    let pasta = row("pâtes", "savory-grocery")
    let added = row("savon", "hygiene")
    let withAddition = ShoppingSession.runs(of: [added, milk, pasta], titles: [:])
    #expect(TicketLine.raisedSections(previous: [milk.id, pasta.id], current: withAddition).isEmpty)
    let withRemoval = ShoppingSession.runs(of: [pasta], titles: [:])
    #expect(TicketLine.raisedSections(previous: [milk.id, pasta.id], current: withRemoval).isEmpty)
    let unchanged = ShoppingSession.runs(of: [milk, pasta], titles: [:])
    #expect(TicketLine.raisedSections(previous: [milk.id, pasta.id], current: unchanged).isEmpty)
  }
}

struct AisleStyleTests {
  /// Chaque rayon du dictionnaire a une famille de couleur (sauf `other`) et une icône dans le catalogue.
  @Test func everyCategoryHasAFamilyAndAnIcon() throws {
    let ids = try CategoryResources.categories().map(\.id)
    for id in ids {
      #expect(id == "other" || AisleStyle.families[id] != nil, "famille manquante : \(id)")
      #expect(AisleStyle.iconName(id) == "cat.\(id)")
      #expect(UIImage(named: AisleStyle.iconName(id)) != nil, "icône manquante : \(id)")
    }
  }

  @Test func unknownAisleFallsBackToOther() {
    #expect(AisleStyle.iconName("rayon-inconnu") == "cat.other")
  }
}

/// Contrastes des jetons (WCAG 2.2) : texte ≥ 4,5:1, traits porteurs de sens ≥ 3:1, en clair, en sombre, et en
/// Contraste augmenté (texte ≥ 7:1).
struct PaletteContrastTests {
  private static let appearances: [(UIUserInterfaceStyle, UIAccessibilityContrast)] = [
    (.light, .normal), (.dark, .normal), (.light, .high), (.dark, .high),
  ]

  @Test(arguments: 0..<4) func textTokensAreReadable(appearance: Int) {
    let traits = Self.traits(appearance)
    let high = Self.appearances[appearance].1 == .high
    let minimum = high ? 7.0 : 4.5
    let paper = Self.resolve(Palette.paper, traits)
    for (name, color) in [("ink", Palette.ink), ("inkMuted", Palette.inkMuted), ("accent", Palette.accent)] {
      let ratio = Self.contrast(Self.resolve(color, traits), paper)
      #expect(ratio >= minimum, "\(name) sur paper : \(ratio)")
    }
    let onAccent = Self.contrast(Self.resolve(Palette.onAccent, traits), Self.resolve(Palette.accent, traits))
    #expect(onAccent >= 4.5, "onAccent sur accent : \(onAccent)")
  }

  @Test(arguments: 0..<4) func aisleColorsAreVisible(appearance: Int) {
    let traits = Self.traits(appearance)
    let paper = Self.resolve(Palette.paper, traits)
    for family in AisleStyle.Family.allCases {
      let id = AisleStyle.families.first { $0.value == family }?.key ?? ""
      let ratio = Self.contrast(Self.resolve(AisleStyle.color(id), traits), paper)
      #expect(ratio >= 4.5, "\(family) sur paper : \(ratio)")
    }
  }

  /// Le libellé blanc du balayage « Pas trouvé » se lit sur sa teinte, en sombre comme en clair (#66 : 1,9:1 en
  /// sombre avec la couleur du rayon épicerie).
  @Test(arguments: 0..<4) func notFoundSwipeLabelIsReadable(appearance: Int) {
    let traits = Self.traits(appearance)
    let ratio = Self.contrast(.white, Self.resolve(Palette.notFoundSwipe, traits))
    #expect(ratio >= 4.5, "blanc sur notFoundSwipe : \(ratio)")
  }

  /// Le libellé blanc du glisser « Supprimer » de l'écran Liste (#115) se lit sur sa teinte, en sombre comme en clair.
  @Test(arguments: 0..<4) func deleteSwipeLabelIsReadable(appearance: Int) {
    let traits = Self.traits(appearance)
    let ratio = Self.contrast(.white, Self.resolve(Palette.deleteSwipe, traits))
    #expect(ratio >= 4.5, "blanc sur deleteSwipe : \(ratio)")
  }

  /// Contraste augmenté : le fil à parcourir et les anneaux des perles tiennent 3:1.
  @Test func idleThreadIsVisibleWithIncreasedContrast() {
    for appearance in [2, 3] {
      let traits = Self.traits(appearance)
      let ratio = Self.contrast(Self.resolve(Palette.threadIdle, traits), Self.resolve(Palette.paper, traits))
      #expect(ratio >= 3, "threadIdle : \(ratio)")
    }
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

/// Couleurs réellement composées dans les surfaces #213 : papier, cartes, champs, boutons et coches. Le thème
/// historique reste le défaut de l'environnement, notamment dans l'extension et les écrans hors périmètre.
struct MarketListContrastTests {
  @Test func unrelatedSurfacesKeepTheTicketByDefault() {
    #expect(EnvironmentValues().listSurfaceTheme == .ticket)
  }

  @Test(arguments: [UIUserInterfaceStyle.light, .dark], [UIAccessibilityContrast.normal, .high])
  func marketControlsAndTextAreReadable(style: UIUserInterfaceStyle, contrast: UIAccessibilityContrast) {
    let theme = ListSurfaceTheme.market
    let traits = UITraitCollection(traitsFrom: [
      UITraitCollection(userInterfaceStyle: style), UITraitCollection(accessibilityContrast: contrast),
    ])
    let textMinimum = contrast == .high ? 7.0 : 4.5
    for background in [theme.paper, theme.surface, theme.paperEdge] {
      #expect(Self.ratio(theme.ink, background, traits) >= textMinimum)
      #expect(Self.ratio(theme.inkMuted, background, traits) >= textMinimum)
    }
    #expect(Self.ratio(theme.accent, theme.paper, traits) >= textMinimum)
    #expect(Self.ratio(theme.onAccent, theme.accent, traits) >= 4.5)
    #expect(Self.ratio(theme.onCheck, theme.checkFill, traits) >= 4.5)
    #expect(Self.ratio(theme.checkFill, theme.paper, traits) >= 3)
    #expect(Self.ratio(theme.outline, theme.surface, traits) >= 3)
    // Contraste renforcé : le contour marque le segment d'accès choisi et les boutons − / + sur le rail.
    if contrast == .high {
      #expect(Self.ratio(theme.outline, theme.paper, traits) >= 3)
      #expect(Self.ratio(theme.outline, theme.paperEdge, traits) >= 3)
    }
    #expect(Self.ratio(theme.caution, theme.cautionFill, traits) >= 4.5)
    if contrast == .high { #expect(Self.ratio(theme.threadIdle, theme.paper, traits) >= 3) }
  }

  private static func ratio(_ foreground: Color, _ background: Color, _ traits: UITraitCollection) -> Double {
    func luminance(_ color: Color) -> Double {
      var red: CGFloat = 0
      var green: CGFloat = 0
      var blue: CGFloat = 0
      var alpha: CGFloat = 0
      UIColor(color).resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha)
      func linear(_ value: CGFloat) -> Double {
        let component = Double(value)
        return component <= 0.04045 ? component / 12.92 : pow((component + 0.055) / 1.055, 2.4)
      }
      return 0.2126 * linear(red) + 0.7152 * linear(green) + 0.0722 * linear(blue)
    }
    let first = luminance(foreground)
    let second = luminance(background)
    return (max(first, second) + 0.05) / (min(first, second) + 0.05)
  }
}
