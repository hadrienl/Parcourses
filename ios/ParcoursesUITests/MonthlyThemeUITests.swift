import XCTest

/// Couleurs et panier du mois (#285), à une date fixée pour le thème seul (`PARCOURSES_TEST_THEME_DATE`). Sans elle, tous
/// les autres tests gardent le thème de base. Le changement de mois app ouverte est couvert par `MonthlyThemeTests`.
nonisolated final class MonthlyThemeUITests: ParcoursesUITestCase {
  /// Fond (`canvas`) de janvier et du thème de base, en clair : 28 d'écart en RVB.
  @MainActor private static let january = Pixels.Color(hex: 0xEAF5FD)
  @MainActor private static let base = Pixels.Color(hex: 0xFBF3E6)

  @MainActor
  private func launch(
    on date: String, reset: Bool = true, dark: Bool = false, arguments: [String] = []
  ) -> XCUIApplication {
    launch(
      reset: reset, launchArguments: arguments, dark: dark,
      settings: [
        "PARCOURSES_TEST_THEME_DATE": date, "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
      ].merging(dark ? [:] : ["PARCOURSES_TEST_COLOR_SCHEME": "light"]) { _, new in new })
  }

  /// Allumé par défaut ; éteint, la page change tout de suite, et le choix tient après une relance.
  @MainActor
  func testTheSettingChangesTheAppAtOnceAndIsRemembered() throws {
    var app = launch(on: "2027-01-20")
    openTab("Listes", in: app)
    openAbout(app)
    let toggle = app.switches["settings.monthlyColors"].firstMatch
    XCTAssertTrue(toggle.waitForExistence(timeout: 15))
    XCTAssertEqual(toggle.label, "Couleurs du mois")
    XCTAssertEqual(toggle.value as? String, "1")
    try assertBackground(Self.january, in: app)
    capture(app, "couleurs-du-mois-allume")

    flip(toggle, to: "0")
    try assertBackground(Self.base, in: app)
    capture(app, "couleurs-du-mois-eteint")
    // Compte et Listes, déjà affichés avec les couleurs du mois.
    app.navigationBars.buttons.firstMatch.tap()
    XCTAssertTrue(app.descendants(matching: .any)["about"].waitForExistence(timeout: 10))
    try assertBackground(Self.base, in: app)
    capture(app, "couleurs-du-mois-eteint-compte")
    openTab("Listes", in: app)
    try assertBackground(Self.base, in: app)
    capture(app, "couleurs-du-mois-eteint-listes")
    app.terminate()

    app = launch(on: "2027-01-20", reset: false)
    openAbout(app)
    let kept = app.switches["settings.monthlyColors"].firstMatch
    XCTAssertTrue(kept.waitForExistence(timeout: 15))
    XCTAssertEqual(kept.value as? String, "0")
    try assertBackground(Self.base, in: app)
    flip(kept, to: "1")
    try assertBackground(Self.january, in: app)
  }

  /// Accueil à quatre jours de fête et une vue d'un jour : fond du mois, captures pour la PR. Le panier reste un décor,
  /// son image est vérifiée par `MonthlyThemeTests`.
  @MainActor
  func testTheBasketFollowsTheMonth() throws {
    let days: [(date: String, dark: Bool, canvas: Int)] = [
      ("2027-01-06", false, 0xEAF5FD), ("2027-03-28", false, 0xFAF4D4), ("2027-10-31", true, 0x1D140B),
      ("2026-12-25", false, 0xEAF6EF),
    ]
    for (date, dark, canvas) in days {
      let app = launch(on: date, dark: dark)
      XCTAssertTrue(app.staticTexts["homeDate"].waitForExistence(timeout: 15))
      XCTAssertTrue(app.descendants(matching: .any)["tonightDish"].waitForExistence(timeout: 15))
      XCTAssertFalse(app.images.matching(NSPredicate(format: "label CONTAINS 'kitchen'")).firstMatch.exists)
      try assertBackground(Pixels.Color(hex: canvas), in: app)
      capture(app, "accueil-\(date)")
      if date == days[0].date {
        app.buttons["tonightTomorrow"].tap()
        XCTAssertTrue(app.descendants(matching: .any)["menuDayHeader"].waitForExistence(timeout: 15))
        try assertBackground(Pixels.Color(hex: canvas), in: app)
        capture(app, "jour-\(date)")
      }
      app.terminate()
    }
  }

  /// Mois changé pendant que l'app est à l'arrière-plan, recette ouverte : au retour, les nouvelles couleurs, la même
  /// recette, ses coches et l'étape en cours à l'écran.
  @MainActor
  func testTheMonthChangesUnderAnOpenRecipe() throws {
    // Texte agrandi : l'étape en cours est sous le pli, la liste refaite doit y revenir.
    let app = launch(
      on: "2027-01-31,2027-02-01",
      arguments: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXL"])
    XCTAssertTrue(app.descendants(matching: .any)["tonightDish"].waitForExistence(timeout: 15))
    let cook = app.buttons["Cuisiner"].firstMatch
    reveal(cook, in: app)
    cook.tap()
    let done = app.buttons["recipe.stepDone"]
    XCTAssertTrue(done.waitForExistence(timeout: 15))
    done.tap()
    let current = app.switches["recipe.step.1"]
    XCTAssertTrue(current.waitForExistence(timeout: 10))
    try assertBackground(Self.january, in: app)
    capture(app, "recette-janvier")

    returnToForeground(app)
    try assertBackground(Pixels.Color(hex: 0xF5F0FD), in: app)
    XCTAssertTrue(current.waitForExistence(timeout: 10))
    XCTAssertTrue(current.isHittable)
    XCTAssertTrue(app.buttons["recipe.previousStep"].isEnabled, "coche perdue")
    capture(app, "recette-fevrier")
  }

  /// L'appui au centre de la ligne tombe sur le libellé, qui ne bascule rien : viser l'interrupteur, au bout.
  @MainActor
  private func flip(_ toggle: XCUIElement, to value: String) {
    toggle.coordinate(withNormalizedOffset: CGVector(dx: 1, dy: 0.5)).withOffset(CGVector(dx: -30, dy: 0)).tap()
    expectation(for: NSPredicate(format: "value == %@", value), evaluatedWith: toggle)
    waitForExpectations(timeout: 10)
  }

  /// Fond de l'écran, dans la marge à gauche des cartes, à mi-hauteur.
  @MainActor
  private func assertBackground(_ color: Pixels.Color, in app: XCUIApplication, line: UInt = #line) throws {
    let screen = app.frame.size
    var seen = Pixels.Color(hex: 0)
    for _ in 0..<10 {
      let pixels = try XCTUnwrap(Pixels(app.screenshot().image, points: screen), line: line)
      seen = pixels[CGPoint(x: 5, y: screen.height / 2)]
      if seen.distance(to: color) < 8 { return }
      Thread.sleep(forTimeInterval: 0.3)
    }
    XCTFail("fond \(seen), attendu \(color)", line: line)
  }
}
