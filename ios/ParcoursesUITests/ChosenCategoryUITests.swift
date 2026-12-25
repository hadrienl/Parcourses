import XCTest

/// Rayon choisi à la main (#186) : pastille après un article non reconnu, puis ligne « Rayon » du panneau.
nonisolated final class ChosenCategoryUITests: ParcoursesUITestCase {
  @MainActor
  func testUnknownItemIsFiledAndRemembered() {
    let app = launch(reset: true)
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(app.buttons["newList"].waitForExistence(timeout: 15))
    tap(app.buttons["newList"], until: name)
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    focus(entry)
    type("goupillon\n", into: entry, app)

    let offer = app.buttons["aisleOffer"]
    XCTAssertTrue(offer.waitForExistence(timeout: 15))
    XCTAssertEqual(offer.label, "Choisir le rayon : goupillon")
    capture(app, "1-pastille")
    let baby = app.buttons["aisleOption-baby"]
    tap(offer, until: app.buttons["aisleOption-produce"])
    capture(app, "2-rayons")
    reveal(baby, in: app)
    baby.tap()
    XCTAssertTrue(app.buttons["cancelAisle"].waitForNonExistence(timeout: 15))
    XCTAssertFalse(offer.exists)
    XCTAssertTrue(app.descendants(matching: .any)["aisle-baby"].waitForExistence(timeout: 15))

    // Le mot est retenu : plus de pastille.
    focus(entry)
    type("goupillon\n", into: entry, app)
    XCTAssertFalse(offer.waitForExistence(timeout: 2))
    XCTAssertFalse(app.descendants(matching: .any)["aisle-other"].exists)
  }

  /// La ligne « Rayon » se voit à l'ouverture du panneau, sans défiler ; le choix y revient et attend « Enregistrer ».
  @MainActor
  func testTheItemSheetChangesTheAisle() {
    let app = enterShopping(confidenceQ: nil, items: ["lait", "tomates"])
    let milk = row(app, "lait", "non coché", in: "shoppingList")
    XCTAssertTrue(milk.waitForExistence(timeout: 15))
    milk.press(forDuration: 1.2)
    let menu = app.buttons["Quantité et rayon"]
    XCTAssertTrue(menu.waitForExistence(timeout: 15))
    menu.tap()
    let aisle = app.buttons["itemAisle"]
    XCTAssertTrue(aisle.waitForExistence(timeout: 15))
    XCTAssertTrue(aisle.isHittable, "ligne « Rayon » visible sans défiler")
    let before = aisle.value as? String
    capture(app, "3-panneau")
    tap(aisle, until: app.buttons["aisleOption-produce"])
    app.buttons["aisleOption-produce"].tap()
    XCTAssertTrue(aisle.waitForExistence(timeout: 15))
    XCTAssertNotEqual(aisle.value as? String, before)
    app.buttons["saveItem"].tap()
    XCTAssertTrue(app.buttons["saveItem"].waitForNonExistence(timeout: 15))
    XCTAssertTrue(row(app, "lait", "non coché", in: "shoppingList").exists)
  }
}
