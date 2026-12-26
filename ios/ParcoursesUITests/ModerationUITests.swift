import XCTest

/// Signaler et bloquer (#173, App Review 1.2), sur le serveur en mémoire de `UITestSharingGateway` : invitation reçue,
/// membres d'une liste partagée, suggestion du catalogue, section Contact d'À propos. Les captures (`moderation-…`)
/// servent à la PR (`xcrun xcresulttool export attachments`).
nonisolated final class ModerationUITests: ParcoursesUITestCase {
  private static let largeText = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"]

  @MainActor
  private func launch(
    _ scenario: String, dark: Bool = false, largeText: Bool = false, reportError: String? = nil,
    secondList: Bool = false
  ) -> XCUIApplication {
    let app = XCUIApplication()
    if secondList { app.launchEnvironment["PARCOURSES_TEST_SECOND_LIST"] = "1" }
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = scenario
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-moderation"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    if let reportError { app.launchEnvironment["PARCOURSES_TEST_REPORT_ERROR"] = reportError }
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    if largeText { app.launchArguments += Self.largeText }
    app.launch()
    return app
  }

  @MainActor
  private func suffix(dark: Bool, largeText: Bool) -> String {
    (dark ? "-sombre" : "-clair") + (largeText ? "-texte-agrandi" : "")
  }

  /// Capsule de confirmation : son texte commence par `prefix`.
  @MainActor
  private func expectToast(_ app: XCUIApplication, startingWith prefix: String) {
    // Une capsule par écran empilé ou par onglet gardé (feuille, liste, Mes listes, Aujourd'hui) : l'une d'elles doit
    // être visible, pas seulement présente. Restée sous une feuille, elle n'est pas touchable (#178, relecture).
    let toasts = app.descendants(matching: .any)
      .matching(NSPredicate(format: "identifier == %@ AND label BEGINSWITH %@", "sharingToast", prefix))
    // Elle ne reste que 4 s, et un runner lent met environ une seconde par lecture : elle était partie avant la dernière
    // (run 51897770255). `waitForExistence` attend une seconde avant de regarder : seulement si elle n'est pas déjà là.
    let screen = app.windows.firstMatch.frame
    let first = toasts.firstMatch
    XCTAssertTrue(first.exists || first.waitForExistence(timeout: 10), prefix)
    // Relue pendant 2 s au plus : à peine affichée, elle peut être encore sous une feuille qui se ferme.
    let deadline = Date.now.addingTimeInterval(2)
    var shown = false
    repeat {
      shown = toasts.allElementsBoundByIndex.contains { $0.isHittable && screen.contains($0.frame) }
    } while !shown && Date.now < deadline
    XCTAssertTrue(shown, "capsule cachée ou hors de l'écran : \(prefix)")
  }

  /// Carte ouverte par le lien de l'e-mail (feuille) : la confirmation et le refus s'affichent dans la feuille.
  @MainActor
  func testReportFromAnInvitationLinkShowsItsMessageInTheSheet() {
    for (error, message) in [
      ("report_limit", "Trop de signalements aujourd'hui. Réessayez demain."),
      (nil, "Merci. Nous examinons votre signalement sous 24\u{00A0}h."),
    ] {
      let app = launch("invitation", reportError: error)
      XCTAssertTrue(app.buttons["invitationMore"].waitForExistence(timeout: 15))
      app.open(URL(string: "parcourses://invitation#MaTcHiNgToKeNmAtChInGtOkEn0123456789-_AbCde")!)
      let sheet = app.buttons["closeInvitationSheet"]
      XCTAssertTrue(sheet.waitForExistence(timeout: 15))
      // Celle de Mes listes reste visible au-dessus de la feuille (détente `.medium`) : la carte de la feuille est
      // la plus basse.
      let menus = app.buttons.matching(identifier: "invitationMore")
      XCTAssertTrue(menus.element(boundBy: 1).waitForExistence(timeout: 15))
      let more = menus.allElementsBoundByIndex.max { $0.frame.minY < $1.frame.minY }!
      tapMenu(more)
      app.buttons["Signaler l'invitation"].tap()
      let alert = app.alerts["Signaler cette invitation\u{00A0}?"]
      XCTAssertTrue(alert.waitForExistence(timeout: 5))
      alert.buttons["Signaler"].firstMatch.tap()
      expectToast(app, startingWith: message)
      XCTAssertTrue(sheet.exists)
      if error == nil { capture(app, "moderation-15-lien-signale-clair") }
      app.terminate()
    }
  }

  /// Blocage depuis le lien de l'e-mail, ouvert par-dessus une liste : la confirmation reste dans la feuille, à
  /// l'écran, jusqu'à « Fermer ». Fermée tout de suite, elle tombait sous la liste, sans être vue (#178, relecture).
  @MainActor
  func testBlockingFromAnInvitationLinkOverAListShowsItsConfirmation() {
    let app = launch("invitation")
    let newList = app.buttons["Nouvelle liste"]
    XCTAssertTrue(newList.waitForExistence(timeout: 15))
    newList.tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)

    // Par le système, comme un lien touché dans Mail : `app.open` relancerait l'app et perdrait la liste ouverte.
    XCUIDevice.shared.system.open(URL(string: "parcourses://invitation#MaTcHiNgToKeNmAtChInGtOkEn0123456789-_AbCde")!)
    // « Ouvrir dans Parcourses ? » éventuel : son bouton d'ouverture est le dernier, quelle que soit la langue.
    let prompt = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
    if prompt.waitForExistence(timeout: 3) { prompt.buttons.element(boundBy: prompt.buttons.count - 1).tap() }
    XCTAssertTrue(app.buttons["closeInvitationSheet"].waitForExistence(timeout: 15))
    // La liste est toujours ouverte sous la feuille.
    XCTAssertTrue(entry.exists)
    // La carte de Mes listes peut rester dans la hiérarchie sous la liste : celle de la feuille est la plus basse.
    let menus = app.buttons.matching(identifier: "invitationMore")
    XCTAssertTrue(menus.firstMatch.waitForExistence(timeout: 15))
    let more = menus.allElementsBoundByIndex.max { $0.frame.minY < $1.frame.minY }!
    tapMenu(more)
    app.buttons["Bloquer Hadrien"].tap()
    let alert = app.alerts["Bloquer Hadrien\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    alert.buttons["Bloquer"].firstMatch.tap()

    let message = app.staticTexts["invitationMessage"]
    XCTAssertTrue(message.waitForExistence(timeout: 10))
    XCTAssertEqual(message.label, "Vous avez bloqué Hadrien.")
    // Visible, pas seulement présent, et pour de bon : pas d'échéance de 4 s comme une capsule.
    XCTAssertTrue(message.isHittable)
    XCTAssertTrue(app.windows.firstMatch.frame.contains(message.frame))
    XCTAssertFalse(menus.firstMatch.exists)
    capture(app, "moderation-16-lien-bloque-clair")
    let close = app.buttons["closeInvitation"]
    XCTAssertTrue(close.isHittable)
    close.tap()
    XCTAssertTrue(app.buttons["closeInvitationSheet"].waitForNonExistence(timeout: 10))
    XCTAssertTrue(entry.waitForExistence(timeout: 5))
  }

  @MainActor
  private func openSharedList(_ app: XCUIApplication) {
    openDirectoryList("Courses de la semaine", in: app)
  }

  // MARK: - Invitation reçue

  @MainActor
  func testReportAndBlockFromAnInvitation() {
    runInvitationReport(dark: false, largeText: false)
  }

  @MainActor
  func testReportAndBlockFromAnInvitationDarkWithLargeText() {
    runInvitationReport(dark: true, largeText: true)
  }

  /// Menu « … » de la carte, « Signaler l'invitation », puis « Signaler et bloquer Hadrien » : la carte disparaît.
  @MainActor
  private func runInvitationReport(dark: Bool, largeText: Bool) {
    let app = launch("invitation", dark: dark, largeText: largeText)
    let name = suffix(dark: dark, largeText: largeText)
    let more = app.buttons["invitationMore"]
    XCTAssertTrue(more.waitForExistence(timeout: 15))
    XCTAssertEqual(more.label, "Autres actions pour l'invitation de Hadrien")
    capture(app, "moderation-1-invitation\(name)")
    tapMenu(more)
    let report = app.buttons["Signaler l'invitation"]
    XCTAssertTrue(report.waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["Bloquer Hadrien"].exists)
    capture(app, "moderation-2-invitation-menu\(name)")
    report.tap()

    let alert = app.alerts["Signaler cette invitation\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    XCTAssertTrue(alert.buttons["Signaler"].firstMatch.exists)
    XCTAssertTrue(alert.buttons["Annuler"].firstMatch.exists)
    capture(app, "moderation-3-invitation-signaler\(name)")
    alert.buttons["Signaler et bloquer Hadrien"].firstMatch.tap()

    expectToast(
      app, startingWith: "Merci. Nous examinons votre signalement sous 24\u{00A0}h. Vous avez bloqué Hadrien.")
    XCTAssertFalse(app.descendants(matching: .any)["invitationCard"].exists)
    capture(app, "moderation-4-invitation-bloquee\(name)")
  }

  /// « Bloquer Hadrien » seul : feuille « Bloquer », puis « Vous avez bloqué Hadrien. ».
  @MainActor
  func testBlockFromAnInvitation() {
    let app = launch("invitation")
    let more = app.buttons["invitationMore"]
    XCTAssertTrue(more.waitForExistence(timeout: 15))
    tapMenu(more)
    let block = app.buttons["Bloquer Hadrien"]
    XCTAssertTrue(block.waitForExistence(timeout: 5))
    block.tap()
    let alert = app.alerts["Bloquer Hadrien\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    capture(app, "moderation-5-bloquer-clair")
    alert.buttons["Bloquer"].firstMatch.tap()
    expectToast(app, startingWith: "Vous avez bloqué Hadrien.")
    XCTAssertFalse(app.descendants(matching: .any)["invitationCard"].exists)
  }

  /// Plafond du jour atteint : le message de l'issue, la carte reste.
  @MainActor
  func testTheDailyLimitIsExplained() {
    let app = launch("invitation", reportError: "report_limit")
    let more = app.buttons["invitationMore"]
    XCTAssertTrue(more.waitForExistence(timeout: 15))
    tapMenu(more)
    app.buttons["Signaler l'invitation"].tap()
    let alert = app.alerts["Signaler cette invitation\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    alert.buttons["Signaler"].firstMatch.tap()
    expectToast(app, startingWith: "Trop de signalements aujourd'hui. Réessayez demain.")
    XCTAssertTrue(app.descendants(matching: .any)["invitationCard"].exists)
  }

  // MARK: - Membres d'une liste partagée

  @MainActor
  func testAMemberReportsThenBlocksTheOwner() {
    runMember(dark: false, largeText: false)
  }

  @MainActor
  func testAMemberReportsThenBlocksTheOwnerDarkWithLargeText() {
    runMember(dark: true, largeText: true)
  }

  /// Tom, lecteur : « Signaler Hadrien », « Signaler la liste », puis « Bloquer Hadrien » fait quitter la liste.
  @MainActor
  private func runMember(dark: Bool, largeText: Bool) {
    let app = launch("viewer", dark: dark, largeText: largeText)
    let name = suffix(dark: dark, largeText: largeText)
    openSharedList(app)
    app.buttons["listMembers"].tap()
    let owner = app.buttons["member-Hadrien"]
    XCTAssertTrue(owner.waitForExistence(timeout: 10))
    owner.tap()
    let report = app.buttons["Signaler Hadrien"]
    XCTAssertTrue(report.waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["Bloquer Hadrien"].exists)
    capture(app, "moderation-6-membre-menu\(name)")
    report.tap()
    let alert = app.alerts["Signaler Hadrien\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    capture(app, "moderation-7-membre-signaler\(name)")
    alert.buttons["Signaler"].firstMatch.tap()
    expectToast(app, startingWith: "Merci. Nous examinons votre signalement sous 24\u{00A0}h.")

    let reportList = app.buttons["reportList"]
    reveal(reportList, in: app)
    XCTAssertTrue(reportList.exists)
    capture(app, "moderation-8-signaler-la-liste\(name)")

    owner.tap()
    app.buttons["Bloquer Hadrien"].tap()
    let block = app.alerts["Bloquer Hadrien\u{00A0}?"]
    XCTAssertTrue(block.waitForExistence(timeout: 5))
    block.buttons["Bloquer"].firstMatch.tap()
    // Hadrien était propriétaire : la feuille se ferme et la liste quitte Mes listes.
    expectToast(
      app, startingWith: "Vous avez bloqué Hadrien. Vous avez quitté «\u{00A0}Courses de la semaine\u{00A0}».")
    // Liste quittée par le blocage : pas annoncée en plus comme un retrait par le propriétaire.
    Thread.sleep(forTimeInterval: 2)
    let removal = app.descendants(matching: .any)
      .matching(NSPredicate(format: "label CONTAINS %@", "n'est plus partagée avec vous")).firstMatch
    XCTAssertFalse(removal.exists)
    capture(app, "moderation-9-apres-blocage\(name)")
  }

  /// Hadrien partage aussi « Apéro » avec Tom : le bloquer fait quitter les deux listes, sans annoncer de retrait
  /// (§6.3, relecture de #178).
  @MainActor
  func testBlockingAnOwnerLeavesAllTheirListsSilently() {
    let app = launch("viewer", secondList: true)
    openTab("Listes", in: app)
    let apero = app.descendants(matching: .any)["listsIndex"].buttons.matching(
      NSPredicate(format: "label BEGINSWITH %@", "Apéro")
    ).firstMatch
    XCTAssertTrue(apero.waitForExistence(timeout: 15))
    openSharedList(app)
    app.buttons["listMembers"].tap()
    let owner = app.buttons["member-Hadrien"]
    XCTAssertTrue(owner.waitForExistence(timeout: 10))
    owner.tap()
    app.buttons["Bloquer Hadrien"].tap()
    app.alerts["Bloquer Hadrien\u{00A0}?"].buttons["Bloquer"].firstMatch.tap()
    expectToast(
      app, startingWith: "Vous avez bloqué Hadrien. Vous avez quitté «\u{00A0}Courses de la semaine\u{00A0}».")
    expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: apero)
    waitForExpectations(timeout: 10)
    Thread.sleep(forTimeInterval: 2)
    let removal = app.descendants(matching: .any)
      .matching(NSPredicate(format: "label CONTAINS %@", "n'est plus partagée avec vous")).firstMatch
    XCTAssertFalse(removal.exists)
  }

  /// Le propriétaire signale ou bloque un membre depuis son menu « Gérer ».
  @MainActor
  func testTheOwnerBlocksAMember() {
    let app = launch("owner")
    openSharedList(app)
    app.buttons["listMembers"].tap()
    let tom = app.buttons["member-Tom"]
    XCTAssertTrue(tom.waitForExistence(timeout: 10))
    tom.tap()
    let block = app.buttons["Bloquer Tom"]
    XCTAssertTrue(block.waitForExistence(timeout: 5))
    XCTAssertTrue(app.buttons["Signaler Tom"].exists)
    capture(app, "moderation-10-proprietaire-menu-clair")
    block.tap()
    app.alerts["Bloquer Tom\u{00A0}?"].buttons["Bloquer"].firstMatch.tap()
    expectToast(app, startingWith: "Vous avez bloqué Tom.")
    XCTAssertTrue(app.buttons["member-Léa"].exists)
    let gone = NSPredicate(format: "exists == false")
    expectation(for: gone, evaluatedWith: tom)
    waitForExpectations(timeout: 10)
  }

  // MARK: - Suggestion du catalogue

  @MainActor
  func testReportACatalogSuggestion() {
    runSuggestion(dark: false)
  }

  @MainActor
  func testReportACatalogSuggestionDark() {
    runSuggestion(dark: true)
  }

  @MainActor
  func testReportACatalogSuggestionDarkWithLargeText() {
    runSuggestion(dark: true, largeText: true)
  }

  /// Appui long sur « Yakitori » (catalogue), « Signaler « Yakitori » », confirmation : la pastille disparaît.
  @MainActor
  private func runSuggestion(dark: Bool, largeText: Bool = false) {
    let app = launch("owner", dark: dark, largeText: largeText)
    let name = suffix(dark: dark, largeText: largeText)
    openSharedList(app)
    let field = app.textFields["quickEntry"]
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    if !field.hasFocus { field.tap() }
    type("yak", into: field, app)
    let chip = app.buttons["suggestion"]
    XCTAssertTrue(chip.waitForExistence(timeout: 5))
    XCTAssertEqual(chip.label, "Ajouter Yakitori")
    capture(app, "moderation-11-suggestion\(name)")
    chip.press(forDuration: 1.2)
    let report = app.buttons["Signaler «\u{00A0}Yakitori\u{00A0}»"]
    XCTAssertTrue(report.waitForExistence(timeout: 5))
    capture(app, "moderation-12-suggestion-menu\(name)")
    report.tap()
    let alert = app.alerts["Signaler «\u{00A0}Yakitori\u{00A0}»\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    XCTAssertFalse(alert.buttons["confirmReportAndBlock"].firstMatch.exists)
    capture(app, "moderation-13-suggestion-signaler\(name)")
    alert.buttons["Signaler"].firstMatch.tap()
    expectToast(app, startingWith: "Merci, «\u{00A0}Yakitori\u{00A0}» ne vous sera plus proposé.")
    XCTAssertFalse(app.buttons["suggestion"].exists)
    capture(app, "moderation-14-suggestion-retiree\(name)")
  }

  /// Rechargements de l'écran (synchronisation) pendant l'appui long et pendant que le menu est ouvert : le menu
  /// s'ouvre, reste ouvert et « Signaler » fonctionne (plantage de UIKit vu sur iPhone, #173).
  @MainActor
  func testCatalogSuggestionMenuSurvivesReloads() {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = "owner"
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-moderation"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    app.launchEnvironment["PARCOURSES_TEST_SYNC_PULSE_MS"] = "200"
    app.launch()
    openSharedList(app)
    let field = app.textFields["quickEntry"]
    XCTAssertTrue(field.waitForExistence(timeout: 10))
    if !field.hasFocus { field.tap() }
    type("yak", into: field, app)
    let chip = app.buttons["suggestion"]
    XCTAssertTrue(chip.waitForExistence(timeout: 5))
    chip.press(forDuration: 1.2)
    let report = app.buttons["Signaler «\u{00A0}Yakitori\u{00A0}»"]
    XCTAssertTrue(report.waitForExistence(timeout: 5))
    // Menu ouvert pendant plusieurs rechargements : il ne se ferme pas, l'app tourne toujours.
    Thread.sleep(forTimeInterval: 1.5)
    XCTAssertTrue(report.exists)
    XCTAssertEqual(app.state, .runningForeground)
    report.tap()
    let alert = app.alerts["Signaler «\u{00A0}Yakitori\u{00A0}»\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 10))
    alert.buttons["Signaler"].firstMatch.tap()
    expectToast(app, startingWith: "Merci, «\u{00A0}Yakitori\u{00A0}» ne vous sera plus proposé.")
  }

  // MARK: - À propos

  @MainActor
  func testAboutShowsTheContact() {
    let app = launch("owner")
    openAbout(app)
    XCTAssertTrue(app.navigationBars["À propos"].waitForExistence(timeout: 15))
    let link = app.descendants(matching: .any)["aboutContactLink"]
    reveal(link, in: app)
    XCTAssertEqual(link.label, "Écrire à parcourses@hadrien.eu")
    XCTAssertTrue(app.descendants(matching: .any)["aboutRulesLink"].exists)
    capture(app, "moderation-15-a-propos-contact-clair")
  }

  // MARK: - Menus partagés (lot 3)

  @MainActor
  private func launchMenus(_ scenario: String, sharing: String, dark: Bool = false, largeText: Bool = false)
    -> XCUIApplication
  {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = scenario
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = "fresh"
    app.launchEnvironment["PARCOURSES_TEST_MENUS_SHARING"] = sharing
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-moderation"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    if largeText { app.launchArguments += Self.largeText }
    app.launch()
    openTab("Menus", in: app)
    return app
  }

  /// Calendrier d'Hadrien partagé avec Tom : signalé, puis Hadrien bloqué ; le calendrier quitte l'écran.
  @MainActor
  func testAMemberReportsACalendarThenBlocksItsOwner() {
    let app = launchMenus("viewer", sharing: "shared")
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(app.buttons["menusCalendarPicker"].waitForExistence(timeout: 15))
    actions.tap()
    let block = app.buttons["Bloquer Hadrien"]
    XCTAssertTrue(block.waitForExistence(timeout: 10))
    capture(app, "moderation-20-calendrier-menu-clair")
    app.buttons["Signaler le calendrier"].tap()
    let alert = app.alerts["Signaler le calendrier «\u{00A0}Menus du foyer\u{00A0}»\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 10))
    XCTAssertTrue(alert.buttons["Signaler et bloquer Hadrien"].firstMatch.exists)
    capture(app, "moderation-21-calendrier-signaler-clair")
    alert.buttons["Signaler"].firstMatch.tap()
    expectToast(app, startingWith: "Merci. Nous examinons votre signalement sous 24\u{00A0}h.")

    actions.tap()
    XCTAssertTrue(block.waitForExistence(timeout: 10))
    block.tap()
    let confirm = app.alerts["Bloquer Hadrien\u{00A0}?"]
    XCTAssertTrue(confirm.waitForExistence(timeout: 10))
    confirm.buttons["Bloquer"].firstMatch.tap()
    expectToast(app, startingWith: "Vous avez bloqué Hadrien. Vous avez quitté «\u{00A0}Menus du foyer\u{00A0}».")
    XCTAssertTrue(app.buttons["menusCalendarPicker"].waitForNonExistence(timeout: 10))
    capture(app, "moderation-22-calendrier-quitte-clair")
  }

  @MainActor
  func testReportAndBlockFromACalendarInvitation() {
    runCalendarInvitation(dark: false, largeText: false)
  }

  @MainActor
  func testReportAndBlockFromACalendarInvitationDarkWithLargeText() {
    runCalendarInvitation(dark: true, largeText: true)
  }

  @MainActor
  private func runCalendarInvitation(dark: Bool, largeText: Bool) {
    let app = launchMenus("viewer", sharing: "invitation", dark: dark, largeText: largeText)
    let name = suffix(dark: dark, largeText: largeText)
    let more = app.buttons["menusInvitationMore"]
    XCTAssertTrue(more.waitForExistence(timeout: 15))
    XCTAssertEqual(more.label, "Autres actions pour l'invitation de Hadrien, Repas de famille")
    XCTAssertTrue(app.descendants(matching: .any)["rulesNotice"].exists)
    capture(app, "moderation-23-invitation-menus\(name)")
    tapMenu(more)
    XCTAssertTrue(app.buttons["Bloquer Hadrien"].waitForExistence(timeout: 5))
    app.buttons["Signaler l'invitation"].tap()
    let alert = app.alerts["Signaler cette invitation\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    alert.buttons["Signaler et bloquer Hadrien"].firstMatch.tap()
    expectToast(
      app, startingWith: "Merci. Nous examinons votre signalement sous 24\u{00A0}h. Vous avez bloqué Hadrien.")
    XCTAssertTrue(more.waitForNonExistence(timeout: 10))
    // Le calendrier de la personne reste.
    XCTAssertTrue(app.buttons["Actions du calendrier"].exists)
  }

  /// « Partager les menus » : Léa bloquée quitte la liste, la feuille reste ouverte.
  @MainActor
  func testTheOwnerBlocksACalendarMember() {
    let app = launchMenus("owner", sharing: "members")
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    actions.tap()
    XCTAssertFalse(app.buttons["Signaler le calendrier"].exists)
    app.buttons["Partager"].firstMatch.tap()
    let more = app.buttons["menusMemberMore-Léa"]
    XCTAssertTrue(more.waitForExistence(timeout: 15))
    more.tap()
    XCTAssertTrue(app.buttons["Signaler Léa"].waitForExistence(timeout: 5))
    capture(app, "moderation-24-membre-menus-clair")
    app.buttons["Bloquer Léa"].tap()
    let alert = app.alerts["Bloquer Léa\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    alert.buttons["Bloquer"].firstMatch.tap()
    expectToast(app, startingWith: "Vous avez bloqué Léa.")
    XCTAssertTrue(more.waitForNonExistence(timeout: 10))
    XCTAssertTrue(app.navigationBars["Partager les menus"].exists)
  }

  /// Invitation réussie pendant l'alerte « Bloquer » : la feuille reste ouverte. Autre adresse saisie pendant l'envoi :
  /// elle reste, et la feuille confirme l'envoi. Sans rien d'autre en cours, la feuille se ferme (#375).
  @MainActor
  func testAnInvitationNeverClosesTheSheetDuringABlock() {
    let app = launchMenus("owner", sharing: "members")
    let sheet = app.navigationBars["Partager les menus"]
    let email = app.textFields["menusShareEmail"]
    let invite = app.buttons["menusInvite"]
    let actions = app.buttons["Actions du calendrier"]
    XCTAssertTrue(actions.waitForExistence(timeout: 15))
    let share = app.buttons["Partager"].firstMatch
    tap(actions, until: share)
    share.tap()
    XCTAssertTrue(email.waitForExistence(timeout: 15))
    email.tap()
    type("lent@exemple.fr", into: email, app)
    let more = app.buttons["menusMemberMore-Léa"]
    XCTAssertTrue(more.waitForExistence(timeout: 5))
    expect(email, "value == 'lent@exemple.fr'", "adresse incomplète")
    expect(invite, "isEnabled == true", "« Inviter » inactif")
    invite.tap()
    expect(invite, "isEnabled == false", "invitation pas partie")
    // « … » est visible au-dessus du clavier : pas de `reveal`, qui défilait en vain sur iOS 18 (run 51897830759).
    tapMenu(more)
    XCTAssertTrue(app.buttons["Bloquer Léa"].waitForExistence(timeout: 5))
    app.buttons["Bloquer Léa"].tap()
    let alert = app.alerts["Bloquer Léa\u{00A0}?"]
    XCTAssertTrue(alert.waitForExistence(timeout: 5))
    // La réponse de l'invitation (12 s) arrive ici, sous l'alerte.
    Thread.sleep(forTimeInterval: 14)
    XCTAssertTrue(alert.exists, "alerte fermée avec la feuille")
    alert.buttons["Annuler"].firstMatch.tap()
    XCTAssertTrue(alert.waitForNonExistence(timeout: 5))
    XCTAssertTrue(sheet.exists)
    XCTAssertFalse(invite.isEnabled, "adresse envoyée encore là")

    // Le champ peut reprendre le focus seul à la fermeture de l'alerte.
    focus(email)
    type("lent@exemple.fr", into: email, app)
    expect(email, "value == 'lent@exemple.fr'", "adresse incomplète")
    expect(invite, "isEnabled == true", "« Inviter » inactif")
    invite.tap()
    email.typeText("a")
    let confirmation = NSPredicate(format: "identifier == 'sharingToast' AND label BEGINSWITH 'Invitation envoyée.'")
    let sent = app.descendants(matching: .any).matching(confirmation).firstMatch
    XCTAssertTrue(sent.waitForExistence(timeout: 20))
    XCTAssertTrue(sheet.exists)
    XCTAssertTrue(invite.isEnabled, "autre adresse effacée")
    // Aussitôt, pendant que la confirmation s'affiche encore : elle ne garde pas la feuille.
    invite.tap()
    XCTAssertTrue(sheet.waitForNonExistence(timeout: 15))
  }

  /// Attend que `element` vérifie `condition`. Sur une machine chargée, la saisie s'affiche plusieurs secondes après
  /// `typeText` : « Inviter », touché aussitôt, était encore inactif (vidéo du run 51897830759, iOS 18.6).
  @MainActor
  private func expect(
    _ element: XCUIElement, _ condition: String, _ message: String, file: StaticString = #filePath, line: UInt = #line
  ) {
    let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: condition), object: element)
    let result = XCTWaiter().wait(for: [expectation], timeout: 30)
    XCTAssertEqual(result, .completed, message, file: file, line: line)
  }

  /// Sous iOS 18, un `Menu` dans une carte plus haute que l'écran (texte agrandi), ou dans une ligne de `Form`, est
  /// signalé « not hittable » alors qu'il est visible : on touche son centre.
  @MainActor
  private func tapMenu(_ menu: XCUIElement) {
    menu.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
  }
}
