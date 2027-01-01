import XCTest

// Socle commun des tests UI : lancement, lecture des lignes, captures et entrée en mode courses.
// XCTestCase est nonisolated : on sort de l'isolation MainActor par défaut.
nonisolated class ParcoursesUITestCase: XCTestCase {
  override func setUp() {
    continueAfterFailure = false
  }

  /// `settings` : variables de lancement des réglages d'affichage forcés (voir `UITestOverrides`).
  @MainActor
  func launch(
    reset: Bool, launchArguments: [String] = [], dark: Bool = false, settings: [String: String] = [:]
  ) -> XCUIApplication {
    let app = XCUIApplication()
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    app.launchEnvironment.merge(settings) { _, new in new }
    app.launchArguments += launchArguments
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests"
    if reset { app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1" }
    app.launch()
    return app
  }

  /// Ligne d'article, par libellé et état annoncés à VoiceOver.
  /// `list` : identifiant de la liste où chercher. En mode courses, il faut `shoppingList` : la liste recouverte par
  /// le plein écran reste dans l'arbre d'accessibilité avec les mêmes lignes, et le premier élément trouvé peut être
  /// le sien. L'appui tombe alors à l'emplacement de la ligne cachée, sur un autre élément du mode courses, et rien
  /// n'est coché (constaté en CI, `testAuditShoppingAX5` sur 282bf9b : bannière « Annuler » absente).
  /// Tape `text` dans `element` une fois le clavier immobile. Une frappe pendant l'animation d'entrée du clavier peut
  /// être dédoublée : « Ttomates » sur iOS 18 (run de e55b831, `AccountDeletionUITests`), saisi alors que la vidéo
  /// montre le clavier encore en train de monter. Le cadre d'accessibilité du clavier est déjà le cadre final pendant
  /// l'animation : seule son image dit s'il bouge encore.
  @MainActor
  func type(_ text: String, into element: XCUIElement, _ app: XCUIApplication) {
    let keyboard = app.keyboards.firstMatch
    XCTAssertTrue(keyboard.waitForExistence(timeout: 15), "clavier attendu")
    var image = keyboard.screenshot().pngRepresentation
    for _ in 0..<20 {
      Thread.sleep(forTimeInterval: 0.3)
      let next = keyboard.screenshot().pngRepresentation
      if next == image { break }
      image = next
    }
    element.typeText(text)
  }

  /// Donne le focus au champ de saisie, sauf s'il le retrouve seul. Après « Retour », le champ perd le focus, puis
  /// l'app le lui rend (`ListDetailView.submit`) un instant plus tard. Un appui dans cet intervalle arrive sur un champ
  /// redevenu actif et ouvre le menu d'édition (« Remplir ») ; la saisie suivante y perd des lettres : « s » au lieu
  /// de « tomates » (CI iOS 18 sur 2cb9914, `testListJourneySurvivesRelaunch`, vidéo du run, #52).
  @MainActor
  func focus(_ field: XCUIElement) {
    for _ in 0..<10 {
      if field.hasFocus { return }
      Thread.sleep(forTimeInterval: 0.2)
    }
    field.tap()
  }

  /// Libellés des boutons de la barre d'onglets (#212). Leurs identifiants varient selon la version d'iOS (nom du
  /// symbole sur iOS 27) : les libellés, eux, sont stables.
  static let tabLabels = ["Aujourd'hui", "Menus", "Recettes", "Listes", "Compte"]

  /// Bouton d'un onglet de la racine (#212), par son libellé : « Aujourd'hui », « Menus », « Recettes », « Listes ».
  @MainActor
  func tabButton(_ name: String, in app: XCUIApplication) -> XCUIElement {
    app.tabBars.buttons[name].firstMatch
  }

  /// Sélectionne un onglet de la racine (#212) et attend qu'il le soit.
  @MainActor
  func openTab(_ name: String, in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    let tab = tabButton(name, in: app)
    XCTAssertTrue(tab.waitForExistence(timeout: 15), "onglet « \(name) »", file: file, line: line)
    tab.tap()
    expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: tab)
    waitForExpectations(timeout: 10)
  }

  /// Ferme une feuille d'un glissement vers le bas, le geste de l'utilisateur (#284). La feuille doit d'abord être
  /// ouverte : sa barre de navigation, `bar`, est relevée à la même place deux fois de suite, l'animation d'ouverture
  /// est donc finie. Le glissement part de cette barre, hors de la liste qui pourrait le prendre pour un défilement,
  /// et descend jusqu'au bas de l'écran. Un glissement de 200 pt lancé au milieu de la feuille, en 0,16 s, l'a parfois
  /// laissée ouverte (2 échecs sur 107 exécutions, dont le run 50241551858 sur iOS 18.6).
  @MainActor
  func swipeSheetDown(
    _ bar: XCUIElement, in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line
  ) {
    XCTAssertTrue(bar.waitForExistence(timeout: 15), "barre de la feuille", file: file, line: line)
    var previous = CGRect.null
    var settled = false
    for _ in 0..<30 {
      let frame = bar.frame
      if frame == previous && bar.isHittable {
        settled = true
        break
      }
      previous = frame
      Thread.sleep(forTimeInterval: 0.3)
    }
    XCTAssertTrue(settled, "feuille encore en mouvement : \(previous)", file: file, line: line)
    let from = bar.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
    let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95))
    from.press(forDuration: 0.05, thenDragTo: to, withVelocity: .fast, thenHoldForDuration: 0)
  }

  /// Racine de l'onglet Compte, seul accès au compte et à la connexion (#212).
  @MainActor
  func openAccount(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    openTab("Compte", in: app, file: file, line: line)
    XCTAssertTrue(app.navigationBars["Compte"].waitForExistence(timeout: 15), file: file, line: line)
  }

  /// Page de Compte ouverte par sa ligne, depuis n'importe quel onglet ou une autre page de Compte. La pile Compte est
  /// conservée entre les onglets.
  @MainActor
  private func openAccountPage(_ title: String, row identifier: String, in app: XCUIApplication) {
    if !tabButton("Compte", in: app).isSelected { openTab("Compte", in: app) }
    if app.navigationBars[title].exists { return }
    let back = app.navigationBars.buttons["Compte"]
    if back.exists, back.isHittable { tap(back, until: app.navigationBars["Compte"]) }
    let row = app.buttons[identifier]
    reveal(row, in: app)
    tap(row, until: app.navigationBars[title])
  }

  @MainActor
  func openAbout(_ app: XCUIApplication) { openAccountPage("À propos", row: "about", in: app) }

  /// Adresse, prénom, déconnexion ou formulaire de connexion, et suppression des données (#336).
  @MainActor
  func openUserConnection(_ app: XCUIApplication) {
    openAccountPage("Connexion utilisateur", row: "userConnection", in: app)
  }

  /// Agents connectés et approbations (#336).
  @MainActor
  func openAgents(_ app: XCUIApplication) { openAccountPage("Connexion agents", row: "agentConnections", in: app) }

  /// Ouvre une liste depuis son répertoire, sans confondre les lignes gardées dans les onglets inactifs.
  @MainActor
  func openDirectoryList(_ name: String, in app: XCUIApplication) {
    if !tabButton("Listes", in: app).isSelected { openTab("Listes", in: app) }
    let directory = app.descendants(matching: .any)["listsIndex"]
    XCTAssertTrue(directory.waitForExistence(timeout: 15))
    let list = directory.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
    reveal(list, in: app, betweenBars: true)
    tap(list, until: app.descendants(matching: .any)["itemList"])
  }

  /// Appuie sur `element` une fois actif, et attend `effect`, au plus `timeout` secondes en tout (#116).
  ///
  /// Trois échecs de la CI iOS 18 montrent un appui sans effet, synthétisé au centre de l'élément, l'app au repos
  /// avant et après : « Créer » de l'alerte « Nouvelle liste », encore à l'écran 15 s plus tard avec son nom saisi, et
  /// la coche des tomates en mode courses, encore « non coché » 17 s plus tard, et le chariot « Faire mes courses ».
  /// - « Créer » est désactivé tant que le nom est vide, et ne s'active qu'au rendu SwiftUI qui suit la saisie. XCUI
  ///   appuie sans erreur sur un bouton désactivé : l'appui part donc une fois le bouton actif.
  /// - Un appui encore sans effet est refait, seulement si `element` est toujours là, dans l'état qui l'a fait trouver
  ///   (une ligne « non coché », une alerte ouverte) : un appui reçu, même tard, a changé cet état et n'est pas doublé.
  @MainActor
  @discardableResult
  func tap(
    _ element: XCUIElement, until effect: XCUIElement, timeout: TimeInterval = 15, file: StaticString = #filePath,
    line: UInt = #line
  ) -> Bool {
    let deadline = Date.now.addingTimeInterval(timeout)
    // Un seul instantané par essai. Le prédicat `exists AND isEnabled` en demandait deux, et deux requêtes lentes
    // (10 s puis 4 s, CI iOS latest, `testAuditShoppingAX5` sur 5335023) épuisaient les 15 s sur une ligne déjà
    // trouvée et active.
    // L'erreur du dernier essai part dans le message : introuvable, ambigu (plusieurs correspondances) ou inactif.
    var reason = "inactif"
    while true {
      do {
        if try element.snapshot().isEnabled { break }
        reason = "inactif"
      } catch {
        reason = error.localizedDescription
      }
      guard deadline.timeIntervalSinceNow > 0 else {
        XCTFail("élément pas prêt (\(reason)) : \(element)", file: file, line: line)
        return false
      }
      Thread.sleep(forTimeInterval: 0.2)
    }
    element.tap()
    // Chaque essai attend l'effet 5 s, dans la limite de `timeout`.
    while !effect.waitForExistence(timeout: min(5, max(deadline.timeIntervalSinceNow, 0))) {
      guard deadline.timeIntervalSinceNow > 0 else {
        XCTFail("effet attendu après l'appui : \(effect)", file: file, line: line)
        return false
      }
      // État changé ou élément recouvert (appui reçu, effet encore en route) : on attend l'effet sans rien rejouer.
      if element.exists && element.isHittable { element.tap() }
    }
    return true
  }

  @MainActor
  func row(_ app: XCUIApplication, _ label: String, _ state: String, in list: String? = nil) -> XCUIElement {
    let scope: XCUIElement = list.map { app.collectionViews[$0] } ?? app
    return scope.descendants(matching: .any)
      .matching(NSPredicate(format: "label == %@ AND value == %@", label, state)).firstMatch
  }

  /// Allume un interrupteur et le vérifie. Sur une machine de CI très lente, l'appui se perdait : la suite approuvait
  /// sans la case (run 50970598586). Refait une fois, seulement si l'interrupteur est resté éteint.
  @MainActor
  func switchOn(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
    let isOn = NSPredicate(format: "value == %@", "1")
    for _ in 0..<2 where element.value as? String == "0" {
      element.switches.firstMatch.tap()
      _ = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: isOn, object: element)], timeout: 10)
    }
    XCTAssertEqual(element.value as? String, "1", "interrupteur allumé", file: file, line: line)
  }

  /// Fait défiler jusqu'à l'élément : aux grandes tailles de texte, les lignes sortent de l'écran.
  /// `betweenBars` : une ligne de liste doit aussi être entre la barre de navigation et le dock. Leurs marges ne
  /// sont pas des éléments d'accessibilité : XCUI juge « hittable » une ligne qu'elles recouvrent, et l'appui tombe
  /// sur la barre ou le dock (constaté en AX5 sur iPhone 17 : il donnait le focus au champ de saisie). Le
  /// défilement se fait alors par petits glissés, sans élan, pour ne pas dépasser la ligne.
  @MainActor
  func reveal(
    _ element: XCUIElement, in app: XCUIApplication, betweenBars: Bool = false, file: StaticString = #filePath,
    line: UInt = #line
  ) {
    var swipes = 0
    while swipes < 8 {
      guard element.waitForExistence(timeout: swipes == 0 ? 15 : 2) else {
        app.swipeUp()
        swipes += 1
        continue
      }
      let position = betweenBars ? Self.position(of: element, in: app) : (Self.isTappable(element, in: app) ? 0 : 1)
      // La cible est déjà vérifiée. Ne relire les barres après la boucle qu'après le dernier glissé.
      if position == 0 { return }
      if betweenBars {
        // Glissé court (un cinquième de l'écran) : vers le haut si la ligne est sous le dock, vers le bas sinon.
        // Rapide et sans appui préalable : un départ lent valait un toucher sur le bouton sous le doigt, qui s'ouvrait
        // au lieu de faire défiler l'écran Menus en AX5 (appui de 0,1 s : run 49042938762, iOS 27.2 ; glissé lent :
        // vue du jour ouverte, run 49057847876, iOS 18.6). Le doigt tenu immobile à l'arrivée coupe l'élan.
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: position > 0 ? 0.3 : 0.7))
        from.press(forDuration: 0, thenDragTo: to, withVelocity: .fast, thenHoldForDuration: 0.3)
      } else {
        app.swipeUp()
      }
      swipes += 1
    }
    let reached =
      element.exists && (betweenBars ? Self.position(of: element, in: app) == 0 : Self.isTappable(element, in: app))
    XCTAssertTrue(reached, "élément introuvable après défilement", file: file, line: line)
  }

  /// Comme `reveal`, puis glissés courts tant qu'un contrôle flottant (« Nouvelle liste », bandeau d'OpenStreetMap)
  /// recouvre le bas de `element` : aux tailles d'accessibilité, le centre d'« Accepter » peut tomber dessous.
  /// Glissé rapide et sans appui préalable, comme `betweenBars` : lent, il pouvait valoir un toucher sur la ligne
  /// sous le doigt.
  @MainActor
  func reveal(
    _ element: XCUIElement, above floating: XCUIElement, in app: XCUIApplication, file: StaticString = #filePath,
    line: UInt = #line
  ) {
    reveal(element, in: app, file: file, line: line)
    var drags = 0
    while drags < 6, floating.exists, element.frame.maxY > floating.frame.minY - 8 {
      let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3))
      from.press(forDuration: 0, thenDragTo: to, withVelocity: .fast, thenHoldForDuration: 0.3)
      drags += 1
    }
    XCTAssertLessThanOrEqual(
      element.frame.maxY, floating.frame.minY, "élément sous le contrôle flottant", file: file, line: line)
  }

  /// Atteignable par un appui de XCUI. « Hittable » ne suffit pas : un bouton qui dépasse du bas de l'écran l'est encore
  /// quand l'appui tombe sur la barre d'accueil du système, qui le garde. Sur iOS 18.6, « Refuser » (865,7 à 909,7 sur
  /// 896 pt) était touché à 887,7 et le refus ne partait pas (run 51667705348, #356).
  @MainActor
  private static func isTappable(_ element: XCUIElement, in app: XCUIApplication) -> Bool {
    guard element.isHittable else { return false }
    let frame = element.frame
    let screen = app.frame
    // XCUI vise le centre, ou celui de la partie visible quand le centre est hors de l'écran.
    let tap = frame.midY <= screen.maxY ? frame.midY : (max(frame.minY, screen.minY) + screen.maxY) / 2
    return tap < screen.maxY - 34
  }

  /// Remonte une feuille plein écran jusqu'en haut de sa liste. Donné depuis le haut, un glissé vers le bas déplace la
  /// feuille et la ferme, même court (100 pt, iPhone 11, iOS 27.2) ; `swipeDown` le faisait quand une position était mal
  /// lue (#332). Chaque glissé part donc d'une liste qu'on vient de descendre un peu, et le haut est atteint quand elle
  /// avance moins que le doigt. `bar` : barre de la feuille ; tout en haut, l'élément est dessous.
  @MainActor
  func returnToTop(
    of sheet: XCUIElement, under bar: XCUIElement, showing element: XCUIElement, file: StaticString = #filePath,
    line: UInt = #line
  ) {
    let distance: CGFloat = 300
    let top = bar.frame.maxY
    for _ in 0..<15 where sheet.exists {
      // Élément absent : la liste ne l'a pas encore créé, il est bien plus haut.
      var start = element.exists ? element.frame.minY : nil
      if let before = start {
        heldDrag(sheet, by: -80)
        guard element.exists else { continue }
        let lowered = element.frame.minY
        // Liste immobile : déjà tout en bas si l'élément est passé sous la barre ou au-dessus. Sinon le glissé est perdu,
        // et la liste est peut-être tout en haut : rien n'est tiré vers le bas. La barre, et non le haut de la feuille : sur
        // iOS 18, une recette courte s'arrête en bas avec l'élément derrière la barre (run 51867188310).
        guard lowered < before - 20 || lowered < top - 1 else { continue }
        start = lowered
      }
      heldDrag(sheet, by: distance)
      guard let start, sheet.exists, element.exists else { continue }
      let moved = element.frame.minY - start
      NSLog("%@", "HAUT-DE-FEUILLE de \(start), avancée de \(moved), feuille \(sheet.frame)")
      if moved > 0, moved < distance - 30 { return }
    }
    XCTFail(sheet.exists ? "haut de la feuille non atteint" : "feuille fermée en remontant", file: file, line: line)
  }

  /// Glissé vertical, vers le bas si `distance` est positive ; doigt tenu à l'arrivée, sans élan.
  @MainActor
  func heldDrag(_ sheet: XCUIElement, by distance: CGFloat) {
    let from = sheet.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4))
    from.press(
      forDuration: 0, thenDragTo: from.withOffset(CGVector(dx: 0, dy: distance)), withVelocity: .slow,
      thenHoldForDuration: 0.3)
  }

  /// 0 : la cible est dégagée entre la navigation et les contrôles flottants (saisie, création, courses, onglets).
  /// Les cartes de plat et les cibles trop hautes sont visées au centre. Les autres doivent tenir en entier.
  /// 1 : à faire monter ; -1 : à faire descendre.
  @MainActor
  private static func position(of element: XCUIElement, in app: XCUIApplication) -> Int {
    let frame = element.frame
    let bar = app.navigationBars.firstMatch
    let top = bar.exists ? bar.frame.maxY : 0
    // Une seule recherche : en CI, chaque contrôle absent coûtait jusqu’à deux secondes par appui.
    let ids = ["shoppingEntry", "quickEntry", "undoMessage", "allChecked", "menusShopping", "newList"]
    let controls = app.descendants(matching: .any).matching(NSPredicate(format: "identifier IN %@", ids))
    var dock = controls.allElementsBoundByAccessibilityElement.compactMap { item -> CGFloat? in
      guard item.exists && item.isHittable else { return nil }
      // « Annuler » peut expirer entre le contrôle de visibilité et la lecture du cadre (CI iOS 18,
      // run 49076040686). Une lecture d'instantané peut échouer sans faire échouer le test : ce pied a disparu.
      guard let snapshot = try? item.snapshot() else { return nil }
      return snapshot.frame.minY
    }
    let tabBar = app.tabBars.firstMatch
    if tabBar.exists && tabBar.isHittable { dock.append(tabBar.frame.minY) }
    let bottom = (dock.min() ?? app.frame.maxY) - 8
    let useCenter = element.identifier.hasPrefix("menusDish.") || frame.height > bottom - top
    if (useCenter ? frame.midY : frame.minY) < top { return -1 }
    if (useCenter ? frame.midY : frame.maxY) > bottom || !element.isHittable { return 1 }
    return 0
  }

  /// Écran d'accueil puis retour dans l'app : un retour au premier plan (#129). La pause qui suit laisse la scène passer
  /// à `.active` et l'app y réagir ; deux allers-retours enchaînés sans elle ne livraient pas toujours `.active`
  /// (constaté sur iOS 26.5 : un seul rejeu pour deux retours).
  @MainActor
  func returnToForeground(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    XCUIDevice.shared.press(.home)
    XCTAssertTrue(app.wait(for: .runningBackground, timeout: 15), file: file, line: line)
    app.activate()
    XCTAssertTrue(app.wait(for: .runningForeground, timeout: 15), file: file, line: line)
    Thread.sleep(forTimeInterval: 2)
  }

  /// Capture conservée dans le `.xcresult`, sert de preuve visuelle aux PR.
  @MainActor
  func capture(_ app: XCUIApplication, _ name: String) {
    let attachment = XCTAttachment(screenshot: app.screenshot())
    attachment.name = name
    attachment.lifetime = .keepAlways
    add(attachment)
  }

  /// Instantané minimal : la confiance suffit à l'en-tête, le tri lui-même est couvert par les tests unitaires.
  static func snapshot(confidenceQ: Int) -> String {
    """
    {"format_version":1,"snapshot_version":1,"params_version":1,"confidence_q":\(confidenceQ),"entries":[],"edges":[],
    "params":{"CONF_THRESHOLD_Q":500,"COST_SCALE":1000,"UNKNOWN_BASE":3000,"CAT_STEP":200,"TWO_OPT_MAX_PASSES":20,
    "REORDER_MIN_GAIN_PCT":10}}
    """
  }

  /// Crée une liste, ouvre le mode courses et choisit le magasin récent, après refus de la localisation.
  /// `testStore` à `nil` : le store de l'App Group, le seul qu'ouvre l'app lancée par le système (sans
  /// l'environnement du test).
  @MainActor
  func enterShopping(
    confidenceQ: Int?, items: [String], launchArguments: [String] = [], dark: Bool = false,
    settings: [String: String] = [:], testStore: String? = "uitests-shopping",
    atPicker: (XCUIApplication) -> Void = { _ in }
  ) -> XCUIApplication {
    let app = XCUIApplication()
    if let testStore {
      app.launchEnvironment["PARCOURSES_TEST_STORE"] = testStore
      app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    }
    app.launchEnvironment["PARCOURSES_TEST_SEED_STORE"] = "Leclerc Auch"
    app.launchEnvironment["PARCOURSES_TEST_UNDO_SECONDS"] = "60"
    if let confidenceQ {
      app.launchEnvironment["PARCOURSES_TEST_SEED_SNAPSHOT"] = Self.snapshot(confidenceQ: confidenceQ)
    }
    app.launchArguments += launchArguments
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    app.launchEnvironment.merge(settings) { _, new in new }
    app.resetAuthorizationStatus(for: .location)
    app.launch()

    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 10))
    type("Samedi", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    for text in items {
      focus(entry)
      type(text + "\n", into: entry, app)
    }
    // Appui perdu constaté ici aussi (#116, `testAuditShoppingDark` sur 39cfe22) : liste toujours affichée 15 s
    // plus tard, chariot actif, donc jamais de demande de localisation.
    tap(app.buttons["startShopping"], until: app.navigationBars["Choisir le magasin"])

    // La demande système n'apparaît qu'ici, au premier passage en mode courses.
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    let prompt = springboard.alerts.firstMatch
    XCTAssertTrue(prompt.waitForExistence(timeout: 15), "demande de localisation attendue")
    capture(app, "1-demande-localisation")
    prompt.buttons.element(boundBy: prompt.buttons.count - 1).tap()

    let store = app.buttons.containing(.staticText, identifier: "Leclerc Auch").firstMatch
    reveal(store, in: app)
    atPicker(app)
    store.tap()
    XCTAssertTrue(app.buttons["finish"].waitForExistence(timeout: 15))
    return app
  }

  /// Recettes d'un article (#181) : lance l'app et entre en mode courses sur « Courses de la semaine », magasin proposé par la position imposée.
  /// `beforeShopping` : à faire depuis Mes listes, avant d'ouvrir la liste.
  @MainActor
  func enterShoppingWithRecipes(
    recipes: String, menus: String? = nil, arguments: [String] = [], dark: Bool = false, undoSeconds: Int = 60,
    settings: [String: String] = [:], beforeShopping: (XCUIApplication) -> Void = { _ in }
  ) -> XCUIApplication {
    let app = XCUIApplication()
    app.launchEnvironment["PARCOURSES_TEST_SHARING"] = "demo"
    app.launchEnvironment["PARCOURSES_TEST_LIST_RECIPES"] = recipes
    if let menus { app.launchEnvironment["PARCOURSES_TEST_MENUS"] = menus }
    app.launchEnvironment["PARCOURSES_TEST_LOCATION"] = "43.6455,0.5853"
    app.launchEnvironment["PARCOURSES_TEST_STORE"] = "uitests-list-recipes"
    app.launchEnvironment["PARCOURSES_TEST_STORE_RESET"] = "1"
    app.launchEnvironment["PARCOURSES_TEST_UNDO_SECONDS"] = "\(undoSeconds)"
    app.launchEnvironment.merge(settings) { _, new in new }
    if dark { app.launchEnvironment["PARCOURSES_TEST_COLOR_SCHEME"] = "dark" }
    app.launchArguments += arguments
    app.launch()
    openTab("Listes", in: app)
    beforeShopping(app)
    openDirectoryList("Courses de la semaine", in: app)
    reveal(app.buttons["startShopping"], in: app)
    tap(app.buttons["startShopping"], until: app.buttons["confirmProposal"])
    // En AX5 sur iPhone 17 Pro, le bandeau d'OpenStreetMap recouvre le bouton, et prenait l'appui (#418).
    reveal(
      app.buttons["confirmProposal"], above: app.descendants(matching: .any)["osmAttribution"].firstMatch, in: app)
    tap(app.buttons["confirmProposal"], until: app.buttons["finish"])
    return app
  }

}
