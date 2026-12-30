import XCTest

/// Accueil « Marché » (#202, lot 2), sur les menus en mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENUS` :
/// « Spaghetti bolognaise » servi aujourd'hui) : en-tête du jour, carte « Aujourd'hui », semaine, courses en cours.
/// Les requêtes sont bornées à leur conteneur : l'accueil reste dans la hiérarchie derrière les feuilles (#201) et les
/// autres onglets (#212).
nonisolated final class HomeUITests: ParcoursesUITestCase {
  @MainActor
  private func launchWithMenus() -> XCUIApplication {
    launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"])
  }

  /// En-tête, plat du soir et semaine ; « Cuisiner » ouvre, dans l'onglet Menus, le jour puis la recette en cuisine
  /// par-dessus (#212) : fermer la recette ramène au jour, Retour à la semaine. « Menus » ouvre la semaine.
  @MainActor
  func testTonightAndWeekFromMenus() {
    let app = launchWithMenus()
    XCTAssertTrue(app.navigationBars["Aujourd'hui"].waitForExistence(timeout: 15))
    XCTAssertTrue(tabButton("Aujourd'hui", in: app).isSelected)
    XCTAssertTrue(app.staticTexts["homeDate"].waitForExistence(timeout: 15))

    let dish = app.descendants(matching: .any)["tonightDish"]
    XCTAssertTrue(dish.waitForExistence(timeout: 15))
    XCTAssertTrue(dish.label.contains("Aujourd'hui"), dish.label)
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
    // Pendant la recette, la feuille couvre la barre d'onglets.
    XCTAssertFalse(tabButton("Menus", in: app).isHittable)
    // Fermée d'un glissement, depuis sa barre, une fois ouverte (#284).
    swipeSheetDown(app.navigationBars["Spaghetti bolognaise"], in: app)
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    XCTAssertTrue(tabButton("Menus", in: app).isSelected)
    let day = app.descendants(matching: .any)["menuDayHeader"]
    XCTAssertTrue(day.waitForExistence(timeout: 15))
    XCTAssertTrue(day.label.contains("aujourd'hui"), day.label)
    app.navigationBars.buttons.firstMatch.tap()
    XCTAssertTrue(app.navigationBars["Mes menus"].waitForExistence(timeout: 15))

    openTab("Aujourd'hui", in: app)
    let menus = app.buttons["homeMenus"]
    reveal(menus, in: app)
    menus.tap()
    XCTAssertTrue(app.navigationBars["Mes menus"].waitForExistence(timeout: 15))
  }

  /// #392 : deux plats aujourd'hui. Le premier cuisiné, la carte montre le second ; « Recommencer » le fait revenir.
  @MainActor
  func testCookedDishLeavesTheCardToTheNextOne() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "same-day"])
    let dish = app.descendants(matching: .any)["tonightDish"]
    XCTAssertTrue(dish.waitForExistence(timeout: 15))
    XCTAssertTrue(dish.label.contains("Et aussi : Gratin de courgettes"), dish.label)

    let recipe = app.descendants(matching: .any)["recipeDetail"]
    let cook = app.buttons["tonightCook"]
    reveal(cook, in: app)
    cook.tap()
    XCTAssertTrue(recipe.waitForExistence(timeout: 15))
    let stepDone = app.buttons["recipe.stepDone"]
    for _ in 0..<3 {
      XCTAssertTrue(stepDone.waitForExistence(timeout: 5))
      stepDone.tap()
    }
    let finished = recipe.descendants(matching: .any)["recipe.finished"]
    reveal(finished, in: app)
    XCTAssertTrue(finished.exists)
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))

    openTab("Aujourd'hui", in: app)
    let next = NSPredicate(format: "label CONTAINS %@", "Et aussi : Spaghetti bolognaise")
    let nextShown = XCTNSPredicateExpectation(predicate: next, object: dish)
    XCTAssertEqual(XCTWaiter.wait(for: [nextShown], timeout: 15), .completed, dish.label)

    // Marque retirée depuis la vue du jour : le premier plat revient.
    let today = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'weekDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    reveal(today, in: app)
    today.tap()
    let card = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'dayCook.'")
    ).firstMatch
    XCTAssertTrue(card.waitForExistence(timeout: 15))
    reveal(card, in: app)
    card.tap()
    XCTAssertTrue(recipe.waitForExistence(timeout: 15))
    let reset = app.buttons["recipe.finished.reset"]
    reveal(reset, in: app)
    reset.tap()
    XCTAssertTrue(app.buttons["recipe.undo"].waitForExistence(timeout: 5))
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    openTab("Aujourd'hui", in: app)
    let first = NSPredicate(format: "label CONTAINS %@", "Et aussi : Gratin de courgettes")
    let firstShown = XCTNSPredicateExpectation(predicate: first, object: dish)
    XCTAssertEqual(XCTWaiter.wait(for: [firstShown], timeout: 15), .completed, dish.label)
  }

  /// #213 : sous la carte « Aujourd'hui », « Supprimer » au balayage d'une ligne de « Mes listes » supprime la liste tout de
  /// suite (la confirmation s'ouvrait en popover pointé sur « Aujourd'hui »), qu'elle soit à moi seul ou partagée.
  @MainActor
  func testSwipeDeletesListWithoutConfirmation() {
    let app = launchWithMenus()
    XCTAssertTrue(app.descendants(matching: .any)["tonightDish"].waitForExistence(timeout: 15))
    createList("Semaine", items: [], in: app)
    returnToToday(app)

    for name in ["Semaine", "Courses de la semaine"] {
      let list = myListsRow(app, name)
      revealAboveCreateButton(list, in: app)
      list.swipeLeft()
      let delete = app.buttons["Supprimer"].firstMatch
      XCTAssertTrue(delete.waitForExistence(timeout: 15))
      delete.tap()
      XCTAssertTrue(list.waitForNonExistence(timeout: 15), name)
      XCTAssertFalse(app.buttons["Supprimer la liste"].exists, name)
    }
  }

  /// Sans compte ni menus (pas de serveur de partage) : ni « Aujourd'hui » ni semaine ; une liste entamée devient
  /// « Courses en cours », avec ses prochains articles, et s'ouvre d'un appui.
  @MainActor
  func testCurrentShoppingWithoutMenus() {
    let app = launch(reset: true)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.descendants(matching: .any)["tonightDish"].exists)
    XCTAssertFalse(app.descendants(matching: .any)["weekStrip"].exists)
    XCTAssertFalse(app.buttons["currentShopping"].exists)

    let entry = createList("Semaine", items: ["lait", "tomates", "pain"], in: app)
    let tomatoes = row(app, "tomates", "non coché")
    reveal(tomatoes, in: app, betweenBars: true)
    tap(tomatoes, until: row(app, "tomates", "coché"))
    returnToToday(app)

    let current = app.buttons["currentShopping"]
    XCTAssertTrue(current.waitForExistence(timeout: 15))
    XCTAssertTrue(current.label.contains("1 sur 3 articles cochés"), current.label)
    XCTAssertTrue(current.label.contains("à prendre : lait, pain"), current.label)
    capture(app, "accueil-courses")
    current.tap()
    XCTAssertTrue(entry.waitForExistence(timeout: 15))
  }

  /// #213 : la carte « Courses en cours » se balaie comme une ligne de « Mes listes » ; « Supprimer » y supprime la
  /// liste, sans confirmation.
  @MainActor
  func testCurrentShoppingSwipesToDelete() {
    let app = launch(reset: true)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    createList("Semaine", items: ["lait", "pain"], in: app)
    returnToToday(app)

    let current = app.buttons["currentShopping"]
    XCTAssertTrue(current.waitForExistence(timeout: 15))
    current.swipeLeft()
    let delete = app.buttons["Supprimer"].firstMatch
    XCTAssertTrue(delete.waitForExistence(timeout: 15))
    capture(app, "accueil-courses-balayee")
    delete.tap()
    XCTAssertTrue(current.waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["Supprimer la liste"].exists)
  }

  /// Une liste créée depuis l'accueil s'ouvre dans Listes : retour au répertoire, puis à l'accueil.
  @MainActor
  private func returnToToday(_ app: XCUIApplication) {
    XCTAssertTrue(tabButton("Listes", in: app).isSelected)
    app.navigationBars.buttons["Mes listes"].tap()
    XCTAssertTrue(app.navigationBars["Mes listes"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 15))
    openTab("Aujourd'hui", in: app)
  }

  /// Crée une liste et ses articles, et reste sur la liste ouverte ; renvoie son champ de saisie.
  @MainActor
  @discardableResult
  private func createList(_ listName: String, items: [String], in app: XCUIApplication) -> XCUIElement {
    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type(listName, into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    for text in items {
      focus(entry)
      type(text + "\n", into: entry, app)
    }
    if let last = items.last { XCTAssertTrue(row(app, last, "non coché").waitForExistence(timeout: 15)) }
    return entry
  }

  /// Place la ligne au-dessus de « Nouvelle liste » avant le balayage, même sous les cartes de l’accueil.
  @MainActor
  private func revealAboveCreateButton(_ element: XCUIElement, in app: XCUIApplication) {
    reveal(element, in: app, betweenBars: true)
  }

  /// Ligne de « Mes listes », pas la carte des courses en cours qui porte le même nom.
  @MainActor
  private func myListsRow(_ app: XCUIApplication, _ name: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "identifier != %@", "currentShopping"))
      .containing(.staticText, identifier: name).firstMatch
  }
}
