import XCTest

/// Recette en cuisine (#318) : ce qui défile se voit sous les boutons du haut et du bas, la fin de la liste se dégage
/// au-dessus d'eux, et un appui entre les boutons ne coche pas la ligne qui passe dessous.
nonisolated final class RecipeUnderControlsUITests: ParcoursesUITestCase {
  private static let hasGlass = ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 26

  /// Écart de couleur au-delà duquel la liste se voit sous un bouton. Le matériau d'iOS 18, sous son voile, laisse moins
  /// passer que le verre : 6,5 à 16,5 mesurés (run 51297112828). Le même matériau sur un fond opaque, défaut d'origine de
  /// #318, donne 0 (matériau forcé sur iOS 27.2, en local, 23/12/2026). Un bouton plein, qui donne 0 aussi, doit rester
  /// sous `solid`.
  private static let seeThrough = hasGlass ? 10.0 : 4.0
  private static let solid = 3.0

  /// Glissé court tenu à l'arrivée, sans élan, dans la liste.
  @MainActor
  private func drag(_ list: XCUIElement, by distance: CGFloat) {
    let start = list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
    start.press(
      forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -distance)), withVelocity: .slow,
      thenHoldForDuration: 0.3)
  }

  /// Contraste du libellé d'un bouton, au pire point du fond : l'encre, couleur la plus éloignée du fond au milieu du
  /// bouton, contre chaque pixel des bandes nues juste au-dessus et au-dessous du libellé.
  @MainActor
  private func labelContrast(_ pixels: Pixels, _ frame: CGRect) -> Double {
    let xs = Array(stride(from: frame.midX - 45, through: frame.midX + 45, by: 0.5))
    let rows = { (ys: [CGFloat]) in ys.flatMap { y in xs.map { pixels[CGPoint(x: $0, y: frame.minY + y)] } } }
    let bare = rows([6, 8, 10, frame.height - 10, frame.height - 8, frame.height - 6])
    let middle = bare.map(Self.luminance).sorted()[bare.count / 2]
    let label = rows(Array(stride(from: 14, through: frame.height - 14, by: 0.5)))
    let ink = label.map(Self.luminance).max { abs($0 - middle) < abs($1 - middle) } ?? middle
    let ratios = bare.map(Self.luminance).map { (max($0, ink) + 0.05) / (min($0, ink) + 0.05) }
    return ratios.min() ?? 0
  }

  @MainActor
  private static func luminance(_ color: Pixels.Color) -> Double {
    let linear = [color.red, color.green, color.blue].map { value -> Double in
      let part = Double(value) / 255
      return part <= 0.04045 ? part / 12.92 : pow((part + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
  }

  /// Plus grand écart de couleur, bouton par bouton, entre des arrêts du défilement. Un bouton posé sur un fond opaque
  /// garde les mêmes pixels : écart nul.
  @MainActor
  private func variation(
    of buttons: [XCUIElement], scrolling list: XCUIElement, in app: XCUIApplication, name: String
  ) throws -> [Double] {
    let size = app.windows.firstMatch.frame.size
    let frames = buttons.map(\.frame)
    let first = try XCTUnwrap(Pixels(app.screenshot().image, points: size))
    capture(app, "318-\(name)-0")
    var contrasts = frames.map { labelContrast(first, $0) }
    var widest = frames.map { _ in 0.0 }
    for stop in 1...5 {
      drag(list, by: 70)
      let next = try XCTUnwrap(Pixels(app.screenshot().image, points: size))
      capture(app, "318-\(name)-\(stop)")
      for (index, frame) in frames.enumerated() {
        contrasts[index] = min(contrasts[index], labelContrast(next, frame))
        // Sans les bouts arrondis : la liste se voit dans les coins du cadre, hors du bouton.
        for x in stride(from: frame.minX + frame.height / 2, through: frame.maxX - frame.height / 2, by: 3) {
          for y in stride(from: frame.minY + 4, to: frame.maxY - 4, by: 3) {
            let point = CGPoint(x: x, y: y)
            widest[index] = max(widest[index], first[point].distance(to: next[point]))
          }
        }
      }
    }
    print("CONTRASTE[\(name)] \(contrasts)")
    let steps = ["recipe.previousStep", "recipe.stepDone"]
    for (button, contrast) in zip(buttons, contrasts) where steps.contains(button.identifier) && button.isEnabled {
      XCTAssertGreaterThanOrEqual(contrast, TextContrast.minimum, "libellé de « \(button.label) » sur ce qui défile")
    }
    return widest
  }

  @MainActor
  private func checkContentPassesUnder(
    _ app: XCUIApplication, name: String, file: StaticString = #filePath, line: UInt = #line
  ) throws {
    let list = app.collectionViews["recipeDetail"]
    XCTAssertTrue(list.waitForExistence(timeout: 15), file: file, line: line)
    let bottom = [app.buttons["recipe.previousStep"], app.buttons["recipe.stepDone"]]
    XCTAssertTrue(bottom[1].waitForExistence(timeout: 15), file: file, line: line)
    // iOS 18 : pas de boutons en verre dans la barre de navigation, qui y reste opaque. Le cœur n'est pas mesuré : rien
    // de contrasté ne passe toujours dessous.
    let buttons = bottom + (Self.hasGlass ? [app.buttons["closeRecipe"]] : [])
    let widest = try variation(of: buttons, scrolling: list, in: app, name: name)
    print("VARIATION[\(name)] \(widest)")
    for (button, value) in zip(buttons, widest) {
      XCTAssertGreaterThan(value, Self.seeThrough, "rien ne passe sous « \(button.label) »", file: file, line: line)
    }
    // « Précédente » ne s'active qu'après une première étape faite : son libellé est mesuré à son tour.
    bottom[1].tap()
    let isEnabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "isEnabled == true"), object: bottom[0])
    XCTAssertEqual(XCTWaiter.wait(for: [isEnabled], timeout: 10), .completed, file: file, line: line)
    _ = try variation(of: bottom, scrolling: list, in: app, name: "\(name)-etape-2")
  }

  @MainActor
  private func openFromMenus(dark: Bool = false, settings: [String: String] = [:]) -> XCUIApplication {
    let app = launch(
      reset: true, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"].merging(settings) { $1 })
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    XCTAssertTrue(app.switches["recipe.ingredient.0"].waitForExistence(timeout: 15))
    return app
  }

  @MainActor
  func testRecipeScrollsUnderItsButtons() throws {
    let app = openFromMenus()
    try checkContentPassesUnder(app, name: "menus-clair")

    // Fin de la liste : la dernière ligne se dégage au-dessus des boutons.
    let list = app.collectionViews["recipeDetail"]
    let done = app.buttons["recipe.stepDone"]
    for _ in 0..<4 { list.swipeUp() }
    capture(app, "318-menus-clair-fin")
    let end = try XCTUnwrap(list.cells.allElementsBoundByIndex.map(\.frame.maxY).max())
    XCTAssertLessThanOrEqual(end, done.frame.minY, "dernière ligne sous les boutons")
  }

  @MainActor
  func testRecipeScrollsUnderItsButtonsDark() throws {
    let app = openFromMenus(dark: true)
    try checkContentPassesUnder(app, name: "menus-sombre")
  }

  /// Réduire la transparence : boutons pleins, lisibles sur ce qui défile autour d'eux.
  @MainActor
  func testButtonsStaySolidWithReducedTransparency() throws {
    let app = openFromMenus(settings: ["PARCOURSES_TEST_REDUCE_TRANSPARENCY": "1"])
    let buttons = [app.buttons["recipe.previousStep"], app.buttons["recipe.stepDone"]]
    let widest = try variation(
      of: buttons, scrolling: app.collectionViews["recipeDetail"], in: app, name: "transparence-reduite")
    print("VARIATION[transparence-reduite] \(widest)")
    for (button, value) in zip(buttons, widest) { XCTAssertLessThan(value, Self.solid, button.label) }
  }

  /// Une étape visible entre « Précédente » et « Étape faite » : l'appui à cet endroit ne la coche pas.
  @MainActor
  func testTapBetweenTheButtonsChecksNothing() throws {
    let app = openFromMenus()
    let list = app.collectionViews["recipeDetail"]
    let previous = app.buttons["recipe.previousStep"]
    let done = app.buttons["recipe.stepDone"]
    let gap = CGPoint(x: (previous.frame.maxX + done.frame.minX) / 2, y: done.frame.midY)
    let rows = app.switches.matching(NSPredicate(format: "identifier BEGINSWITH 'recipe.'"))
    let under = { rows.allElementsBoundByIndex.first { $0.frame.insetBy(dx: 0, dy: 8).contains(gap) } }
    for _ in 0..<8 where under() == nil { drag(list, by: 40) }
    let row = try XCTUnwrap(under(), "aucune ligne sous les boutons")
    let id = row.identifier
    let value = try XCTUnwrap(row.value as? String)
    app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: gap.x, dy: gap.y)).tap()
    Thread.sleep(forTimeInterval: 1)
    XCTAssertEqual(app.switches[id].value as? String, value, "ligne cochée par un appui entre les boutons")
  }

  /// Recette illustrée (#182) : photos du plat et des étapes sous les boutons.
  @MainActor
  func testIllustratedRecipeScrollsUnderItsButtons() throws {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = "illustrated"
    app.launch()
    let cook = app.buttons["Cuisiner"]
    XCTAssertTrue(cook.waitForExistence(timeout: 15))
    cook.tap()
    try checkContentPassesUnder(app, name: "photo")
  }
}
