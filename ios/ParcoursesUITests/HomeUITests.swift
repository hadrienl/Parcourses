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
    recipe.swipeDown(velocity: .fast)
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
    row(app, "tomates", "non coché").tap()
    XCTAssertTrue(row(app, "tomates", "coché").waitForExistence(timeout: 15))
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

  /// Fait défiler jusqu'à l'élément, puis au-dessus du bouton « Nouvelle liste » : sous le pied de l'écran, que `reveal`
  /// ignore, le balayage n'atteint pas la ligne (cartes des menus au-dessus de « Mes listes »).
  @MainActor
  private func revealAboveCreateButton(_ element: XCUIElement, in app: XCUIApplication) {
    reveal(element, in: app)
    let create = app.buttons["Nouvelle liste"]
    var drags = 0
    while drags < 6, element.frame.maxY > create.frame.minY - 8 {
      let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
      from.press(forDuration: 0.1, thenDragTo: to, withVelocity: .slow, thenHoldForDuration: 0.3)
      drags += 1
    }
  }

  /// Ligne de « Mes listes », pas la carte des courses en cours qui porte le même nom.
  @MainActor
  private func myListsRow(_ app: XCUIApplication, _ name: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "identifier != %@", "currentShopping"))
      .containing(.staticText, identifier: name).firstMatch
  }
}
