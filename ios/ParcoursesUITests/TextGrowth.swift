import UIKit
import XCTest

/// Écrans de compte dont l'audit à chaud ne peut pas mesurer tous les textes : longs, ils sortent de l'écran quand
/// l'audit agrandit le texte, et leur liste recrée les cellules.
nonisolated enum AccountTextScreen: Hashable {
  /// `accountBlocked` : Compte avec le bandeau « Changement de compte inachevé » (#129). `accountSuspended` : avec le
  /// bandeau « Compte suspendu » (#336). `userConnection` et `agents` : leurs pages, avec un compte
  /// e-mail ; `agentsAnonymous` : sans compte. `agentGuide` : page de Claude, avec sa vidéo et son pas à pas (#385).
  case account, accountBlocked, accountSuspended, userConnection, agents, agentsAnonymous, agentGuide
  case aboutEmail, aboutAnonymous

  /// Liste de l'écran : celles des autres onglets, et Compte sous À propos, restent dans l'arbre d'accessibilité.
  var list: String {
    switch self {
    case .account, .accountBlocked, .accountSuspended: "accountContent"
    case .userConnection: "userConnectionContent"
    case .agents, .agentsAnonymous: "agentsContent"
    case .agentGuide: "agentsGuideContent"
    case .aboutEmail, .aboutAnonymous: "aboutContent"
    }
  }

  /// Textes qui doivent avoir été mesurés, partie de la clé « identifiant|libellé » : un texte propre à l'écran, et le
  /// dernier de la liste, qui prouve qu'elle a été parcourue jusqu'au bout.
  var required: [String] {
    switch self {
    case .account: ["|Connexion utilisateur", "|À propos"]
    case .userConnection: ["|Adresse e-mail", "yourDataDescription|"]
    case .agents: ["Approuver une connexion", "|Aucun agent connecté pour l’instant."]
    case .agentsAnonymous: ["|Connectez-vous avec votre compte", "agentsApproveNote|"]
    case .agentGuide:
      [
        "Envoyer le lien vers mon ordinateur", "agentsAccountNotice|", "|Claude gratuit", "Retrouvez vos repas",
      ]
    case .accountBlocked: ["Changement de compte inachevé", "|À propos"]
    case .accountSuspended: ["Compte suspendu", "|À propos"]
    case .aboutEmail, .aboutAnonymous: ["aboutPrivacyDetails|", "|Version"]
    }
  }
}

/// Textes d'une liste parcourue en entier, à une taille de texte fixée au lancement.
nonisolated struct TextMeasures {
  struct Text {
    let label: String
    var size: CGSize
    /// Cadre du bouton entier, faute de texte exposé à part.
    var isWholeButton = false
  }

  /// Par identifiant et libellé.
  var texts: [String: Text] = [:]
  /// Textes visibles avant tout défilement.
  var firstScreen: Set<String> = []
  /// Largeur d'une ligne de la liste : la plus large de ses cellules, marges comprises.
  var row: CGFloat = 0
  /// Fin de la liste atteinte : sans elle, des textes n'ont pas été vus.
  var isComplete = false
}

