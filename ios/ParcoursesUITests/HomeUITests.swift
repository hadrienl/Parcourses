import XCTest

/// Accueil « Marché » (#202, lot 2), sur les menus en mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENUS` :
/// « Spaghetti bolognaise » servi aujourd'hui) : en-tête du jour, carte « Ce soir », semaine, courses en cours.
/// Les requêtes sont bornées à leur conteneur : l'accueil reste dans la hiérarchie derrière les feuilles (#201).
nonisolated final class HomeUITests: ParcoursesUITestCase {
  @MainActor
  private func launchWithMenus() -> XCUIApplication {
    launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"])
  }

  /// En-tête, plat du soir et semaine ; « Cuisiner » ouvre la recette en cuisine, « Menus » la feuille des menus. Le
  /// titre de la pile reste « Mes listes ».
  @MainActor
  func testTonightAndWeekFromMenus() {
    let app = launchWithMenus()
    XCTAssertTrue(app.navigationBars["Mes listes"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["homeDate"].waitForExistence(timeout: 15))

    let dish = app.descendants(matching: .any)["tonightDish"]
    XCTAssertTrue(dish.waitForExistence(timeout: 15))
    XCTAssertTrue(dish.label.contains("Ce soir"), dish.label)
    XCTAssertTrue(dish.label.contains("Spaghetti bolognaise"), dish.label)
    XCTAssertTrue(dish.label.contains("2 parts"), dish.label)

    // Aujourd'hui, dans la bande : seul jour marqué, avec son plat.
    let today = app.descendants(matching: .any)
      .matching(NSPredicate(format: "identifier BEGINSWITH 'weekDay.' AND label CONTAINS %@", "aujourd'hui"))
    XCTAssertEqual(today.count, 1)
    XCTAssertTrue(today.firstMatch.label.hasSuffix("Spaghetti bolognaise"), today.firstMatch.label)
    XCTAssertEqual(
      app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'weekDay.'")).count, 7)
    capture(app, "accueil-menus")

    let cook = app.buttons["tonightCook"]
    reveal(cook, in: app)
    cook.tap()
    let recipe = app.descendants(matching: .any)["recipeDetail"]
    XCTAssertTrue(recipe.waitForExistence(timeout: 15))
    XCTAssertTrue(recipe.switches["recipe.ingredient.0"].waitForExistence(timeout: 15))
    recipe.swipeDown(velocity: .fast)
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))

    let menus = app.buttons["homeMenus"]
    reveal(menus, in: app)
    menus.tap()
    XCTAssertTrue(app.navigationBars["Mes menus"].waitForExistence(timeout: 15))
  }

  /// Sans compte ni menus (pas de serveur de partage) : ni « Ce soir » ni semaine ; une liste entamée devient
  /// « Courses en cours », avec ses prochains articles, et s'ouvre d'un appui.
  @MainActor
  func testCurrentShoppingWithoutMenus() {
    let app = launch(reset: true)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.descendants(matching: .any)["tonightDish"].exists)
    XCTAssertFalse(app.descendants(matching: .any)["weekStrip"].exists)
    XCTAssertFalse(app.buttons["currentShopping"].exists)

    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    for text in ["lait", "tomates", "pain"] {
      focus(entry)
      type(text + "\n", into: entry, app)
    }
    XCTAssertTrue(row(app, "pain", "non coché").waitForExistence(timeout: 15))
    row(app, "tomates", "non coché").tap()
    XCTAssertTrue(row(app, "tomates", "coché").waitForExistence(timeout: 15))
    app.navigationBars.buttons.firstMatch.tap()

    let current = app.buttons["currentShopping"]
    XCTAssertTrue(current.waitForExistence(timeout: 15))
    XCTAssertTrue(current.label.contains("1 sur 3 articles cochés"), current.label)
    XCTAssertTrue(current.label.contains("à prendre : lait, pain"), current.label)
    capture(app, "accueil-courses")
    current.tap()
    XCTAssertTrue(entry.waitForExistence(timeout: 15))
  }
}
