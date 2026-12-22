import XCTest

/// Dictée des articles (#166, lot 3), avec le faux moteur (`PARCOURSES_TEST_DICTATION`) : micro à la place du « + »,
/// écoute, relecture (retrait, correction), ajout groupé ; mode courses ; micro refusé, rien entendu.
nonisolated final class DictationUITests: ParcoursesUITestCase {
  private static let sentence = "Du lait, trois yaourts nature et un kilo de pommes"

  /// Pas de micro avant iOS 26 (D4).
  private var dictationIsSupported: Bool {
    ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 26
  }

  /// Ligne d'article, casse du libellé ignorée : le découpeur met une majuscule aux articles dictés (#262).
  @MainActor
  private func item(_ app: XCUIApplication, _ label: String, _ state: String, in list: String? = nil) -> XCUIElement {
    let scope: XCUIElement = list.map { app.collectionViews[$0] } ?? app
    return scope.descendants(matching: .any)
      .matching(NSPredicate(format: "label ==[c] %@ AND value == %@", label, state)).firstMatch
  }

  @MainActor
  private func dictatedEntry(_ app: XCUIApplication, _ label: String) -> XCUIElement {
    app.buttons.matching(NSPredicate(format: "identifier == 'dictatedEntry' AND label ==[c] %@", label)).firstMatch
  }

  /// Ouvre une liste neuve, avec des articles tapés au clavier.
  @MainActor
  private func openList(_ settings: [String: String], items: [String]) -> XCUIApplication {
    let app = launch(reset: true, settings: settings)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    let name = app.alerts.textFields.firstMatch
    tap(app.buttons["newList"], until: name)
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    for text in items {
      focus(entry)
      type(text + "\n", into: entry, app)
    }
    return app
  }

  /// Rappel de recette touché pendant la relecture (#235) : rien de dicté n'est perdu, la recette vient ensuite.
  @MainActor
  func testRecipeReminderWaitsForTheDictatedEntries() throws {
    guard dictationIsSupported else { throw XCTSkip("dictée à partir d'iOS 26") }
    let app = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_DICTATION": Self.sentence, "PARCOURSES_TEST_SHARING": "owner",
        "PARCOURSES_TEST_MENUS": "fresh",
        "PARCOURSES_TEST_NOTIFIED_ENTRY": "77777777-7777-4777-8777-777777777777",
      ])
    openDirectoryList("Courses de la semaine", in: app)
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    microphone.tap()
    let dictated = app.buttons.matching(identifier: "dictatedEntry").firstMatch
    XCTAssertTrue(dictated.waitForExistence(timeout: 20))
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15))
    app.activate()
    let recipe = app.navigationBars["Spaghetti bolognaise"]
    XCTAssertFalse(recipe.waitForExistence(timeout: 6), "la relecture reste affichée")
    XCTAssertTrue(dictated.exists)
    app.buttons["cancelDictation"].tap()
    XCTAssertTrue(recipe.waitForExistence(timeout: 20), "la recette s'ouvre ensuite")
  }

  @MainActor
  func testDictatedEntriesAreReviewedThenAdded() throws {
    let app = openList(["PARCOURSES_TEST_DICTATION": Self.sentence], items: ["pommes"])
    let entry = app.textFields["quickEntry"]
    XCTAssertTrue(item(app, "pommes", "non coché").waitForExistence(timeout: 15))
    guard dictationIsSupported else {
      // iOS 18 à 25 : le « + » reste, la dictée du clavier aussi.
      XCTAssertTrue(app.buttons["addItem"].exists)
      XCTAssertFalse(app.buttons["dictate"].exists)
      return
    }

    // Champ vide : le micro ; dès qu'on tape, le « + » revient au même endroit.
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    XCTAssertEqual(microphone.label, "Dicter des articles")
    XCTAssertFalse(app.buttons["addItem"].exists)
    focus(entry)
    type("x", into: entry, app)
    XCTAssertTrue(app.buttons["addItem"].waitForExistence(timeout: 15))
    XCTAssertFalse(microphone.exists)
    entry.typeText(XCUIKeyboardKey.delete.rawValue)
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))

    // Écoute : le texte au fil de l'eau, puis la relecture après le silence.
    microphone.tap()
    XCTAssertTrue(app.descendants(matching: .any)["dictationTranscript"].waitForExistence(timeout: 15))
    capture(app, "1-ecoute")
    let add = app.buttons["dictationAdd"]
    XCTAssertTrue(add.waitForExistence(timeout: 15))
    XCTAssertEqual(add.label, "Ajouter 3 articles")
    XCTAssertTrue(app.navigationBars["3 articles proposés"].exists)
    capture(app, "2-relecture")

    // Croix : la ligne part, le total suit.
    let milk = dictatedEntry(app, "lait")
    XCTAssertTrue(milk.exists)
    app.buttons.matching(NSPredicate(format: "label ==[c] %@", "Retirer lait")).firstMatch.tap()
    XCTAssertTrue(milk.waitForNonExistence(timeout: 15))
    XCTAssertEqual(add.label, "Ajouter 2 articles")

    // Toucher une ligne ouvre le panneau « Article » : 3 yaourts deviennent 4.
    dictatedEntry(app, "yaourts nature, 3").tap()
    let save = app.buttons["saveItem"]
    XCTAssertTrue(save.waitForExistence(timeout: 15))
    app.buttons["quantityIncrement"].tap()
    save.tap()
    XCTAssertTrue(dictatedEntry(app, "yaourts nature, 4").waitForExistence(timeout: 15))
    capture(app, "3-correction")

    // Ajout : le kilo met à jour les pommes de la liste, les yaourts s'ajoutent ; rien d'autre.
    tap(add, until: item(app, "pommes, 1 kg", "non coché"))
    XCTAssertTrue(add.waitForNonExistence(timeout: 15))
    XCTAssertTrue(item(app, "yaourts nature, 4", "non coché").exists)
    XCTAssertFalse(item(app, "lait", "non coché").exists)
    XCTAssertFalse(item(app, "pommes", "non coché").exists)
    capture(app, "4-ajoutes")
  }

  @MainActor
  func testCancelAddsNothing() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = openList(["PARCOURSES_TEST_DICTATION": Self.sentence], items: [])
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    microphone.tap()
    XCTAssertTrue(app.buttons["dictationAdd"].waitForExistence(timeout: 15))
    app.buttons["cancelDictation"].tap()
    XCTAssertTrue(app.buttons["dictationAdd"].waitForNonExistence(timeout: 15))
    XCTAssertTrue(app.staticTexts["Liste vide"].exists)
  }

  /// Double appui sur « Terminé » : « Ajouter N articles » prend sa place, rien ne s'ajoute sans relecture.
  @MainActor
  func testDoubleTapOnDoneKeepsTheReview() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = openList(
      ["PARCOURSES_TEST_DICTATION": Self.sentence, "PARCOURSES_TEST_DICTATION_SILENCE": "600"], items: [])
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    microphone.tap()
    XCTAssertTrue(app.descendants(matching: .any)["dictationTranscript"].waitForExistence(timeout: 15))
    app.buttons["dictationDone"].doubleTap()
    let add = app.buttons["dictationAdd"]
    XCTAssertTrue(add.waitForExistence(timeout: 15))
    XCTAssertFalse(add.waitForNonExistence(timeout: 3), "la relecture reste affichée")
    XCTAssertFalse(item(app, "lait", "non coché").exists)
  }

  /// Panneau non modal : un appui long sur un article de la liste, derrière lui, ferme la dictée sans rien ajouter,
  /// puis ouvre le panneau « Article » (SwiftUI refuserait une seconde feuille).
  @MainActor
  func testAnotherSheetWaitsForTheDictationToClose() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = openList(
      ["PARCOURSES_TEST_DICTATION": Self.sentence, "PARCOURSES_TEST_DICTATION_SILENCE": "600"], items: ["beurre"])
    let butter = item(app, "beurre", "non coché")
    XCTAssertTrue(butter.waitForExistence(timeout: 15))
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    microphone.tap()
    XCTAssertTrue(app.buttons["dictationDone"].waitForExistence(timeout: 15))
    butter.press(forDuration: 1.0)
    XCTAssertTrue(app.buttons["saveItem"].waitForExistence(timeout: 15))
    XCTAssertFalse(app.buttons["dictationDone"].exists)
    XCTAssertFalse(app.buttons["dictationAdd"].exists)
    XCTAssertFalse(item(app, "lait", "non coché").exists)
  }

  @MainActor
  func testDeniedMicrophoneOffersTheSettings() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = openList(["PARCOURSES_TEST_DICTATION": "denied"], items: [])
    app.buttons["dictate"].tap()
    XCTAssertTrue(app.staticTexts["Le micro n'est pas autorisé."].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["dictationSettings"].exists)
    capture(app, "micro-refuse")
  }

  @MainActor
  func testNothingHeardOffersARetry() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = openList(["PARCOURSES_TEST_DICTATION": "nothing"], items: [])
    app.buttons["dictate"].tap()
    XCTAssertTrue(app.staticTexts["Je n'ai rien entendu."].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["dictationRetry"].exists)
    capture(app, "rien-entendu")
  }

  /// Mode courses : micro dans le champ, « Terminer » sur la même ligne ; la liste reste utilisable pendant l'écoute
  /// (panneau non modal) ; les articles ajoutés prennent leur place.
  @MainActor
  func testShoppingDictation() throws {
    try XCTSkipUnless(dictationIsSupported, "pas de micro avant iOS 26")
    let app = enterShopping(
      confidenceQ: nil, items: ["tomates", "beurre"],
      settings: [
        "PARCOURSES_TEST_DICTATION": "deux litres de lait et du pain", "PARCOURSES_TEST_DICTATION_SILENCE": "600",
      ])
    // L'écran Liste, recouvert par le mode courses, garde son micro dans l'arbre : on prend celui qu'on peut toucher.
    XCTAssertTrue(app.buttons["dictate"].waitForExistence(timeout: 15))
    let microphone = try XCTUnwrap(
      app.buttons.matching(identifier: "dictate").allElementsBoundByIndex.first { $0.isHittable })
    XCTAssertEqual(
      microphone.frame.midY, app.buttons["finish"].frame.midY, accuracy: 4, "micro et « Terminer » sur la même ligne")
    microphone.tap()
    XCTAssertTrue(app.descendants(matching: .any)["dictationTranscript"].waitForExistence(timeout: 15))

    // Pendant l'écoute, on coche derrière le panneau.
    let tomatoes = item(app, "tomates", "non coché", in: "shoppingList")
    tap(tomatoes, until: app.buttons["undo"])
    capture(app, "courses-ecoute")

    app.buttons["dictationDone"].tap()
    let add = app.buttons["dictationAdd"]
    XCTAssertTrue(add.waitForExistence(timeout: 15))
    XCTAssertEqual(add.label, "Ajouter 2 articles")
    // « Ajouter » ignore un appui dans l'instant où il remplace « Terminé » : `tap(_:until:)` le refait.
    tap(add, until: item(app, "lait, 2 l", "non coché", in: "shoppingList"))
    XCTAssertTrue(add.waitForNonExistence(timeout: 15))
    XCTAssertTrue(item(app, "pain", "non coché", in: "shoppingList").exists)
    capture(app, "courses-ajoutes")
  }
}