/// Comparaison des textes d'un écran entre la taille par défaut et la plus grande.
nonisolated struct TextGrowth {
  /// Textes qui ne grandissent pas, qui tiennent moins de place qu'il n'en faut, ou qui n'ont pas pu être mesurés.
  let failures: [String]
  /// Libellés des textes mesurés que la plus grande taille pousse hors du premier écran.
  let pushedOut: Set<String>

  /// Un texte à taille fixe garde sa surface (rapport de 1). Mesuré sur iOS 27.2 de L à AX5 : 2,3 au moins, pour les
  /// en-têtes de section. La surface plutôt que la hauteur : « À propos », sur une ligne d'au moins 44 pt, ne gagne
  /// que 1,4 fois en hauteur mais 2,8 fois en largeur.
  private static let minimumGrowth: CGFloat = 1.8

  /// Sans la casse : iOS 18 met les en-têtes de section en majuscules, et l'audit désigne « CONTACT » quand la mesure a
  /// relevé « Contact » (run 51867188310).
  func isPushedOut(_ label: String) -> Bool {
    pushedOut.contains { $0.lowercased() == label.lowercased() }
  }

  /// Nombre de textes mesurés.
  let count: Int
  /// Pour le journal : largeur d'une ligne en AX5.
  let row: CGFloat
  /// Pour le journal : hauteur en AX5 sur hauteur exigée, et agrandissement de chaque texte.
  let heights: [String]

  /// Sans son pictogramme, masqué en AX5, un bouton n'expose plus son texte à part : le même libellé passe de « |Se
  /// déconnecter » à « signOut|Se déconnecter ». Il reprend sa clé par défaut. Le cadre mesuré devient celui du bouton,
  /// dont la surface ne dit rien du texte : seule sa hauteur compte, au-delà du minimum d'une ligne (`rowMin`).
  private static func aligned(_ largest: TextMeasures, with standard: TextMeasures) -> TextMeasures {
    var result = largest
    for (key, text) in largest.texts where standard.texts[key] == nil && !key.hasPrefix("|") {
      let plain = "|\(text.label)"
      guard standard.texts[plain] != nil, largest.texts[plain] == nil else { continue }
      result.texts[key] = nil
      // Deux boutons de même libellé : le plus bas compte, celui qui ne grandirait pas.
      if result.texts[plain].map({ $0.size.height > text.size.height }) ?? true {
        result.texts[plain] = TextMeasures.Text(label: text.label, size: text.size, isWholeButton: true)
      }
      if result.firstScreen.remove(key) != nil { result.firstScreen.insert(plain) }
    }
    return result
  }

  init(_ screen: AccountTextScreen, standard: TextMeasures, largest measured: TextMeasures) {
    let largest = Self.aligned(measured, with: standard)
    var failures: [String] = []
    var pushedOut: Set<String> = []
    if !standard.isComplete { failures.append("liste non parcourue en entier à la taille par défaut") }
    if !largest.isComplete { failures.append("liste non parcourue en entier en AX5") }
    var heights: [String] = []
    let keys = Set(standard.texts.keys).union(largest.texts.keys).sorted()
    count = keys.count
    // Largeur des cellules, et non du texte le plus large : sur Compte, aucun texte n'occupe toute la ligne sur iOS 18.
    // La largeur déduite y était trop étroite pour « Connexion », coupé à tort en deux par le calcul (#362).
    let row = largest.row
    if row <= 0 { failures.append("largeur des lignes de la liste non relevée") }
    for required in screen.required where !keys.contains(where: { $0.contains(required) }) {
      failures.append("« \(required) » : texte attendu absent de la liste « \(screen.list) »")
    }
    for key in keys {
      guard let before = standard.texts[key], let after = largest.texts[key] else {
        failures.append("« \(key) » : mesuré à une seule des deux tailles")
        continue
      }
      let growth = after.size.width * after.size.height / (before.size.width * before.size.height)
      // Une ligne de texte en AX5 demande 56 pt, tolérance comprise, la hauteur minimale d'une ligne : un texte à taille
      // fixe y passerait.
      let needed = max(Self.minimumHeight(after, row: row), after.isWholeButton ? Self.rowMin + 1 : 0)
      // Bouton sur toute la ligne (« Réessayer ») : sa largeur ne change pas et sa hauteur minimale cache le texte par
      // défaut. Il a grandi s'il était trop bas pour le texte en AX5 et ne l'est plus : à taille fixe, il n'aurait pas
      // bougé.
      let outgrewItsRow = before.size.height < needed && after.size.height >= needed
      if growth < Self.minimumGrowth, !outgrewItsRow {
        failures.append("« \(after.label) » : ne grandit pas, surface × \(String(format: "%.2f", growth))")
      }
      heights.append(
        "\(after.label.prefix(24)) \(Int(after.size.height))/\(Int(needed)) ×\(String(format: "%.1f", growth))")
      if after.size.height < needed {
        failures.append("« \(after.label) » : rogné en AX5, \(after.size.height) pt pour \(needed) pt au moins")
      }
      if !largest.firstScreen.contains(key) { pushedOut.insert(after.label) }
    }
    // Deux textes de même libellé, l'un visible et l'autre non : on ne sait pas lequel l'audit signale.
    let visible = Set(largest.firstScreen.compactMap { largest.texts[$0]?.label.lowercased() })
    self.row = row
    self.failures = failures
    self.heights = heights
    self.pushedOut = pushedOut.filter { !visible.contains($0.lowercased()) }
  }

  /// Textes plus petits que le corps de texte, par début de libellé : titres d'une valeur et note sous l'adresse. Les
  /// en-têtes de section sont en `body`, en majuscules sur iOS 18 (2 et 3 lignes de `body` en AX5, run 50065413454),
  /// sauf ceux de Connexion agents, dont la liste ne fixe pas de police : iOS 18 les met en `footnote` (2 lignes de
  /// 52,3 pt, entières sur la capture, run 51750323674). Libellés en majuscules, donc propres à iOS 18.
  private static let footnotes = [
    "Adresse e-mail", "Prénom", "Votre adresse sert à vous connecter", "Vous connectez un agent",
    "Claude, Grok et ChatGPT ont chacun", "Claude gratuit", "CONNECTER UN AGENT", "AGENTS CONNECTÉS",
    "PAS À PAS",
  ]

  /// Ce que propose chaque agent, sous son nom ; sur la page de Claude (#385), durée de la vidéo et notes des étapes.
  private static let subheadlines = [
    "Lien vers claude.ai", "Sur grok.com", "Business, Enterprise", "Adresse du serveur MCP",
    "53 secondes, sans paroles",
    "Si Claude affiche", "Sur un ordinateur : scannez", "Sans l’écriture, l’agent", "Claude peut vous demander",
  ]

  /// Éléments « titre, valeur » dont le cadre réunit les deux textes, l'un sous l'autre en AX5. Leur hauteur minimale
  /// est la somme des deux, sans quoi l'un, qui grandit, cacherait l'autre, à taille fixe. L'adresse et le prénom
  /// exposent leurs deux textes sur iOS 27.2 : ils ne sont ici qu'au cas où un autre iOS ne le ferait pas.
  private static let titled = ["Version, ", "Adresse e-mail, ", "Prénom, ", "Compte suspendu, "]

  /// Hauteur minimale d'une ligne (`TicketMetrics.rowMin`).
  private static let rowMin: CGFloat = 56

  /// Marges d'une ligne (`kitchenRow()`), comprises dans le cadre d'un texte qui en occupe toute la largeur.
  private static let rowMargins: CGFloat = 32

  /// Hauteur qu'il faut au moins à ce texte en AX5, dans une ligne de largeur `row` : en dessous, il est rogné. Le
  /// calcul tombe à 1 pt près sur les paragraphes d'iOS 27.2, hors marges verticales (16 pt). Tolérance : 10 %, et au
  /// plus une demi-ligne, pour qu'une ligne perdue dans un long paragraphe se voie.
  static func minimumHeight(_ text: TextMeasures.Text, row: CGFloat) -> CGFloat {
    let width = min(text.size.width, row - rowMargins)
    let style = { (label: String) -> UIFont.TextStyle in
      if footnotes.contains(where: { label.hasPrefix($0) }) { return .footnote }
      return subheadlines.contains { label.hasPrefix($0) } ? .subheadline : .body
    }
    var needed = height(text.label, style(text.label), width: width)
    if let title = titled.first(where: text.label.hasPrefix) {
      let name = String(title.dropLast(2))
      needed =
        height(name, style(name), width: width)
        + height(String(text.label.dropFirst(title.count)), .body, width: width)
    }
    return (needed - min(needed * 0.1, height("A", style(text.label), width: width) / 2)).rounded(.down)
  }

  /// Largeur de ce texte en AX5, sur une seule ligne.
  static func width(_ text: String, _ style: UIFont.TextStyle, bold: Bool = false) -> CGFloat {
    (text as NSString).size(withAttributes: [.font: font(style, bold: bold)]).width
  }

  private static func font(_ style: UIFont.TextStyle, bold: Bool) -> UIFont {
    let traits = UITraitCollection(preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge)
    let regular = UIFont.preferredFont(forTextStyle: style, compatibleWith: traits)
    return bold ? UIFont.systemFont(ofSize: regular.pointSize, weight: .bold) : regular
  }

  /// Hauteur de ce texte entier en AX5, à cette largeur.
  static func height(_ text: String, _ style: UIFont.TextStyle, bold: Bool = false, width: CGFloat) -> CGFloat {
    let font = Self.font(style, bold: bold)
    let fits = { (word: Substring) in String(word).size(withAttributes: [.font: font]).width <= width }
    // Comme à l'écran : seul un mot plus long qu'une ligne est coupé, par un trait d'union (« CARTOGRA- PHIQUES »).
    let words = text.split(separator: " ").flatMap { word in
      var parts: [Substring] = []
      var rest = word
      while !fits(rest), let end = rest.indices.dropFirst().last(where: { fits(rest[..<$0] + "-") }) {
        parts.append(rest[..<end] + "-")
        rest = rest[end...]
      }
      return parts + [rest]
    }
    return (words.joined(separator: " ") as NSString).boundingRect(
      with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin],
      attributes: [.font: font], context: nil
    ).height
  }
}

