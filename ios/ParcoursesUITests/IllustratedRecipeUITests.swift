import XCTest

/// Recette illustrée (#182), sur la démonstration locale `PARCOURSES_TEST_MENUS=illustrated` : vignette du plat,
/// photo du plat et de l'étape, agrandissement avec crédit. Le reste de la fiche est celui de main. Captures gardées pour la PR.
nonisolated final class IllustratedRecipeUITests: ParcoursesUITestCase {
  @MainActor
  private func launchDemo() -> XCUIApplication {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = "illustrated"
    app.launch()
    XCTAssertTrue(app.buttons["demo.dish"].waitForExistence(timeout: 15))
    return app
  }

  @MainActor
  func testDishPhotoOpensAndClosesInCooking() {
    let app = launchDemo()
    capture(app, "182-menus")
    app.buttons["Cuisiner"].tap()
    let photo = app.buttons["Photo : Spaghetti aux tomates cerises et au basilic"]
    XCTAssertTrue(photo.waitForExistence(timeout: 10))
    capture(app, "182-cuisine-plat")
    photo.tap()
    XCTAssertTrue(app.staticTexts["Exemple généré pour Parcourses"].waitForExistence(timeout: 10))
    capture(app, "182-agrandissement")
    app.navigationBars["Photo"].buttons["Fermer"].tap()
    XCTAssertTrue(photo.waitForExistence(timeout: 5))
  }

  @MainActor
  func testStepPhotoInCooking() {
    let app = launchDemo()
    app.buttons["Cuisiner"].tap()
    let stepPhoto = app.buttons["Photo : Tomates cerises fondantes dans la poêle"]
    let list = app.collectionViews.firstMatch
    XCTAssertTrue(list.waitForExistence(timeout: 10))
    for _ in 0..<6 where !(stepPhoto.exists && stepPhoto.isHittable) { list.swipeUp(velocity: .slow) }
    XCTAssertTrue(stepPhoto.isHittable)
    // L'étape garde sa case à cocher, comme sur main.
    XCTAssertTrue(app.switches["recipe.step.0"].exists)
    capture(app, "182-cuisine-etape")
  }

  @MainActor
  func testConsultationShowsPhotoAndReadOnlyServings() {
    let app = launchDemo()
    capture(app, "182-menus")
    app.buttons["demo.dish"].tap()
    XCTAssertTrue(app.buttons["Photo : Spaghetti aux tomates cerises et au basilic"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.staticTexts["2 parts"].exists)
    XCTAssertFalse(app.buttons["Étape faite"].exists)
    // Aucun contrôle pour changer les parts : tout passe encore par l'agent (MCP).
    XCTAssertFalse(app.steppers.firstMatch.exists)
    XCTAssertFalse(app.buttons["Ajouter une part"].exists)
    capture(app, "182-consultation")
  }
}
