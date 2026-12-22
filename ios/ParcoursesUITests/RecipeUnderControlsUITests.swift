import XCTest

/// Recette en cuisine (#318) : ce qui défile se voit sous les boutons du haut et du bas, la fin de la liste se dégage
/// au-dessus d'eux, et un appui entre les boutons ne coche pas la ligne qui passe dessous.
nonisolated final class RecipeUnderControlsUITests: ParcoursesUITestCase {
  /// Glissé court tenu à l'arrivée, sans élan, dans la liste.
  @MainActor
  private func drag(_ list: XCUIElement, by distance: CGFloat) {
    let start = list.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
    start.press(
      forDuration: 0.05, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -distance)), withVelocity: .slow,
      thenHoldForDuration: 0.3)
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
    var widest = frames.map { _ in 0.0 }
    for stop in 1...5 {
      drag(list, by: 70)
      let next = try XCTUnwrap(Pixels(app.screenshot().image, points: size))
      capture(app, "318-\(name)-\(stop)")
      for (index, frame) in frames.enumerated() {
        // Sans les bouts arrondis : la liste se voit dans les coins du cadre, hors du bouton.
        for x in stride(from: frame.minX + frame.height / 2, through: frame.maxX - frame.height / 2, by: 3) {
          for y in stride(from: frame.minY + 4, to: frame.maxY - 4, by: 3) {
            let point = CGPoint(x: x, y: y)
            widest[index] = max(widest[index], first[point].distance(to: next[point]))
          }
        }
      }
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
    let glassBar = ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 26
    let buttons = bottom + (glassBar ? [app.buttons["closeRecipe"]] : [])
    let widest = try variation(of: buttons, scrolling: list, in: app, name: name)
    print("VARIATION[\(name)] \(widest)")
    for (button, value) in zip(buttons, widest) {
      XCTAssertGreaterThan(value, 10, "rien ne passe sous « \(button.label) »", file: file, line: line)
    }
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
    for (button, value) in zip(buttons, widest) { XCTAssertLessThan(value, 6, button.label) }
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
