import XCTest

/// « Supprimer mes données… » (#68 §5.1, §5.2), lancée sans passerelle : la suppression ne purge que l'appareil
/// (§5.7), avec les mêmes écrans.
nonisolated final class AccountDeletionUITests: ParcoursesUITestCase {
  /// `AuthBootstrap.localOnlyArgument` : sans passerelle, même avec `Local.xcconfig`.
  static let localOnly = ["PARCOURSES_TEST_LOCAL_ONLY"]

  @MainActor
  func testCancelKeepsEverythingAndDeleteEmptiesTheLists() {
    let app = launch(reset: true, launchArguments: Self.localOnly)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    entry.tap()
    type("tomates\n", into: entry, app)
    XCTAssertTrue(row(app, "tomates", "non coché").waitForExistence(timeout: 15))
    app.navigationBars.buttons.firstMatch.tap()
    // Écran de la liste parti : son titre (« Semaine », dans le ticket) ne répond plus à la recherche.
    XCTAssertTrue(app.descendants(matching: .any)["listTitle"].waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["Semaine"].waitForExistence(timeout: 15))

    // Annuler ne touche à rien.
    let confirmation = openConfirmation(app)
    capture(app, "suppression-1-confirmation")
    confirmation.buttons["Annuler"].firstMatch.tap()
    XCTAssertTrue(confirmation.waitForNonExistence(timeout: 15))
    openTab("Listes", in: app)
    XCTAssertTrue(app.staticTexts["Semaine"].waitForExistence(timeout: 15))

    // Supprimer : message, puis l'écran Listes vide.
    openConfirmation(app).buttons["Supprimer"].firstMatch.tap()
    let done = app.alerts["Vos données ont été supprimées."]
    XCTAssertTrue(done.waitForExistence(timeout: 15))
    capture(app, "suppression-2-terminee")
    done.buttons["OK"].firstMatch.tap()
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 10))
    XCTAssertFalse(app.staticTexts["Semaine"].exists)
    capture(app, "suppression-3-listes-vides")

    // Rien ne revient après une relance.
    app.terminate()
    let relaunched = launch(reset: false, launchArguments: Self.localOnly)
    XCTAssertTrue(relaunched.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
  }

  /// Lien d'invitation touché pendant la reprise d'une suppression (#248) : sa carte s'ouvre une fois le message lu, que
  /// le compte soit gardé ou supprimé.
  @MainActor
  func testLinkOpenedWhileADeletionResumesShowsItsCard() throws {
    let link = try XCTUnwrap(URL(string: "parcourses://invitation#AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"))
    for (outcome, title) in [("offline", "Connexion requise."), ("done", "Vos données ont été supprimées.")] {
      let app = launch(
        reset: true, settings: ["PARCOURSES_TEST_SHARING": "invitation", "PARCOURSES_TEST_PENDING_DELETION": outcome])
      let message = app.alerts[title]
      XCTAssertTrue(message.waitForExistence(timeout: 20), outcome)
      app.open(link)
      XCTAssertTrue(message.waitForExistence(timeout: 20), outcome)
      let card = app.buttons["closeInvitationSheet"]
      XCTAssertFalse(card.exists, "la carte attend que le message soit lu")
      message.buttons["OK"].firstMatch.tap()
      XCTAssertTrue(card.waitForExistence(timeout: 20), outcome)
      capture(app, "lien-apres-reprise-\(outcome)")
      app.terminate()
    }
  }

  /// « Annuler » refusé tout de suite (envoi trop récent) : le message « Réessayez dans un instant » s'affiche, l'écran
  /// ne reste pas sans issue (#248).
  @MainActor
  func testRefusedCancelShowsItsMessage() {
    let app = launch(
      reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_PENDING_DELETION": "doubt"])
    let alert = app.alerts["La suppression n'a pas pu être confirmée."]
    XCTAssertTrue(alert.waitForExistence(timeout: 20))
    alert.buttons["Annuler"].firstMatch.tap()
    let retry = alert.staticTexts["Réessayez dans un instant."]
    XCTAssertTrue(retry.waitForExistence(timeout: 15))
    // Encore une fois : même issue, même texte.
    alert.buttons["Annuler"].firstMatch.tap()
    XCTAssertTrue(closesBriefly(alert), "l'alerte se ferme")
    XCTAssertTrue(retry.waitForExistence(timeout: 15), "le message revient")
    alert.buttons["Réessayer"].firstMatch.tap()
    XCTAssertTrue(closesBriefly(alert), "l'alerte se ferme")
    XCTAssertTrue(alert.waitForExistence(timeout: 15), "le doute est présenté de nouveau")
  }

  /// L'alerte refermée ne revient qu'une seconde plus tard : `waitForNonExistence`, qui regarde une fois par seconde,
  /// peut manquer ce moment. Relevés enchaînés sans pause.
  @MainActor
  private func closesBriefly(_ alert: XCUIElement) -> Bool {
    let deadline = Date.now.addingTimeInterval(8)
    while Date.now < deadline {
      if !alert.exists { return true }
    }
    return false
  }

  /// Échec immédiat, pendant que la confirmation se ferme : le message s'affiche, puis l'onglet se débloque.
  @MainActor
  func testImmediateFailureShowsItsMessage() {
    let app = launch(reset: true, settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openUserConnection(app)
    let button = app.buttons["deleteMyData"]
    reveal(button, in: app)
    button.tap()
    let confirmation = app.alerts["Supprimer toutes vos données ?"]
    XCTAssertTrue(confirmation.waitForExistence(timeout: 15))
    confirmation.buttons["Supprimer"].firstMatch.tap()
    let message = app.alerts["Connexion requise."]
    XCTAssertTrue(message.waitForExistence(timeout: 15))
    message.buttons["OK"].firstMatch.tap()
    openTab("Listes", in: app)
  }

  /// Libellés lus par VoiceOver : section, bouton et son indice, confirmation et ses boutons.
  @MainActor
  func testVoiceOverLabels() {
    let app = launch(reset: true, launchArguments: Self.localOnly)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    openUserConnection(app)
    let button = app.buttons["deleteMyData"]
    reveal(button, in: app)
    XCTAssertEqual(button.label, "Supprimer mes données…")
    XCTAssertTrue(app.staticTexts["VOS DONNÉES"].exists || app.staticTexts["Vos données"].exists)
    XCTAssertTrue(app.staticTexts["Vous pouvez effacer vos listes et vos visites de cet appareil."].exists)
    XCTAssertGreaterThanOrEqual(button.frame.height, 44)
    button.tap()
    let confirmation = app.alerts["Supprimer toutes vos données ?"]
    XCTAssertTrue(confirmation.waitForExistence(timeout: 15))
    XCTAssertTrue(confirmation.staticTexts["Vos listes et vos visites seront effacées de cet appareil."].exists)
    XCTAssertTrue(confirmation.buttons["Supprimer"].firstMatch.exists)
    XCTAssertTrue(confirmation.buttons["Annuler"].firstMatch.exists)
    confirmation.buttons["Annuler"].firstMatch.tap()
  }

  /// Connexion utilisateur, puis « Supprimer mes données… » : renvoie l'alerte de confirmation.
  @MainActor
  @discardableResult
  private func openConfirmation(_ app: XCUIApplication) -> XCUIElement {
    openUserConnection(app)
    let button = app.buttons["deleteMyData"]
    reveal(button, in: app)
    button.tap()
    let confirmation = app.alerts["Supprimer toutes vos données ?"]
    XCTAssertTrue(confirmation.waitForExistence(timeout: 15))
    return confirmation
  }
}
