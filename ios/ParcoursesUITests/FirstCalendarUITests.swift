import XCTest

/// Aucun calendrier : le premier se nomme pendant l'approbation d'un agent, ou d'un jeton (#396).
nonisolated final class FirstCalendarUITests: ParcoursesUITestCase {
  @MainActor
  private func launchEmpty(
    dark: Bool = false, arguments: [String] = [], settings: [String: String] = [:]
  ) -> XCUIApplication {
    launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "empty"].merging(settings) { $1 })
  }

  @MainActor
  private func openRequest(_ app: XCUIApplication) -> XCUIElement {
    openAgents(app)
    let entry = app.buttons["agentsApprove"]
    reveal(entry, in: app)
    entry.tap()
    let code = app.textFields["pairingCodeField"]
    XCTAssertTrue(code.waitForExistence(timeout: 15))
    code.tap()
    code.typeText("7k3m-9qxz")
    app.buttons["pairingCodeSubmit"].tap()
    XCTAssertTrue(app.staticTexts["pairingClient"].waitForExistence(timeout: 15))
    let name = app.textFields["firstCalendarName"]
    reveal(name, in: app)
    return name
  }

  @MainActor
  private func replace(_ field: XCUIElement, with text: String) {
    let current = field.value as? String ?? ""
    // Au bout du texte : le curseur se pose là où l'on touche.
    field.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
    field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: current.count) + text)
  }

  @MainActor
  private func waitForConnection(_ app: XCUIApplication) {
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    expectation(for: NSPredicate(format: "label == %@", "Claude est connecté."), evaluatedWith: result)
    waitForExpectations(timeout: 15)
  }

  @MainActor
  func testTheFirstCalendarIsCreatedWithTheApproval() {
    let app = launchEmpty()
    let name = openRequest(app)
    XCTAssertEqual(name.value as? String, "Menus du foyer")
    XCTAssertFalse(app.staticTexts["Créez d’abord un calendrier."].exists)
    let write = app.switches["firstCalendarWrite"]
    reveal(write, in: app)
    XCTAssertEqual(write.value as? String, "1")
    let confirm = app.switches["pairingConfirm"]
    reveal(confirm, in: app)
    switchOn(confirm)
    capture(app, "agents-premier-calendrier")
    let approve = app.buttons["pairingApprove"]
    XCTAssertTrue(approve.isEnabled)

    // Vers le haut : `reveal` ne fait défiler que vers le bas.
    for _ in 0..<4 where !name.isHittable { app.swipeDown(velocity: .slow) }
    replace(name, with: "")
    XCTAssertTrue(app.staticTexts["firstCalendarProblem"].waitForExistence(timeout: 10))
    capture(app, "agents-premier-calendrier-sans-nom")
    XCTAssertFalse(approve.isEnabled)
    name.typeText("Repas de Zoé")
    // Clavier ouvert : « Autoriser » reste accessible.
    XCTAssertTrue(app.keyboards.firstMatch.exists)
    reveal(approve, in: app)
    XCTAssertTrue(approve.isEnabled)
    XCTAssertTrue(approve.isHittable)
    approve.tap()
    waitForConnection(app)
    app.buttons["pairingClose"].tap()
    openTab("Menus", in: app)
    XCTAssertTrue(
      app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Repas de Zoé")).firstMatch
        .waitForExistence(timeout: 15))
  }

  /// Accord perdu : le calendrier apparaît coché. La passerelle de test refuserait un second calendrier.
  @MainActor
  func testAFailedApprovalKeepsTheCreatedCalendar() {
    let app = launchEmpty(settings: ["PARCOURSES_TEST_PAIRING_FAILS_ONCE": "1"])
    let name = openRequest(app)
    let write = app.switches["firstCalendarWrite"]
    reveal(write, in: app)
    write.switches.firstMatch.tap()
    expectation(for: NSPredicate(format: "value == %@", "0"), evaluatedWith: write)
    waitForExpectations(timeout: 10)
    let confirm = app.switches["pairingConfirm"]
    reveal(confirm, in: app)
    switchOn(confirm)
    let approve = app.buttons["pairingApprove"]
    reveal(approve, in: app)
    approve.tap()
    let calendar = app.switches["Menus du foyer"]
    XCTAssertTrue(calendar.waitForExistence(timeout: 15))
    XCTAssertEqual(calendar.value as? String, "1")
    XCTAssertFalse(name.exists)
    // Décochée avant l'envoi, l'écriture le reste.
    let writing = app.switches.matching(NSPredicate(format: "label BEGINSWITH %@", "Autoriser l’écriture")).firstMatch
    reveal(writing, in: app)
    XCTAssertEqual(writing.value as? String, "0")
    capture(app, "agents-premier-calendrier-echec")
    reveal(approve, in: app)
    XCTAssertTrue(approve.isEnabled)
    approve.tap()
    waitForConnection(app)
  }

  @MainActor
  func testATokenCreatesTheFirstCalendar() {
    let app = launchEmpty()
    openAgents(app)
    app.buttons["agentsConnectOther"].tap()
    app.buttons["agentsCreateToken"].tap()
    let name = app.textFields["firstCalendarName"]
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    capture(app, "agents-jeton-premier-calendrier")
    let submit = app.buttons["agentsTokenSubmit"]
    reveal(submit, in: app)
    XCTAssertTrue(submit.isEnabled)
    submit.tap()
    XCTAssertTrue(app.navigationBars["Jeton créé"].waitForExistence(timeout: 15))
  }

  @MainActor
  func testFirstCalendarDark() {
    let app = launchEmpty(dark: true)
    _ = openRequest(app)
    reveal(app.buttons["pairingApprove"], in: app)
    capture(app, "agents-premier-calendrier-sombre")
  }

  /// Très grands caractères : le champ, sa raison et « Autoriser » restent atteignables.
  @MainActor
  func testFirstCalendarAX5() {
    let app = launchEmpty(arguments: [
      "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL",
    ])
    let name = openRequest(app)
    capture(app, "agents-premier-calendrier-ax5")
    replace(name, with: "")
    let problem = app.staticTexts["firstCalendarProblem"]
    reveal(problem, in: app)
    XCTAssertEqual(problem.label, "Donnez un nom au calendrier pour continuer.")
    let approve = app.buttons["pairingApprove"]
    reveal(approve, in: app)
    XCTAssertTrue(approve.isHittable)
  }
}
