import UIKit
import XCTest

/// Feuille de recette du mode courses en AX5, défilée jusqu'à l'ingrédient consulté (« recette-liste-ingredient-ax5 ») :
/// place de chaque texte visible, comparée à celle qu'il lui faut entier (#362). Limite : un texte que son parent coupe
/// sans réduire son cadre d'accessibilité n'est pas vu.
nonisolated struct RecipeSheetTexts {
  struct Text {
    let label: String
    let frame: CGRect
    /// Largeur des lignes de texte vues sur la capture, de haut en bas : relevée quand un seul cadre
    /// réunit deux textes, et dans la barre.
    var ink: [CGFloat] = []

    /// Ingrédient consulté : nom et quantité réunis, ou le nom seul, précédé de « ▸ » (iOS 18.6, run 51867188310).
    var isHighlighted: Bool { isJoinedHighlight || label.hasPrefix("▸ ") }
    private var isJoinedHighlight: Bool { label.hasSuffix(RecipeSheetTexts.highlighted) }
    var isStep: Bool { label.range(of: #"^\d+\. "#, options: .regularExpression) != nil }

    /// « Nom, quantité » dans un même cadre : les deux textes, l'un sous l'autre à l'écran.
    var parts: [String]? {
      let text = isJoinedHighlight ? String(label.dropLast(RecipeSheetTexts.highlighted.count)) : label
      guard !isStep, let comma = text.range(of: ", ", options: .backwards) else { return nil }
      return [(isJoinedHighlight ? "▸ " : "") + String(text[..<comma.lowerBound]), String(text[comma.upperBound...])]
    }
  }

  /// Textes trop à l'étroit pour être entiers, ou attendus mais absents.
  let failures: [String]
  /// Pour le journal : place sur place exigée, pour chaque texte.
  let sizes: [String]

  /// Textes que cette position montre toujours, sans la casse (en-tête en majuscules sur iOS 18). Plusieurs libellés :
  /// l'un d'eux suffit, selon que le nom et la quantité sont réunis ou non.
  private static let required = [
    ["tomates, 4 pièce(s), ingrédient consulté", "▸ tomates"], ["4 pièce(s)"], ["basilic"], ["1 pièce(s)"], ["poivron"],
    ["200 g"], ["préparation"], ["1. couper les tomates"],
  ]
  /// Textes de la barre et largeur d'encre exigée. L'encre, et non le cadre : celui d'un bouton comprend ses marges.
  /// « Fermer », entier sur la capture d'iOS 18.6 (run 51800145095), fait 63,3 pt. Le titre est écrit par l'app (#329) :
  /// 99 à 106 pt sur iOS 18.6 (run 51867188310). Il n'est coupé qu'une fois réduit à 0,7, et « Ratatouill… » ne fait alors
  /// que 84 pt.
  private static let bar: [String: CGFloat] = ["Fermer": 62, "Ratatouille": 90]

  /// Fin du libellé de l'ingrédient consulté, dont le cadre réunit le nom et la quantité, en gras.
  private static let highlighted = ", ingrédient consulté"

  /// Ce que l'encre d'une ligne peut perdre sur sa largeur calculée : les blancs avant et après ses lettres, 5 à
  /// 8 pt sur la même capture. Les textes de cette feuille, raccourcis, perdraient au moins 13 pt.
  private static let bearings: CGFloat = 10

  /// Marges d'une ligne de la liste, comprises dans la largeur de sa cellule.
  private static let rowMargins: CGFloat = 32

  /// `list` : textes de la liste, cadres entiers, même s'ils dépassent de l'écran. `row` : largeur d'une cellule.
  init(list: [Text], row: CGFloat, bar: [Text]) {
    var failures: [String] = []
    var sizes: [String] = []
    if row <= Self.rowMargins { failures.append("largeur des lignes de la liste non relevée") }
    let labels = list.map { $0.label.lowercased() }
    for required in Self.required where !required.contains(where: { text in labels.contains { $0.contains(text) } }) {
      failures.append("« \(required[0]) » : texte attendu absent de la feuille")
    }
    for (index, text) in list.enumerated() {
      // Exposée à part, la quantité de l'ingrédient consulté suit son nom : en gras aussi, sans « ▸ » qui le dise.
      let bold = text.isHighlighted || (index > 0 && list[index - 1].label.hasPrefix("▸ "))
      let needed = Self.minimumHeight(text, bold: bold, row: row)
      sizes.append("\(text.label.prefix(24)) \(Int(text.frame.height))/\(Int(needed))")
      if text.frame.height < needed {
        failures.append("« \(text.label) » : rogné, \(text.frame.height) pt pour \(needed) pt au moins")
      } else if let parts = text.parts {
        // La hauteur et la largeur communes ne disent pas si l'un des deux textes est raccourci (« Toma… ») : la
        // capture, si. Une ligne chacun ; au-dessus, il peut y avoir la vignette.
        let widths = parts.map { TextGrowth.width($0, .body, bold: text.isHighlighted) - Self.bearings }
        let ink = text.ink.suffix(parts.count)
        sizes.append("encre \(ink.map { Int($0) })/\(widths.map { Int($0) })")
        if ink.count < widths.count || zip(ink, widths).contains(where: { $0 < $1 }) {
          failures.append("« \(text.label) » : raccourci ou illisible sur la capture, \(ink) pt pour \(widths) pt")
        }
      }
    }
    for (label, width) in Self.bar.sorted(by: { $0.key < $1.key }) {
      guard let text = bar.first(where: { $0.label == label }) else {
        failures.append("« \(label) » : texte attendu absent de la barre")
        continue
      }
      sizes.append("\(label) encre \(text.ink.map { Int($0) })/\(Int(width))")
      if text.ink.count != 1 || text.ink[0] < width {
        failures.append("« \(label) » : raccourci ou illisible dans la barre, \(text.ink) pt, cadre \(text.frame)")
      }
    }
    for text in bar where Self.bar[text.label] == nil {
      failures.append("« \(text.label) » : texte inattendu dans la barre, non mesuré")
    }
    self.failures = failures
    self.sizes = sizes
  }

  /// Hauteur qu'il faut au moins à ce texte en AX5. Même tolérance que `TextGrowth` : 10 %, une demi-ligne au plus.
  private static func minimumHeight(_ text: Text, bold: Bool, row: CGFloat) -> CGFloat {
    // 1 pt de plus : les cadres sont arrondis au pixel, et un mot ne doit pas être coupé pour si peu.
    let width = max(min(text.frame.width, row - rowMargins), 1) + 1
    // En-tête de section : en `footnote` et en majuscules sur iOS 18.
    let isHeader = !text.isStep && text.label == text.label.uppercased() && text.label != text.label.lowercased()
    let needed = (text.parts ?? [text.label])
      .map { TextGrowth.height($0, isHeader ? .footnote : .body, bold: bold, width: width) }
      .reduce(0, +)
    let line = TextGrowth.height("A", .body, width: width)
    return (needed - min(needed * 0.1, line / 2)).rounded(.down)
  }

  /// Largeur, en points, des lignes de texte de cette image, de haut en bas : bandes de plus de 10 pt de haut, séparées
  /// par un blanc. Les filets de la liste, plus fins, n'en sont pas. `scale` : pixels par point.
  static func inkLines(_ image: CGImage, scale: CGFloat) -> [CGFloat] {
    let (width, height) = (image.width, image.height)
    var bytes = [UInt8](repeating: 0, count: width * height)
    let drawn = bytes.withUnsafeMutableBytes { buffer in
      guard
        let context = CGContext(
          data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
          space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)
      else { return false }
      context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
      return true
    }
    guard drawn, scale > 0 else { return [] }
    var counts = [Int](repeating: 0, count: 256)
    for byte in bytes { counts[Int(byte)] += 1 }
    let background = counts.indices.max { counts[$0] < counts[$1] } ?? 255
    var lines: [CGFloat] = []
    var (left, right, rows) = (width, -1, 0)
    for y in 0...height {
      var (first, last) = (width, -1)
      if y < height {
        for x in 0..<width where abs(Int(bytes[y * width + x]) - background) > 60 {
          first = min(first, x)
          last = x
        }
      }
      if last >= 0 {
        (left, right, rows) = (min(left, first), max(right, last), rows + 1)
        continue
      }
      if CGFloat(rows) > 10 * scale { lines.append(CGFloat(right - left + 1) / scale) }
      (left, right, rows) = (width, -1, 0)
    }
    return lines
  }
}

extension ParcoursesUITestCase {
  /// Textes de la feuille de recette tels qu'ils sont à l'écran, sans la faire défiler.
  @MainActor
  func measureRecipeSheet(_ app: XCUIApplication) -> RecipeSheetTexts {
    let screen = app.windows.firstMatch.frame
    let shot = XCUIScreen.main.screenshot().image
    let texts = { (root: XCUIElementSnapshot?) in
      root.map(Self.deepestTexts)?.map { RecipeSheetTexts.Text(label: $0.label, frame: $0.frame) } ?? []
    }
    let bar = try? app.navigationBars["Ratatouille"].firstMatch.snapshot()
    let list = try? app.collectionViews["recipeDetail"].firstMatch.snapshot()
    let top = bar?.frame.maxY ?? 0
    // Un texte dont moins de 1 pt dépasse de la barre n'est pas visible.
    var visible = texts(list).filter { $0.frame.maxY > top + 1 && $0.frame.minY < screen.maxY }
    for index in visible.indices where visible[index].parts != nil {
      let frame = visible[index].frame
      // Coupé par un bord, il ne peut pas être lu en entier : aucune encre, donc un échec.
      guard frame.minY >= top, frame.maxY <= screen.maxY, let image = Self.crop(shot, to: frame, of: screen, inset: 0)
      else { continue }
      visible[index].ink = RecipeSheetTexts.inkLines(image, scale: CGFloat(image.width) / frame.width)
    }
    var titles = texts(bar)
    for index in titles.indices {
      let frame = titles[index].frame
      // 2 pt de plus de chaque côté : la dernière lettre touche le bord du cadre.
      guard !frame.isEmpty, let image = Self.crop(shot, to: frame, of: screen, inset: -2) else { continue }
      titles[index].ink = RecipeSheetTexts.inkLines(image, scale: CGFloat(image.width) / (frame.width + 4))
    }
    return RecipeSheetTexts(list: visible, row: list.map(Self.widestCell) ?? 0, bar: titles)
  }
}
