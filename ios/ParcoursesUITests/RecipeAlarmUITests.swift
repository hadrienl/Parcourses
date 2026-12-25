import XCTest

/// Essais de la vraie alarme (#308), app en arrière-plan. Ils dépendent de l'interface du système : hors de la suite, à
/// lancer avec `TEST_RUNNER_PARCOURSES_ALARM_TRIAL=1`. Le simulateur iOS 27.2 refuse AlarmKit sans rien demander :
/// l'alarme se vérifie sur un iPhone, le repli par notification sur simulateur.
nonisolated final class RecipeAlarmUITests: ParcoursesUITestCase {
  /// Alarmes refusées : la notification, demandée si besoin, signale la fin.
  @MainActor
  func testRefusedAlarmFallsBackToANotification() throws {
    guard ProcessInfo.processInfo.environment["PARCOURSES_ALARM_TRIAL"] == "1" else {
      throw XCTSkip("essai manuel")
    }
    #if !targetEnvironment(simulator)
      throw XCTSkip("un iPhone demande vraiment l'autorisation des alarmes")
    #endif
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let app = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "timers-short", "PARCOURSES_TEST_ALARMKIT": "1",
      ])
    openTab("Menus", in: app)
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch.tap()
    let step = app.switches["recipe.step.1"]
    XCTAssertTrue(app.switches["recipe.ingredient.0"].waitForExistence(timeout: 10))
    for _ in 0..<4 where !step.isHittable { app.swipeUp(velocity: .slow) }
    step.tap()
    let prompt = springboard.alerts.firstMatch
    // Le simulateur garde parfois l'accord d'un essai précédent, même app supprimée : pas de demande alors.
    if prompt.waitForExistence(timeout: 8) {
      capture(springboard, "repli-1-autorisation")
      prompt.buttons.matching(NSPredicate(format: "label IN %@", ["Autoriser", "Allow"])).firstMatch.tap()
    }
    Thread.sleep(forTimeInterval: 1)
    XCUIDevice.shared.press(.home)
    let alert = springboard.descendants(matching: .any)
      .matching(NSPredicate(format: "label CONTAINS %@", "Laisser mijoter")).firstMatch
    XCTAssertTrue(alert.waitForExistence(timeout: 50), "notification attendue")
    capture(springboard, "repli-2-notification")
  }

  @MainActor
  func testAlarmRingsInBackgroundAndOpensTheRecipe() throws {
    guard ProcessInfo.processInfo.environment["PARCOURSES_ALARM_TRIAL"] == "1" else {
      throw XCTSkip("essai manuel")
    }
    #if targetEnvironment(simulator)
      throw XCTSkip("AlarmKit refusé par le simulateur")
    #endif
    guard #available(iOS 26.0, *) else { throw XCTSkip("AlarmKit : iOS 26 et plus") }
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let app = launch(
      reset: true,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "timers-short", "PARCOURSES_TEST_ALARMKIT": "1",
      ])
    openTab("Menus", in: app)
    app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch.tap()
    let step = app.switches["recipe.step.1"]
    XCTAssertTrue(app.switches["recipe.ingredient.0"].waitForExistence(timeout: 10))
    for _ in 0..<4 where !step.isHittable { app.swipeUp(velocity: .slow) }
    step.tap()

    let prompt = springboard.alerts.firstMatch
    if prompt.waitForExistence(timeout: 8) {
      capture(springboard, "alarme-1-autorisation")
      prompt.buttons.matching(NSPredicate(format: "label IN %@", ["Autoriser", "Allow"])).firstMatch.tap()
    }
    Thread.sleep(forTimeInterval: 2)
    XCUIDevice.shared.press(.home)
    Thread.sleep(forTimeInterval: 3)
    capture(springboard, "alarme-2-decompte")

    let open = springboard.buttons["Ouvrir la recette"].firstMatch
    let rang = open.waitForExistence(timeout: 60)
    capture(springboard, "alarme-3-sonnerie")
    if !rang { print(springboard.debugDescription) }
    XCTAssertTrue(rang, "alarme attendue")
    // Laisse passer la fin du son (28 s) : l'alarme doit rester affichée.
    Thread.sleep(forTimeInterval: 35)
    XCTAssertTrue(open.exists, "alarme encore affichée après 35 s")
    open.tap()
    XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
    XCTAssertTrue(step.waitForExistence(timeout: 10))
    capture(app, "alarme-4-recette")
    XCTAssertFalse(open.exists)
  }
}