extension ParcoursesUITestCase {
  /// Changement de compte interrompu au lancement, et toutes les purges en échec (#129).
  static let blockedSwitch = [
    "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_PENDING_SWITCH": "1", "PARCOURSES_TEST_PURGE_FAILURES": "10",
  ]

  /// Compte suspendu par le serveur (#336).
  static let suspendedAccount = ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_SESSION": "suspended"]

  private static func settings(_ screen: AccountTextScreen) -> [String: String] {
    switch screen {
    case .aboutAnonymous: [:]
    case .accountBlocked: blockedSwitch
    case .accountSuspended: suspendedAccount
    case .account, .userConnection, .aboutEmail: ["PARCOURSES_TEST_SHARING": "owner"]
    case .agents, .agentGuide: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token"]
    case .agentsAnonymous: ["PARCOURSES_TEST_SHARING": "anonymous"]
    }
  }

  /// Onglet Compte avec son bandeau « Changement de compte inachevé », app lancée avec `blockedSwitch`.
  @MainActor
  func openBlockedAccount(_ app: XCUIApplication) {
    XCTAssertTrue(tabButton("Compte", in: app).waitForExistence(timeout: 15))
    // Rejeu du changement de compte en échec au lancement, puis à deux retours au premier plan : seuil atteint.
    Thread.sleep(forTimeInterval: 2)
    for _ in 0..<2 { returnToForeground(app) }
    openAccount(app)
    XCTAssertTrue(app.descendants(matching: .any)["switchBlocked"].waitForExistence(timeout: 15))
  }

