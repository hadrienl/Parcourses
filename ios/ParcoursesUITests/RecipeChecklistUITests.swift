import XCTest

/// Cases de recette (#184), sur les menus en mémoire de `UITestSharingGateway` (`PARCOURSES_TEST_MENUS`) : cocher,
/// fermer, rouvrir, relancer l'app, étape en cours, recette terminée, « Recommencer » puis « Annuler ».
nonisolated final class RecipeChecklistUITests: ParcoursesUITestCase {
  @MainActor
  private func launch(menus: String, dark: Bool = false, arguments: [String] = [], notificationsDenied: Bool = false)
    -> XCUIApplication
  {
    let app = XCUIApplication()
    app.launchArguments += arguments
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = "owner"
    app.launchEnvironment["PARCOURSES_TEST_MENUS"] = menus
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-recipe"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = dark ? "dark" : "light"
    if notificationsDenied { app.launchEnvironment["PARCOURSES_TEST_NOTIFICATIONS_DENIED"] = "1" }
    app.launch()
    return app
  }

  /// Ouvre la recette du jour depuis l'écran Menus.
  @MainActor
  private func openRecipe(_ app: XCUIApplication) {
    openTab("Menus", in: app)
    openRecipeFromMenus(app)
  }

  @MainActor
  private func openRecipeFromMenus(_ app: XCUIApplication) {
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    // En AX5, le repas est sous le pli de l'écran Menus.
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    XCTAssertTrue(app.descendants(matching: .any)["recipeDetail"].waitForExistence(timeout: 10))
    // En AX5 sur un petit écran, l'en-tête remplit la feuille : la liste ne crée la première ligne qu'en défilant.
    let first = app.switches["recipe.ingredient.0"]
    if !first.waitForExistence(timeout: 5) { app.swipeUp(velocity: .slow) }
    XCTAssertTrue(first.waitForExistence(timeout: 10))
  }

  @MainActor
  private func row(_ app: XCUIApplication, _ id: String) -> XCUIElement {
    // Ligne entière, exposée comme un interrupteur (trait `isToggle`).
    let element = app.switches[id]
    scrollBack(to: element, in: app)
    revealInSheet(element, in: app)
    return element
  }

  /// Ramène la liste vers le haut quand la ligne est au-dessus de la partie visible : `reveal` ne fait que descendre.
  /// La fin de recette « Marché » (#202), haute, fait sortir les ingrédients et les premières étapes de la liste, qui
  /// ne les garde pas hors de l'écran (run 48983678678, « Annuler » après « Recommencer »). S'arrête dès que la ligne
  /// est sous la barre de navigation, ou que l'en-tête de la recette est entier : un geste de plus fermerait la feuille.
  @MainActor
  private func scrollBack(to element: XCUIElement, in app: XCUIApplication) {
    let sheet = app.descendants(matching: .any)["recipeDetail"]
    let header = sheet.descendants(matching: .any)["recipeHeader"]
    let bar = app.navigationBars.firstMatch
    for _ in 0..<20 where sheet.exists && bar.exists {
      let barBottom = bar.frame.maxY
      if element.exists && element.frame.minY >= barBottom { break }
      if header.exists && header.frame.minY >= barBottom { break }
      heldDrag(sheet, by: 300)
    }
  }

  /// Fait remonter l'élément jusqu'à ce qu'il soit entier dans la feuille de recette. `reveal` le juge « hittable »
  /// dès qu'il est dans la fenêtre, mais la feuille s'arrête avant le bas de l'écran : sur iOS 18 (écran de 896 pt,
  /// feuille jusqu'à 863 pt), « Recommencer » de la carte de fin restait à 862–906 pt et l'appui tombait hors de la
  /// feuille (run 48417395874, tentative 3). En cuisine, la limite est le haut de la barre basse « Précédente » /
  /// « Étape faite » (#202), qui reçoit les touches : sur iOS 18, une étape restée dessous n'était pas cochée par
  /// l'appui (run 48983678678). Glissé de la distance manquante, doigt tenu à l'arrivée pour couper l'élan : un
  /// balayage entier faisait passer une étape haute (AX5) sous la barre de navigation, qui recevait l'appui, et la
  /// liste revenait en haut sans cocher l'étape (run 49636300451, iOS 27.2).
  @MainActor
  private func revealInSheet(_ element: XCUIElement, in app: XCUIApplication) {
    reveal(element, in: app)
    let sheet = app.descendants(matching: .any)["recipeDetail"]
    guard sheet.exists else { return XCTFail("feuille de recette absente") }
    let bar = [app.buttons["recipe.previousStep"], app.buttons["recipe.stepDone"]].filter(\.exists)
    let barTop = bar.map(\.frame.minY).min().map { $0 - Self.stepBarPadding }
    let bottom = min(sheet.frame.maxY, barTop ?? .infinity)
    for _ in 0..<6 where sheet.exists && element.frame.maxY > bottom - 8 {
      // 12 pt de plus : le défilement ne part qu'après une dizaine de points. Au plus 40 % de la feuille par geste.
      let distance = min(element.frame.maxY - (bottom - 8) + 12, sheet.frame.height * 0.4)
      let from = sheet.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.6))
      let to = from.withOffset(CGVector(dx: 0, dy: -max(distance, 24)))
      from.press(forDuration: 0, thenDragTo: to, withVelocity: .fast, thenHoldForDuration: 0.3)
    }
    XCTAssertLessThanOrEqual(element.frame.maxY, bottom, "élément sous la barre basse ou le bas de la feuille")
  }

  @MainActor
  private func assertChecked(_ app: XCUIApplication, _ id: String, _ value: String, line: UInt = #line) {
    XCTAssertEqual(row(app, id).value as? String, value, id, line: line)
  }

  /// Refuse la demande de notifications, posée une seule fois par installation. Le libellé du refus change avec la
  /// version d'iOS : on prend le bouton qui n'autorise pas. Sans réponse, XCTest toucherait « Autoriser » de lui-même.
  @MainActor
  private func denyNotifications() {
    let alert = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
    guard alert.waitForExistence(timeout: 5) else { return }
    alert.buttons.matching(NSPredicate(format: "NOT label IN %@", ["Autoriser", "Allow"])).firstMatch.tap()
  }

  @MainActor
  func testTimerBarsReopenOfflineAndUncheckingRemovesOnlyOne() {
    var app = launch(menus: "timers")
    openRecipe(app)
    row(app, "recipe.step.0").tap()

    denyNotifications()

    row(app, "recipe.step.1").tap()
    app.terminate()
    app = launch(menus: "timers-offline")
    openRecipe(app)

    for index in 0...1 {
      let timer = app.descendants(matching: .any)["recipe.timer.\(index)"]
      scrollBack(to: timer, in: app)
      revealInSheet(timer, in: app)
      XCTAssertTrue(timer.exists)
      XCTAssertTrue((timer.value as? String)?.contains("minute") == true, timer.debugDescription)
    }

    row(app, "recipe.step.1").tap()
    XCTAssertFalse(app.descendants(matching: .any)["recipe.timer.1"].exists)
    let baking = app.descendants(matching: .any)["recipe.timer.0"]
    scrollBack(to: baking, in: app)
    revealInSheet(baking, in: app)
    XCTAssertTrue(baking.exists)
    row(app, "recipe.step.0").tap()
  }

  /// Sonnerie ouverte depuis un minuteur, puis widget vide touché (#308) : les feuilles se ferment et Menus s'affiche.
  @MainActor
  func testSoundSettingsOpenFromATimerAndTheEmptyWidgetShowsMenus() throws {
    let app = launch(menus: "timers", notificationsDenied: true)
    openRecipe(app)
    row(app, "recipe.step.0").tap()
    let sound = app.buttons["recipe.timer.sound.0"]
    scrollBack(to: sound, in: app)
    revealInSheet(sound, in: app)
    sound.tap()
    let settings = app.navigationBars["Minuteries"]
    XCTAssertTrue(settings.waitForExistence(timeout: 5))
    capture(app, "sonnerie-depuis-un-minuteur")
    settings.buttons["OK"].tap()
    XCTAssertTrue(settings.waitForNonExistence(timeout: 5))

    sound.tap()
    XCTAssertTrue(settings.waitForExistence(timeout: 5))
    // Par le système : `app.open` relancerait l’app, et les feuilles disparaîtraient d’elles-mêmes.
    XCUIDevice.shared.system.open(try XCTUnwrap(URL(string: "parcourses://recipe-timers")))
    XCTAssertTrue(settings.waitForNonExistence(timeout: 10))
    XCTAssertTrue(sound.waitForNonExistence(timeout: 5))
    XCTAssertTrue(app.tabBars.buttons["Menus"].waitForExistence(timeout: 5))
    XCTAssertTrue(app.tabBars.buttons["Menus"].isSelected)
    capture(app, "widget-vide-menus")
  }

  /// Un proche change les parts et la deuxième étape (#229) : le premier minuteur continue et dit qu'il ne sonnera pas,
  /// le second s'arrête et l'app le dit.
  @MainActor
  func testChangedMealKeepsUnchangedTimerAndAnnouncesTheStoppedOne() {
    var app = launch(menus: "timers", notificationsDenied: true)
    openRecipe(app)
    row(app, "recipe.step.0").tap()
    row(app, "recipe.step.1").tap()
    app.terminate()

    app = launch(menus: "timers-changed", notificationsDenied: true)
    openTab("Menus", in: app)
    let stopped = app.descendants(matching: .any)["recipe.timer.stopped"]
    XCTAssertTrue(stopped.waitForExistence(timeout: 10))
    XCTAssertTrue(stopped.label.contains("Spaghetti bolognaise, étape 2"), stopped.label)
    capture(app, "minuteur-arrete")
    app.buttons["recipe.timer.stopped.ok"].tap()
    XCTAssertTrue(stopped.waitForNonExistence(timeout: 5))

    openRecipeFromMenus(app)
    let baking = app.descendants(matching: .any)["recipe.timer.0"]
    scrollBack(to: baking, in: app)
    revealInSheet(baking, in: app)
    XCTAssertTrue(baking.exists)
    let alertsOff = app.buttons["recipe.timer.alertsOff.0"]
    XCTAssertTrue(alertsOff.waitForExistence(timeout: 5))
    capture(app, "minuteur-notifications-desactivees")
    XCTAssertFalse(app.descendants(matching: .any)["recipe.timer.1"].exists)
    row(app, "recipe.step.0").tap()
    XCTAssertFalse(alertsOff.exists)
  }

  @MainActor
  func testCheckingSurvivesReopenAndRelaunchThenFinishAndReset() {
    var app = launch(menus: "fresh")
    openRecipe(app)

    // Ligne entière : libellé VoiceOver « nom, quantité » (× 2 parts), état « non coché ».
    let first = row(app, "recipe.ingredient.0")
    XCTAssertEqual(first.label, "Bœuf haché, 500 g")
    assertChecked(app, "recipe.ingredient.0", "non coché")

    row(app, "recipe.ingredient.0").tap()
    row(app, "recipe.ingredient.2").tap()
    row(app, "recipe.step.0").tap()
    row(app, "recipe.step.1").tap()
    assertChecked(app, "recipe.ingredient.0", "coché")
    assertChecked(app, "recipe.ingredient.1", "non coché")
    XCTAssertTrue(
      row(app, "recipe.step.2").label.hasPrefix("Étape 3 sur 3, en cours."), row(app, "recipe.step.2").label)
    capture(app, "recipe-1-etape-en-cours")

    // Fermer puis rouvrir : coches gardées.
    app.navigationBars["Spaghetti bolognaise"].buttons["Fermer"].tap()
    openRecipeFromMenus(app)
    assertChecked(app, "recipe.ingredient.2", "coché")
    assertChecked(app, "recipe.step.1", "cochée")

    // Relancer l'app : coches gardées sur l'appareil.
    app.terminate()
    app = launch(menus: "keep")
    openRecipe(app)
    assertChecked(app, "recipe.ingredient.0", "coché")
    assertChecked(app, "recipe.step.0", "cochée")
    XCTAssertTrue(row(app, "recipe.step.2").label.contains("en cours"))

    // Dernière étape : recette terminée.
    row(app, "recipe.step.2").tap()
    let finished = app.descendants(matching: .any)["recipe.finished"]
    XCTAssertTrue(finished.waitForExistence(timeout: 5))
    // Fin de recette en conteneur (`.contain`) : titre, salutation et bilan sont des éléments distincts.
    XCTAssertTrue(
      finished.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Recette terminée"))
        .firstMatch
        .exists)
    XCTAssertFalse(row(app, "recipe.step.2").label.contains("en cours"))
    capture(app, "recipe-2-terminee")

    // Recommencer, puis Annuler (bandeau de 5 s) : tout revient.
    let reset = app.buttons["recipe.finished.reset"]
    revealInSheet(reset, in: app)
    reset.tap()
    let undo = app.buttons["recipe.undo"]
    XCTAssertTrue(undo.waitForExistence(timeout: 3))
    XCTAssertFalse(app.descendants(matching: .any)["recipe.finished"].exists)
    undo.tap()
    assertChecked(app, "recipe.step.2", "cochée")
    assertChecked(app, "recipe.ingredient.0", "coché")

    // Recommencer en cours de recette, en fin d'étapes (#235, il était dans le menu « … ») : la dernière étape
    // décochée, puis tout effacé, et le bandeau disparaît seul.
    row(app, "recipe.step.2").tap()
    assertChecked(app, "recipe.step.2", "non cochée")
    let resetDuring = app.buttons["recipe.reset"]
    revealInSheet(resetDuring, in: app)
    resetDuring.tap()
    XCTAssertTrue(app.buttons["recipe.undo"].waitForExistence(timeout: 3))
    assertChecked(app, "recipe.step.0", "non cochée")
    XCTAssertTrue(row(app, "recipe.step.0").label.hasPrefix("Étape 1 sur 3, en cours."))
    let gone = NSPredicate(format: "exists == false")
    expectation(for: gone, evaluatedWith: app.buttons["recipe.undo"])
    waitForExpectations(timeout: 10)
  }

  // MARK: - Direction « Marché » (#202, lot 3)

  /// En-tête (durées lues en entier), barre « Étape faite » / « Précédente », fin de recette : « Retour au menu » ferme
  /// la feuille, la recette rouverte reste terminée, et le plat suivant (« Demain soir ») ouvre sa recette.
  @MainActor
  func testStepBarFinishAndUpNext() {
    let app = launch(menus: "fresh")
    openRecipe(app)
    let header = app.descendants(matching: .any)["recipeHeader"]
    XCTAssertTrue(header.waitForExistence(timeout: 5))
    // Puces : un élément chacune, lu en toutes lettres.
    let chip = { (label: String) in
      header.descendants(matching: .any).matching(NSPredicate(format: "label == %@", label))
    }
    XCTAssertTrue(chip("Préparation 15 minutes").firstMatch.exists)
    XCTAssertTrue(chip("Cuisson 20 minutes").firstMatch.exists)
    // Sans photo du plat (#411) : la légende ne promet pas qu'elle viendra.
    XCTAssertEqual(app.staticTexts["recipe.photoCaption"].label, "Ingrédients principaux")

    // « Étape faite » coche l'étape en cours ; « Précédente » décoche la dernière étape faite.
    let done = app.buttons["recipe.stepDone"]
    let previous = app.buttons["recipe.previousStep"]
    XCTAssertTrue(done.exists)
    XCTAssertFalse(previous.isEnabled, "« Précédente » active sans étape faite")
    done.tap()
    assertChecked(app, "recipe.step.0", "cochée")
    XCTAssertTrue(row(app, "recipe.step.1").label.hasPrefix("Étape 2 sur 3, en cours."))
    previous.tap()
    assertChecked(app, "recipe.step.0", "non cochée")
    XCTAssertTrue(row(app, "recipe.step.0").label.hasPrefix("Étape 1 sur 3, en cours."))

    // Trois étapes : recette terminée, la barre s'efface.
    for _ in 0..<3 { done.tap() }
    let finished = app.descendants(matching: .any)["recipe.finished"]
    XCTAssertTrue(finished.waitForExistence(timeout: 5))
    // Fin de recette en conteneur (`.contain`) : titre, salutation et bilan sont des éléments distincts.
    XCTAssertTrue(
      finished.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Bon appétit"))
        .firstMatch
        .exists)
    XCTAssertFalse(app.buttons["recipe.stepDone"].exists)
    capture(app, "recipe-marche-terminee")

    // « Retour au menu » : la feuille se ferme ; rouverte, la recette est toujours terminée.
    let back = app.buttons["recipe.backToMenu"]
    revealInSheet(back, in: app)
    back.tap()
    XCTAssertTrue(app.descendants(matching: .any)["recipeDetail"].waitForNonExistence(timeout: 10))
    openRecipeFromMenus(app)
    // Rouverte en haut de la liste : la fin de recette, plus bas, n'est créée qu'une fois atteinte.
    let finishedAgain = app.descendants(matching: .any)["recipe.finished"]
    revealInSheet(finishedAgain, in: app)
    XCTAssertTrue(finishedAgain.exists)

    // Plat suivant du calendrier : le gratin de demain, qui s'ouvre à la place.
    let upNext = app.buttons["recipe.upNext"]
    revealInSheet(upNext, in: app)
    XCTAssertEqual(upNext.label, "Demain soir : Gratin de courgettes")
    upNext.tap()
    XCTAssertTrue(app.navigationBars["Gratin de courgettes"].waitForExistence(timeout: 10))
    XCTAssertTrue(app.switches["recipe.ingredient.0"].waitForExistence(timeout: 5))
  }

  /// #408 : le second plat du jour est déjà cuisiné ; à la fin du premier, aucun plat suivant n'est proposé.
  @MainActor
  func testFinishSkipsTheCookedDish() {
    let app = launch(menus: "same-day")
    openTab("Menus", in: app)
    let detail = app.descendants(matching: .any)["recipeDetail"]
    for (name, isLast) in [("Gratin de courgettes", false), ("Spaghetti bolognaise", true)] {
      let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
      reveal(meal, in: app, betweenBars: true)
      meal.tap()
      XCTAssertTrue(detail.waitForExistence(timeout: 10))
      let done = app.buttons["recipe.stepDone"]
      XCTAssertTrue(done.waitForExistence(timeout: 5))
      for _ in 0..<10 where done.exists { done.tap() }
      let back = app.buttons["recipe.backToMenu"]
      revealInSheet(back, in: app)
      XCTAssertTrue(back.exists)
      if isLast { XCTAssertFalse(app.buttons["recipe.upNext"].exists, "plat cuisiné proposé") }
      back.tap()
      XCTAssertTrue(detail.waitForNonExistence(timeout: 10))
    }
  }

  // MARK: - Surlignage de l'étape en cours

  /// L'étape en cours reste dans la carte des étapes : surlignage en retrait, à coins arrondis, ni bord à bord ni hors
  /// des coins de la carte (retour sur iPhone, thème sombre, build 754fe7d : coins carrés qui dépassaient sur la
  /// première et la dernière étape). Première, deuxième puis dernière étape en cours ; clair, sombre et AX5.
  @MainActor
  func testCurrentStepHighlightStaysInsideTheCard() {
    // Tous les écarts d'un coup : trois positions × trois variantes.
    continueAfterFailure = true
    let variants: [(name: String, dark: Bool, arguments: [String])] = [
      ("clair", false, []),
      ("sombre", true, []),
      ("ax5", false, ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]),
    ]
    for variant in variants {
      let app = launch(menus: "fresh", dark: variant.dark, arguments: variant.arguments)
      openRecipe(app)
      for index in 0..<3 {
        let id = "recipe.step.\(index)"
        XCTAssertTrue(row(app, id).label.contains("en cours"), "\(variant.name) : \(id) pas en cours")
        assertHighlightInsideCard(app, id, "recipe-etape-\(index + 1)-en-cours-\(variant.name)", dark: variant.dark)
        row(app, id).tap()
      }
      app.terminate()
    }
  }

  /// Marge de la barre basse au-dessus de son premier bouton (`Space.xs`).
  private static let stepBarPadding: CGFloat = 8

  /// Lit quelques pixels de la capture autour de la cellule de l'étape : sur les bords de la carte (milieu des côtés,
  /// quatre coins), ni le filet `accent` ni le fond `accentContainer` du surlignage, mais la carte ou le fond de
  /// l'écran ; près du bord gauche, le filet est bien là. Couleurs « Marché » (#202, lot 3) : le surlignage était
  /// bleuté avant, et l'écart bleu/rouge servait de mesure ; il est maintenant tomate sur crème, d'où un classement
  /// par couleur la plus proche.
  @MainActor
  private func assertHighlightInsideCard(
    _ app: XCUIApplication, _ id: String, _ name: String, dark: Bool, file: StaticString = #filePath,
    line: UInt = #line
  ) {
    let palette = MarchePalette(dark: dark)
    let cell = app.cells.containing(.switch, identifier: id).firstMatch
    XCTAssertTrue(cell.waitForExistence(timeout: 5), "cellule de \(id) introuvable", file: file, line: line)
    // Défilement de la liste vers l'étape en cours : animé. On attend que le cadre de la cellule ne bouge plus
    // (deux relevés identiques à 0,3 s d'écart, 5 s au plus), plutôt qu'une pause fixe.
    var previous = cell.frame
    for _ in 0..<16 {
      Thread.sleep(forTimeInterval: 0.3)
      let current = cell.frame
      if current == previous { break }
      previous = current
    }
    let shot = app.screenshot()
    let attachment = XCTAttachment(screenshot: shot)
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
    guard let pixels = Pixels(shot.image, points: app.frame.size) else {
      XCTFail("capture illisible", file: file, line: line)
      return
    }
    let frame = cell.frame
    // Zone visible de la liste : sous la barre de navigation de la feuille, au-dessus de la barre « Précédente » /
    // « Étape faite » (#202) quand elle est là, dans la fenêtre.
    let top = app.navigationBars["Spaghetti bolognaise"].frame.maxY
    // Haut du plus haut des deux boutons (« Étape faite » est un peu plus haut que « Précédente »).
    let buttons = [app.buttons["recipe.previousStep"], app.buttons["recipe.stepDone"]].filter(\.exists)
    let barTop = buttons.map(\.frame.minY).min().map { $0 - Self.stepBarPadding } ?? app.frame.maxY
    let bottom = min(app.frame.maxY, barTop)
    let visible = { (point: CGPoint) in point.y > top + 1 && point.y < bottom - 1 }
    let edge: CGFloat = 1.5
    let probes: [(String, CGPoint)] = [
      ("bord gauche", CGPoint(x: frame.minX + edge, y: frame.midY)),
      ("bord droit", CGPoint(x: frame.maxX - edge, y: frame.midY)),
      ("coin haut gauche", CGPoint(x: frame.minX + edge, y: frame.minY + edge)),
      ("coin haut droit", CGPoint(x: frame.maxX - edge, y: frame.minY + edge)),
      ("coin bas gauche", CGPoint(x: frame.minX + edge, y: frame.maxY - edge)),
      ("coin bas droit", CGPoint(x: frame.maxX - edge, y: frame.maxY - edge)),
    ]
    for (label, point) in probes where visible(point) {
      let color = pixels[point]
      XCTAssertFalse(
        palette.isHighlight(color), "\(name) : \(label) \(point) \(color) du surlignage, hors de la carte", file: file,
        line: line)
    }
    // Filet du surlignage : une bande fine `accent` (4 pt au plus) suivie du fond `accentContainer`, entre le bord
    // gauche de la carte et le texte. Une bande fine, et non n'importe quel pixel `accent` : le numéro de l'étape en
    // cours est un disque plein `accent` de 32 pt, qui ne doit pas tenir lieu de filet. Ligne de mesure au milieu de
    // la partie visible de la cellule, jamais sous la barre de navigation.
    let visibleTop = max(frame.minY, top + 1)
    let visibleBottom = min(frame.maxY, bottom - 1)
    XCTAssertLessThan(visibleTop, visibleBottom, "\(name) : cellule hors de la zone visible", file: file, line: line)
    let y = (visibleTop + visibleBottom) / 2
    let samples = stride(from: frame.minX, to: frame.minX + 40, by: 0.5).map { pixels[CGPoint(x: $0, y: y)] }
    XCTAssertTrue(palette.hasThinStroke(samples), "\(name) : filet du surlignage introuvable", file: file, line: line)
  }
}

