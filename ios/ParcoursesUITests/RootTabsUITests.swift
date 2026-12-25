import XCTest

/// Racine à cinq onglets (#212) : chaque onglet garde sa place, une liste ouverte depuis l'accueil passe sur Listes,
/// la barre d'onglets s'efface sous le clavier et en mode courses. Menus en mémoire de `UITestSharingGateway`
/// (`PARCOURSES_TEST_MENUS` : « Spaghetti bolognaise » aujourd'hui, « Gratin de courgettes » demain).
nonisolated final class RootTabsUITests: ParcoursesUITestCase {
  @MainActor
  func testAccountTabKeepsAboutAndExistingAccountActions() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner"])
    for name in Self.tabLabels {
      openTab(name, in: app)
      XCTAssertFalse(app.navigationBars.buttons["about"].exists)
      XCTAssertGreaterThanOrEqual(tabButton(name, in: app).frame.height, 44)
    }
    XCTAssertFalse(app.buttons["closeAccount"].exists)
    openUserConnection(app)
    XCTAssertTrue(app.descendants(matching: .any)["accountEmail"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["accountName"].exists)
    XCTAssertTrue(app.buttons["signOut"].exists)
    let delete = app.buttons["deleteMyData"]
    reveal(delete, in: app)
    XCTAssertTrue(delete.isHittable)
    openAbout(app)
    XCTAssertTrue(app.descendants(matching: .any)["aboutOSMLink"].exists)
    let policy = app.descendants(matching: .any)["aboutPrivacyPolicyLink"]
    reveal(policy, in: app)
    XCTAssertTrue(policy.isHittable)
    openTab("Listes", in: app)
    openTab("Compte", in: app)
    XCTAssertTrue(app.navigationBars["À propos"].exists)
    app.navigationBars.buttons["Compte"].tap()
    XCTAssertTrue(app.navigationBars["Compte"].waitForExistence(timeout: 15))
  }

  /// Aucun raccourci compte ou connexion en tête des cinq racines, connecté, anonyme ou sans serveur : Compte est le seul
  /// accès, et ses sous-écrans gardent leur retour natif.
  @MainActor
  func testRootsHaveNoAccountShortcutAndAccountKeepsBackNavigation() {
    for scenario in ["owner", "anonymous", "local"] {
      let app = launch(
        reset: true,
        launchArguments: scenario == "local" ? AccountDeletionUITests.localOnly : [],
        settings: scenario == "local" ? [:] : ["PARCOURSES_TEST_SHARING": scenario])
      for tab in ["Menus", "Recettes", "Listes", "Aujourd'hui", "Compte"] {
        openTab(tab, in: app)
        if tab != "Compte" { assertNoAccountShortcut(app, tab: tab, scenario: scenario) }
      }
      let root = app.navigationBars["Compte"]
      XCTAssertTrue(root.waitForExistence(timeout: 15))
      XCTAssertEqual(root.buttons.count, 0, "Bouton résiduel à la racine Compte (\(scenario))")
      capture(app, "compte-marche-\(scenario)")
      openAbout(app)
      let back = app.navigationBars["À propos"].buttons["Compte"]
      XCTAssertTrue(back.waitForExistence(timeout: 15))
      XCTAssertTrue(back.isHittable)
      back.tap()
      XCTAssertTrue(root.waitForExistence(timeout: 15))
      XCTAssertEqual(root.buttons.count, 0)
      if scenario != "local" {
        let user = app.buttons["userConnection"]
        XCTAssertTrue(user.waitForExistence(timeout: 15))
        XCTAssertTrue(user.label.contains(scenario == "owner" ? "hadrien@exemple.fr" : "Non connecté"), user.label)
        // Retour de Compte : le raccourci ne revient pas.
        openTab("Aujourd'hui", in: app)
        assertNoAccountShortcut(app, tab: "Aujourd'hui", scenario: scenario)
      }
      app.terminate()
    }
  }

  /// Rien dans la moitié gauche de la barre de navigation, et aucun bouton de compte ailleurs en tête. Le compte est
  /// chargé au lancement : laisser le temps à un bouton tardif de paraître.
  @MainActor
  private func assertNoAccountShortcut(_ app: XCUIApplication, tab: String, scenario: String) {
    Thread.sleep(forTimeInterval: 1)
    capture(app, "racine-\(tab)-\(scenario)")
    let leading = app.navigationBars.buttons.allElementsBoundByIndex.filter {
      $0.isHittable && $0.frame.midX < app.frame.midX
    }
    XCTAssertEqual(leading.map(\.label), [], "Bouton en tête à gauche de \(tab) (\(scenario))")
    let account = NSPredicate(format: "label BEGINSWITH 'Compte' OR label == 'Se connecter'")
    XCTAssertEqual(app.navigationBars.buttons.matching(account).count, 0, "\(tab) (\(scenario))")
  }

  @MainActor
  func testAnonymousAccountTabOpensSignIn() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "anonymous"])
    openUserConnection(app)
    XCTAssertTrue(app.textFields["accountEmailField"].waitForExistence(timeout: 15))
    // La page montre aussi « Vos données » : le clavier attend un appui.
    XCTAssertFalse(app.keyboards.firstMatch.waitForExistence(timeout: 2))
  }

  @MainActor
  func testSignOutFromAccountTabReturnsToAnonymousAccount() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openUserConnection(app)
    let signOut = app.buttons["signOut"]
    let confirm = app.alerts.buttons.matching(identifier: "confirmSignOut").firstMatch
    tap(signOut, until: confirm)
    app.alerts.buttons["Annuler"].firstMatch.tap()
    XCTAssertTrue(confirm.waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.buttons["accountName"].exists)
    tap(signOut, until: confirm)
    // La purge reconstruit toute l’app : elle repart sur Aujourd’hui.
    tap(confirm, until: app.buttons["newList"])
    openUserConnection(app)
    XCTAssertTrue(app.textFields["accountEmailField"].waitForExistence(timeout: 15))
    let delete = app.buttons["deleteMyData"]
    reveal(delete, in: app)
    XCTAssertTrue(delete.isHittable)
  }

  @MainActor
  private func accountTextHeights(size: String) -> (email: CGFloat, privacy: CGFloat) {
    let app = launch(
      reset: true, launchArguments: ["-UIPreferredContentSizeCategoryName", size],
      settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openUserConnection(app)
    let email = app.descendants(matching: .any)["accountEmail"]
    XCTAssertTrue(email.waitForExistence(timeout: 15))
    let emailHeight = email.frame.height
    openAbout(app)
    let privacy = app.staticTexts["aboutPrivacyDetails"]
    reveal(privacy, in: app)
    let privacyHeight = privacy.frame.height
    app.terminate()
    return (emailHeight, privacyHeight)
  }

  /// Mesure indépendante de la mise à l’échelle réelle ; les audits AX5 couvrent aussi le rognage et le contraste.
  @MainActor
  func testAccountTextsGrowAtLargestSize() {
    let standard = accountTextHeights(size: "UICTContentSizeCategoryL")
    let largest = accountTextHeights(size: "UICTContentSizeCategoryAccessibilityXXXL")
    XCTAssertGreaterThan(largest.email, standard.email * 1.4)
    XCTAssertGreaterThan(largest.privacy, standard.privacy * 1.4)
  }

  /// Un jour ouvert dans Menus et une recherche dans Recettes sont retrouvés après un passage par Listes ; toucher
  /// l'onglet déjà choisi le ramène à sa racine, comme partout sous iOS.
  @MainActor
  func testTabsKeepTheirPlace() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"])
    for name in Self.tabLabels {
      XCTAssertTrue(tabButton(name, in: app).waitForExistence(timeout: 15), name)
    }
    XCTAssertTrue(tabButton("Aujourd'hui", in: app).isSelected)
    capture(app, "onglets-accueil")

    // Menus : la vue du jour d'aujourd'hui.
    openTab("Menus", in: app)
    let week = app.descendants(matching: .any)["menusWeek"]
    XCTAssertTrue(week.waitForExistence(timeout: 15))
    let title = week.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'menusDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    reveal(title, in: app)
    title.tap()
    let header = app.descendants(matching: .any)["menuDayHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 15))

    // Recettes : une recherche par ingrédient, validée (le clavier se ferme et rend la barre).
    openTab("Recettes", in: app)
    let book = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(book.waitForExistence(timeout: 15))
    let search = app.searchFields.firstMatch
    XCTAssertTrue(search.waitForExistence(timeout: 15))
    search.tap()
    type("emmental\n", into: search, app)
    XCTAssertTrue(book.buttons["recipeCard.Gratin de courgettes"].waitForExistence(timeout: 10))
    XCTAssertTrue(book.buttons["recipeCard.Spaghetti bolognaise"].waitForNonExistence(timeout: 10))
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 10))

    // Listes, puis retour : le jour et la recherche sont restés.
    openTab("Listes", in: app)
    XCTAssertTrue(app.navigationBars["Mes listes"].waitForExistence(timeout: 15))
    openTab("Menus", in: app)
    XCTAssertTrue(header.waitForExistence(timeout: 15))
    openTab("Recettes", in: app)
    XCTAssertTrue(book.buttons["recipeCard.Gratin de courgettes"].waitForExistence(timeout: 10))
    XCTAssertFalse(book.buttons["recipeCard.Spaghetti bolognaise"].exists)

    // Onglet déjà choisi touché une seconde fois : Menus revient à la semaine.
    openTab("Menus", in: app)
    XCTAssertTrue(header.exists)
    tabButton("Menus", in: app).tap()
    XCTAssertTrue(header.waitForNonExistence(timeout: 10))
    XCTAssertTrue(week.waitForExistence(timeout: 10))
  }

  /// « Nouvelle liste » reste derrière la modale, à sa place et hors d'atteinte : le clavier le recouvre sans le
  /// déplacer. La modale garde son champ et son nom saisi.
  @MainActor
  func testNewListButtonStaysInPlaceBehindCreation() {
    let app = launch(reset: true)
    let button = app.buttons["newList"]
    let keyboard = app.keyboards.firstMatch
    for tab in ["Aujourd'hui", "Listes"] {
      openTab(tab, in: app)
      XCTAssertTrue(button.waitForExistence(timeout: 15))
      let place = button.frame
      let alert = app.alerts.firstMatch
      let name = alert.textFields.firstMatch
      tap(button, until: name)
      XCTAssertTrue(keyboard.waitForExistence(timeout: 15))
      XCTAssertFalse(alert.buttons["Créer"].isEnabled)
      type("Semaine", into: name, app)
      capture(app, "creation-\(tab)")
      XCTAssertTrue(button.exists, "bouton retiré derrière la modale")
      XCTAssertEqual(button.frame, place, "bouton déplacé par le clavier")
      XCTAssertFalse(button.isHittable)
      XCTAssertEqual(name.value as? String, "Semaine")
      XCTAssertLessThanOrEqual(alert.buttons["Créer"].frame.maxY, keyboard.frame.minY)
      alert.buttons["Annuler"].tap()
      XCTAssertTrue(alert.waitForNonExistence(timeout: 15))
      XCTAssertTrue(keyboard.waitForNonExistence(timeout: 15))
      XCTAssertEqual(button.frame, place)
      XCTAssertTrue(button.isHittable)
    }
  }

  /// Liste créée depuis l'accueil : elle s'ouvre dans l'onglet Listes. Sous le clavier, la barre d'onglets est hors
  /// d'atteinte et le champ de saisie reste au-dessus ; clavier fermé (Retour au répertoire), elle revient.
  @MainActor
  func testListOpensInListsTabAndKeyboardCoversTabBar() {
    let app = launch(reset: true)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    XCTAssertTrue(tabButton("Listes", in: app).isHittable)

    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    XCTAssertTrue(tabButton("Listes", in: app).isSelected)

    focus(entry)
    let keyboard = app.keyboards.firstMatch
    XCTAssertTrue(keyboard.waitForExistence(timeout: 15))
    type("lait\n", into: entry, app)
    XCTAssertTrue(row(app, "lait", "non coché").waitForExistence(timeout: 15))
    XCTAssertTrue(keyboard.exists)
    XCTAssertFalse(tabButton("Listes", in: app).isHittable, "barre d'onglets atteignable sous le clavier")
    XCTAssertTrue(entry.isHittable)
    XCTAssertLessThanOrEqual(entry.frame.maxY, keyboard.frame.minY)
    capture(app, "onglets-clavier")

    // Retour : le répertoire des listes, dans le même onglet ; le clavier se ferme et la barre revient.
    app.navigationBars.buttons.firstMatch.tap()
    XCTAssertTrue(app.navigationBars["Mes listes"].waitForExistence(timeout: 15))
    XCTAssertTrue(keyboard.waitForNonExistence(timeout: 10))
    XCTAssertTrue(tabButton("Listes", in: app).isSelected)
    XCTAssertTrue(tabButton("Listes", in: app).isHittable)
  }

  /// Mode courses en plein écran, sans barre d'onglets ; la fin des courses ramène à la liste, dans l'onglet Listes.
  @MainActor
  func testShoppingIsFullScreenWithoutTabBar() {
    let app = enterShopping(confidenceQ: nil, items: ["lait", "pain"])
    XCTAssertFalse(tabButton("Listes", in: app).isHittable, "barre d'onglets atteignable en mode courses")
    capture(app, "onglets-mode-courses")

    app.buttons["finish"].tap()
    XCTAssertTrue(app.buttons["keepRemaining"].waitForExistence(timeout: 15))
    app.buttons["keepRemaining"].tap()
    XCTAssertTrue(app.buttons["closeSummary"].waitForExistence(timeout: 15))
    app.buttons["closeSummary"].tap()
    // De retour sur la liste, le champ de saisie reprend le focus : le clavier couvre la barre.
    XCTAssertTrue(row(app, "lait", "non coché").waitForExistence(timeout: 15))
    XCTAssertTrue(tabButton("Listes", in: app).isSelected)
  }
}
