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
    // Sans les boutons de la barre d'onglets (#212), restés dans la hiérarchie sous le mode courses : « Recettes »
    // commence comme « Recette « … » ». Aucune entrée du menu ne s'appelle exactement comme un onglet (« Recettes
    // (n) », « Recettes indisponibles »).
    app.buttons.matching(
      NSPredicate(format: "label BEGINSWITH %@ AND NOT (label IN %@)", prefix, Self.tabLabels)
    ).firstMatch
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

  /// Ferme un menu contextuel ouvert (ou rien, s'il n'y en a pas) par un toucher en haut de l'écran.
  @MainActor
  func dismissMenu(_ app: XCUIApplication) {
    // Sur le titre, sous la Dynamic Island : plus haut, l'appui s'y perdait sur iPhone 15 et le menu restait ouvert.
    app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.11)).tap()
    Thread.sleep(forTimeInterval: 1)
  }

  /// Durée de la bannière « Annuler » dans l'app, pour les tests qui attendent sa fin : les 60 s des autres tests
  /// coûteraient une minute à chaque attente.
  static let shortUndo = 4

  /// Fin de la bannière « Annuler ». En partant, elle fait descendre la liste : un appui visé juste avant tombe sur la
  /// ligne du dessus (« Basilic » au lieu du panier, resté replié, run 49798253406, iOS 27.2). À appeler une fois
  /// l'effet de l'action visible, donc la bannière affichée.
  @MainActor
  func waitForUndoToLeave(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    XCTAssertTrue(
      app.buttons["undo"].waitForNonExistence(timeout: 15), "bannière « Annuler » encore affichée", file: file,
      line: line)
  }

  /// « Pas trouvé » dans le menu ouvert du basilic, jusqu'à la fin de la bannière.
  @MainActor
  func markBasilNotFound(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    menuButton(app, "Pas trouvé").tap()
    XCTAssertTrue(
      shoppingRow(app, "BEGINSWITH", "Basilic, 1", "introuvable").waitForExistence(timeout: 15),
      "basilic pas passé dans « Introuvable »", file: file, line: line)
    waitForUndoToLeave(app, file: file, line: line)
  }

  /// Déplie le panier et vérifie qu'il s'est ouvert : une ligne cochée apparaît, absente tant qu'il est replié.
  @MainActor
  func openBasket(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    waitForUndoToLeave(app, file: file, line: line)
    let checked = app.collectionViews["shoppingList"].descendants(matching: .any)
      .matching(NSPredicate(format: "value == %@", "coché")).firstMatch
    XCTAssertFalse(checked.exists, "ligne cochée visible, panier replié", file: file, line: line)
    let basket = app.descendants(matching: .any)["basket"]
    reveal(basket, in: app, betweenBars: true, file: file, line: line)
    basket.tap()
    XCTAssertTrue(checked.waitForExistence(timeout: 15), "panier resté replié", file: file, line: line)
  }

  /// Issue d'un appui long.
  enum PressOutcome { case menu, noMenu, changed }

  /// Un appui long sur la ligne `label` (préfixe du libellé) dans l'état `state`. Menu ouvert avec l'entrée attendue :
  /// `.menu`. Sinon, le menu éventuel est fermé, puis la ligne est retrouvée par son libellé seul, quel que soit son
  /// état (le toucher qui ferme le menu peut faire défiler la liste), et son état est vérifié : l'appui ne doit pas
  /// l'avoir changé.
  @MainActor
  @discardableResult
  func pressOnce(
    _ label: String, _ state: String, _ app: XCUIApplication, until entry: XCUIElement,
    file: StaticString = #filePath, line: UInt = #line
  ) -> PressOutcome {
    let element = shoppingRow(app, "BEGINSWITH", label, state)
    reveal(element, in: app, betweenBars: true, file: file, line: line)
    element.press(forDuration: 1.2)
    if entry.waitForExistence(timeout: 5) { return .menu }
    dismissMenu(app)
    let anyState = app.collectionViews["shoppingList"].descendants(matching: .any)
      .matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
    reveal(anyState, in: app, file: file, line: line)
    let value = anyState.value as? String
    XCTAssertEqual(value, state, "l'appui long a changé l'état de la ligne « \(label) »", file: file, line: line)
    return value == state ? .noMenu : .changed
  }

  /// Appui long sur la ligne, puis l'entrée du menu attendue. Un essai sans menu est repris, jusqu'à trois fois : en
  /// CI sur iOS 18 (animations actives), l'appui synthétisé par XCUITest n'ouvre parfois pas le menu (run
  /// 48715905138). Rien n'est réparé entre deux essais : `pressOnce` échoue si l'appui a changé l'état de la ligne.
  @MainActor
  func longPress(
    _ label: String, state: String = "non coché", _ app: XCUIApplication, until entry: XCUIElement,
    file: StaticString = #filePath, line: UInt = #line
  ) {
    for _ in 0..<3 {
      switch pressOnce(label, state, app, until: entry, file: file, line: line) {
      case .menu, .changed: return
      case .noMenu: continue
      }
    }
    XCTFail("entrée de menu attendue : \(entry)", file: file, line: line)
  }

  /// Appuis longs répétés sur une ligne : aucun ne doit changer son état, menu ouvert ou non. Le nombre de menus
  /// ouverts est écrit dans le journal (`LONGPRESS[…]`), pour suivre la fréquence des appuis sans menu. `hasMenu` :
  /// faux pour une ligne sans menu, où aucun appui ne doit l'ouvrir.
  @MainActor
  func repeatLongPress(
    _ name: String, _ label: String, _ state: String, _ app: XCUIApplication, until entry: XCUIElement, times: Int,
    hasMenu: Bool = true, file: StaticString = #filePath, line: UInt = #line
  ) {
    var opened = 0
    for attempt in 1...times {
      switch pressOnce(label, state, app, until: entry, file: file, line: line) {
      case .menu:
        opened += 1
        dismissMenu(app)
        XCTAssertTrue(entry.waitForNonExistence(timeout: 5), "menu resté ouvert", file: file, line: line)
      case .noMenu:
        break
      case .changed:
        print("LONGPRESS[\(name)] état changé à l'appui \(attempt)/\(times), menu ouvert \(opened) fois avant")
        return
      }
    }
    print("LONGPRESS[\(name)] menu ouvert \(opened)/\(times), état inchangé")
    if hasMenu {
      XCTAssertGreaterThan(opened, 0, "aucun menu ouvert sur « \(name) »", file: file, line: line)
    } else {
      XCTAssertEqual(opened, 0, "menu ouvert sur « \(name) », sans menu attendu", file: file, line: line)
    }
  }

  /// Rappel touché pendant les courses (#235) : la recette s'ouvre par-dessus, même si une feuille des courses est
  /// ouverte ; la fermer ramène aux courses, inchangées.
  @MainActor
  func testReminderOpensItsRecipeOverShopping() {
    let app = enterShoppingWithRecipes(
      recipes: "served", menus: "fresh",
      settings: ["PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777"])
    let header = app.descendants(matching: .any)["shoppingHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    let remaining = header.label
    let recipe = app.navigationBars["Spaghetti bolognaise"]

    func returnFromReminder() {
      XCUIDevice.shared.press(.home)
      XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
      app.activate()
      XCTAssertTrue(recipe.waitForExistence(timeout: 20))
      XCTAssertTrue(recipe.buttons["recipe.favorite"].isHittable)
    }

    returnFromReminder()
    capture(app, "rappel-par-dessus-les-courses")
    recipe.buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.buttons["finish"].isHittable)
    XCTAssertEqual(header.label, remaining)

    // Recette d'un article déjà ouverte : elle laisse la place.
    let ratatouille = menuButton(app, "Recette « Ratatouille »")
    longPress("Tomates, 6", app, until: ratatouille)
    ratatouille.tap()
    XCTAssertTrue(recipeSheet(app).descendants(matching: .any)["recipeUse"].waitForExistence(timeout: 10))
    returnFromReminder()
    recipe.buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    XCTAssertFalse(app.descendants(matching: .any)["recipeUse"].exists)
    XCTAssertTrue(app.buttons["finish"].isHittable)
    XCTAssertEqual(header.label, remaining)
  }

  /// Alerte d'un minuteur touchée pendant les courses (#243) : sa recette s'ouvre par-dessus, à l'étape, sans question ;
  /// la fermer ramène aux courses, inchangées.
  @MainActor
  func testTimerAlertOpensItsStepOverShopping() {
    let app = enterShoppingWithRecipes(
      recipes: "served", menus: "fresh",
      settings: [
        "PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777",
        "PARCOURSES_TEST_NOTIFIED_STEP": "2", "PARCOURSES_TEST_NOTIFIED_REVISION": "1",
      ])
    let header = app.descendants(matching: .any)["shoppingHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    let remaining = header.label
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
    app.activate()
    let recipe = app.navigationBars["Spaghetti bolognaise"]
    XCTAssertTrue(recipe.waitForExistence(timeout: 20))
    let step = app.switches["recipe.step.2"]
    expectation(for: NSPredicate(format: "exists == true AND isHittable == true"), evaluatedWith: step)
    waitForExpectations(timeout: 15)
    recipe.buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.buttons["finish"].isHittable)
    XCTAssertEqual(header.label, remaining)
  }

  /// D'un rappel à l'autre pendant les courses, puis visite expirée sous la recette : la recette laisse la place à la
  /// décision, et les courses se terminent normalement.
  @MainActor
  func testReminderRecipeIsReplacedThenLeavesRoomForTheExpiredVisit() {
    let app = enterShoppingWithRecipes(
      recipes: "served", menus: "fresh",
      settings: [
        "PARCOURSES_TEST_NOTIFIED_ENTRY":
          "77777777-7777-4777-8777-777777777777,77777777-7777-4777-8777-777777777778",
        "PARCOURSES_TEST_SHOPPING_EXPIRES_AT_RETURN": "3",
      ])
    func leaveAndReturn() {
      XCUIDevice.shared.press(.home)
      XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
      app.activate()
    }
    let gratin = app.navigationBars["Gratin de courgettes"]
    leaveAndReturn()
    XCTAssertTrue(app.navigationBars["Spaghetti bolognaise"].waitForExistence(timeout: 20))
    leaveAndReturn()
    XCTAssertTrue(gratin.waitForExistence(timeout: 20))
    XCTAssertFalse(app.navigationBars["Spaghetti bolognaise"].exists)

    // Troisième retour : visite expirée. Le même rappel, touché encore, attend la décision.
    leaveAndReturn()
    let keep = app.buttons["keepRemaining"]
    XCTAssertTrue(keep.waitForExistence(timeout: 20), "la décision s'affiche à la place de la recette")
    XCTAssertTrue(gratin.waitForNonExistence(timeout: 10))
    XCTAssertTrue(keep.isHittable)
    keep.tap()
    XCTAssertTrue(gratin.waitForExistence(timeout: 20), "la recette s'ouvre une fois la décision prise")
    gratin.buttons["Fermer"].tap()
    XCTAssertTrue(gratin.waitForNonExistence(timeout: 15))
  }

  @MainActor
  func testLongPressOpensTheRecipeOverTheListAndShoppingGoesOn() {
    let app = enterShoppingWithRecipes(recipes: "served")
    let header = app.descendants(matching: .any)["shoppingHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    let remaining = header.label

    // Deux recettes : actions existantes d'abord, puis une entrée par recette, dans l'ordre du menu.
    let ratatouille = menuButton(app, "Recette « Ratatouille »")
    longPress("Tomates, 6", app, until: ratatouille)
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
    // Feuille à mi-hauteur ou grande : arrêt dès que la ligne est atteinte, un glissé de trop la fermerait.
    for _ in 0..<5 where !(other.exists && other.isHittable) { heldDrag(sheet, by: 300) }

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
    let app = enterShoppingWithRecipes(recipes: "served", undoSeconds: Self.shortUndo)
    // Introuvable : la recette seule, sans « Pas trouvé » ni « Quantité ».
    longPress("Basilic, 1", app, until: menuButton(app, "Pas trouvé"))
    XCTAssertTrue(menuButton(app, "Recette « Ratatouille »").exists)
    markBasilNotFound(app)
    let recipe = menuButton(app, "Recette « Ratatouille »")
    longPress("Basilic, 1", state: "introuvable", app, until: recipe)
    XCTAssertFalse(app.buttons["Quantité"].exists)
    XCTAssertFalse(app.buttons["Pas trouvé"].exists)
    capture(app, "recette-liste-3-introuvable")
    recipe.tap()
    XCTAssertTrue(recipeSheet(app).descendants(matching: .any)["recipe.highlighted.2"].waitForExistence(timeout: 10))
    app.buttons["closeRecipe"].tap()
    XCTAssertTrue(app.buttons["closeRecipe"].waitForNonExistence(timeout: 10))

    // Cochée (dans le panier) : la recette seule.
    openBasket(app)
    let gratin = menuButton(app, "Recette « Gratin dauphinois »")
    longPress("Comté", state: "coché", app, until: gratin)
    XCTAssertFalse(app.buttons["Quantité"].exists)
    gratin.tap()
    let use = recipeSheet(app).descendants(matching: .any)["recipeUse"]
    XCTAssertTrue(use.waitForExistence(timeout: 10))
    XCTAssertEqual(use.label, "Pour cette recette : 200 g de comté, sur 200 g dans la liste")
  }

  /// Mode courses avec le lait coché (sans recette) et le panier déplié ; le basilic est introuvable si
  /// `basilNotFound`.
  @MainActor
  func enterShoppingForLongPresses(basilNotFound: Bool) -> XCUIApplication {
    let app = enterShoppingWithRecipes(recipes: "served", undoSeconds: Self.shortUndo)
    // L'effet attendu est le panier à deux articles, qui reste ; la bannière, courte ici, peut partir avant d'être lue.
    let twoInBasket = app.descendants(matching: .any).matching(identifier: "basket")
      .matching(NSPredicate(format: "label == %@", "Dans le panier (2)")).firstMatch
    tap(item(app, "Lait entier, 2"), until: twoInBasket)
    waitForUndoToLeave(app)
    if basilNotFound {
      longPress("Basilic, 1", app, until: menuButton(app, "Pas trouvé"))
      markBasilNotFound(app)
    }
    openBasket(app)
    return app
  }

  // Un appui long ne coche, ne décoche ni ne remet jamais un article, que le menu s'ouvre ou non : sur iOS 18, un appui
  // dont le menu ne s'ouvrait pas décochait le comté au relâcher (run 48715905138). Un test par sorte de ligne, avec le
  // même nombre d'appuis qu'avant : un appui coûte environ 17 s en CI, et les 55 appuis d'un seul test dépassaient le
  // plafond de 15 min par test (run 48834154895, où les 50 premiers avaient tous ouvert le menu sans changer la ligne).

  @MainActor
  func testLongPressNeverChangesAToBuyRow() {
    let app = enterShoppingForLongPresses(basilNotFound: false)
    repeatLongPress("à prendre", "Tomates, 6", "non coché", app, until: app.buttons["Quantité"], times: 10)
  }

  @MainActor
  func testLongPressNeverChangesANotFoundRow() {
    let app = enterShoppingForLongPresses(basilNotFound: true)
    repeatLongPress(
      "introuvable", "Basilic, 1", "introuvable", app, until: menuButton(app, "Recette « Ratatouille »"), times: 20)
  }

  @MainActor
  func testLongPressNeverChangesACheckedRow() {
    let app = enterShoppingForLongPresses(basilNotFound: false)
    repeatLongPress(
      "coché", "Comté", "coché", app, until: menuButton(app, "Recette « Gratin dauphinois »"), times: 20)
  }

  /// Une ligne cochée sans recette n'a pas de menu : l'appui long n'y fait rien (#181, décision 4).
  @MainActor
  func testLongPressNeverChangesACheckedRowWithoutMenu() {
    let app = enterShoppingForLongPresses(basilNotFound: false)
    repeatLongPress(
      "coché sans recette", "Lait entier", "coché", app,
      until: menuButton(app, "Recette"), times: 5, hasMenu: false)
  }

  @MainActor
  func testARowWithoutRecipeKeepsTodaysMenu() {
    let app = enterShoppingWithRecipes(recipes: "served")
    let quantity = app.buttons["Quantité"]
    longPress("Lait entier, 2", app, until: quantity)
    XCTAssertFalse(menuButton(app, "Recette").exists)
    XCTAssertFalse(menuButton(app, "Recettes").exists)
  }

  /// Hors connexion, recettes jamais chargées, liste issue des menus (le cache des menus le dit) : entrée inactive.
  @MainActor
  func testOfflineWithoutCacheSaysRecipesAreUnavailable() {
    let app = enterShoppingWithRecipes(recipes: "offline", menus: "fresh") { app in
      // Onglet Menus ouvert une fois : son cache rattache la liste à un lot.
      self.openTab("Menus", in: app)
      XCTAssertTrue(
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
          .waitForExistence(timeout: 15))
      self.openTab("Aujourd'hui", in: app)
    }
    let unavailable = menuButton(app, "Recettes indisponibles")
    longPress("Tomates, 6", app, until: unavailable)
    XCTAssertFalse(unavailable.isEnabled)
    capture(app, "recette-liste-4-hors-ligne")
  }
}
