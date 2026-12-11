import XCTest

/// Recettes d'un article depuis le mode courses (#181), sur le serveur en mémoire du scénario `demo`
/// (`UITestSharingGateway`, `PARCOURSES_TEST_LIST_RECIPES`) : liste « Courses de la semaine », tomates dans la
/// ratatouille et la salade niçoise, basilic dans la ratatouille, comté (coché) dans le gratin.
nonisolated final class RecipeFromListUITests: ParcoursesUITestCase {
  @MainActor
  func item(_ app: XCUIApplication, _ label: String, _ state: String = "non coché") -> XCUIElement {
    row(app, label, state, in: "shoppingList")
  }

  @MainActor
  func menuButton(_ app: XCUIApplication, _ prefix: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", prefix)).firstMatch
  }

  /// Feuille de recette. Les requêtes sur son contenu partent d'elle : animations coupées (CI sur iOS 27, #201),
  /// l'écran recouvert reste dans la hiérarchie.
  @MainActor
  func recipeSheet(_ app: XCUIApplication) -> XCUIElement {
    app.descendants(matching: .any)["recipeDetail"]
  }

  /// Ligne du mode courses par libellé (préfixe ou égalité) et état, cherchée dans la liste du mode courses.
  @MainActor
  func shoppingRow(_ app: XCUIApplication, _ format: String, _ label: String, _ state: String) -> XCUIElement {
    app.collectionViews["shoppingList"].descendants(matching: .any)
      .matching(NSPredicate(format: "label \(format) %@ AND value == %@", label, state)).firstMatch
  }

  /// Appui long sur la ligne, puis l'entrée du menu attendue. `restore` : remet la ligne en place avant chaque essai,
  /// quand un appui reçu comme un toucher a pu la changer d'état.
  @MainActor
  func longPress(
    _ element: XCUIElement, _ app: XCUIApplication, until entry: XCUIElement, restore: (() -> Void)? = nil
  ) {
    for _ in 0..<3 {
      restore?()
      reveal(element, in: app, betweenBars: true)
      element.press(forDuration: 1.2)
      if entry.waitForExistence(timeout: 5) { return }
      // Menu sans l'entrée (appui reçu comme un toucher, menu en retard) : on le ferme et on recommence.
      app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.06)).tap()
      Thread.sleep(forTimeInterval: 1)
    }
    XCTFail("entrée de menu attendue : \(entry)")
  }

  @MainActor
  func testLongPressOpensTheRecipeOverTheListAndShoppingGoesOn() {
    let app = enterShoppingWithRecipes(recipes: "served")
    let header = app.descendants(matching: .any)["shoppingHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    let remaining = header.label

    // Deux recettes : actions existantes d'abord, puis une entrée par recette, dans l'ordre du menu.
    let ratatouille = menuButton(app, "Recette « Ratatouille »")
    longPress(item(app, "Tomates, 6"), app, until: ratatouille)
    XCTAssertTrue(app.buttons["Pas trouvé"].exists)
    XCTAssertTrue(app.buttons["Quantité"].exists)
    XCTAssertTrue(menuButton(app, "Recette « Salade niçoise »").exists)
    XCTAssertTrue(ratatouille.frame.minY < menuButton(app, "Recette « Salade niçoise »").frame.minY)
    capture(app, "recette-liste-1-menu-deux-recettes")
    ratatouille.tap()

    // Feuille à mi-hauteur : la part de la recette, puis la ligne entière ; l'ingrédient consulté surligné.
    let sheet = recipeSheet(app)
    let use = sheet.descendants(matching: .any)["recipeUse"]
    XCTAssertTrue(use.waitForExistence(timeout: 10))
    XCTAssertEqual(
      use.label, "Pour cette recette : 4 pièce(s) de tomates, sur 6 dans la liste, le reste : Salade niçoise")
    XCTAssertTrue(app.navigationBars["Ratatouille"].exists)
    capture(app, "recette-liste-2-feuille")
    // Tirée vers le haut, la feuille montre les ingrédients, celui consulté marqué.
    let highlighted = sheet.descendants(matching: .any)["recipe.highlighted.1"]
    for _ in 0..<4 where !(highlighted.exists && highlighted.isHittable) { sheet.swipeUp(velocity: .slow) }
    XCTAssertEqual(highlighted.label, "Tomates, 4 pièce(s), ingrédient consulté")
    capture(app, "recette-liste-2b-feuille-agrandie")
    let other = sheet.buttons["recipeOther.0"]
    for _ in 0..<4 where !other.isHittable { sheet.swipeDown(velocity: .slow) }

    // « Aussi dans » : la salade remplace la ratatouille, sans refermer la feuille.
    XCTAssertTrue(other.waitForExistence(timeout: 5))
    XCTAssertEqual(other.label, "Salade niçoise, 2 pièce(s)")
    other.tap()
    XCTAssertTrue(app.navigationBars["Salade niçoise"].waitForExistence(timeout: 10))
    XCTAssertTrue(use.label.hasPrefix("Pour cette recette : 2 pièce(s) de tomates"), use.label)
    XCTAssertTrue(sheet.descendants(matching: .any)["recipe.highlighted.0"].exists)

    // Fermée : le mode courses est intact, même compte, et la coche marche toujours.
    app.buttons["closeRecipe"].tap()
    XCTAssertTrue(use.waitForNonExistence(timeout: 10))
    XCTAssertTrue(app.buttons["finish"].exists)
    XCTAssertEqual(header.label, remaining)
    tap(item(app, "Tomates, 6"), until: app.buttons["undo"])
    XCTAssertEqual(app.staticTexts.matching(identifier: "undoMessage").firstMatch.label, "Tomates coché")
  }

  @MainActor
  func testCheckedAndNotFoundRowsOfferTheirRecipesOnly() {
    let app = enterShoppingWithRecipes(recipes: "served")
    // Introuvable : la recette seule, sans « Pas trouvé » ni « Quantité ».
    let basil = item(app, "Basilic, 1")
    let notFound = menuButton(app, "Pas trouvé")
    longPress(basil, app, until: notFound)
    XCTAssertTrue(menuButton(app, "Recette « Ratatouille »").exists)
    notFound.tap()
    let missing = shoppingRow(app, "==", "Basilic, 1", "introuvable")
    let recipe = menuButton(app, "Recette « Ratatouille »")
    longPress(missing, app, until: recipe)
    XCTAssertFalse(app.buttons["Quantité"].exists)
    XCTAssertFalse(app.buttons["Pas trouvé"].exists)
    capture(app, "recette-liste-3-introuvable")
    recipe.tap()
    XCTAssertTrue(recipeSheet(app).descendants(matching: .any)["recipe.highlighted.2"].waitForExistence(timeout: 10))
    app.buttons["closeRecipe"].tap()
    XCTAssertTrue(app.buttons["closeRecipe"].waitForNonExistence(timeout: 10))

    // Cochée (dans le panier) : la recette seule.
    let basket = app.descendants(matching: .any)["basket"]
    reveal(basket, in: app, betweenBars: true)
    basket.tap()
    let comte = shoppingRow(app, "BEGINSWITH", "Comté", "coché")
    let gratin = menuButton(app, "Recette « Gratin dauphinois »")
    // Appui reçu comme un toucher (constaté en CI sur iOS 18, run 48715905138) : le toucher décoche le comté, qui
    // quitte le panier. On le recoche et on rouvre le panier avant l'essai suivant.
    let restoreComte = {
      guard !comte.exists else { return }
      let unchecked = self.shoppingRow(app, "BEGINSWITH", "Comté", "non coché")
      if unchecked.exists {
        self.reveal(unchecked, in: app, betweenBars: true)
        unchecked.tap()
      }
      if !comte.waitForExistence(timeout: 3) {
        let toggle = app.buttons["basket"]
        self.reveal(toggle, in: app, betweenBars: true)
        toggle.tap()
      }
      XCTAssertTrue(comte.waitForExistence(timeout: 5), "comté coché attendu dans le panier")
    }
    longPress(comte, app, until: gratin, restore: restoreComte)
    XCTAssertFalse(app.buttons["Quantité"].exists)
    gratin.tap()
    let use = recipeSheet(app).descendants(matching: .any)["recipeUse"]
    XCTAssertTrue(use.waitForExistence(timeout: 10))
    XCTAssertEqual(use.label, "Pour cette recette : 200 g de comté, sur 200 g dans la liste")
  }

  @MainActor
  func testARowWithoutRecipeKeepsTodaysMenu() {
    let app = enterShoppingWithRecipes(recipes: "served")
    let quantity = app.buttons["Quantité"]
    longPress(item(app, "Lait entier, 2"), app, until: quantity)
    XCTAssertFalse(menuButton(app, "Recette").exists)
    XCTAssertFalse(menuButton(app, "Recettes").exists)
  }

  /// Hors connexion, recettes jamais chargées, liste issue des menus (le cache des menus le dit) : entrée inactive.
  @MainActor
  func testOfflineWithoutCacheSaysRecipesAreUnavailable() {
    let app = enterShoppingWithRecipes(recipes: "offline", menus: "fresh") { app in
      // Écran Menus ouvert une fois : son cache rattache la liste à un lot.
      let menus = app.buttons["menusCalendar"]
      XCTAssertTrue(menus.waitForExistence(timeout: 15))
      menus.tap()
      XCTAssertTrue(
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
          .waitForExistence(timeout: 15))
      tap(app.buttons["Fermer"].firstMatch, until: app.buttons["menusCalendar"])
    }
    let unavailable = menuButton(app, "Recettes indisponibles")
    longPress(item(app, "Tomates, 6"), app, until: unavailable)
    XCTAssertFalse(unavailable.isEnabled)
    capture(app, "recette-liste-4-hors-ligne")
  }
}
