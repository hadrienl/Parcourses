import Network
import Synchronization
import XCTest

/// « Ajouter à Claude » (#335) : l'approbation s'affiche par-dessus le navigateur intégré, qui reste ouvert, et la page
/// de l'agent termine seule. claude.ai et la page `/oauth/` sont remplacés par `AgentPage`, servie en local.
nonisolated final class AgentBrowserUITests: ParcoursesUITestCase {
  @MainActor
  func testTheAgentPageFinishesAfterApproval() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page)
    decide("pairingApprove", in: app, page: page)
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    expectation(for: NSPredicate(format: "label == %@", "Claude est connecté."), evaluatedWith: result)
    waitForExpectations(timeout: 15)
    capture(app, "agents-claude-connecte")
    finish(in: app)
  }

  @MainActor
  func testTheAgentPageFinishesAfterRefusal() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page)
    decide("pairingDeny", in: app, page: page)
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    XCTAssertEqual(result.label, "Connexion refusée.")
    finish(in: app)
  }

  /// Connexion non confirmée : l'app ne dit ni « connecté » ni « échec », et dit comment vérifier.
  @MainActor
  func testAnUnconfirmedReturnIsNotShownAsConnected() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page, settings: ["PARCOURSES_TEST_PAIRING_LOST": "1"])
    decide("pairingApprove", in: app, page: nil)
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    expectation(
      for: NSPredicate(format: "label CONTAINS %@", "n’a pas pu confirmer la connexion"), evaluatedWith: result)
    waitForExpectations(timeout: 15)
    capture(app, "agents-claude-non-confirme")
    app.buttons["pairingClose"].tap()
    // La page de l'agent est toujours là, en attente.
    XCTAssertTrue(app.webViews.links["Ouvrir dans Parcourses"].waitForExistence(timeout: 15))
  }

  /// « Changer de compte » se fait sur place ; abandonné, la demande revient, et le navigateur est resté ouvert.
  @MainActor
  func testChangingAccountKeepsTheBrowserOpen() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page)
    let change = app.buttons["pairingSwitchAccount"]
    reveal(change, in: app)
    change.tap()
    let close = app.buttons["closeSignIn"]
    XCTAssertTrue(close.waitForExistence(timeout: 15))
    close.tap()
    XCTAssertTrue(app.staticTexts["pairingClient"].waitForExistence(timeout: 15))
    decide("pairingApprove", in: app, page: page)
    XCTAssertTrue(app.staticTexts["pairingResult"].waitForExistence(timeout: 15))
    finish(in: app)
  }

  /// Accord enregistré, réponse perdue : « Changer de compte » le relit et le montre, au lieu de changer (#340).
  @MainActor
  func testChangingAccountShowsAnApprovalWhoseAnswerWasLost() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page, settings: ["PARCOURSES_TEST_PAIRING_ANSWER_LOST": "1"])
    decide("pairingApprove", in: app, page: page)
    let lost = NSPredicate(format: "label BEGINSWITH %@", "Le service Parcourses est indisponible")
    reveal(app.staticTexts.matching(lost).firstMatch, in: app)
    let change = app.buttons["pairingSwitchAccount"]
    reveal(change, in: app)
    change.tap()
    let result = app.staticTexts["pairingResult"]
    XCTAssertTrue(result.waitForExistence(timeout: 15))
    expectation(for: NSPredicate(format: "label == %@", "Claude est connecté."), evaluatedWith: result)
    waitForExpectations(timeout: 15)
    XCTAssertFalse(app.buttons["closeSignIn"].exists)
    finish(in: app)
  }

  /// Sans session ou demande expirée : le message s'affiche par-dessus le navigateur, qui reste ouvert.
  @MainActor
  func testARefusedRequestKeepsTheBrowserOpen() throws {
    for (code, identifier) in [("account_required", "pairingSignIn"), ("not_found", "pairingResult")] {
      let page = try AgentPage()
      defer { page.stop() }
      let app = openApproval(page, settings: ["PARCOURSES_TEST_PAIRING_REFUSAL": code], shows: identifier)
      app.navigationBars["Approuver une connexion"].buttons["Fermer"].tap()
      let link = app.webViews.links["Ouvrir dans Parcourses"]
      XCTAssertTrue(link.waitForExistence(timeout: 15), code)
      expectation(for: NSPredicate(format: "isHittable == true"), evaluatedWith: link)
      waitForExpectations(timeout: 10)
      app.terminate()
    }
  }

  /// Navigateur fermé sans qu'aucune demande n'arrive (#407) : la page dit quoi vérifier, à chaque essai.
  @MainActor
  func testClosingClaudeWithoutConnectionExplainsWhatToCheck() throws {
    let page = try AgentPage()
    defer { page.stop() }
    for (suffix, dark, arguments) in [
      ("clair", false, []), ("sombre", true, []),
      ("grand-texte", false, ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]),
    ] as [(String, Bool, [String])] {
      let app = openClaude(page, dark: dark, arguments: arguments)
      let account = app.staticTexts["agentsAccountNotice"]
      let help = app.staticTexts["agentsUnconnected"]
      let open = app.buttons["agentsClaudeOpen"]
      reveal(account, in: app)
      capture(app, "agents-claude-compte-\(suffix)")
      reveal(open, in: app)
      XCTAssertFalse(help.exists)
      open.tap()
      closeBrowser(in: app)
      XCTAssertTrue(help.waitForExistence(timeout: 15), suffix)
      XCTAssertTrue(help.label.hasPrefix("Si rien ne s’est passé, vérifiez le compte sélectionné dans Claude."))
      capture(app, "agents-claude-non-connecte-\(suffix)")
      reveal(open, in: app)
      open.tap()
      closeBrowser(in: app)
      // L'aide s'insère au-dessus du bouton : en grand texte, elle restait hors de l'écran (#418).
      XCTAssertTrue(help.waitForExistence(timeout: 15), suffix)
      XCTAssertTrue(help.isHittable, suffix)
      capture(app, "agents-claude-non-connecte-encore-\(suffix)")
      app.terminate()
    }
  }

  /// Claude déjà connecté, ou agents illisibles (#407) : rien n'est dit au retour.
  @MainActor
  func testNoAccountHelpWhenConnectedOrUnknown() throws {
    let page = try AgentPage()
    defer { page.stop() }
    for grant in ["connected", "unreadable"] {
      let app = openClaude(page, settings: ["PARCOURSES_TEST_CLAUDE_GRANT": grant])
      let open = app.buttons["agentsClaudeOpen"]
      reveal(open, in: app)
      open.tap()
      closeBrowser(in: app)
      XCTAssertTrue(open.waitForExistence(timeout: 15), grant)
      XCTAssertFalse(app.staticTexts["agentsUnconnected"].waitForExistence(timeout: 5), grant)
      app.terminate()
    }
  }

  /// Demande arrivée puis refusée (#407) : le compte Claude convient, aucune aide au retour.
  @MainActor
  func testNoAccountHelpOnceARequestArrived() throws {
    let page = try AgentPage()
    defer { page.stop() }
    let app = openApproval(page)
    decide("pairingDeny", in: app, page: page)
    XCTAssertTrue(app.staticTexts["pairingResult"].waitForExistence(timeout: 15))
    finish(in: app)
    closeBrowser(in: app)
    XCTAssertTrue(app.buttons["agentsClaudeOpen"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.staticTexts["agentsUnconnected"].waitForExistence(timeout: 5))
  }

  // MARK: - Étapes

  @MainActor
  private func openClaude(
    _ page: AgentPage, dark: Bool = false, arguments: [String] = [], settings: [String: String] = [:]
  ) -> XCUIApplication {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token",
        "PARCOURSES_TEST_AGENT_PAGE": page.address,
      ].merging(settings) { _, new in new })
    openAgents(app)
    let claude = app.buttons["agentsConnectClaude"]
    reveal(claude, in: app)
    claude.tap()
    return app
  }

  /// Ferme le navigateur intégré par son bouton, en français ou en anglais selon le simulateur.
  @MainActor
  private func closeBrowser(in app: XCUIApplication) {
    XCTAssertTrue(
      app.webViews.links["Ouvrir dans Parcourses"].firstMatch.waitForExistence(timeout: 60)
        || app.webViews.staticTexts["Retour chez Claude"].exists)
    let close = app.buttons.matching(NSPredicate(format: "label IN %@", ["Fermer", "Close", "OK", "Done"])).firstMatch
    XCTAssertTrue(close.waitForExistence(timeout: 15))
    close.tap()
    XCTAssertTrue(app.webViews.firstMatch.waitForNonExistence(timeout: 15))
  }

  @MainActor
  private func openApproval(
    _ page: AgentPage, settings: [String: String] = [:], shows identifier: String = "pairingClient"
  ) -> XCUIApplication {
    let app = openClaude(page, settings: settings)
    let open = app.buttons["agentsClaudeOpen"]
    XCTAssertTrue(open.waitForExistence(timeout: 15))
    open.tap()
    let link = app.webViews.links["Ouvrir dans Parcourses"]
    XCTAssertTrue(link.waitForExistence(timeout: 60), "page de l'agent chargée")
    // Au centre du lien : iOS 18 vise son début, sous la bande de 24 points du balayage retour, qui prend le toucher.
    link.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
    let shown = app.descendants(matching: .any)[identifier].firstMatch
    confirmOpening(in: app, until: shown)
    XCTAssertTrue(shown.waitForExistence(timeout: 15), "approbation affichée")
    return app
  }

  /// Le système peut demander « Ouvrir dans Parcourses ? », dans l'app ou au-dessus d'elle selon la version.
  @MainActor
  private func confirmOpening(in app: XCUIApplication, until shown: XCUIElement) {
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let labels = NSPredicate(format: "label IN %@", ["Ouvrir", "Open"])
    let deadline = Date.now.addingTimeInterval(10)
    while Date.now < deadline, !shown.exists {
      for host in [app, springboard] {
        let confirm = host.buttons.matching(labels).firstMatch
        if confirm.exists {
          confirm.tap()
          return
        }
      }
    }
  }

  /// Décide dans l'app ; `page` apprend la décision comme le ferait le serveur.
  @MainActor
  private func decide(_ button: String, in app: XCUIApplication, page: AgentPage?) {
    let decision = app.buttons[button]
    if button == "pairingApprove" {
      let confirm = app.switches["pairingConfirm"]
      reveal(confirm, in: app)
      switchOn(confirm)
    }
    reveal(decision, in: app)
    decision.tap()
    page?.decide()
  }

  /// Approbation fermée : la page de l'agent est toujours là et a terminé seule.
  @MainActor
  private func finish(in app: XCUIApplication) {
    app.buttons["pairingClose"].tap()
    XCTAssertTrue(
      app.webViews.staticTexts["Retour chez Claude"].waitForExistence(timeout: 20), "la page a reçu son retour")
    capture(app, "agents-claude-retour")
  }
}

