import XCTest

/// Cases de recette (#184), sur les menus en mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENUS`) : cocher,
/// fermer, rouvrir, relancer l'app, étape en cours, recette terminée, « Recommencer » puis « Annuler ».
nonisolated final class RecipeChecklistUITests: ParcoursesUITestCase {
  @MainActor
  private func launch(menus: String, dark: Bool = false) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = "owner"
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = menus
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-recipe"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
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
    XCTAssertTrue(meal.waitForExistence(timeout: 15))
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
}
