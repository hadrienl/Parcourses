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

  /// Action en échec depuis le bas de la semaine : l'écran remonte à son message, même identique au précédent (#251).
  @MainActor
  func testASecondIdenticalFailureIsShownAgain() {
    let app = launchWithMenus()
    openTab("Menus", in: app)
    let week = app.descendants(matching: .any)["menusWeek"]
    XCTAssertTrue(week.waitForExistence(timeout: 15))
    let message = week.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "L’opération n’a pas abouti."))
      .firstMatch
    for attempt in 1...2 {
      week.swipeUp()
      week.swipeUp()
      if attempt == 2 { XCTAssertFalse(message.isHittable, "la semaine est défilée") }
      app.buttons["Actions du calendrier"].firstMatch.tap()
      let create = app.buttons["Nouveau calendrier"].firstMatch
      XCTAssertTrue(create.waitForExistence(timeout: 10))
      create.tap()
      let confirm = app.alerts.buttons["Créer"].firstMatch
      XCTAssertTrue(confirm.waitForExistence(timeout: 10))
      confirm.tap()
      XCTAssertTrue(message.waitForExistence(timeout: 15))
      expectation(for: NSPredicate(format: "isHittable == true"), evaluatedWith: message)
      waitForExpectations(timeout: 10)
    }
    capture(app, "menus-echec-repete")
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
    for tag in ["agentsConnectClaude", "agentsConnectGrok", "agentsConnectChatGPT", "agentsConnectOther"] {
      XCTAssertTrue(app.buttons[tag].exists, tag)
    }
    XCTAssertFalse(app.staticTexts["Codex"].exists)
    // Grok (#313) : la marche à suivre et l'adresse, copiée avec une confirmation.
    app.buttons["agentsConnectGrok"].tap()
    let endpoint = app.staticTexts["menusAgentsEndpoint"]
    XCTAssertTrue(endpoint.waitForExistence(timeout: 15))
    XCTAssertEqual(endpoint.label, "https://parcourses.test/functions/v1/menus-mcp")
    XCTAssertTrue(
      app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "grok.com/connectors")).firstMatch.exists)
    capture(app, "agents-grok")
    let copy = app.buttons["agentsEndpointCopy"]
    reveal(copy, in: app)
    copy.tap()
    XCTAssertTrue(app.descendants(matching: .any)["agentsCopied"].waitForExistence(timeout: 15))
    app.navigationBars.buttons.element(boundBy: 0).tap()
    app.buttons["agentsConnectClaude"].tap()
    XCTAssertTrue(app.buttons["agentsClaudeOpen"].waitForExistence(timeout: 15))
  }

  /// Approbation d'une connexion par le code court (#158, lot 2) : lecture seule précochée, confirmation exigée.
  @MainActor
  func testApproveConnectionByCode() {
    let app = launchWithMenus("token")
    approveByCode(app, favorites: false)
    XCTAssertFalse(app.staticTexts["Cet agent peut lire vos recettes favorites."].exists)
    capture(app, "agents-connexion-approuvee")
  }

  /// Favoris demandés à l'approbation (#235) : enregistrés ensuite ; un échec laisse la connexion valable et prévient.
  @MainActor
  func testApproveConnectionWithFavorites() {
    var app = launchWithMenus("token")
    approveByCode(app, favorites: true)
    XCTAssertTrue(app.staticTexts["Cet agent peut lire vos recettes favorites."].waitForExistence(timeout: 15))
    app.terminate()
    app = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token",
        "PARCOURSES_TEST_FAVORITES_FAILURE": "network",
      ])
    approveByCode(app, favorites: true)
    XCTAssertTrue(app.staticTexts["pairingFavoritesFailed"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["pairingResult"].label.hasPrefix("Connexion approuvée"))
    capture(app, "agents-connexion-favoris-echec")
  }

  /// Allume un interrupteur et le vérifie. Sur une machine de CI très lente, l'appui se perdait : la suite approuvait
  /// sans la case (run 50970598586). Refait une fois, seulement si l'interrupteur est resté éteint.
  @MainActor
  private func switchOn(_ element: XCUIElement, line: UInt = #line) {
    let isOn = NSPredicate(format: "value == %@", "1")
    for _ in 0..<2 where element.value as? String == "0" {
      element.switches.firstMatch.tap()
      _ = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: isOn, object: element)], timeout: 10)
    }
    XCTAssertEqual(element.value as? String, "1", "interrupteur allumé", line: line)
  }

  @MainActor
  private func approveByCode(_ app: XCUIApplication, favorites: Bool) {
    openTab("Menus", in: app)
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    let entry = app.buttons["agentsApprove"]
    reveal(entry, in: app)
    entry.tap()
    let field = app.textFields["pairingCodeField"]
    XCTAssertTrue(field.waitForExistence(timeout: 15))
    field.tap()
    field.typeText("7k3m-9qxz")
    app.buttons["pairingCodeSubmit"].tap()
    XCTAssertTrue(app.staticTexts["pairingClient"].waitForExistence(timeout: 15))
    let approve = app.buttons["pairingApprove"]
    reveal(approve, in: app)
    XCTAssertFalse(approve.isEnabled)
    let reads = app.switches["pairingFavorites"]
    reveal(reads, in: app)
    XCTAssertEqual(reads.value as? String, "0", "décochée par défaut")
    if favorites { switchOn(reads) }
    let confirm = app.switches["pairingConfirm"]
    reveal(confirm, in: app)
    switchOn(confirm)
    XCTAssertEqual(reads.value as? String, favorites ? "1" : "0", "choix gardé jusqu'à l'approbation")
    XCTAssertTrue(approve.isEnabled)
    approve.tap()
    XCTAssertTrue(app.staticTexts["pairingResult"].waitForExistence(timeout: 15))
  }

  @MainActor
  func testPersonalToken() {
    let app = launchWithMenus("token")
    openTab("Menus", in: app)
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    app.buttons["agentsConnectOther"].tap()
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
    let header = app.buttons["Copier l’en-tête"]
    reveal(header, in: app)
    XCTAssertTrue(header.exists)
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
    // Agent connecté avant #313 : toujours listé sous son nom, et révocable.
    XCTAssertTrue(app.staticTexts["Codex"].exists)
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

  // MARK: - Favoris : échecs (#235)

  @MainActor
  private func openSpaghetti(failure: String) -> (app: XCUIApplication, heart: XCUIElement) {
    let app = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
        "PARCOURSES_TEST_FAVORITES_FAILURE": failure,
      ])
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    let heart = app.navigationBars["Spaghetti bolognaise"].buttons["recipe.favorite"]
    XCTAssertTrue(heart.waitForExistence(timeout: 15))
    heart.tap()
    return (app, heart)
  }

  /// Le message de limite vient du serveur ; une panne de réseau n'en parle pas.
  @MainActor
  func testFavoriteFailuresTellLimitFromNetwork() {
    var app = openSpaghetti(failure: "limit").app
    XCTAssertTrue(app.alerts["Favori non enregistré"].waitForExistence(timeout: 15))
    XCTAssertTrue(
      app.alerts.staticTexts["Vous avez atteint 200 favoris. Retirez-en un pour en ajouter un autre."].exists)
    app.terminate()
    app = openSpaghetti(failure: "network").app
    XCTAssertTrue(app.alerts["Favori non enregistré"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.alerts.staticTexts["Vérifiez la connexion, puis réessayez."].exists)
  }

  /// Écriture réussie, relecture impossible : le cœur et l'accès de l'agent montrent le nouvel état.
  @MainActor
  func testConfirmedChangesSurviveAFailedReread() {
    let (app, heart) = openSpaghetti(failure: "reread")
    expectation(for: NSPredicate(format: "value == %@", "Dans les favoris"), evaluatedWith: heart)
    waitForExpectations(timeout: 15)
    // Au moins une relecture périodique en échec (toutes les 3 s).
    Thread.sleep(forTimeInterval: 4)
    XCTAssertEqual(heart.value as? String, "Dans les favoris")
    app.terminate()

    let agents = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
        "PARCOURSES_TEST_FAVORITES_FAILURE": "reread",
      ])
    openTab("Menus", in: agents)
    let actions = agents.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    agents.buttons["Agents autorisés"].tap()
    let access = agents.switches["agentsFavorites.test-agent"]
    reveal(access, in: agents)
    XCTAssertEqual(access.value as? String, "0")
    // Le contrôle lui-même, à droite de la ligne.
    access.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
    expectation(for: NSPredicate(format: "value == '1' AND isEnabled == true"), evaluatedWith: access)
    waitForExpectations(timeout: 15)
  }

  // MARK: - Ouverture depuis une notification (#235)

  @MainActor
  private func launchNotified(menus: String = "fresh", then next: String = "") -> XCUIApplication {
    launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": menus,
        "PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777" + next,
      ])
  }

  /// Quitte l'app, puis y revient comme par un appui sur le rappel : la recette s'ouvre à la place de `sheet`, et la
  /// fermer ramène au jour du plat.
  @MainActor
  private func returnFromReminder(_ app: XCUIApplication, replacing sheet: XCUIElement? = nil) {
    if let sheet { XCTAssertTrue(sheet.waitForExistence(timeout: 15)) }
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
    app.activate()
    let recipe = app.navigationBars["Spaghetti bolognaise"]
    XCTAssertTrue(recipe.waitForExistence(timeout: 20), "la recette du rappel s'ouvre")
    XCTAssertTrue(recipe.buttons["recipe.favorite"].isHittable)
    if let sheet { XCTAssertFalse(sheet.exists) }
    recipe.buttons["Fermer"].tap()
    XCTAssertTrue(app.descendants(matching: .any)["menuDay"].waitForExistence(timeout: 15))
    XCTAssertTrue(tabButton("Menus", in: app).isSelected)
    XCTAssertTrue(tabButton("Menus", in: app).isHittable)
    if let sheet { XCTAssertFalse(sheet.exists) }
  }

  @MainActor
  func testReminderOpensItsRecipe() {
    let app = launchNotified()
    XCTAssertTrue(tabButton("Aujourd'hui", in: app).waitForExistence(timeout: 15))
    returnFromReminder(app)
  }

  /// Alerte d'un minuteur (#243) : la recette s'ouvre à son étape ; déjà ouverte ailleurs, elle y revient. Recette
  /// modifiée depuis : elle s'ouvre en haut.
  @MainActor
  func testTimerAlertOpensItsStep() {
    for (revision, showsStep) in [("1", true), ("9", false)] {
      let app = launch(
        reset: true,
        launchArguments: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"],
        settings: [
          "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
          "PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777",
          "PARCOURSES_TEST_NOTIFIED_STEP": "2", "PARCOURSES_TEST_NOTIFIED_REVISION": revision,
        ])
      XCTAssertTrue(tabButton("Aujourd'hui", in: app).waitForExistence(timeout: 15))
      let sheet = app.descendants(matching: .any)["recipeDetail"]
      let header = sheet.descendants(matching: .any)["recipeHeader"]
      let step = app.switches["recipe.step.2"]
      func touchAlert() {
        XCUIDevice.shared.press(.home)
        XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
        app.activate()
        XCTAssertTrue(sheet.waitForExistence(timeout: 20))
      }
      touchAlert()
      guard showsStep else {
        XCTAssertTrue(header.waitForExistence(timeout: 10))
        XCTAssertFalse(step.waitForExistence(timeout: 3) && step.isHittable, "étape d'une autre révision")
        app.terminate()
        continue
      }
      expectation(for: NSPredicate(format: "exists == true AND isHittable == true"), evaluatedWith: step)
      waitForExpectations(timeout: 15)
      capture(app, "minuteur-ouvre-son-etape")
      // La même recette, laissée sur une autre étape.
      for _ in 0..<6 where !(header.exists && header.isHittable) { sheet.swipeDown(velocity: .slow) }
      XCTAssertFalse(step.exists && step.isHittable)
      touchAlert()
      expectation(for: NSPredicate(format: "exists == true AND isHittable == true"), evaluatedWith: step)
      waitForExpectations(timeout: 15)
      app.terminate()
    }
  }

  /// Réseau trop lent : la recette gardée sur l'appareil s'ouvre vite ; inconnue de l'appareil, elle n'est pas annoncée
  /// comme disparue.
  @MainActor
  func testReminderDoesNotWaitForASlowServer() {
    for (slow, isKnown) in [("reread", true), ("always", false)] {
      let app = launch(
        reset: true,
        settings: [
          "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh", "PARCOURSES_TEST_SLOW_MENUS": slow,
          "PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777",
        ])
      XCTAssertTrue(tabButton("Aujourd'hui", in: app).waitForExistence(timeout: 15))
      if isKnown { XCTAssertTrue(app.buttons["tonightTomorrow"].waitForExistence(timeout: 15)) }
      XCUIDevice.shared.press(.home)
      XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
      app.activate()
      let expected = isKnown ? app.navigationBars["Spaghetti bolognaise"] : app.alerts["Recette pas encore chargée"]
      XCTAssertTrue(expected.waitForExistence(timeout: 20), slow)
      XCTAssertFalse(app.alerts["Recette indisponible"].exists)
      app.terminate()
    }
  }

  /// Rappel d'un autre plat, sa recette remplace celle déjà ouverte par le même écran.
  @MainActor
  func testReminderReplacesAnotherRecipe() {
    let app = launchNotified(then: ",77777777-7777-4777-8777-777777777778")
    XCTAssertTrue(tabButton("Aujourd'hui", in: app).waitForExistence(timeout: 15))
    for name in ["Spaghetti bolognaise", "Gratin de courgettes"] {
      XCUIDevice.shared.press(.home)
      XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
      app.activate()
      XCTAssertTrue(app.navigationBars[name].waitForExistence(timeout: 20), name)
      XCTAssertTrue(app.navigationBars[name].buttons["Fermer"].isHittable)
    }
    XCTAssertFalse(app.navigationBars["Spaghetti bolognaise"].exists)
  }

  @MainActor
  func testReminderOpensItsRecipeOverAgents() {
    let app = launchNotified()
    openTab("Menus", in: app)
    let actions = app.buttons["Actions du calendrier"]
    let agents = app.navigationBars["Agents autorisés"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    returnFromReminder(app, replacing: agents)
    // La feuille fermée par l'app peut se rouvrir.
    app.navigationBars.buttons.element(boundBy: 0).tap()
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    XCTAssertTrue(agents.waitForExistence(timeout: 15))
  }

  /// Jeton affiché une seule fois : la recette du rappel attend que sa page soit quittée.
  @MainActor
  func testReminderWaitsForTheDisplayedToken() {
    let app = launchNotified(menus: "token")
    openTab("Menus", in: app)
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    app.buttons["Agents autorisés"].tap()
    app.buttons["agentsConnectOther"].tap()
    app.buttons["agentsCreateToken"].tap()
    let submit = app.buttons["agentsTokenSubmit"]
    reveal(submit, in: app)
    submit.tap()
    let copy = app.buttons["Copier le jeton"]
    XCTAssertTrue(copy.waitForExistence(timeout: 15))

    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
    app.activate()
    let recipe = app.navigationBars["Spaghetti bolognaise"]
    XCTAssertFalse(recipe.waitForExistence(timeout: 6), "le jeton reste affiché")
    XCTAssertTrue(copy.isHittable)
    copy.tap()
    app.navigationBars["Jeton créé"].buttons.element(boundBy: 0).tap()
    XCTAssertTrue(recipe.waitForExistence(timeout: 20), "la recette s'ouvre ensuite")
  }

  /// Adresse saisie, pas encore envoyée : la recette attend que la feuille de partage soit fermée.
  @MainActor
  func testReminderWaitsForTheTypedInvitation() {
    let app = launchNotified()
    openDirectoryList("Courses de la semaine", in: app)
    let members = app.buttons["listMembers"]
    XCTAssertTrue(members.waitForExistence(timeout: 10))
    members.tap()
    let field = app.textFields["shareEmailField"]
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    field.tap()
    type("lea@exemple.fr", into: field, app)
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
    app.activate()
    let recipe = app.navigationBars["Spaghetti bolognaise"]
    XCTAssertFalse(recipe.waitForExistence(timeout: 6), "la saisie reste affichée")
    XCTAssertEqual(field.value as? String, "lea@exemple.fr")
    app.buttons["closeShare"].tap()
    XCTAssertTrue(recipe.waitForExistence(timeout: 20), "la recette s'ouvre ensuite")
  }

  @MainActor
  func testReminderOpensItsRecipeOverAccount() {
    let app = launchNotified()
    let account = app.buttons["account"].firstMatch
    XCTAssertTrue(account.waitForExistence(timeout: 15))
    account.tap()
    returnFromReminder(app, replacing: app.buttons["closeAccount"])
  }

  @MainActor
  func testReminderOpensItsRecipeOverSharing() {
    let app = launchNotified()
    openDirectoryList("Courses de la semaine", in: app)
    let members = app.buttons["listMembers"]
    XCTAssertTrue(members.waitForExistence(timeout: 10))
    members.tap()
    returnFromReminder(app, replacing: app.textFields["shareEmailField"])
  }
}
