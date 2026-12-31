import XCTest

/// Aide à la connexion d'un agent (#385) : carte des Menus vides, pas à pas, suite d'une connexion. Agents en
/// mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENU_AGENTS`).
nonisolated final class MenusAgentUITests: ParcoursesUITestCase {
  @MainActor
  private func launchMenus(_ agents: String) -> XCUIApplication {
    launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token", "PARCOURSES_TEST_MENU_AGENTS": agents,
      ])
  }

  @MainActor
  private func openMenus(_ app: XCUIApplication) -> XCUIElement {
    openTab("Menus", in: app)
    XCTAssertTrue(app.staticTexts["menusWeekTitle"].waitForExistence(timeout: 15))
    return app.buttons["menusAgentCardAction"]
  }

  /// Aucun agent : la carte mène à Connexion agents. La semaine et « Faire les courses » restent.
  @MainActor
  func testAnEmptyCalendarInvitesToConnectAnAgent() {
    let app = launchMenus("none")
    let action = openMenus(app)
    XCTAssertTrue(action.waitForExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["Vos menus, préparés par votre agent IA"].exists)
    XCTAssertTrue(app.buttons["menusShopping"].exists)
    capture(app, "menus-agent-connecter")
    reveal(action, in: app)
    XCTAssertEqual(action.label, "Connecter un agent")
    action.tap()
    XCTAssertTrue(app.navigationBars["Connexion agents"].waitForExistence(timeout: 15))
    let note = app.staticTexts["agentsGuidesNote"]
    reveal(note, in: app)
    XCTAssertEqual(note.label, "Claude, Grok et ChatGPT ont chacun leur pas à pas.")
  }

  /// Serveur sans le champ `agents`, et calendrier qui a des plats : écran actuel, sans carte.
  @MainActor
  func testNoCardWhenTheStateIsUnknownOrTheCalendarHasMeals() {
    for settings in [["PARCOURSES_TEST_MENU_AGENTS": "unknown"], [:]] {
      let app = launch(
        reset: true,
        settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"]
          .merging(settings) { $1 })
      let action = openMenus(app)
      XCTAssertTrue(app.buttons["menusShopping"].waitForExistence(timeout: 15))
      XCTAssertFalse(action.waitForExistence(timeout: 2))
      app.terminate()
    }
  }

  /// Lecture seule : confirmation, écriture donnée, puis la demande à copier.
  @MainActor
  func testWritingIsGrantedFromTheCard() {
    let app = launchMenus("readOnly")
    let action = openMenus(app)
    XCTAssertTrue(action.waitForExistence(timeout: 15))
    capture(app, "menus-agent-lecture-seule")
    reveal(action, in: app)
    XCTAssertEqual(action.label, "Autoriser l’écriture")
    action.tap()
    let alert = app.alerts.firstMatch
    XCTAssertTrue(alert.waitForExistence(timeout: 10))
    XCTAssertEqual(
      alert.label, "Autoriser Claude à ajouter, modifier et supprimer des plats dans « Menus du foyer » ?")
    capture(app, "menus-agent-confirmation")
    alert.buttons["Annuler"].firstMatch.tap()
    XCTAssertTrue(alert.waitForNonExistence(timeout: 10))
    XCTAssertEqual(action.label, "Autoriser l’écriture")
    action.tap()
    XCTAssertTrue(alert.waitForExistence(timeout: 10))
    alert.buttons["Autoriser"].firstMatch.tap()
    XCTAssertTrue(app.staticTexts["Claude peut remplir ce calendrier"].waitForExistence(timeout: 15))
    capture(app, "menus-agent-demander")
    reveal(action, in: app)
    XCTAssertEqual(action.label, "Copier la demande")
    action.tap()
    XCTAssertTrue(app.descendants(matching: .any)["agentsRequestCopied"].waitForExistence(timeout: 10))
  }

  @MainActor
  func testARefusedGrantIsShown() {
    let app = launchMenus("grant-error")
    let action = openMenus(app)
    XCTAssertTrue(action.waitForExistence(timeout: 15))
    reveal(action, in: app)
    action.tap()
    let confirm = app.alerts.buttons["Autoriser"].firstMatch
    XCTAssertTrue(confirm.waitForExistence(timeout: 10))
    confirm.tap()
    XCTAssertTrue(
      app.staticTexts["Le droit n’a pas pu être donné. Vérifiez la connexion, puis réessayez."]
        .waitForExistence(timeout: 15))
  }

  /// Jeton : ses droits ne changent pas, la carte mène aux agents.
  @MainActor
  func testATokenLeadsToTheAgents() {
    let app = launchMenus("token")
    let action = openMenus(app)
    XCTAssertTrue(action.waitForExistence(timeout: 15))
    reveal(action, in: app)
    XCTAssertEqual(action.label, "Voir mes agents")
    action.tap()
    XCTAssertTrue(app.navigationBars["Connexion agents"].waitForExistence(timeout: 15))
  }

  // MARK: - Pas à pas

  @MainActor
  private func openGuide(_ app: XCUIApplication, _ tag: String) {
    openAgents(app)
    let row = app.buttons[tag]
    XCTAssertTrue(row.waitForExistence(timeout: 15))
    row.tap()
  }

  @MainActor
  func testTheClaudeStepsAreRead() {
    let app = launchMenus("none")
    openGuide(app, "agentsConnectClaude")
    XCTAssertTrue(app.buttons["agentsClaudeOpen"].waitForExistence(timeout: 15))
    capture(app, "agents-claude-pas-a-pas")
    let last = app.descendants(matching: .any)["agentsStep.7"]
    reveal(last, in: app)
    XCTAssertEqual(
      last.label,
      "Étape 7 sur 7 : Retrouvez vos repas dans l’onglet Menus de Parcourses."
    )
    capture(app, "agents-claude-pas-a-pas-bas")
  }

  /// Agents dont l'adresse se copie : elle précède le pas à pas, lisible jusqu'au bout.
  @MainActor
  func testTheAddressComesWithItsSteps() {
    for (agent, last) in [("ChatGPT", 9), ("Grok", 8)] {
      let app = launchMenus("none")
      openGuide(app, "agentsConnect\(agent)")
      XCTAssertTrue(app.staticTexts["menusAgentsEndpoint"].waitForExistence(timeout: 15))
      capture(app, "agents-\(agent.lowercased())-pas-a-pas")
      reveal(app.descendants(matching: .any)["agentsStep.\(last)"], in: app)
      app.terminate()
    }
  }

  // MARK: - Suite d'une connexion

  @MainActor
  private func approve(_ app: XCUIApplication, writing: Bool) {
    openAgents(app)
    let entry = app.buttons["agentsApprove"]
    reveal(entry, in: app)
    entry.tap()
    let field = app.textFields["pairingCodeField"]
    XCTAssertTrue(field.waitForExistence(timeout: 15))
    field.tap()
    field.typeText("7k3m-9qxz")
    app.buttons["pairingCodeSubmit"].tap()
    XCTAssertTrue(app.staticTexts["pairingClient"].waitForExistence(timeout: 15))
    if writing {
      let write = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", "Autoriser l’écriture")).firstMatch
      reveal(write, in: app)
      XCTAssertTrue(write.label.contains("Nécessaire pour que l’agent ajoute des plats."), write.label)
      switchOn(write)
    }
    let confirm = app.switches["pairingConfirm"]
    reveal(confirm, in: app)
    switchOn(confirm)
    capture(app, "agents-approbation-ecriture")
    app.buttons["pairingApprove"].tap()
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    expectation(for: NSPredicate(format: "label == %@", "Claude est connecté."), evaluatedWith: result)
    waitForExpectations(timeout: 15)
  }

  @MainActor
  func testAConnectedAgentLeadsToTheMenus() {
    let app = launchMenus("ask")
    approve(app, writing: true)
    let copy = app.buttons["pairingCopyRequest"]
    XCTAssertTrue(copy.waitForExistence(timeout: 10))
    copy.tap()
    XCTAssertTrue(app.descendants(matching: .any)["agentsRequestCopied"].waitForExistence(timeout: 10))
    capture(app, "agents-connecte-suite")
    let show = app.buttons["pairingShowMenus"]
    reveal(show, in: app)
    show.tap()
    XCTAssertTrue(app.staticTexts["pairingResult"].waitForNonExistence(timeout: 10))
    XCTAssertTrue(tabButton("Menus", in: app).isSelected)
    XCTAssertTrue(app.staticTexts["menusWeekTitle"].waitForExistence(timeout: 10))
  }

  @MainActor
  func testAReadOnlyAgentIsNotAskedForMeals() {
    let app = launchMenus("readOnly")
    approve(app, writing: false)
    XCTAssertEqual(app.staticTexts["pairingReadOnly"].label, "Claude peut lire vos menus, sans les modifier.")
    XCTAssertFalse(app.buttons["pairingCopyRequest"].exists)
    capture(app, "agents-connecte-lecture-seule")
  }
}
