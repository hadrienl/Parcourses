import XCTest

/// Recette illustrée (#182), sur la démonstration locale `PARCOURSES_TEST_MENUS=illustrated` : vignette du plat,
/// photo du plat et de l'étape, agrandissement avec crédit, parts en lecture seule. Captures gardées pour la PR.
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
  func testStepPhotoAndIngredientsInCooking() {
    let app = launchDemo()
    app.buttons["Cuisiner"].tap()
    let stepPhoto = app.buttons["Photo : Tomates cerises fondantes dans la poêle"]
    let list = app.collectionViews.firstMatch
    XCTAssertTrue(list.waitForExistence(timeout: 10))
    for _ in 0..<6 where !(stepPhoto.exists && stepPhoto.isHittable) { list.swipeUp(velocity: .slow) }
    XCTAssertTrue(stepPhoto.isHittable)
    // Un peu plus bas : la photo et l'encadré des ingrédients de l'étape dans la capture.
    list.swipeUp(velocity: .slow)
    // Ingrédients de l'étape, quantités multipliées par les parts (2 parts : 300 g de tomates cerises).
    XCTAssertTrue(app.staticTexts["Tomates cerises · 300 g"].exists)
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