  /// Page de Claude, depuis Connexion agents (#385).
  @MainActor
  func openClaudeGuide(_ app: XCUIApplication) {
    openAgents(app)
    let claude = app.buttons["agentsConnectClaude"]
    reveal(claude, in: app)
    claude.tap()
    XCTAssertTrue(app.buttons["agentsVideo"].waitForExistence(timeout: 15))
  }

  /// Mesure directe des textes d'un écran de compte, sans l'audit et sans changement de taille à chaud : l'app est
  /// lancée à chaque taille, et chaque texte est amené à l'écran.
  @MainActor
  func measureTextGrowth(_ screen: AccountTextScreen) -> TextGrowth {
    let measures = ["UICTContentSizeCategoryL", "UICTContentSizeCategoryAccessibilityXXXL"].map { size in
      let app = launch(
        reset: true, launchArguments: ["-UIPreferredContentSizeCategoryName", size],
        settings: Self.settings(screen))
      if screen == .accountBlocked { openBlockedAccount(app) } else { openTab("Compte", in: app) }
      switch screen {
      case .account, .accountBlocked, .accountSuspended: break
      case .userConnection: openUserConnection(app)
      case .agents, .agentsAnonymous: openAgents(app)
      case .agentGuide: openClaudeGuide(app)
      case .aboutEmail, .aboutAnonymous: openAbout(app)
      }
      // L'écran poussé finit d'arriver : ses cadres bougent sinon.
      Thread.sleep(forTimeInterval: 1)
      return measureTexts(in: app, list: screen.list)
    }
    return TextGrowth(screen, standard: measures[0], largest: measures[1])
  }