/// Couleurs « Marché » de la recette en cuisine (`Kitchen`), en clair ou en sombre : carte, fond de l'écran, fond et
/// filet du surlignage de l'étape en cours.
private struct MarchePalette {
  let card: Pixels.Color
  let canvas: Pixels.Color
  let accentContainer: Pixels.Color
  let accent: Pixels.Color

  init(dark: Bool) {
    card = dark ? Pixels.Color(hex: 0x271F1A) : Pixels.Color(hex: 0xFFFDF8)
    canvas = dark ? Pixels.Color(hex: 0x1B1512) : Pixels.Color(hex: 0xFBF3E6)
    accentContainer = dark ? Pixels.Color(hex: 0x5A2814) : Pixels.Color(hex: 0xFBDCCB)
    accent = dark ? Pixels.Color(hex: 0xFF9468) : Pixels.Color(hex: 0xB93A12)
  }

  /// Pixel plus proche du surlignage (fond ou filet) que de la carte et du fond de l'écran.
  func isHighlight(_ color: Pixels.Color) -> Bool {
    min(color.distance(to: accentContainer), color.distance(to: accent))
      < min(color.distance(to: card), color.distance(to: canvas))
  }

  /// Échantillons pris tous les 0,5 pt : une suite de 8 au plus proches d'`accent` (la bande du filet, 1,5 pt plus
  /// l'anticrénelage), puis, dans les 3 suivants, un échantillon proche d'`accentContainer`.
  func hasThinStroke(_ samples: [Pixels.Color]) -> Bool {
    let near = { (color: Pixels.Color, target: Pixels.Color) in color.distance(to: target) < 40 }
    var index = 0
    while index < samples.count {
      guard near(samples[index], accent) else {
        index += 1
        continue
      }
      var end = index
      while end < samples.count && near(samples[end], accent) { end += 1 }
      let after = samples[end..<min(end + 3, samples.count)]
      if end - index <= 8 && after.contains(where: { near($0, accentContainer) }) { return true }
      index = end
    }
    return false
  }
}

