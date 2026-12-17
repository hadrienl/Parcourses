import UIKit
import XCTest

/// Écrans de compte dont l'audit à chaud ne peut pas mesurer tous les textes : longs, ils sortent de l'écran quand
/// l'audit agrandit le texte, et leur liste recrée les cellules.
nonisolated enum AccountTextScreen: Hashable {
  case account, aboutEmail, aboutAnonymous
}

/// Textes d'une liste parcourue en entier, à une taille de texte fixée au lancement.
nonisolated struct TextMeasures {
  struct Text {
    let label: String
    var size: CGSize
  }

  /// Par identifiant et libellé.
  var texts: [String: Text] = [:]
  /// Textes visibles avant tout défilement.
  var firstScreen: Set<String> = []
  /// Fin de la liste atteinte : sans elle, des textes n'ont pas été vus.
  var isComplete = false
}

/// Comparaison des textes d'un écran entre la taille par défaut et la plus grande.
nonisolated struct TextGrowth {
  /// Textes qui ne grandissent pas, qui tiennent moins de place qu'il n'en faut, ou qui n'ont pas pu être mesurés.
  let failures: [String]
  /// Libellés des textes mesurés que la plus grande taille pousse hors du premier écran.
  let pushedOut: Set<String>

  /// Un texte à taille fixe garde sa surface (rapport de 1). Mesuré sur iOS 27.2 de L à AX5 : 2,3 au moins, pour les
  /// en-têtes de section. La surface plutôt que la hauteur : « À propos », sur une ligne d'au moins 44 pt, ne gagne
  /// que 1,4 fois en hauteur mais 2,8 fois en largeur.
  private static let minimumGrowth: CGFloat = 1.8

  init(standard: TextMeasures, largest: TextMeasures) {
    var failures: [String] = []
    var pushedOut: Set<String> = []
    if !standard.isComplete { failures.append("liste non parcourue en entier à la taille par défaut") }
    if !largest.isComplete { failures.append("liste non parcourue en entier en AX5") }
    for key in Set(standard.texts.keys).union(largest.texts.keys).sorted() {
      guard let before = standard.texts[key], let after = largest.texts[key] else {
        failures.append("« \(key) » : mesuré à une seule des deux tailles")
        continue
      }
      let growth = after.size.width * after.size.height / (before.size.width * before.size.height)
      if growth < Self.minimumGrowth {
        failures.append("« \(after.label) » : ne grandit pas, surface × \(String(format: "%.2f", growth))")
      }
      let needed = Self.minimumHeight(after.label, width: after.size.width)
      if after.size.height < needed {
        failures.append("« \(after.label) » : rogné en AX5, \(after.size.height) pt pour \(needed) pt au moins")
      }
      if !largest.firstScreen.contains(key) { pushedOut.insert(after.label) }
    }
    // Deux textes de même libellé, l'un visible et l'autre non : on ne sait pas lequel l'audit signale.
    let visible = Set(largest.firstScreen.compactMap { largest.texts[$0]?.label })
    self.failures = failures
    self.pushedOut = pushedOut.subtracting(visible)
  }

  /// Hauteur qu'il faut au moins à ce texte en AX5, dans la plus petite police de ces écrans (`footnote`) : en dessous,
  /// il est rogné, quelle que soit sa police. Un rognage faible d'un texte plus grand peut passer : c'est l'audit du
  /// texte rogné qui le voit, sur les textes qu'il sait situer.
  private static func minimumHeight(_ text: String, width: CGFloat) -> CGFloat {
    let traits = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
    let font = UIFont.preferredFont(forTextStyle: .footnote, compatibleWith: traits)
    let bounds = (text as NSString).boundingRect(
      with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin],
      attributes: [.font: font], context: nil)
    return (bounds.height * 0.9).rounded(.down)
  }
}

extension ParcoursesUITestCase {
  /// Mesure directe des textes d'un écran de compte, sans l'audit et sans changement de taille à chaud : l'app est
  /// lancée à chaque taille, et chaque texte est amené à l'écran.
  @MainActor
  func measureTextGrowth(_ screen: AccountTextScreen) -> TextGrowth {
    let measures = ["UICTContentSizeCategoryL", "UICTContentSizeCategoryAccessibilityXXXL"].map { size in
      let app = launch(
        reset: true, launchArguments: ["-UIPreferredContentSizeCategoryName", size],
        settings: screen == .aboutAnonymous ? [:] : ["PARCOURSES_TEST_SHARING": "owner"])
      openTab("Compte", in: app)
      if screen != .account { openAbout(app) }
      // L'écran poussé finit d'arriver : ses cadres bougent sinon.
      Thread.sleep(forTimeInterval: 1)
      return measureTexts(in: app)
    }
    return TextGrowth(standard: measures[0], largest: measures[1])
  }

  /// Parcourt la liste au premier plan, du haut vers le bas, et relève tous ses textes.
  @MainActor
  private func measureTexts(in app: XCUIApplication) -> TextMeasures {
    var measures = TextMeasures()
    let list = app.collectionViews.firstMatch
    guard list.waitForExistence(timeout: 15) else { return measures }
    let screen = app.frame
    let top = app.navigationBars.firstMatch.frame.maxY
    let tabBar = app.tabBars.firstMatch
    let bottom = tabBar.exists ? tabBar.frame.minY : screen.maxY
    let point = { (share: CGFloat) in
      app.coordinate(withNormalizedOffset: .zero)
        .withOffset(CGVector(dx: screen.midX, dy: top + (bottom - top) * share))
    }
    var previous: [String: CGRect] = [:]
    for step in 0..<60 {
      guard let root = try? list.snapshot() else { return measures }
      var seen: [String: CGRect] = [:]
      for node in Self.deepestTexts(root) {
        guard node.frame.maxY > top, node.frame.minY < bottom, !node.frame.isEmpty else { continue }
        let key = "\(node.identifier)|\(node.label)"
        seen[key] = node.frame
        // Deux éléments de même clé : le plus petit compte, celui qui ne grandirait pas.
        let size = node.frame.size
        if let known = measures.texts[key]?.size, known.width * known.height <= size.width * size.height { continue }
        measures.texts[key] = TextMeasures.Text(label: node.label, size: size)
      }
      if step == 0 { measures.firstScreen = Set(seen.keys) }
      // Plus rien ne bouge : fin de la liste.
      if seen == previous {
        measures.isComplete = !seen.isEmpty
        return measures
      }
      previous = seen
      // Glissé plus court que la zone visible, doigt tenu à l'arrivée pour couper l'élan : aucun texte n'est sauté.
      point(0.85).press(forDuration: 0, thenDragTo: point(0.2), withVelocity: .fast, thenHoldForDuration: 0.3)
    }
    return measures
  }

  /// Éléments de texte les plus profonds : le texte d'un bouton plutôt que le bouton, dont la hauteur minimale ou le
  /// pictogramme cacheraient un texte à taille fixe.
  private static func deepestTexts(_ node: XCUIElementSnapshot) -> [XCUIElementSnapshot] {
    let inner = node.children.flatMap(deepestTexts)
    if !inner.isEmpty { return inner }
    let isText = [.staticText, .button, .link].contains(node.elementType)
    return isText && !node.label.isEmpty ? [node] : []
  }
}