  /// Parcourt la liste de l'écran, du haut vers le bas, et relève tous ses textes.
  @MainActor
  private func measureTexts(in app: XCUIApplication, list identifier: String) -> TextMeasures {
    var measures = TextMeasures()
    let list = app.collectionViews[identifier].firstMatch
    guard list.waitForExistence(timeout: 15) else { return measures }
    let screen = app.frame
    let top = app.navigationBars.firstMatch.frame.maxY
    let tabBar = app.tabBars.firstMatch
    let bottom = tabBar.exists ? tabBar.frame.minY : screen.maxY
    let point = { (share: CGFloat) in
      app.coordinate(withNormalizedOffset: .zero)
        .withOffset(CGVector(dx: screen.midX, dy: top + (bottom - top) * share))
    }
    var previous: [String: CGRect] = [:]
    var still = 0
    for step in 0..<60 {
      guard let root = try? list.snapshot() else { return measures }
      measures.row = max(measures.row, Self.widestCell(root))
      var seen: [String: CGRect] = [:]
      for node in Self.deepestTexts(root) {
        guard node.frame.maxY > top, node.frame.minY < bottom, !node.frame.isEmpty else { continue }
        let key = "\(node.identifier)|\(node.label)"
        seen[key] = node.frame
        // Deux éléments de même clé : le plus petit compte, celui qui ne grandirait pas.
        let size = node.frame.size
        if let known = measures.texts[key]?.size, known.width * known.height <= size.width * size.height { continue }
        measures.texts[key] = TextMeasures.Text(label: node.label, size: size)
      }
      if step == 0 { measures.firstScreen = Set(seen.keys) }
      // Plus rien ne bouge après deux glissés de suite : fin de la liste. Un seul pourrait s'être perdu.
      still = seen == previous ? still + 1 : 0
      if still == 2 {
        measures.isComplete = !seen.isEmpty
        return measures
      }
      previous = seen
      // Glissé plus court que la zone visible, doigt tenu à l'arrivée pour couper l'élan : aucun texte n'est sauté.
      point(0.85).press(forDuration: 0, thenDragTo: point(0.2), withVelocity: .fast, thenHoldForDuration: 0.3)
    }
    return measures
  }

  static func widestCell(_ node: XCUIElementSnapshot) -> CGFloat {
    node.children.map(widestCell).reduce(node.elementType == .cell ? node.frame.width : 0, max)
  }

  /// Éléments de texte les plus profonds : le texte d'un bouton plutôt que le bouton, dont la hauteur minimale ou le
  /// pictogramme cacheraient un texte à taille fixe. Tout élément qui a un libellé compte, quel que soit son type, sauf
  /// les images et la barre de défilement, étroite.
  static func deepestTexts(_ node: XCUIElementSnapshot) -> [XCUIElementSnapshot] {
    let inner = node.children.flatMap(deepestTexts)
    if !inner.isEmpty { return inner }
    let isText = node.elementType == .other ? node.frame.width > 44 : node.elementType != .image
    return isText && !node.label.isEmpty ? [node] : []
  }
}
