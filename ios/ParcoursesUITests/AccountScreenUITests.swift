import XCTest

/// Vue Compte et ses pages (#108, #336), ouvertes par leur onglet (#212), sur le serveur en mémoire de `UITestSharingGateway`. Les
/// captures (`compte-…`) servent à la PR (`xcrun xcresulttool export attachments`).
nonisolated final class AccountScreenUITests: ParcoursesUITestCase {
  @MainActor
  private func launch(
    _ scenario: String, dark: Bool = false, largeText: Bool = false, settings: [String: String] = [:]
  ) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchEnvironment.merge(settings) { _, new in new }
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = scenario
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-sharing"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    if largeText {
      app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]
    }
    app.launch()
    return app
  }

  @MainActor
  private func waitForLists(_ app: XCUIApplication) {
    let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Courses de la semaine")).firstMatch
    XCTAssertTrue(row.waitForExistence(timeout: 15))
  }

  /// Élément de n'importe quel type dont le libellé lu est `label`, sans tenir compte de la casse.
  @MainActor
  private func element(_ app: XCUIApplication, labelled label: String) -> XCUIElement {
    app.descendants(matching: .any).matching(NSPredicate(format: "label ==[c] %@", label)).firstMatch
  }

  // MARK: - Compte e-mail

  /// Connexion utilisateur porte l'adresse, le prénom, la déconnexion et la suppression.
  @MainActor
  func testAccountTabShowsEmailAccount() {
    runAccount(dark: false, largeText: false)
  }

  @MainActor
  func testAccountDark() {
    runAccount(dark: true, largeText: false)
  }

  @MainActor
  func testAccountWithLargeText() {
    runAccount(dark: false, largeText: true)
  }

  @MainActor
  private func runAccount(dark: Bool, largeText: Bool) {
    let app = launch("owner", dark: dark, largeText: largeText)
    let name = (dark ? "-sombre" : "-clair") + (largeText ? "-texte-agrandi" : "")
    waitForLists(app)
    capture(app, "compte-1-mes-listes\(name)")

    openAccount(app)
    capture(app, "compte-0-quatre-lignes\(name)")
    openUserConnection(app)
    let email = app.descendants(matching: .any)["accountEmail"]
    XCTAssertTrue(email.waitForExistence(timeout: 10))
    XCTAssertTrue(email.label.contains("hadrien@exemple.fr"), email.label)
    // Le prénom est relu sur le serveur après le lancement.
    expectation(for: NSPredicate(format: "label CONTAINS %@", "Hadrien"), evaluatedWith: app.buttons["accountName"])
    waitForExpectations(timeout: 15)
    XCTAssertTrue(app.buttons["signOut"].exists)
    capture(app, "compte-2-ecran\(name)")
    let delete = app.buttons["deleteMyData"]
    reveal(delete, in: app)
    XCTAssertTrue(delete.exists)
    capture(app, "compte-3-vos-donnees\(name)")
    // « Supprimer mes données… » demande une confirmation qui nomme le compte e-mail ; « Annuler » ne touche à rien.
    delete.tap()
    let confirmation = app.alerts["Supprimer toutes vos données ?"]
    XCTAssertTrue(confirmation.waitForExistence(timeout: 10))
    let message = confirmation.staticTexts.matching(
      NSPredicate(format: "label CONTAINS %@", "votre compte (adresse e-mail et prénom)")
    ).firstMatch
    XCTAssertTrue(message.exists)
    confirmation.buttons.matching(identifier: "cancelDeletion").firstMatch.tap()
    XCTAssertTrue(confirmation.waitForNonExistence(timeout: 10))

    // À propos ne dit plus rien du compte, ni de la suppression : elle est dans Connexion utilisateur.
    openAbout(app)
    XCTAssertTrue(app.navigationBars["À propos"].waitForExistence(timeout: 15))
    // En-tête de section : texte simple sur iOS 26, en majuscules et d'un autre type sur iOS 18 (constaté en CI).
    // En texte agrandi, « Apparence » (#285) la repousse sous le pli.
    let maps = element(app, labelled: "Données cartographiques")
    for _ in 0..<5 where !maps.waitForExistence(timeout: 2) { app.swipeUp() }
    XCTAssertTrue(maps.exists)
    capture(app, "compte-4-a-propos\(name)")
    // En texte agrandi, la version est loin sous le pli. Elle est seulement cherchée : collée au bas de la feuille,
    // XCUI ne la juge pas toujours « hittable ».
    let version = element(app, labelled: "Version")
    for _ in 0..<10 where !version.exists { app.swipeUp() }
    XCTAssertTrue(version.exists)
    capture(app, "compte-5-a-propos-bas\(name)")
    for identifier in ["accountEmail", "accountName", "signOut", "deleteMyData"] {
      XCTAssertFalse(
        app.descendants(matching: .any)["aboutContent"].descendants(matching: .any)[identifier].exists, identifier)
    }
  }

  /// Prénom modifié depuis Connexion utilisateur : il y est encore après un passage par un autre onglet.
  @MainActor
  func testEditNameFromAccount() {
    let app = launch("owner")
    waitForLists(app)
    openUserConnection(app)
    let nameRow = app.buttons["accountName"]
    XCTAssertTrue(nameRow.waitForExistence(timeout: 10))
    nameRow.tap()
    let field = app.alerts.textFields.firstMatch
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    focus(field)
    if let current = field.value as? String, !current.isEmpty {
      field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count))
    }
    type("Élodie", into: field, app)
    let save = app.alerts.buttons["Enregistrer"]
    expectation(for: NSPredicate(format: "isEnabled == true"), evaluatedWith: save)
    waitForExpectations(timeout: 10)
    for _ in 0..<3 where app.alerts["Prénom"].exists {
      save.tap()
      if app.alerts["Prénom"].waitForNonExistence(timeout: 3) { break }
    }
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 10))
    let updated = NSPredicate(format: "label CONTAINS %@", "Élodie")
    expectation(for: updated, evaluatedWith: nameRow)
    waitForExpectations(timeout: 15)
    openTab("Listes", in: app)
    openUserConnection(app)
    XCTAssertTrue(nameRow.label.contains("Élodie"), nameRow.label)
  }

  /// « Se déconnecter » depuis Connexion utilisateur : confirmation, puis l'app repart sur Aujourd'hui, en compte
  /// anonyme : la page montre alors le formulaire de connexion.
  /// La purge elle-même est couverte par les tests unitaires de `AccountSession` ; le faux serveur garde le même
  /// identifiant et redescend ses listes.
  @MainActor
  func testSignOutFromAccount() {
    let app = launch("owner")
    waitForLists(app)
    openUserConnection(app)
    let signOut = app.buttons["signOut"]
    XCTAssertTrue(signOut.waitForExistence(timeout: 10))
    signOut.tap()
    XCTAssertTrue(app.alerts["Se déconnecter ?"].waitForExistence(timeout: 10))
    capture(app, "compte-6-se-deconnecter")
    // iOS 27 expose deux fois le bouton de l'alerte (bouton et son contenu) : le premier suffit.
    app.alerts.buttons.matching(identifier: "confirmSignOut").firstMatch.tap()
    XCTAssertTrue(app.buttons["newList"].waitForExistence(timeout: 30))
    XCTAssertFalse(app.navigationBars["Connexion utilisateur"].exists)
    capture(app, "compte-7-apres-deconnexion")
    openUserConnection(app)
    XCTAssertTrue(app.textFields["accountEmailField"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["signOut"].exists)
  }

  // MARK: - Compte anonyme

  /// Sans compte : la page montre le formulaire, sans clavier, et la suppression des données.
  @MainActor
  func testAnonymousPageShowsTheFormAndTheDeletion() {
    let app = launch("anonymous")
    openUserConnection(app)
    let field = app.textFields["accountEmailField"]
    XCTAssertTrue(field.waitForExistence(timeout: 15))
    XCTAssertFalse(app.keyboards.firstMatch.waitForExistence(timeout: 2))
    XCTAssertFalse(app.buttons["signOut"].exists)
    capture(app, "compte-8-anonyme")
    let delete = app.buttons["deleteMyData"]
    reveal(delete, in: app)
    XCTAssertTrue(delete.isHittable)
  }

  /// Connexion complète depuis Compte : la page rouverte montre le compte, et non le dernier écran du formulaire.
  @MainActor
  func testSigningInFromAccountThenReopeningShowsTheAccount() {
    let app = launch("anonymous", settings: ["PARCOURSES_TEST_SESSION": "accepts"])
    openUserConnection(app)
    let lists = tabButton("Listes", in: app).frame
    requestCode("camille@exemple.fr", in: app).typeText("123456")
    // Code en vérification : ni retour, ni changement d'onglet.
    let finish = app.buttons["finishSignIn"]
    let back = app.navigationBars["Connexion utilisateur"].buttons["Compte"]
    XCTAssertTrue(back.waitForNonExistence(timeout: 3))
    assertLocked(lists, hidesTabBar: false, in: app)
    XCTAssertFalse(finish.exists, "vérification finie trop tôt pour prouver le blocage")
    XCTAssertTrue(app.navigationBars["Connexion utilisateur"].exists)
    XCTAssertTrue(finish.waitForExistence(timeout: 15))
    XCTAssertFalse(back.exists, "seule issue : le bouton")
    tap(finish, until: app.buttons["userConnection"])

    openUserConnection(app)
    let email = app.descendants(matching: .any)["accountEmail"]
    XCTAssertTrue(email.waitForExistence(timeout: 15))
    XCTAssertTrue(email.label.contains("camille@exemple.fr"), email.label)
    XCTAssertTrue(app.buttons["signOut"].exists)
    XCTAssertFalse(finish.exists)
    reveal(app.buttons["deleteMyData"], in: app)
  }

  /// Code demandé dans Compte, puis connexion depuis « Partager » : ce code ne sert plus, Compte montre le compte ouvert.
  @MainActor
  func testACodeRequestedBeforeSigningInElsewhereIsDropped() {
    let app = launch("anonymous", settings: ["PARCOURSES_TEST_SESSION": "accepts"])
    openUserConnection(app)
    _ = requestCode("camille@exemple.fr", in: app)
    closeKeyboard(app)
    openDirectoryList("Courses de la semaine", in: app)
    app.buttons["shareList"].tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 15), "clavier ouvert depuis un partage")
    requestCode("dominique@exemple.fr", in: app).typeText("123456")
    // La confirmation, une fois ; puis le partage, qui ne la laisse pas derrière lui (#358).
    let share = app.navigationBars["Partager la liste"]
    let finish = app.buttons["finishSignIn"]
    XCTAssertTrue(finish.waitForExistence(timeout: 30))
    XCTAssertFalse(share.waitForExistence(timeout: 3), "partage ouvert par-dessus la confirmation")
    finish.tap()
    XCTAssertTrue(share.waitForExistence(timeout: 15))
    swipeSheetDown(share, in: app)
    XCTAssertTrue(share.waitForNonExistence(timeout: 15))
    XCTAssertFalse(finish.waitForExistence(timeout: 3), "confirmation affichée une seconde fois")

    openTab("Compte", in: app)
    let email = app.descendants(matching: .any)["accountEmail"]
    XCTAssertTrue(email.waitForExistence(timeout: 15))
    XCTAssertTrue(email.label.contains("dominique@exemple.fr"), email.label)
    XCTAssertFalse(app.textFields["codeField"].exists)
  }

  /// Minuteries en très grand texte (#360) : un nom d'un seul mot tient sur une ligne, comme « Verres », le plus court.
  @MainActor
  func testSoundNamesAreNeverCutInsideAWord() {
    let app = launch(
      reset: true,
      launchArguments: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"],
      settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openAccount(app)
    let row = app.buttons["recipeAlarmSettings"]
    reveal(row, in: app)
    row.tap()
    var heights: [String: CGFloat] = [:]
    for sound in ["minuterie", "bouilloire", "casserole", "verres"] {
      let button = app.buttons["recipeAlarm.sound.\(sound)"]
      reveal(button, in: app)
      heights[sound] = button.frame.height
      if sound == "bouilloire" { capture(app, "minuteries-ax5") }
    }
    let line = heights["verres"] ?? 0
    for (sound, height) in heights { XCTAssertEqual(height, line, accuracy: 4, "\(sound) : \(heights)") }
  }

  /// Une déconnexion restée en attente ne vide pas les données de départ du lancement suivant remis à zéro (#359).
  @MainActor
  func testAResetDropsAPendingSignOut() {
    let app = launch("owner", settings: ["PARCOURSES_TEST_PURGE_FAILURES": "99"])
    openUserConnection(app)
    let confirm = app.alerts.buttons.matching(identifier: "confirmSignOut").firstMatch
    reveal(app.buttons["signOut"], in: app, betweenBars: true)
    tap(app.buttons["signOut"], until: confirm)
    tap(confirm, until: app.alerts.buttons.matching(identifier: "retrySignOut").firstMatch)
    app.terminate()
    // Sans partage simulé : c'est la remise à zéro commune qui doit effacer l'attente. Le magasin semé doit rester.
    let next = enterShopping(confidenceQ: nil, items: ["tomates"])
    XCTAssertTrue(row(next, "tomates", "non coché", in: "shoppingList").waitForExistence(timeout: 15))
  }

  // MARK: - Onglets pendant une opération de compte

  /// Un article ajouté pendant une déconnexion serait effacé sans avertissement : aucun onglet ne s'ouvre, puis tous
  /// reviennent.
  @MainActor
  func testTabsAreLockedDuringSignOut() { checkSignOutLocksTabs(hidesTabBar: false) }

  /// Comportement d'avant iOS 18.4, forcé : la barre est masquée.
  @MainActor
  func testTabBarIsHiddenDuringSignOutBefore18Dot4() { checkSignOutLocksTabs(hidesTabBar: true) }

  /// Déconnexion réussie, puis déconnexion dont la purge échoue une fois : bloquée jusqu'à « Réessayer ».
  @MainActor
  private func checkSignOutLocksTabs(hidesTabBar: Bool) {
    for failures in [0, 1] {
      let app = launch(
        "owner",
        settings: lockSettings(hidesTabBar).merging([
          "PARCOURSES_TEST_SLOW_SIGN_OUT": "1", "PARCOURSES_TEST_PURGE_FAILURES": "\(failures)",
        ]) { _, new in new })
      openUserConnection(app)
      let lists = tabButton("Listes", in: app).frame
      let confirm = app.alerts.buttons.matching(identifier: "confirmSignOut").firstMatch
      // « Annuler » rend les onglets.
      tap(app.buttons["signOut"], until: confirm)
      app.alerts.buttons["Annuler"].firstMatch.tap()
      openTab("Listes", in: app)
      openTab("Compte", in: app)

      tap(app.buttons["signOut"], until: confirm)
      let veil = app.descendants(matching: .any)["signOutProgress"].firstMatch
      tap(confirm, until: veil)
      assertLocked(lists, hidesTabBar: hidesTabBar, keyboard: false, in: app)
      XCTAssertTrue(veil.exists, "déconnexion finie trop tôt pour prouver le blocage")
      if failures > 0 {
        let retry = app.alerts.buttons.matching(identifier: "retrySignOut").firstMatch
        XCTAssertTrue(retry.waitForExistence(timeout: 15))
        tap(retry, until: veil)
        assertLocked(lists, hidesTabBar: hidesTabBar, keyboard: false, in: app)
        XCTAssertTrue(veil.exists, "nouvel essai fini trop tôt pour prouver le blocage")
      }
      // « Nouvelle liste » peut déjà être derrière le voile.
      let progress = app.descendants(matching: .any)["signOutProgress"].firstMatch
      XCTAssertTrue(progress.waitForNonExistence(timeout: 30))
      XCTAssertTrue(app.buttons["newList"].waitForExistence(timeout: 30))
      for name in ["Listes", "Compte"] { openTab(name, in: app) }
      app.terminate()
    }
  }

  /// « Continuer sans compte » depuis un autre onglet : le voile couvre tout, y compris dès « Réessayer ».
  @MainActor
  func testLeavingFromAnotherTabIsVeiledUntilItsEnd() {
    let app = launch(
      "owner",
      settings: [
        "PARCOURSES_TEST_SESSION": "suspended", "PARCOURSES_TEST_SLOW_SIGN_OUT": "1",
        "PARCOURSES_TEST_PURGE_FAILURES": "1",
      ])
    let lists = tabButton("Listes", in: app)
    XCTAssertTrue(lists.waitForExistence(timeout: 15))
    let spot = lists.frame
    let confirm = app.alerts.buttons.matching(identifier: "confirmContinueWithoutAccount").firstMatch
    tap(app.buttons["continueWithoutAccount"].firstMatch, until: confirm)
    confirm.tap()
    let retry = app.alerts.buttons.matching(identifier: "retrySignOut").firstMatch
    XCTAssertTrue(retry.waitForExistence(timeout: 20))
    retry.tap()
    XCTAssertTrue(app.descendants(matching: .any)["signOutProgress"].firstMatch.exists, "voile dès « Réessayer »")
    assertStaysClosed(spot, in: app)
    // « Nouvelle liste » peut déjà être derrière le voile.
    let progress = app.descendants(matching: .any)["signOutProgress"].firstMatch
    XCTAssertTrue(progress.waitForNonExistence(timeout: 30))
    XCTAssertTrue(app.buttons["newList"].waitForExistence(timeout: 30))
    for name in ["Listes", "Compte"] { openTab(name, in: app) }
  }

  /// Code refusé : les onglets, bloqués pendant la vérification, reviennent.
  @MainActor
  func testTabsComeBackAfterARefusedCode() {
    for hidesTabBar in [false, true] {
      let app = launch(
        "anonymous",
        settings: lockSettings(hidesTabBar).merging(["PARCOURSES_TEST_SESSION": "refuses"]) { _, new in new })
      openUserConnection(app)
      let lists = tabButton("Listes", in: app).frame
      requestCode("camille@exemple.fr", in: app).typeText("123456")
      let back = app.navigationBars["Connexion utilisateur"].buttons["Compte"]
      XCTAssertTrue(back.waitForNonExistence(timeout: 3))
      assertLocked(lists, hidesTabBar: hidesTabBar, in: app)
      XCTAssertTrue(app.navigationBars["Connexion utilisateur"].exists)
      XCTAssertFalse(back.exists, "vérification finie trop tôt pour prouver le blocage")
      XCTAssertTrue(back.waitForExistence(timeout: 15))
      closeKeyboard(app)
      for name in ["Listes", "Compte"] { openTab(name, in: app) }
      app.terminate()
    }
  }

  private func lockSettings(_ hidesTabBar: Bool) -> [String: String] {
    hidesTabBar ? ["PARCOURSES_TEST_TABS_BEFORE_18_4": "1"] : [:]
  }

  /// Appui là où se trouvait « Listes » : son écran ne s'ouvre pas. `keyboard: false` quand la page n'en ouvre pas :
  /// constater son absence a pris 10 s sur un runner chargé (iOS 18, #373), et l'appui partait après la déconnexion.
  @MainActor
  private func assertLocked(
    _ lists: CGRect, hidesTabBar: Bool, keyboard: Bool = true, in app: XCUIApplication
  ) {
    // Un clavier ouvert couvrirait la barre et recevrait l'appui.
    if keyboard { XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 5), "clavier fermé") }
    let tab = tabButton("Listes", in: app)
    if hidesTabBar {
      XCTAssertTrue(!tab.exists || !tab.isHittable, "barre d'onglets masquée")
    } else {
      XCTAssertTrue(tab.isHittable, "l'appui doit atteindre la barre")
    }
    assertStaysClosed(lists, in: app)
    // La barre lit un onglet désactivé comme actif (`isEnabled`, iOS 27.2) : seul l'onglet choisi après l'appui compte.
    if !hidesTabBar { XCTAssertTrue(tabButton("Compte", in: app).isSelected, "Compte reste choisi") }
  }

  @MainActor
  private func assertStaysClosed(_ lists: CGRect, in app: XCUIApplication) {
    app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: lists.midX, dy: lists.midY)).tap()
    XCTAssertFalse(app.navigationBars["Mes listes"].waitForExistence(timeout: 1), "onglet ouvert malgré le blocage")
  }

  /// Le clavier couvre la barre d'onglets : il se ferme en faisant glisser la page vers le bas.
  @MainActor
  private func closeKeyboard(_ app: XCUIApplication) {
    guard app.keyboards.firstMatch.waitForExistence(timeout: 3) else { return }
    let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
    start.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95)))
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 5), "clavier fermé")
  }

  /// Adresse saisie, code demandé : le champ du code, prêt à la saisie.
  @MainActor
  private func requestCode(_ address: String, in app: XCUIApplication) -> XCUIElement {
    // La page Compte, derrière une feuille, garde aussi son formulaire.
    let field = app.textFields.matching(identifier: "accountEmailField").firstMatch
    XCTAssertTrue(field.waitForExistence(timeout: 15))
    focus(field)
    type(address, into: field, app)
    let code = app.textFields["codeField"]
    tap(app.buttons["requestCode"], until: code)
    focus(code)
    return code
  }

  /// Sans compte, Connexion agents invite à se connecter, et la liste des agents connectés est absente.
  @MainActor
  func testAgentsPageAsksForAnAccount() {
    let app = launch("anonymous", settings: ["PARCOURSES_TEST_MENUS": "token"])
    openAgents(app)
    XCTAssertTrue(
      app.staticTexts["Connectez-vous avec votre compte e-mail pour autoriser un agent."].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["agentsConnectClaude"].waitForExistence(timeout: 15), "Menus jamais ouvert")
    XCTAssertFalse(element(app, labelled: "Agents connectés").exists)
    XCTAssertFalse(app.buttons["agentsRetry"].exists)
    capture(app, "connexion-agents-sans-compte")
    // Ouvert depuis ailleurs, le formulaire prend le clavier.
    tap(app.buttons["agentsSignIn"], until: app.buttons["closeSignIn"])
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 15))
  }

  // MARK: - Vue Compte

  /// Quatre lignes exactement, dans l'ordre, avec et sans compte, et aucun bandeau quand tout va bien.
  @MainActor
  func testAccountHasFourRowsInOrder() {
    for scenario in ["owner", "anonymous"] {
      let app = launch(scenario)
      openAccount(app)
      let content = app.descendants(matching: .any)["accountContent"].firstMatch
      XCTAssertTrue(app.buttons["userConnection"].waitForExistence(timeout: 15))
      XCTAssertEqual(content.buttons.count, 4, scenario)
      let rows = ["userConnection", "agentConnections", "recipeAlarmSettings", "about"].map { app.buttons[$0] }
      for (row, title) in zip(rows, ["Connexion utilisateur", "Connexion agents", "Minuteries", "À propos"]) {
        XCTAssertTrue(row.label.hasPrefix(title), row.label)
      }
      XCTAssertEqual(rows.map(\.frame.minY), rows.map(\.frame.minY).sorted(), scenario)
      app.terminate()
    }
  }

  /// Compte suspendu : son bandeau dans Compte et dans ses pages, jamais « Se reconnecter », et l'appareil seul à
  /// effacer. « Continuer sans compte » demande une confirmation.
  @MainActor
  func testSuspendedAccountNeverOffersToReconnect() {
    let app = launch("owner", settings: ["PARCOURSES_TEST_SESSION": "suspended", "PARCOURSES_TEST_MENUS": "token"])
    openAccount(app)
    let banner = app.descendants(matching: .any)["accountSuspended"].firstMatch
    XCTAssertTrue(banner.waitForExistence(timeout: 15))
    XCTAssertTrue(banner.label.contains("Compte suspendu"), banner.label)
    XCTAssertTrue(app.buttons["accountSuspendedContact"].exists)
    XCTAssertFalse(app.buttons["accountReconnect"].exists)
    capture(app, "compte-9-suspendu")

    openAgents(app)
    XCTAssertTrue(banner.waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["accountReconnect"].exists)
    XCTAssertFalse(element(app, labelled: "Agents connectés").exists)

    openUserConnection(app)
    XCTAssertTrue(app.descendants(matching: .any)["accountEmail"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["signOut"].exists)
    let data = app.staticTexts["yourDataDescription"]
    reveal(data, in: app)
    XCTAssertTrue(data.label.hasPrefix("Vous pouvez effacer les données de cet appareil seulement."), data.label)
    capture(app, "compte-10-suspendu-donnees")

    app.navigationBars["Connexion utilisateur"].buttons["Compte"].tap()
    let leave = app.buttons["accountSuspendedAnonymous"]
    XCTAssertTrue(leave.waitForExistence(timeout: 15))
    leave.tap()
    let cancel = app.alerts.buttons["Annuler"].firstMatch
    XCTAssertTrue(cancel.waitForExistence(timeout: 15))
    capture(app, "compte-11-continuer-sans-compte")
    cancel.tap()
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    XCTAssertTrue(banner.exists)
  }

  /// Session perdue pour une autre raison : « Se reconnecter », sans parler de suspension.
  @MainActor
  func testLostSessionOffersToReconnect() {
    let app = launch("owner", settings: ["PARCOURSES_TEST_SESSION": "lost"])
    openAccount(app)
    let reconnect = app.buttons["accountReconnect"]
    XCTAssertTrue(reconnect.waitForExistence(timeout: 15))
    XCTAssertFalse(app.descendants(matching: .any)["accountSuspended"].exists)
    capture(app, "compte-12-reconnexion")
    tap(reconnect, until: app.buttons["closeSignIn"])
  }
}