/// Page de l'agent, servie en local : comme `/oauth/`, elle ouvre l'app par `parcourses://`, puis interroge le serveur
/// jusqu'à la décision et part alors vers l'adresse de retour.
nonisolated private final class AgentPage: Sendable {
  private let listener: NWListener
  private let isDecided = Flag()
  let address: String

  private static let waiting = """
    <!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
    <title>Connexion</title><h1>Connexion à Parcourses</h1>
    <p><a href="parcourses://oauth-pairing#\(String(repeating: "A", count: 43)).7K3M9QXZ">Ouvrir dans Parcourses</a></p>
    <script>
    setInterval(async () => {
      const answer = await fetch("/poll", { cache: "no-store" }).then((r) => r.text()).catch(() => "");
      if (answer === "done") location.replace("/return");
    }, 1000);
    </script></html>
    """
  private static let returned = """
    <!doctype html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
    <title>Claude</title><p>Retour chez Claude</p></html>
    """

  init() throws {
    listener = try NWListener(using: .tcp, on: .any)
    let ready = DispatchSemaphore(value: 0)
    let decided = isDecided
    listener.stateUpdateHandler = { if case .ready = $0 { ready.signal() } }
    listener.newConnectionHandler = { Self.answer($0, decided) }
    listener.start(queue: .global())
    guard ready.wait(timeout: .now() + 10) == .success, let port = listener.port else {
      throw URLError(.cannotConnectToHost)
    }
    address = "http://127.0.0.1:\(port.rawValue)/"
  }

  func decide() { isDecided.raise() }

  func stop() { listener.cancel() }

  private static func answer(_ connection: NWConnection, _ decided: Flag) {
    connection.start(queue: .global())
    connection.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { data, _, _, _ in
      guard let data else { return connection.cancel() }
      let path = String(decoding: data, as: UTF8.self).split(separator: " ").dropFirst().first ?? "/"
      let body =
        switch path {
        case "/poll": decided.isRaised ? "done" : "waiting"
        case "/return": returned
        default: waiting
        }
      let head =
        "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: \(body.utf8.count)\r\n"
        + "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
      connection.send(content: Data((head + body).utf8), completion: .contentProcessed { _ in connection.cancel() })
    }
  }
}

nonisolated private final class Flag: Sendable {
  private let value = Mutex(false)
  var isRaised: Bool { value.withLock { $0 } }
  func raise() { value.withLock { $0 = true } }
}