/// Pixels d'une capture, en RVB 8 bits sRGB, lus par coordonnées en points.
struct Pixels {
  struct Color: CustomStringConvertible {
    let red: Int, green: Int, blue: Int
    var description: String { "rgb(\(red), \(green), \(blue))" }

    init(red: Int, green: Int, blue: Int) {
      self.red = red
      self.green = green
      self.blue = blue
    }

    init(hex: Int) {
      self.init(red: hex >> 16 & 0xFF, green: hex >> 8 & 0xFF, blue: hex & 0xFF)
    }

    /// Distance euclidienne en RVB.
    func distance(to other: Color) -> Double {
      let (r, g, b) = (Double(red - other.red), Double(green - other.green), Double(blue - other.blue))
      return (r * r + g * g + b * b).squareRoot()
    }
  }

  private let data: [UInt8]
  private let width: Int
  private let height: Int
  private let scale: CGFloat

  init?(_ image: UIImage, points: CGSize) {
    guard let cg = image.cgImage, points.width > 0 else { return nil }
    let width = cg.width
    let height = cg.height
    var bytes = [UInt8](repeating: 0, count: width * height * 4)
    let drawn = bytes.withUnsafeMutableBytes { buffer -> Bool in
      guard
        let context = CGContext(
          data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
          space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
      else { return false }
      context.draw(cg, in: CGRect(x: 0, y: 0, width: width, height: height))
      return true
    }
    guard drawn else { return nil }
    data = bytes
    self.width = width
    self.height = height
    scale = CGFloat(width) / points.width
  }

  subscript(point: CGPoint) -> Color {
    let x = min(max(Int(point.x * scale), 0), width - 1)
    let y = min(max(Int(point.y * scale), 0), height - 1)
    let offset = (y * width + x) * 4
    return Color(red: Int(data[offset]), green: Int(data[offset + 1]), blue: Int(data[offset + 2]))
  }
}
