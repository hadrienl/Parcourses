import XCTest

/// Écran Menus « Marché », vue jour et état vide (#202, lot 3), sur les menus en mémoire de `UITestSharingGateway`
/// (`PARCOURSES_TEST_MENUS` : « Spaghetti bolognaise » aujourd'hui, 35 min, 2 parts ; « Gratin de courgettes »
/// demain, prêt, 20 + 30 min, 4 parts). Menus et Recettes sont des onglets (#212) ; les requêtes restent bornées à leur
/// conteneur : les autres onglets restent dans la hiérarchie.
nonisolated final class MenusUITests: ParcoursesUITestCase {
  @MainActor
  private func launchWithMenus(_ variant: String = "fresh") -> XCUIApplication {
    launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": variant])
  }

  /// « mercredi 10 décembre », comme `MenuWeek.fullName`.
  private static func fullName(_ date: Date) -> String {
    date.formatted(
      Date.FormatStyle(date: .omitted, time: .omitted, locale: Locale(identifier: "fr_FR")).weekday(.wide).day()
        .month(.wide))
  }

  private static let tomorrow = Calendar.current.date(byAdding: .day, value: 1, to: .now) ?? .now

  /// « Demain » de la carte « Aujourd'hui » : vue jour de demain, durées détaillées, jour précédent, « Cuisiner ».
  @MainActor
  func testTomorrowOpensItsDayView() {
    let app = launchWithMenus()
    let tomorrow = app.buttons["tonightTomorrow"]
    XCTAssertTrue(tomorrow.waitForExistence(timeout: 15))
    reveal(tomorrow, in: app)
    tomorrow.tap()

    let day = app.descendants(matching: .any)["menuDay"]
    XCTAssertTrue(day.waitForExistence(timeout: 15))
    let header = day.descendants(matching: .any)["menuDayHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    XCTAssertTrue(header.label.hasPrefix(Self.fullName(Self.tomorrow)), header.label)
    XCTAssertTrue(header.label.hasSuffix("1 plat · courses faites"), header.label)
    let dish = day.descendants(matching: .any)
      .matching(NSPredicate(format: "identifier BEGINSWITH 'dayDish.'")).firstMatch
    XCTAssertTrue(dish.waitForExistence(timeout: 15))
    XCTAssertEqual(
      dish.label,
      "Gratin de courgettes, préparation 20 minutes, cuisson 30 minutes, 4 parts, prêt à cuisiner")
    capture(app, "menus-jour-demain")

    // Jour précédent : aujourd'hui, avec le plat du soir.
    app.buttons["menuDayPrevious"].tap()
    // Attendre que l'en-tête ait suivi, puis viser le plat d'aujourd'hui par son identifiant.
    expectation(for: NSPredicate(format: "label CONTAINS %@", "aujourd'hui"), evaluatedWith: header)
    waitForExpectations(timeout: 10)
    let cook = day.buttons["dayCook.77777777-7777-4777-8777-777777777777"]
    reveal(cook, in: app)
    cook.tap()
    let recipe = app.descendants(matching: .any)["recipeDetail"]
    XCTAssertTrue(recipe.waitForExistence(timeout: 15))
    XCTAssertTrue(app.navigationBars["Spaghetti bolognaise"].exists)
  }

  /// Un appui sur un jour de la bande de la semaine ouvre sa vue jour.
  @MainActor
  func testWeekDayOpensItsDayView() {
    let app = launchWithMenus()
    let today = app.buttons.matching(
      NSPredicate(format: "identifier BEGINSWITH 'weekDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    XCTAssertTrue(today.waitForExistence(timeout: 15))
    reveal(today, in: app)
    today.tap()
    let header = app.descendants(matching: .any)["menuDayHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    XCTAssertTrue(header.label.hasPrefix(Self.fullName(.now) + ", aujourd'hui"), header.label)
    XCTAssertTrue(header.label.hasSuffix("1 plat"), header.label)
  }

  /// Semaine : titre, plat du soir avec durée, « Soirée libre », semaine suivante puis retour, titre d'un jour qui
  /// ouvre sa vue ; une recette dont toutes les étapes sont cochées devient « Cuisiné ».
  @MainActor
  func testWeekNavigationAndCookedBadge() {
    let app = launchWithMenus()
    openTab("Menus", in: app)
    let week = app.descendants(matching: .any)["menusWeek"]
    XCTAssertTrue(week.waitForExistence(timeout: 15))
    XCTAssertEqual(week.staticTexts["menusWeekTitle"].label, "Cette semaine")
    let meal = week.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    XCTAssertTrue(meal.waitForExistence(timeout: 15))
    XCTAssertEqual(meal.label, "Spaghetti bolognaise, 35 minutes, 2 parts")
    capture(app, "menus-semaine")

    // Semaine suivante, puis retour à la semaine en cours.
    week.buttons["menusNextWeek"].tap()
    XCTAssertEqual(week.staticTexts["menusWeekTitle"].label, "Semaine prochaine")
    let back = week.buttons["menusThisWeek"]
    XCTAssertTrue(back.waitForExistence(timeout: 5))
    back.tap()
    XCTAssertEqual(week.staticTexts["menusWeekTitle"].label, "Cette semaine")

    // Toutes les étapes cochées : « Cuisiné » sur la carte, au retour de la recette.
    reveal(meal, in: app)
    meal.tap()
    let recipe = app.descendants(matching: .any)["recipeDetail"]
    XCTAssertTrue(recipe.waitForExistence(timeout: 15))
    // Par la barre basse (#202) : une étape touchée dans la liste peut rester sous cette barre (iOS 18, run
    // 48983678678).
    let stepDone = app.buttons["recipe.stepDone"]
    for _ in 0..<3 {
      XCTAssertTrue(stepDone.waitForExistence(timeout: 5))
      stepDone.tap()
    }
    // Carte de fin en bas d'une liste paresseuse : amenée à l'écran avant d'être cherchée (iOS 18, run 48986128685).
    let finished = recipe.descendants(matching: .any)["recipe.finished"]
    reveal(finished, in: app)
    XCTAssertTrue(finished.exists)
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    let cooked = week.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    XCTAssertTrue(cooked.waitForExistence(timeout: 15))
    XCTAssertEqual(cooked.label, "Spaghetti bolognaise, 35 minutes, 2 parts, cuisiné")

    // Titre du jour : vue jour.
    let title = week.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'menusDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    reveal(title, in: app)
    title.tap()
    XCTAssertTrue(app.descendants(matching: .any)["menuDayHeader"].waitForExistence(timeout: 15))

    // Retour à l'accueil, puis jour ouvert depuis sa bande : la vue jour, première de la pile Menus, montre
    // « Cuisiné » elle aussi.
    openTab("Aujourd'hui", in: app)
    let today = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'weekDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    XCTAssertTrue(today.waitForExistence(timeout: 15))
    today.tap()
    let dish = app.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'dayDish.' AND label BEGINSWITH %@", "Spaghetti bolognaise")
    ).firstMatch
    XCTAssertTrue(dish.waitForExistence(timeout: 15))
    XCTAssertTrue(dish.label.hasSuffix(", cuisiné"), dish.label)
  }

  /// Sans calendrier : état vide illustré ; « Connecter mon agent » ouvre les agents autorisés.
  @MainActor
  func testEmptyState() {
    let app = launchWithMenus("empty")
    openTab("Menus", in: app)
    XCTAssertTrue(app.staticTexts["Votre semaine en un coup d'œil"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["menusCreateCalendar"].exists)
    XCTAssertFalse(app.buttons["menusShopping"].exists)
    capture(app, "menus-vide")
    app.buttons["menusConnectAgent"].tap()
    XCTAssertTrue(app.navigationBars["Agents autorisés"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["Aucun agent connecté pour l’instant."].waitForExistence(timeout: 15))
    for tag in ["agentsConnectClaude", "agentsConnectCodex", "agentsConnectChatGPT", "agentsConnectOther"] {
      XCTAssertTrue(app.buttons[tag].exists, tag)
    }
    // Codex (#158, lot 1) : une seule commande, copiée avec une confirmation.
    app.buttons["agentsConnectCodex"].tap()
    let command = app.staticTexts["agentsCodexCommand"]
    XCTAssertTrue(command.waitForExistence(timeout: 15))
    XCTAssertEqual(
      command.label, "codex mcp add parcourses --url https://parcourses.test/functions/v1/menus-mcp")
    capture(app, "agents-codex")
    let copy = app.buttons["agentsCodexCopy"]
    reveal(copy, in: app)
    copy.tap()
    XCTAssertTrue(app.descendants(matching: .any)["agentsCopied"].waitForExistence(timeout: 15))
    app.navigationBars.buttons.element(boundBy: 0).tap()
    app.buttons["agentsConnectClaude"].tap()
    XCTAssertTrue(app.buttons["agentsClaudeOpen"].waitForExistence(timeout: 15))
  }

  @MainActor
  func testCodexPersonalToken() {
    let app = launchWithMenus("token")
    openTab("Menus", in: app)
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    app.buttons["agentsConnectCodex"].tap()
    app.buttons["agentsCreateToken"].tap()
    // Lecture des favoris (#235) : proposée, décochée ; la passerelle de test refuse un jeton qui l'accorderait.
    let consent = app.switches["agentsTokenFavorites"]
    reveal(consent, in: app)
    XCTAssertEqual(consent.value as? String, "0")
    let submit = app.buttons["agentsTokenSubmit"]
    reveal(submit, in: app)
    XCTAssertTrue(submit.isEnabled)
    submit.tap()
    XCTAssertTrue(app.navigationBars["Jeton créé"].waitForExistence(timeout: 15))
    let copy = app.buttons["Copier le jeton"]
    XCTAssertTrue(copy.exists)
    copy.tap()
    XCTAssertTrue(app.staticTexts["Copié pour 10 minutes"].waitForExistence(timeout: 15))
    app.navigationBars.buttons.element(boundBy: 0).tap()
    XCTAssertTrue(app.buttons["agentsCreateToken"].waitForExistence(timeout: 15))
    app.buttons["agentsCreateToken"].tap()
    XCTAssertTrue(app.buttons["agentsTokenSubmit"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["Copier le jeton"].exists)
    app.navigationBars.buttons.element(boundBy: 0).tap()
    app.navigationBars.buttons.element(boundBy: 0).tap()
    let hint = app.staticTexts["Jeton pcs_aaaa…"]
    reveal(hint, in: app)
    XCTAssertTrue(hint.exists)
    let revoke = app.buttons["Révoquer"]
    reveal(revoke, in: app)
    revoke.tap()
    XCTAssertTrue(app.buttons["Actions du calendrier"].waitForExistence(timeout: 15))
  }

  /// Carnet de recettes (#202, lot 3, PR C), onglet Recettes (#212) : filtre « Toutes », libellé lu d'une carte,
  /// recherche par ingrédient, appui qui ouvre la recette par-dessus le carnet.
  @MainActor
  func testRecipeBook() {
    let app = launchWithMenus()
    openTab("Recettes", in: app)
    let reopened = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(reopened.waitForExistence(timeout: 15))
    let all = reopened.buttons["recipeBookFilter.all"]
    reveal(all, in: app)
    all.tap()
    XCTAssertTrue(all.isSelected)
    let spaghetti = reopened.buttons["recipeCard.Spaghetti bolognaise"]
    let gratin = reopened.buttons["recipeCard.Gratin de courgettes"]
    XCTAssertTrue(spaghetti.waitForExistence(timeout: 10))
    XCTAssertTrue(spaghetti.label.hasPrefix("Spaghetti bolognaise, 35 minutes, 2 parts, prévue aujourd'hui"))
    XCTAssertTrue(spaghetti.label.contains("Ingrédients principaux :"))
    XCTAssertTrue(gratin.exists)
    capture(app, "carnet")

    // Recherche par ingrédient : « emmental » ne garde que le gratin.
    let search = app.searchFields.firstMatch
    XCTAssertTrue(search.waitForExistence(timeout: 10))
    search.tap()
    search.typeText("emmental")
    XCTAssertTrue(spaghetti.waitForNonExistence(timeout: 10))
    XCTAssertTrue(gratin.exists)
    gratin.tap()
    XCTAssertTrue(app.navigationBars["Gratin de courgettes"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.descendants(matching: .any)["recipeDetail"].exists)
  }

  /// Recettes favorites (#235) : « Favoris » choisi d'office et vide, cœur d'une recette, copie dans le carnet, retrait
  /// confirmé depuis la copie.
  @MainActor
  func testRecipeFavorites() {
    let app = launchWithMenus()
    openTab("Recettes", in: app)
    let book = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(book.waitForExistence(timeout: 15))
    XCTAssertTrue(book.buttons["recipeBookFilter.favorites"].isSelected)
    let showAll = app.buttons["recipeBookFavoritesEmpty.all"]
    XCTAssertTrue(showAll.waitForExistence(timeout: 10))
    showAll.tap()
    let spaghetti = book.buttons["recipeCard.Spaghetti bolognaise"]
    XCTAssertTrue(spaghetti.waitForExistence(timeout: 10))
    spaghetti.tap()

    let bar = app.navigationBars["Spaghetti bolognaise"]
    let heart = bar.buttons["recipe.favorite"]
    XCTAssertTrue(heart.waitForExistence(timeout: 15))
    XCTAssertEqual(heart.value as? String, "Pas dans les favoris")
    heart.tap()
    let filled = XCTNSPredicateExpectation(
      predicate: NSPredicate(format: "value == %@", "Dans les favoris"), object: heart)
    XCTAssertEqual(XCTWaiter.wait(for: [filled], timeout: 15), .completed, "le cœur se remplit après l'enregistrement")
    bar.buttons["Fermer"].tap()

    let favorites = book.buttons["recipeBookFilter.favorites"]
    reveal(favorites, in: app)
    favorites.tap()
    let card = book.buttons["favoriteCard.Spaghetti bolognaise"]
    XCTAssertTrue(card.waitForExistence(timeout: 10))
    XCTAssertTrue(card.label.hasPrefix("Spaghetti bolognaise, 35 min · 2 parts, avec Bœuf haché"))
    capture(app, "carnet-favoris")
    card.tap()

    // La copie : retirer le favori demande confirmation, puis la feuille se ferme d'elle-même.
    let copyHeart = app.navigationBars["Spaghetti bolognaise"].buttons["recipe.favorite"]
    XCTAssertTrue(copyHeart.waitForExistence(timeout: 15))
    XCTAssertEqual(copyHeart.value as? String, "Dans les favoris")
    copyHeart.tap()
    let remove = app.buttons["Retirer des favoris"].firstMatch
    XCTAssertTrue(remove.waitForExistence(timeout: 10))
    remove.tap()
    XCTAssertTrue(app.buttons["recipeBookFavoritesEmpty.all"].waitForExistence(timeout: 15))
  }

}
