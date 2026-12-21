import XCTest

nonisolated final class MenuGenerationUITests: ParcoursesUITestCase {
  @MainActor private func openPeriod(variant: String) -> XCUIApplication {
    let app = launch(
      reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": variant])
    openTab("Menus", in: app)
    let shopping = app.buttons["menusShopping"]
    XCTAssertTrue(shopping.waitForExistence(timeout: 15))
    shopping.tap()
    XCTAssertTrue(app.navigationBars["Faire les courses"].waitForExistence(timeout: 15))
    return app
  }

  @MainActor func testGeneratedListOpensWithConfirmation() {
    let app = openPeriod(variant: "generate")
    app.buttons["Créer la liste"].tap()
    let confirmation = app.staticTexts["sharingToast"]
    XCTAssertTrue(confirmation.waitForExistence(timeout: 15))
    XCTAssertEqual(confirmation.label, "C’est parti pour faire les courses !")
    XCTAssertEqual(app.descendants(matching: .any)["listTitle"].label, "Courses générées")
  }

  @MainActor func testGenerationFailureStaysInPeriod() {
    let app = openPeriod(variant: "generate-error")
    app.buttons["Créer la liste"].tap()
    XCTAssertTrue(
      app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'L’opération n’a pas abouti'")).firstMatch
        .waitForExistence(timeout: 15))
    XCTAssertTrue(app.navigationBars["Faire les courses"].exists)
    XCTAssertTrue(app.buttons["Créer la liste"].isEnabled)
    XCTAssertFalse(app.staticTexts["sharingToast"].exists)
  }
}
