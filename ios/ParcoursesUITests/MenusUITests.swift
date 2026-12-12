import XCTest

/// Écran Menus « Marché », vue jour et état vide (#202, lot 3), sur les menus en mémoire de `UITestSharingGateway`
/// (`PARCOURSES_TEST_MENUS` : « Spaghetti bolognaise » aujourd'hui, 35 min, 2 parts ; « Gratin de courgettes »
/// demain, prêt, 20 + 30 min, 4 parts). Les requêtes de la feuille sont bornées à leur conteneur : l'accueil reste dans
/// la hiérarchie derrière elle (#201).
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

  /// « Demain » de la carte « Ce soir » : vue jour de demain, durées détaillées, jour précédent, « Cuisiner ».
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
    let menus = app.buttons["menusCalendar"]
    XCTAssertTrue(menus.waitForExistence(timeout: 15))
    menus.tap()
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
    XCTAssertTrue(recipe.descendants(matching: .any)["recipe.finished"].waitForExistence(timeout: 5))
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    XCTAssertTrue(recipe.waitForNonExistence(timeout: 15))
    let cooked = week.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    XCTAssertTrue(cooked.waitForExistence(timeout: 15))
    XCTAssertEqual(cooked.label, "Spaghetti bolognaise, 35 minutes, 2 parts, cuisiné")

    // Titre du jour : vue jour.
    let title = week.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'menusDay.' AND label CONTAINS %@", "ce soir")
    ).firstMatch
    reveal(title, in: app)
    title.tap()
    XCTAssertTrue(app.descendants(matching: .any)["menuDayHeader"].waitForExistence(timeout: 15))

    // Menus fermés, puis jour ouvert depuis la bande de l'accueil : la vue jour, première de la pile, montre
    // « Cuisiné » elle aussi.
    let dayView = app.descendants(matching: .any)["menuDay"]
    dayView.swipeDown(velocity: .fast)
    XCTAssertTrue(dayView.waitForNonExistence(timeout: 15))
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
    let menus = app.buttons["menusCalendar"]
    XCTAssertTrue(menus.waitForExistence(timeout: 15))
    menus.tap()
    XCTAssertTrue(app.staticTexts["Votre semaine en un coup d'œil"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["menusCreateCalendar"].exists)
    XCTAssertFalse(app.buttons["menusShopping"].exists)
    capture(app, "menus-vide")
    app.buttons["menusConnectAgent"].tap()
    XCTAssertTrue(app.navigationBars["Agents autorisés"].waitForExistence(timeout: 15))
  }

  /// Carnet de recettes (#202, lot 3, PR C) : depuis l'écran Menus puis depuis l'accueil ; filtre « Toutes »,
  /// libellé lu d'une carte, recherche par ingrédient, appui qui ouvre la recette.
  @MainActor
  func testRecipeBook() {
    var app = launchWithMenus()
    let menus = app.buttons["menusCalendar"]
    XCTAssertTrue(menus.waitForExistence(timeout: 15))
    menus.tap()
    let open = app.buttons["menusRecipes"]
    XCTAssertTrue(open.waitForExistence(timeout: 15))
    open.tap()
    let book = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(book.waitForExistence(timeout: 15))
    XCTAssertTrue(book.buttons["recipeBookFilter.all"].waitForExistence(timeout: 10))

    // Depuis l'accueil, après relance : « Carnet de recettes », sous la semaine.
    app.terminate()
    app = launchWithMenus()
    let home = app.buttons["homeRecipes"]
    reveal(home, in: app)
    home.tap()
    let reopened = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(reopened.waitForExistence(timeout: 15))
    let all = reopened.buttons["recipeBookFilter.all"]
    reveal(all, in: app)
    all.tap()
    XCTAssertTrue(all.isSelected)
    let spaghetti = reopened.buttons["recipeCard.Spaghetti bolognaise"]
    let gratin = reopened.buttons["recipeCard.Gratin de courgettes"]
    XCTAssertTrue(spaghetti.waitForExistence(timeout: 10))
    XCTAssertTrue(spaghetti.label.hasPrefix("Spaghetti bolognaise, 35 minutes, 2 parts, prévue ce soir"))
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
}
