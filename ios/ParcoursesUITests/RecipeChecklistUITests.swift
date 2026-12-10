import XCTest

/// Cases de recette (#184), sur les menus en mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENUS`) : cocher,
/// fermer, rouvrir, relancer l'app, étape en cours, recette terminée, « Recommencer » puis « Annuler ».
nonisolated final class RecipeChecklistUITests: ParcoursesUITestCase {
  @MainActor
  private func launch(menus: String, dark: Bool = false, arguments: [String] = []) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchArguments += arguments
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = "owner"
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = menus
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-recipe"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = dark ? "dark" : "light"
    app.launch()
    return app
  }

  /// Ouvre la recette du jour depuis l'écran Menus.
  @MainActor
  private func openRecipe(_ app: XCUIApplication) {
    let menus = app.buttons["menusCalendar"]
    XCTAssertTrue(menus.waitForExistence(timeout: 15))
    menus.tap()
    openRecipeFromMenus(app)
  }

  @MainActor
  private func openRecipeFromMenus(_ app: XCUIApplication) {
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    // En AX5, le repas est sous le pli de l'écran Menus.
    reveal(meal, in: app)
    meal.tap()
    XCTAssertTrue(app.switches["recipe.ingredient.0"].waitForExistence(timeout: 10))
  }

  @MainActor
  private func row(_ app: XCUIApplication, _ id: String) -> XCUIElement {
    // Ligne entière, exposée comme un interrupteur (trait `isToggle`).
    let element = app.switches[id]
    revealInSheet(element, in: app)
    return element
  }

  /// Fait remonter l'élément jusqu'à ce qu'il soit entier dans la feuille de recette. `reveal` le juge « hittable »
  /// dès qu'il est dans la fenêtre, mais la feuille s'arrête avant le bas de l'écran : sur iOS 18 (écran de 896 pt,
  /// feuille jusqu'à 863 pt), « Recommencer » de la carte de fin restait à 862–906 pt et l'appui tombait hors de la
  /// feuille (run 48417395874, tentative 3).
  @MainActor
  private func revealInSheet(_ element: XCUIElement, in app: XCUIApplication) {
    reveal(element, in: app)
    let sheet = app.descendants(matching: .any)["recipeDetail"]
    for _ in 0..<6 where sheet.exists && element.frame.maxY > sheet.frame.maxY - 8 {
      sheet.swipeUp(velocity: .slow)
    }
    XCTAssertLessThanOrEqual(element.frame.maxY, sheet.frame.maxY, "élément sous le bas de la feuille")
  }

  @MainActor
  private func assertChecked(_ app: XCUIApplication, _ id: String, _ value: String, line: UInt = #line) {
    XCTAssertEqual(row(app, id).value as? String, value, id, line: line)
  }

  @MainActor
  func testCheckingSurvivesReopenAndRelaunchThenFinishAndReset() {
    var app = launch(menus: "fresh")
    openRecipe(app)

    // Ligne entière : libellé VoiceOver « nom, quantité » (× 2 parts), état « non coché ».
    let first = row(app, "recipe.ingredient.0")
    XCTAssertEqual(first.label, "Bœuf haché, 500 g")
    assertChecked(app, "recipe.ingredient.0", "non coché")

    row(app, "recipe.ingredient.0").tap()
    row(app, "recipe.ingredient.2").tap()
    row(app, "recipe.step.0").tap()
    row(app, "recipe.step.1").tap()
    assertChecked(app, "recipe.ingredient.0", "coché")
    assertChecked(app, "recipe.ingredient.1", "non coché")
    XCTAssertTrue(
      row(app, "recipe.step.2").label.hasPrefix("Étape 3 sur 3, en cours."), row(app, "recipe.step.2").label)
    capture(app, "recipe-1-etape-en-cours")

    // Fermer puis rouvrir : coches gardées.
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    openRecipeFromMenus(app)
    assertChecked(app, "recipe.ingredient.2", "coché")
    assertChecked(app, "recipe.step.1", "cochée")

    // Relancer l'app : coches gardées sur l'appareil.
    app.terminate()
    app = launch(menus: "keep")
    openRecipe(app)
    assertChecked(app, "recipe.ingredient.0", "coché")
    assertChecked(app, "recipe.step.0", "cochée")
    XCTAssertTrue(row(app, "recipe.step.2").label.contains("en cours"))

    // Dernière étape : recette terminée.
    row(app, "recipe.step.2").tap()
    let finished = app.descendants(matching: .any)["recipe.finished"]
    XCTAssertTrue(finished.waitForExistence(timeout: 5))
    XCTAssertTrue(finished.label.contains("Recette terminée"), finished.label)
    XCTAssertFalse(row(app, "recipe.step.2").label.contains("en cours"))
    capture(app, "recipe-2-terminee")

    // Recommencer, puis Annuler (bandeau de 5 s) : tout revient.
    let reset = app.buttons["recipe.finished.reset"]
    revealInSheet(reset, in: app)
    reset.tap()
    let undo = app.buttons["recipe.undo"]
    XCTAssertTrue(undo.waitForExistence(timeout: 3))
    XCTAssertFalse(app.descendants(matching: .any)["recipe.finished"].exists)
    undo.tap()
    assertChecked(app, "recipe.step.2", "cochée")
    assertChecked(app, "recipe.ingredient.0", "coché")

    // Recommencer depuis le menu « … » : effacé, et le bandeau disparaît seul.
    app.buttons["recipe.actions"].tap()
    // L'identifiant ne passe pas toujours aux entrées d'un `Menu` : l'entrée est cherchée par son libellé, hors carte
    // de fin.
    app.buttons.matching(
      NSPredicate(format: "label == %@ AND identifier != %@", "Recommencer", "recipe.finished.reset")
    )
    .firstMatch.tap()
    XCTAssertTrue(app.buttons["recipe.undo"].waitForExistence(timeout: 3))
    assertChecked(app, "recipe.step.0", "non cochée")
    XCTAssertTrue(row(app, "recipe.step.0").label.hasPrefix("Étape 1 sur 3, en cours."))
    let gone = NSPredicate(format: "exists == false")
    expectation(for: gone, evaluatedWith: app.buttons["recipe.undo"])
    waitForExpectations(timeout: 10)
  }

  // MARK: - Surlignage de l'étape en cours

  /// L'étape en cours reste dans la carte des étapes : surlignage en retrait, à coins arrondis, ni bord à bord ni hors
  /// des coins de la carte (retour sur iPhone, thème sombre, build 754fe7d : coins carrés qui dépassaient sur la
  /// première et la dernière étape). Première, deuxième puis dernière étape en cours ; clair, sombre et AX5.
  @MainActor
  func testCurrentStepHighlightStaysInsideTheCard() {
    // Tous les écarts d'un coup : trois positions × trois variantes.
    continueAfterFailure = true
    let variants: [(name: String, dark: Bool, arguments: [String])] = [
      ("clair", false, []),
      ("sombre", true, []),
      ("ax5", false, ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]),
    ]
    for variant in variants {
      let app = launch(menus: "fresh", dark: variant.dark, arguments: variant.arguments)
      openRecipe(app)
      for index in 0..<3 {
        let id = "recipe.step.\(index)"
        XCTAssertTrue(row(app, id).label.contains("en cours"), "\(variant.name) : \(id) pas en cours")
        assertHighlightInsideCard(app, id, "recipe-etape-\(index + 1)-en-cours-\(variant.name)")
        row(app, id).tap()
      }
      app.terminate()
    }
  }

  /// Lit quelques pixels de la capture autour de la cellule de l'étape : sur les bords de la carte (milieu des côtés,
  /// quatre coins), ni le filet ni le fond bleutés du surlignage ; près du bord gauche, le filet est bien là.
  @MainActor
  private func assertHighlightInsideCard(
    _ app: XCUIApplication, _ id: String, _ name: String, file: StaticString = #filePath, line: UInt = #line
  ) {
    let cell = app.cells.containing(.switch, identifier: id).firstMatch
    XCTAssertTrue(cell.waitForExistence(timeout: 5), "cellule de \(id) introuvable", file: file, line: line)
    // Défilement de la liste vers l'étape en cours : animé. On attend que le cadre de la cellule ne bouge plus
    // (deux relevés identiques à 0,3 s d'écart, 5 s au plus), plutôt qu'une pause fixe.
    var previous = cell.frame
    for _ in 0..<16 {
      Thread.sleep(forTimeInterval: 0.3)
      let current = cell.frame
      if current == previous { break }
      previous = current
    }
    let shot = app.screenshot()
    let attachment = XCTAttachment(screenshot: shot)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
    guard let pixels = Pixels(shot.image, points: app.frame.size) else {
      XCTFail("capture illisible", file: file, line: line)
      return
    }
    let frame = cell.frame
    // Zone visible de la liste : sous la barre de navigation de la feuille, dans la fenêtre.
    let top = app.navigationBars["Spaghetti bolognaise"].frame.maxY
    let visible = { (point: CGPoint) in point.y > top + 1 && point.y < app.frame.maxY - 1 }
    let edge: CGFloat = 1.5
    let probes: [(String, CGPoint)] = [
      ("bord gauche", CGPoint(x: frame.minX + edge, y: frame.midY)),
      ("bord droit", CGPoint(x: frame.maxX - edge, y: frame.midY)),
      ("coin haut gauche", CGPoint(x: frame.minX + edge, y: frame.minY + edge)),
      ("coin haut droit", CGPoint(x: frame.maxX - edge, y: frame.minY + edge)),
      ("coin bas gauche", CGPoint(x: frame.minX + edge, y: frame.maxY - edge)),
      ("coin bas droit", CGPoint(x: frame.maxX - edge, y: frame.maxY - edge)),
    ]
    for (label, point) in probes where visible(point) {
      let color = pixels[point]
      XCTAssertLessThanOrEqual(
        color.blueShift, 9, "\(name) : \(label) \(point) bleuté \(color), surlignage hors de la carte", file: file,
        line: line)
    }
    // Filet du surlignage : nettement bleu quelque part entre le bord gauche de la carte et le texte. Ligne de mesure
    // au milieu de la partie visible de la cellule, jamais sous la barre de navigation (translucide, teintée).
    let visibleTop = max(frame.minY, top + 1)
    let visibleBottom = min(frame.maxY, app.frame.maxY - 1)
    XCTAssertLessThan(visibleTop, visibleBottom, "\(name) : cellule hors de la zone visible", file: file, line: line)
    let y = (visibleTop + visibleBottom) / 2
    let stroke = stride(from: frame.minX, to: frame.minX + 40, by: 0.5).map { pixels[CGPoint(x: $0, y: y)].blueShift }
    XCTAssertGreaterThan(stroke.max() ?? 0, 60, "\(name) : filet du surlignage introuvable", file: file, line: line)
  }
}

