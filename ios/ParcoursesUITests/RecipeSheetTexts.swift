import UIKit
import XCTest

/// Feuille de recette du mode courses en AX5, défilée jusqu'à l'ingrédient consulté (« recette-liste-ingredient-ax5 ») :
/// place de chaque texte visible, comparée à celle qu'il lui faut entier (#362).
nonisolated struct RecipeSheetTexts {
  struct Text {
    let label: String
    let frame: CGRect
  }

  /// Textes rognés, attendus mais absents, ou à l'étroit dans la barre. Vide : tous les textes visibles tiennent.
  let failures: [String]
  /// Pour le journal : hauteur sur hauteur exigée, pour chaque texte de la liste.
  let heights: [String]

  /// Textes que cette position montre toujours, sans la casse (en-tête en majuscules sur iOS 18).
  private static let required = [
    "tomates", "4 pièce(s)", "basilic", "1 pièce(s)", "poivron", "200 g", "préparation", "1. couper les tomates",
  ]
  private static let requiredInBar = ["Fermer", "Ratatouille"]

  /// Fin du libellé de l'ingrédient consulté, dont le cadre réunit le nom et la quantité, en gras.
  private static let highlighted = ", ingrédient consulté"

  /// Vignette au-dessus du nom d'un ingrédient (`PhotoMetrics.thumbnailMax`) et son écart.
  private static let photo: CGFloat = 44 + 8

  /// Marges d'une ligne de la liste, comprises dans la largeur de sa cellule.
  private static let rowMargins: CGFloat = 32

  /// Place libre à garder de part et d'autre d'un texte de la barre. Le système n'y raccourcit un texte que s'il touche
  /// son voisin ou le bord.
  private static let barGap: CGFloat = 12

  /// `list` : textes de la liste, cadres entiers, même s'ils dépassent de l'écran. `row` : largeur d'une cellule.
  init(list: [Text], row: CGFloat, bar: [Text], screen: CGRect) {
    var failures: [String] = []
    var heights: [String] = []
    if row <= Self.rowMargins { failures.append("largeur des lignes de la liste non relevée") }
    for required in Self.required where !list.contains(where: { $0.label.lowercased().contains(required) }) {
      failures.append("« \(required) » : texte attendu absent de la feuille")
    }
    for text in list {
      let needed = Self.minimumHeight(text, row: row)
      heights.append("\(text.label.prefix(24)) \(Int(text.frame.height))/\(Int(needed))")
      if text.frame.height < needed {
        failures.append("« \(text.label) » : rogné, \(text.frame.height) pt pour \(needed) pt au moins")
      }
    }
    for required in Self.requiredInBar where !bar.contains(where: { $0.label == required }) {
      failures.append("« \(required) » : texte attendu absent de la barre")
    }
    var left = screen.minX
    let sorted = bar.sorted { $0.frame.minX < $1.frame.minX }
    for (index, text) in sorted.enumerated() {
      let right = index + 1 < sorted.count ? sorted[index + 1].frame.minX : screen.maxX
      // Le système plafonne la taille des textes de la barre, sans descendre sous celle par défaut (17 pt).
      let font = UIFont.systemFont(ofSize: 17)
      let natural = (text.label as NSString).size(withAttributes: [.font: font])
      let isWhole =
        text.frame.width >= natural.width.rounded(.down) && text.frame.height >= natural.height.rounded(.down)
      if !isWhole || text.frame.minX - left < Self.barGap || right - text.frame.maxX < Self.barGap {
        failures.append("« \(text.label) » : à l'étroit dans la barre, \(text.frame)")
      }
      left = text.frame.maxX
    }
    self.failures = failures
    self.heights = heights
  }

  /// Hauteur qu'il faut au moins à ce texte en AX5. Même tolérance que `TextGrowth` : 10 %, une demi-ligne au plus.
  private static func minimumHeight(_ text: Text, row: CGFloat) -> CGFloat {
    // 1 pt de plus : les cadres sont arrondis au pixel, et un mot ne doit pas être coupé pour si peu.
    let width = max(min(text.frame.width, row - rowMargins), 1) + 1
    let height = { (label: String, style: UIFont.TextStyle, bold: Bool) in
      TextGrowth.height(label, style, bold: bold, width: width)
    }
    let needed: CGFloat
    var extra: CGFloat = 0
    let isHighlighted = text.label.hasSuffix(highlighted)
    let label = isHighlighted ? String(text.label.dropLast(highlighted.count)) : text.label
    let isStep = label.range(of: #"^\d+\. "#, options: .regularExpression) != nil
    if !isStep, let comma = label.range(of: ", ", options: .backwards) {
      // « Nom, quantité » dans un même cadre : les deux textes sont l'un sous l'autre. L'ingrédient consulté n'a pas de
      // vignette ; celle des autres compte en entier, sans quoi elle cacherait une ligne perdue.
      let name = (isHighlighted ? "▸ " : "") + String(label[..<comma.lowerBound])
      needed =
        height(name, .body, isHighlighted) + height(String(label[comma.upperBound...]), .body, isHighlighted)
      extra = isHighlighted ? 0 : photo
    } else {
      // En-tête de section : en `footnote` et en majuscules sur iOS 18.
      let isHeader = label.count > 3 && label == label.uppercased() && label != label.lowercased()
      needed = height(label, isHeader && !isStep ? .footnote : .body, false)
    }
    return (needed - min(needed * 0.1, height("A", .body, false) / 2) + extra).rounded(.down)
  }
}

extension ParcoursesUITestCase {
  /// Textes de la feuille de recette tels qu'ils sont à l'écran, sans la faire défiler.
  @MainActor
  func measureRecipeSheet(_ app: XCUIApplication) -> RecipeSheetTexts {
    let screen = app.windows.firstMatch.frame
    let texts = { (root: XCUIElementSnapshot?) in
      root.map(Self.deepestTexts)?.map { RecipeSheetTexts.Text(label: $0.label, frame: $0.frame) } ?? []
    }
    let bar = try? app.navigationBars.firstMatch.snapshot()
    let list = try? app.collectionViews["recipeDetail"].firstMatch.snapshot()
    let top = bar?.frame.maxY ?? 0
    return RecipeSheetTexts(
      // Un texte dont moins de 1 pt dépasse de la barre n'est pas visible.
      list: texts(list).filter { $0.frame.maxY > top + 1 && $0.frame.minY < screen.maxY },
      row: list.map(Self.widestCell) ?? 0, bar: texts(bar), screen: screen)
  }
}
