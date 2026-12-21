import XCTest

/// Le défilement garde une fin entièrement révélable au-dessus des contrôles flottants, y compris sur iOS 18.
nonisolated final class FloatingControlsUITests: ParcoursesUITestCase {
  @MainActor
  private func checkMenus(arguments: [String] = [], settings: [String: String] = [:], suffix: String) {
    let app = launch(
      reset: true,
      launchArguments: arguments.isEmpty
        ? ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"] : arguments,
      dark: true,
      settings: settings.merging([
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh", "PARCOURSES_TEST_LIST_RECIPES": "served",
      ]) { _, rhs in rhs })
    openTab("Menus", in: app)
    let week = app.descendants(matching: .any)["menusWeek"]
    XCTAssertTrue(week.waitForExistence(timeout: 15))
    // Une semaine entièrement libre fournit sept cartes, indépendamment du jour du test. Deux semaines plus loin : le
    // dimanche, le plat fictif de demain tombe dans la semaine suivante.
    app.buttons["menusNextWeek"].tap()
    app.buttons["menusNextWeek"].tap()
    let cards = week.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'menusFreeEvening.'"))
    let last = cards.element(boundBy: 6)
    XCTAssertTrue(last.waitForExistence(timeout: 15))
    let action = app.buttons["menusShopping"]
    XCTAssertTrue(action.isHittable)
    capture(app, "verre-avant-\(suffix)")
    // Geste court arrêté, sans inertie : le relevé doit montrer des cartes qui continuent sous les contrôles.
    week.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
      .press(
        forDuration: 0.01, thenDragTo: week.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55)),
        withVelocity: .slow, thenHoldForDuration: 0.3)
    XCTAssertGreaterThan(last.frame.maxY, action.frame.maxY, "Relevé de mi-défilement déjà en fin de contenu")
    capture(app, "verre-defilement-\(suffix)")
    let fixedFrame = action.frame
    for _ in 0..<12 {
      if last.frame.maxY <= action.frame.minY - 4 { break }
      week.swipeUp()
    }
    XCTAssertTrue(last.isHittable)
    XCTAssertFalse(week.staticTexts["Courses préparées"].exists)
    XCTAssertFalse(week.buttons["Ouvrir la liste"].exists)
    XCTAssertLessThanOrEqual(last.frame.maxY, action.frame.minY - 4, "Dernière carte masquée par l’action")
    XCTAssertEqual(action.frame, fixedFrame, "L’action doit rester fixe pendant le défilement")
    XCTAssertLessThanOrEqual(action.frame.maxY, app.tabBars.firstMatch.frame.minY)
    capture(app, "verre-fin-\(suffix)")
    action.tap()
    XCTAssertTrue(app.navigationBars["Faire les courses"].waitForExistence(timeout: 15))
    app.buttons["Annuler"].firstMatch.tap()
    // Feuille fermée avant de toucher les onglets : sur iOS 18.6, le simulateur a perdu cet appui (run 49946562049), et
    // l'échec accusait l'onglet « Aujourd'hui », resté sous la feuille. L'appui n'est pas rejoué.
    let closed = app.navigationBars["Faire les courses"].waitForNonExistence(timeout: 15)
    XCTAssertTrue(closed, "feuille encore ouverte après « Annuler »")
    for name in Self.tabLabels { openTab(name, in: app) }
    openDirectoryList("Courses de la semaine", in: app)
  }

  @MainActor
  func testMenusScrollUnderFloatingControls() { checkMenus(suffix: "standard") }

  @MainActor
  func testMenusLastCardAtLargestTextSize() {
    checkMenus(
      arguments: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"], suffix: "ax5")
  }

  @MainActor
  func testMenusWithReducedTransparency() {
    checkMenus(settings: ["PARCOURSES_TEST_REDUCE_TRANSPARENCY": "1"], suffix: "opaque")
  }
}