/// Pixels d'une capture, en RVB 8 bits sRGB, lus par coordonnées en points.
private struct Pixels {
  struct Color: CustomStringConvertible {
    let red: Int, green: Int, blue: Int
    /// Écart du bleu sur le rouge : presque nul pour les gris des listes, net pour l'accent et son fond à 10 %.
    var blueShift: Int { blue - red }
    var description: String { "rgb(\(red), \(green), \(blue))" }
  }

  private let data: [UInt8]
  private let width: Int
  private let height: Int
  private let scale: CGFloat

  init?(_ image: UIImage, points: CGSize) {
    guard let cg = image.cgImage, points.width > 0 else { return nil }
    let width = cg.width
    let height = cg.height
    var bytes = [UInt8](repeating: 0, count: width * height * 4)
    let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
      guard
        let context = CGContext(
          data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
          space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
      else { return false }
      context.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
      return true
    }
    guard drawn else { return nil }
    data = bytes
    self.width = width
    self.height = height
    scale = CGFloat(width) / points.width
  }

  subscript(point: CGPoint) -> Color {
    let x = min(max(Int(point.x * scale), 0), width - 1)
    let y = min(max(Int(point.y * scale), 0), height - 1)
    let offset = (y * width + x) * 4
    return Color(red: Int(data[offset]), green: Int(data[offset + 1]), blue: Int(data[offset + 2]))
  }
}
