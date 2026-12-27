import XCTest

/// Aide à la connexion d'un agent (#385) : carte des Menus vides, pas à pas, vidéo, suite d'une connexion. Agents en
/// mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENU_AGENTS`).
nonisolated final class MenusAgentUITests: ParcoursesUITestCase {
  @MainActor
  private func launchMenus(_ agents: String, video: String? = nil) -> XCUIApplication {
    var settings = [
      "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token", "PARCOURSES_TEST_MENU_AGENTS": agents,
    ]
    settings["PARCOURSES_TEST_AGENT_VIDEO"] = video
    return launch(reset: true, settings: settings)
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

  // MARK: - Pas à pas et vidéo

  @MainActor
  private func openGuide(_ app: XCUIApplication, _ tag: String) {
    openAgents(app)
    let row = app.buttons[tag]
    XCTAssertTrue(row.waitForExistence(timeout: 15))
    row.tap()
  }

  @MainActor
  func testTheVideoPlaysAndTheStepsAreRead() throws {
    let video = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "claude", withExtension: "mp4"))
    let app = launchMenus("none", video: video.absoluteString)
    openGuide(app, "agentsConnectClaude")
    let row = app.buttons["agentsVideo"]
    XCTAssertTrue(row.waitForExistence(timeout: 15))
    XCTAssertEqual(row.label, "Voir comment ça marche, vidéo de 30 secondes, sans son")
    capture(app, "agents-claude-pas-a-pas")
    row.tap()
    let close = app.buttons["agentsVideoClose"]
    XCTAssertTrue(close.waitForExistence(timeout: 15))
    // Toujours ouverte après l'attente maximale : la vidéo a bien été lue.
    XCTAssertFalse(close.waitForNonExistence(timeout: 17))
    capture(app, "agents-video")
    close.tap()
    XCTAssertTrue(close.waitForNonExistence(timeout: 10))
    XCTAssertFalse(app.staticTexts["agentsVideoFailed"].exists)
    let last = app.descendants(matching: .any)["agentsStep.6"]
    reveal(last, in: app)
    XCTAssertEqual(
      last.label,
      "Étape 6 sur 6 : Dans une conversation avec Claude, demandez vos repas. Claude peut vous demander d’accepter chaque ajout."
    )
    capture(app, "agents-claude-pas-a-pas-bas")
  }

  /// Vidéo absente ou hors connexion : le pas à pas reste.
  @MainActor
  func testTheStepsRemainWithoutTheVideo() {
    let app = launchMenus("none", video: "file:///absente.mp4")
    openGuide(app, "agentsConnectChatGPT")
    let row = app.buttons["agentsVideo"]
    XCTAssertTrue(row.waitForExistence(timeout: 15))
    row.tap()
    let failure = app.staticTexts["agentsVideoFailed"]
    XCTAssertTrue(failure.waitForExistence(timeout: 25))
    XCTAssertEqual(failure.label, "La vidéo n’a pas pu s’ouvrir. Suivez le pas à pas ci-dessous.")
    capture(app, "agents-video-echec")
    reveal(app.descendants(matching: .any)["agentsStep.8"], in: app)
    app.terminate()

    let offline = launchMenus("none", video: "offline")
    openGuide(offline, "agentsConnectClaude")
    let notice = offline.descendants(matching: .any)["agentsVideo"].firstMatch
    XCTAssertTrue(notice.waitForExistence(timeout: 15))
    XCTAssertTrue(notice.label.hasPrefix("Vidéo indisponible hors connexion"), notice.label)
    XCTAssertFalse(offline.buttons["agentsVideo"].exists)
    capture(offline, "agents-video-hors-ligne")
  }

  /// Grok : pas à pas écrit, sans vidéo.
  @MainActor
  func testGrokHasNoVideo() {
    let app = launchMenus("none")
    openGuide(app, "agentsConnectGrok")
    XCTAssertTrue(app.staticTexts["menusAgentsEndpoint"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.descendants(matching: .any)["agentsVideo"].exists)
    reveal(app.descendants(matching: .any)["agentsStep.7"], in: app)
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
