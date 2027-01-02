import UIKit
import XCTest

/// Audit d'accessibilité automatique (`performAccessibilityAudit`, iOS 17+) de chaque écran principal, à la taille
/// de texte par défaut, en `AccessibilityXXXL` (AX5), en mode sombre, avec Contraste augmenté et avec Réduire la
/// transparence. Exécuté avec le reste des tests UI en CI.
///
/// Toutes les catégories d'audit sont actives (`.all`, en trois passes : voir `auditPasses`). Les exceptions sont
/// filtrées au cas par cas dans `exception(for:screen:)`, chacune bornée à des éléments ou à une situation précise et
/// justifiée, et journalisées (`AUDIT-EXCEPTION[écran]`) avec leur règle.
nonisolated final class ParcoursesAccessibilityUITests: ParcoursesUITestCase {
  /// Tous les problèmes d'un parcours sont listés d'un coup : on ne s'arrête pas au premier échec.
  override func setUp() {
    continueAfterFailure = true
  }

  /// AX5 : la plus grande taille de Dynamic Type.
  fileprivate static let ax5 = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]

  /// Éléments du dock (saisie, « Terminer », bannière « Annuler », suggestions) : ils restent audités.
  private static let dockIdentifiers: Set<String> = [
    "quickEntry", "shoppingEntry", "finish", "undo", "undoMessage", "allChecked", "suggestion", "addItem", "dictate",
    "recipe.previousStep", "recipe.stepDone", "newList", "menusShopping",
  ]

  /// Boutons « OK » des feuilles, en `.confirmationAction`, et « Fermer » de la recette (#184), en
  /// `.cancellationAction`, même capsule de verre (exception 1 bis). « Fermer » de l'approbation d'un agent : son texte est
  /// à 19,9:1 en clair et 8,6:1 en sombre sur les captures de l'audit (iOS 27.2, 25/12/2026). « Fermer » de « Partager
  /// les menus » : 5,4:1 en clair et 5,2:1 en sombre (run 51867042323, 26/12/2026).
  private static let sheetConfirmButtons: Set<String> = [
    "closeSupportAddress", "closeRecipe", "closePairing", "closeMenusSharing",
  ]

  /// Titre et salutation de la fin de recette (#202, règle 10).
  private static let recipeDoneTexts: Set<String> = ["recipe.done.title", "recipe.done.greeting"]

  /// Attribution OpenStreetMap, pied de page du choix du magasin : elle reste auditée.
  fileprivate static let pickerFooter = "osmAttribution"

  /// État de l'écran relevé avant l'audit : le gestionnaire ne fait plus de requêtes XCUI, qui ralentissent l'audit
  /// au point de dépasser son délai sur les machines de CI.
  private struct Screen {
    let modal: Bool
    /// Parcours lancé en AX5 : le texte est déjà à sa plus grande taille, l'audit le mesure tel qu'il est affiché.
    let launchedAtLargestSize: Bool
    let keyboard: CGRect?
    let navigationBar: CGRect?
    /// Barre sous laquelle passent des lignes, sur les listes défilées à la taille par défaut (#385, pas à pas d'un agent
    /// et approbation d'une connexion, règle 6 quater) : son bas, et les cadres de son titre et de ses boutons, qui
    /// restent audités. `nil` ailleurs. Celle de la feuille : la première trouvée est celle de la page dessous.
    let barOverRows: (bottom: CGFloat, elements: [CGRect])?
    /// Haut du dock au premier plan, halo du verre compris. `nil` quand une feuille le recouvre : tout le contenu de
    /// la feuille est audité.
    let dockTop: CGFloat?
    /// Lignes de la liste au premier plan que le haut du dock coupe.
    let linesCutByDock: Int
    let sheetIsShown: Bool
    /// Audit du panneau de l'article (#110, écrans « article » et « article-… ») avec sa feuille modale à l'écran.
    let itemSheetIsShown: Bool
    /// Alerte de la déconnexion au-delà du seuil à l'écran (#129, audits « deconnexion-aide… ») : l'écran Compte reste
    /// visible sous son voile.
    let alertIsShown: Bool
    /// Feuille « articles restants » ou feuille de recette du mode courses (#181) à mi-hauteur à l'écran (audits
    /// « articles-restants… » et « recette-liste… »), à la taille par défaut, sur iOS 27 et plus, et aussi sur iOS 18
    /// pour la feuille de recette (2 sexies).
    let remainingSheetVeilsList: Bool
    /// Bords qui traversent une ligne de la feuille de recette du mode courses au moment de l'audit AX5 (2 septies).
    let shoppingRecipeCutEdges: Int
    /// Lignes de la feuille de recette en cuisine (#202, audits « recette… » hors mode courses) coupées par le bas de
    /// la barre de navigation (2 octies).
    let recipeLinesCutByNavigationBar: Int
    /// Fin de recette lancée en AX5, sur iOS 26 et moins (audits « recette-terminee…-ax5 », règle 10).
    let recipeDoneAtLargestSizeBefore27: Bool
    /// Recette en cuisine en Contraste augmenté (audits « recette…-contraste… » hors mode courses, règle 11).
    let recipeWithIncreasedContrast: Bool
    /// Recette en cuisine à la taille par défaut, en Contraste augmenté ou sur iOS 18 (règle 11).
    let recipeResetIsMeasuredApart: Bool
    /// Cadre de la note sous « Recommencer », si elle est à l'écran (règle 11).
    let resetNote: CGRect?
    /// Haut du pied de page opaque du choix du magasin (attribution OpenStreetMap, `safeAreaInset`), sous lequel la
    /// liste défile. `nil` hors de cet écran : ailleurs, l'attribution est dans le contenu.
    let pickerFooterTop: CGFloat?
    /// Haut de la barre d'onglets au premier plan (#212), halo du verre compris. `nil` sans barre (mode courses,
    /// feuille par-dessus) : rien n'est exclu.
    let tabBarTop: CGFloat?
    /// Cadres des boutons de la barre d'onglets : ils restent audités.
    let tabButtons: [CGRect]
    /// Bas de l'écran.
    let bottom: CGFloat
    /// Bord droit de l'écran : une bande qui défile de côté peut sortir un texte par la droite.
    let right: CGFloat

    /// La note, ou le pied de section qui ne contient qu'elle : l'audit d'iOS 18 le signale sans identifiant.
    func isResetNote(_ frame: CGRect) -> Bool {
      guard let resetNote else { return false }
      return frame.insetBy(dx: -1, dy: -1).contains(resetNote) && frame.height <= resetNote.height + 32
    }

    @MainActor
    init(_ app: XCUIApplication, name: String, modal: Bool) {
      self.modal = modal
      alertIsShown = modal && name.hasPrefix("deconnexion-aide") && app.alerts.firstMatch.exists
      itemSheetIsShown =
        modal && (name == "article" || name.hasPrefix("article-")) && app.buttons["saveItem"].exists
      launchedAtLargestSize = app.launchArguments.contains(ParcoursesAccessibilityUITests.ax5[1])
      let mediumSheetIsShown =
        (name.hasPrefix("articles-restants") && app.buttons["keepRemaining"].exists)
        || (name.hasPrefix("recette-liste") && app.descendants(matching: .any)["recipeUse"].exists)
      let major = ProcessInfo.processInfo.operatingSystemVersion.majorVersion
      remainingSheetVeilsList =
        modal && mediumSheetIsShown && !launchedAtLargestSize
        && (major >= 27 || (major == 18 && name.hasPrefix("recette-liste")))
      let keyboard = app.keyboards.firstMatch
      self.keyboard = keyboard.exists ? keyboard.frame : nil
      let bar = app.navigationBars.firstMatch
      navigationBar = bar.exists ? bar.frame : nil
      let overRows: XCUIElement? =
        switch name {
        case "agents-claude-etapes", "agents-claude-etapes-sombre": bar
        case "agents-approbation", "agents-approbation-sombre": app.navigationBars["Approuver une connexion"]
        default: nil
        }
      barOverRows = overRows.map { bar in
        (bar.frame.maxY, bar.descendants(matching: .any).allElementsBoundByIndex.map(\.frame))
      }
      let recipe = app.collectionViews["recipeDetail"]
      if modal, name.hasPrefix("recette"), !name.hasPrefix("recette-liste"), recipe.exists, let barFrame = navigationBar
      {
        recipeLinesCutByNavigationBar =
          recipe.cells.allElementsBoundByIndex.filter {
            $0.frame.minY < barFrame.maxY && $0.frame.maxY > barFrame.maxY
          }.count
      } else {
        recipeLinesCutByNavigationBar = 0
      }
      recipeDoneAtLargestSizeBefore27 =
        modal && name.hasPrefix("recette-terminee") && launchedAtLargestSize && major < 27
      recipeWithIncreasedContrast =
        modal && name.hasPrefix("recette") && !name.hasPrefix("recette-liste")
        && app.launchEnvironment["PARCOURSES_TEST_INCREASE_CONTRAST"] != nil
      recipeResetIsMeasuredApart =
        modal && name.hasPrefix("recette") && !name.hasPrefix("recette-liste") && !launchedAtLargestSize
        && (recipeWithIncreasedContrast || major == 18)
      let note = app.staticTexts["recipe.resetNote"]
      resetNote = recipeResetIsMeasuredApart && note.exists ? note.frame : nil
      // Verre dessiné : ni Réduire la transparence ni Contraste augmenté, qui le remplacent par un fond opaque.
      let environment = app.launchEnvironment
      let glass =
        environment["PARCOURSES_TEST_REDUCE_TRANSPARENCY"] == nil
        && environment["PARCOURSES_TEST_INCREASE_CONTRAST"] == nil
      let top = ParcoursesAccessibilityUITests.dockTop(app, glass: glass)
      dockTop = top
      linesCutByDock = top.map { ParcoursesAccessibilityUITests.linesCut(at: $0, in: app) } ?? 0
      // Feuille de recette du mode courses (#181) à mi-hauteur, à la taille par défaut : même mise à l'échelle (règle 8).
      sheetIsShown =
        app.buttons["keepRemaining"].exists
        || (!launchedAtLargestSize && app.descendants(matching: .any)["recipeUse"].exists)
      let footer = app.descendants(matching: .any)[ParcoursesAccessibilityUITests.pickerFooter]
      pickerFooterTop =
        app.navigationBars["Choisir le magasin"].exists && footer.exists ? footer.frame.minY : nil
      let window = app.windows.firstMatch.frame
      let windowBottom = window.maxY
      bottom = windowBottom
      right = window.maxX
      if modal, name == "recette-liste-ingredient-ax5", launchedAtLargestSize, recipe.exists,
        let barBottom = navigationBar?.maxY
      {
        let frames = recipe.cells.allElementsBoundByIndex.map(\.frame)
        shoppingRecipeCutEdges =
          [barBottom, windowBottom].filter { edge in
            frames.contains { $0.minY < edge && $0.maxY > edge }
          }.count
      } else {
        shoppingRecipeCutEdges = 0
      }
      let tabBar = app.tabBars.firstMatch
      let tabBarIsShown = tabBar.exists && tabBar.isHittable
      tabBarTop = tabBarIsShown ? tabBar.frame.minY - (glass ? ParcoursesAccessibilityUITests.glassHalo : 0) : nil
      tabButtons = tabBarIsShown ? tabBar.buttons.allElementsBoundByIndex.map(\.frame) : []
    }
  }

  /// Exception retenue pour un problème : sa raison, journalisée.
  private enum Exception {
    /// Problème ignoré, avec sa raison.
    case known(String)
    /// Problème non localisé imputé à une ligne coupée par le dock : décompté sur le quota de l'écran.
    case cutLine
    /// Texte voilé par la feuille du panneau de l'article (2 quater, un par écran) ou par l'alerte de la déconnexion
    /// (2 quinquies, sans quota).
    case veiledText
  }

  /// Problèmes non localisés admis par ligne coupée par le dock : le liseré visible de la ligne, mesuré par le
  /// contraste et par le texte rogné. Au-delà, le problème est bloquant. Dans une liste à une colonne, une seule
  /// ligne chevauche le haut du dock : le quota de l'écran est donc de 0 ou 2 (constaté : 1 à 2 sur iOS 18.6 en AX5).
  private static let issuesPerCutLine = 2

  /// Exceptions documentées. Retourne `nil` pour un problème bloquant.
  @MainActor
  private static func exception(for issue: XCUIAccessibilityAuditIssue, screen: Screen) -> Exception? {
    let keyboardIsShown = screen.keyboard != nil
    // 1. « Contrast nearly passed » : résultat limite, mesuré sur le rendu du système (boutons Liquid Glass,
    //    gris sémantiques des en-têtes de section). Les « Contrast failed » restent bloquants.
    if issue.auditType == .contrast && issue.compactDescription.localizedCaseInsensitiveContains("nearly") {
      return .known("1 contraste limite")
    }
    // 1 bis. Bouton « OK » (`.confirmationAction`) de la feuille de l'adresse du support, sur iOS 27
    //    seulement : « Contrast failed » alors que, sur les captures de l'audit, le texte est à 7,9:1 en clair (accent
    //    #2340C8 sur le verre du bouton, #F7F7FC, `testAuditAbout`) et à 4,9:1 en sombre (#8FA6FF sur #3A3A3C,
    //    `testAuditAccountDark`), mesuré le 20/11/2026 sur le simulateur iOS 27.0. L'audit mesure apparemment la
    //    capsule de verre que le système dessine autour du bouton, et non son texte. Borné à ces boutons, à ce type et à
    //    iOS 27 et plus : sur iOS 18 et 26, les mêmes boutons passent l'audit. S'y ajoutent « Fermer » de la recette,
    //    de l'approbation d'un agent et de « Partager les menus », même capsule : mesures et liste à `sheetConfirmButtons`.
    if issue.auditType == .contrast, let id = issue.element?.identifier, sheetConfirmButtons.contains(id),
      ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 27
    {
      return .known("1 bis bouton OK de feuille, iOS 27")
    }
    // 1 ter. « Précédente » et « Étape faite » en verre (#318) : « Contrast failed » en clair comme en sombre, au gré de
    //    ce qui passe dessous (anneau de progression, coins autour de la capsule), alors que le libellé est à 12,5:1 en
    //    clair et 10:1 en sombre sur les captures de l'audit (iOS 27.2 local, 22/12/2026). `RecipeUnderControlsUITests`
    //    mesure le contraste réel des deux libellés à chaque arrêt du défilement, 4,5:1 au moins. Même signalement sur
    //    iOS 18, où ils sont en matériau : « Étape faite », à la taille par défaut (run 51297112828), alors que son
    //    libellé y est mesuré à 14,3:1 en clair et 12,4:1 en sombre. Bornée à ces boutons, à ce type, et sur iOS 18 à
    //    « Étape faite », à la taille par défaut ; pleins en Contraste augmenté, ils restent audités.
    if issue.auditType == .contrast, !screen.recipeWithIncreasedContrast, let id = issue.element?.identifier,
      ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 26
        ? ["recipe.previousStep", "recipe.stepDone"].contains(id)
        : id == "recipe.stepDone" && !screen.launchedAtLargestSize
    {
      return .known("1 ter boutons d'étape translucides, mesurés à part")
    }
    guard let element = issue.element else {
      // Problèmes sans élément localisé (iOS 18 surtout, qui ne relie pas le nœud SwiftUI à un élément XCUI).
      // 2. Écran présenté en modal : même cause qu'en 3 ci-dessous, la taille de texte changée à chaud n'atteint
      //    pas le contrôleur présenté (« unsupported »). Le texte rogné, lui, n'est ignoré qu'à la taille par
      //    défaut (« may be clipped at larger Dynamic Type sizes ») : les parcours lancés en AX5 le mesurent au
      //    rendu réel, sans changement à chaud, et l'auditent.
      if screen.modal && issue.auditType == .dynamicType { return .known("2 Dynamic Type à chaud en modal") }
      // 2 quater. Panneau de l'article (#110), feuille modale à mi-hauteur : la liste reste visible sous le voile mais
      //    la modalité la rend inaccessible, et l'audit signale son texte sans le localiser (« Potentially inaccessible
      //    text »). Preuve, essais locaux sur iOS 26.5 (testAuditLists) : c'est le compteur « ARTICLES 03 » de
      //    l'écran Liste ; l'audit passe quand la feuille s'ouvre en pleine hauteur (liste cachée) et quand ce seul
      //    compteur est masqué, et échoue encore avec une seule détente, sans focus de saisie, avec un identifiant ou
      //    `children: .combine`. Bornée à ces écrans, à ce type, sans élément localisé, et à **un** constat par
      //    écran (le compte constaté en CI, iOS 18 et 26) : un second texte non localisé, dans le panneau ou
      //    ailleurs, reste bloquant. La liste seule est auditée sans feuille (« liste-remplie »).
      if screen.itemSheetIsShown && issue.auditType == .elementDetection { return .veiledText }
      // 2 quinquies. Alerte au-dessus d'un écran (#129, « La déconnexion n'a pas abouti. » sur l'écran Compte) : même
      //    constat qu'en 2 quater, l'écran reste visible sous le voile de l'alerte, que la modalité rend inaccessible.
      //    Constaté sur iOS 26.5 à la taille par défaut seulement, où l'alerte laisse voir à moitié des lignes de
      //    l'écran Compte ; en AX5, l'alerte couvre l'écran et l'audit passe. Même borne : ce type, sans élément
      //    localisé, seulement sur les audits « deconnexion-aide », alerte affichée, à la taille par défaut, mais **sans
      //    quota** : le nombre de constats varie d'une exécution à l'autre sur le même simulateur (un sur iOS 26.5 ;
      //    deux puis trois en CI sur iOS 18.6), selon les lignes de l'écran Compte que l'alerte laisse voir.
      //    L'alerte elle-même (titre, message, boutons, éléments localisés) reste auditée, et l'écran Compte seul
      //    l'est sans alerte (« compte »).
      if screen.alertIsShown && !screen.launchedAtLargestSize && issue.auditType == .elementDetection {
        return .veiledText
      }
      // 2 sexies. Feuille « articles restants » (`.medium`) sur iOS 27 : même constat qu'en 2 quater, la liste du mode
      //    courses et son compteur « RESTE 03 » restent visibles sous le voile. Constaté en CI sur iOS 27.2 (Xcode 27.2,
      //    run 44783606925 du 20/11/2026), un constat par écran, à la taille par défaut, en clair, en sombre et avec
      //    Réduire la transparence ; l'audit passe en AX5, où la feuille couvre la liste, et sur iOS 18, 26 et 27.0.
      //    Même borne qu'en 2 quater (ce type, sans élément localisé, **un** constat par écran), plus la taille par
      //    défaut et iOS 27 et plus. La feuille elle-même reste auditée, et le mode courses l'est sans feuille.
      //    Même constat, même borne, pour la feuille de recette du mode courses (#181, « recette-liste », `.medium`) :
      //    un constat par écran en clair et en sombre en CI sur iOS 27.2 (run 48706916117), aucun sur iOS 27.0. Pour
      //    cette feuille seulement, la règle vaut aussi sur iOS 18 : un constat par écran, en clair et en sombre, en
      //    CI sur iOS 18.6 (runs 48715905138, 48793750907 et 48834154895, `testAuditRecipeFromList` et
      //    `testAuditRecipeFromListDark`). La feuille « articles restants » passe l'audit sur iOS 18 : elle n'y est pas
      //    couverte.
      if screen.remainingSheetVeilsList && issue.auditType == .elementDetection { return .veiledText }
      if screen.modal && issue.auditType == .textClipped && !screen.launchedAtLargestSize {
        return .known("2 texte rogné à chaud en modal")
      }
      // 2 septies. Feuille de recette du mode courses, défilée jusqu'à l'ingrédient consulté en AX5. La capture
      //    du run 49231171215 (iOS 27.2) montre la fin d'une ligne derrière la barre et une étape coupée au bas de
      //    l'écran. Les deux avis « Text clipped » de cet audit ne localisent aucun élément. Même phénomène au bas
      //    de l'écran sur iOS 18.6 (run 48834154895). Le quota dépend des bords qui traversent une cellule.
      if screen.shoppingRecipeCutEdges > 0 && issue.auditType == .textClipped { return .cutLine }
      // 2 octies. Feuille de recette en cuisine (#202) : une ligne de la liste coupée par le bas de la barre de
      //    navigation. L'audit lit le liseré de texte resté visible et le signale sans le localiser (« Potentially
      //    inaccessible text »), au gré du défilement : sur iOS 18.6, une variante sur deux ou trois de la fin de
      //    recette (« recette-terminee-boutons-sombre », runs 48983678678 et 49009128081), avec, sur la capture de
      //    l'audit, la première étape à moitié sous la barre. Bornée à ce type, sans élément localisé, aux audits de
      //    la recette en cuisine, et à **un** constat par ligne coupée, décompté sur le quota des lignes coupées.
      if screen.recipeLinesCutByNavigationBar > 0 && issue.auditType == .elementDetection { return .cutLine }
      // 2 bis. Clavier ouvert : textes du clavier système (barre de suggestions, autre processus), qui ne suivent
      //    pas Dynamic Type, et pixels du clavier translucide pour le contraste (constaté sur iOS 18 : le nombre
      //    de problèmes suit le nombre de suggestions affichées).
      let keyboardIssue = [.dynamicType, .contrast, .textClipped].contains(issue.auditType)
      if keyboardIsShown && keyboardIssue { return .known("2 bis clavier") }
      guard issue.auditType == .contrast || issue.auditType == .textClipped else { return nil }
      // 2 ter. Sans clavier : seulement si une ligne de la liste au premier plan est coupée par le bord du dock.
      //    L'audit mesure alors le liseré de texte encore visible et ne sait pas localiser la ligne (constaté en
      //    AX5, où les lignes débordent). Quota de `issuesPerCutLine` par ligne coupée : au-delà, ou sans ligne
      //    coupée, le problème reste bloquant.
      return screen.linesCutByDock > 0 ? .cutLine : nil
    }
    // Cadre résolu seulement par les règles qui le lisent. L'élément peut ne plus exister : la passe Dynamic Type
    // change la taille du texte à chaud, la liste se remet en page et recrée ses cellules hors de l'écran. Lire son
    // cadre fait alors échouer le test (« Failed to get matching snapshot: No matches found », pied de section du choix
    // du magasin en AX5, run 48051965405 de la PR #177), même quand la règle 3 l'ignore sans le lire.
    lazy var frame = element.frame
    switch issue.auditType {
    case .dynamicType:
      // 3. Écrans présentés en modal (feuilles, plein écran du mode courses) : l'audit change la taille du texte à
      //    chaud sur la fenêtre, et ce changement n'atteint pas les contrôleurs présentés (« User will not be able
      //    to change the font size »), y compris pour un simple `Text`. La tenue du texte y est vérifiée par les
      //    parcours lancés en AX5 (texte rogné audité, captures jointes).
      if screen.modal { return .known("3 Dynamic Type à chaud en modal") }
      // 3 bis. Boutons de la barre de navigation : le système les plafonne et leur substitue la visionneuse de grand
      //    contenu (appui long), comme le recommandent les HIG.
      if let bar = screen.navigationBar, bar.intersects(frame) { return .known("3 bis barre de navigation") }
      // Tous les autres textes, `EmptyState` et en-têtes de section compris, sont audités.
      return nil
    case .sufficientElementDescription:
      // 5. Barre de suggestions du clavier système (boutons sans description), 44 pt au-dessus du clavier.
      let inSuggestionBar = screen.keyboard?.insetBy(dx: 0, dy: -50).intersects(frame) ?? false
      return inSuggestionBar ? .known("5 suggestions du clavier") : nil
    case .contrast, .textClipped:
      // 5 bis. Titre système de la recette, à la taille par défaut : signalé « may be clipped at larger sizes » sur
      //    iPhone 15 (393 pt), dans un cadre de 168,3 pt pour 168,3 pt de texte (#329). Levé seulement si le titre a
      //    toute sa largeur. Lancé en AX5, il reste audité.
      if issue.auditType == .textClipped, screen.modal, !screen.launchedAtLargestSize, let bar = screen.navigationBar,
        bar.contains(frame), element.label == "Spaghetti bolognaise",
        Self.isWholeBarTitle(element.label, width: frame.width)
      {
        return .known("5 bis titre de la barre entier")
      }
      // 6. Contenu de la liste sous le clavier, sous le dock ou dans le halo de son verre (`glassHalo`) : l'audit
      //    mesure des pixels mélangés au fond, ou un texte que le dock recouvre. Le dock lui-même reste audité, et
      //    rien n'est exclu quand une feuille recouvre le dock.
      if screen.keyboard?.intersects(frame) ?? false { return .known("6 sous le clavier") }
      if !dockIdentifiers.contains(element.identifier), let top = screen.dockTop, frame.maxY > top {
        return .known("6 sous le dock")
      }
      // 6 bis. Même cas sous le pied de page opaque du choix du magasin : selon le défilement laissé par `reveal`,
      //    une ligne passe à moitié dessous, et l'audit mesure les lettres coupées (constaté sur iOS 18.6 en AX5 :
      //    « Continuer sans magasin » échoue au contraste, rogné par l'attribution sur la capture). L'attribution
      //    elle-même reste auditée.
      if element.identifier != pickerFooter, let top = screen.pickerFooterTop, frame.maxY > top {
        return .known("6 bis sous le pied de page du choix du magasin")
      }
      // 6 ter. Même cas sous la barre d'onglets (#212) : le contenu des onglets défile sous son verre, et l'audit mesure
      //    des lettres floutées ou coupées (constaté sur iPhone 11 iOS 27.2 : ligne de liste et pastilles des membres
      //    de l'accueil, carte du carnet en AX5, toutes sous la barre sur la capture). Les boutons de la barre restent
      //    audités.
      if let top = screen.tabBarTop, frame.maxY > top, !screen.tabButtons.contains(frame) {
        return .known("6 ter sous la barre d'onglets")
      }
      // 6 quater. Même cas sous la barre de navigation, pour le pas à pas d'un agent et l'approbation (#385) : le
      //    système floute et voile les lignes qui défilent dessous, et l'audit mesure ces lettres (iOS 27.2 local, 28/12/2026 : titre
      //    « Pas à pas », 57 à 97 pt, en clair ; titre et étape 1, 22 à 126 pt, en sombre, sous la barre ou coupés par elle
      //    sur les captures). Bornée à ces audits à la taille par défaut, au contraste et à ce qui commence au-dessus du
      //    bas de la barre ; le titre et les boutons de la barre restent audités. « Pas à pas » est audité entier avant
      //    le défilement (« agents-claude »), et les étapes suivantes, de même style, à découvert. Approbation, en
      //    sombre : « Code », 29 à 81 pt, floutée sous le titre de la feuille ; le haut du formulaire est audité à
      //    découvert (« agents-approbation-haut »).
      if issue.auditType == .contrast, let bar = screen.barOverRows, frame.minY < bar.bottom,
        !bar.elements.contains(frame)
      {
        return .known("6 quater sous la barre de navigation")
      }
      // 7. Éléments à cheval sur le bord de l'écran : lignes passées sous la barre de navigation en défilant, ou bas
      //    d'une feuille qui défile (« articles restants » en AX5 sur iPhone 11). L'audit mesure la partie visible,
      //    coupée par le bord ; l'élément se lit entier une fois amené à l'écran.
      if frame.minY < 0 { return .known("7 hors de l'écran en haut") }
      if frame.maxY > screen.bottom { return .known("7 hors de l'écran en bas") }
      // 8. Feuille « articles restants » et feuille de recette du mode courses (#181, constaté sur iOS 27.0 : cadres à
      //    x = 38,69 ou 27,18), à détente `.medium` : le système la met à l'échelle, les cadres
      //    fractionnaires faussent la mesure du texte rogné. Les captures montrent un texte entier. Le contraste
      //    de la feuille reste audité.
      if issue.auditType == .textClipped && screen.sheetIsShown
        && frame.origin.x.truncatingRemainder(dividingBy: 1) != 0
      {
        return .known("8 feuille mise à l'échelle")
      }
      // 9. Champs de texte : l'audit signale le texte « rogné » des `UITextField` SwiftUI au repos, à la taille par
      //    défaut comme en AX5 (`quickEntry`, `shoppingEntry`, `storeSearch`), et celui du champ de recherche du carnet
      //    (`UISearchBarTextField`, onglet Recettes, #212) ; les captures montrent le texte et l'indication entiers.
      if issue.auditType == .textClipped && [.textField, .searchField].contains(element.elementType) {
        return .known("9 champ de texte")
      }
      // 10. Fin de recette lancée en AX5, sur iOS 18 : « Recette terminée » et « Bon appétit ! » signalés « rognés »
      //    (runs 48983678678 et 49009128081, iOS 18.6, mêmes cadres), alors que la capture de l'audit (artefact
      //    `captures-ios-18`) les montre entiers, sur deux lignes et sur une, et que le même écran passe sur iOS 27.2.
      //    Bornée à ces deux textes, par identifiant, au texte rogné, à iOS 26 et moins, et à un cadre entier à l'écran.
      if issue.auditType == .textClipped && screen.recipeDoneAtLargestSizeBefore27
        && recipeDoneTexts.contains(element.identifier) && frame.minY >= (screen.navigationBar?.maxY ?? 0)
        && frame.maxY <= screen.bottom
      {
        return .known("10 fin de recette en AX5, iOS 18")
      }
      // 11. « Recommencer » et sa note en fin de liste de la recette en cuisine (#235), à la taille par défaut : signalés
      //    « rognés » en Contraste augmenté (iOS 27.2 local, 20/12/2026) et sur iOS 18 (#328, run 51090339703), alors que
      //    les captures de l'audit les montrent entiers, sur une ligne. L'audit agrandit le texte à chaud, et la liste
      //    remonte : ils ne sont plus à l'écran. `testRecipeResetIsWholeAtLargestSize` les mesure en AX5, sur chaque iOS,
      //    et échoue s'ils sont rognés. Bornée à ces deux textes, au texte rogné, et à un cadre entier à l'écran ; un
      //    parcours lancé en AX5 n'est jamais excepté.
      if issue.auditType == .textClipped && screen.recipeResetIsMeasuredApart
        && (element.identifier == "recipe.reset" || screen.isResetNote(frame))
        && frame.minY >= (screen.navigationBar?.maxY ?? 0) && frame.maxY <= screen.bottom
      {
        return .known("11 Recommencer et sa note, mesurés à part")
      }
      return nil
    default:
      return nil
    }
  }

  /// Halo d'ombre du verre Liquid Glass au-dessus du dock (iOS 26+). Il assombrit le papier sur quelques points :
  /// une ligne qui s'arrête juste au-dessus du verre échoue au contraste alors que son texte est encre sur papier
  /// (constaté sur iPhone 11 iOS 26.5, ligne 6,5 pt au-dessus du verre ; le même écran passe avec Réduire la
  /// transparence, et avec deux articles au lieu de trois). Sans verre, la zone n'est pas élargie.
  private static let glassHalo: CGFloat = 12

  /// Haut du dock : le plus haut de ses éléments au premier plan, moins sa marge, et le halo du verre quand il est
  /// dessiné. Un élément recouvert par une feuille n'est pas « hittable » : sans élément au premier plan, aucune
  /// zone n'est exclue.
  @MainActor
  fileprivate static func dockTop(_ app: XCUIApplication, glass: Bool) -> CGFloat? {
    // Boutons du bas de la recette en cuisine (#202, #318) : ils recouvrent la liste comme le dock (constaté sur
    // iOS 18.6 en AX5, où elle monte en colonne : lignes d'étapes à cheval en « Contrast failed », run 49009128081).
    // Même chose pour le pied opaque de « Nouvelle liste » à l'accueil : avec le lien du carnet, la carte des courses
    // descend dessous, et son « 5 articles restants » caché échouait au contraste en sombre (iOS 18.6, run 49009834532).
    let candidates =
      [
        "quickEntry", "shoppingEntry", "undoMessage", "allChecked", "recipe.previousStep", "recipe.stepDone",
        "newList", "menusShopping",
      ].map {
        app.descendants(matching: .any).matching(identifier: $0).firstMatch
      } + [app.buttons.matching(identifier: "suggestion").firstMatch]
    let tops = candidates.compactMap { element -> CGFloat? in
      element.exists && element.isHittable ? element.frame.minY : nil
    }
    // Sans clavier ni dock (écran Listes) : pas de zone exclue.
    return tops.min().map { $0 - 8 - (glass ? glassHalo : 0) }
  }

  /// Lignes de la liste au premier plan coupées par le haut du dock. La liste recouverte (l'écran Liste sous le
  /// plein écran du mode courses) reste dans l'arbre d'accessibilité, et `isHittable` ne les distingue pas (constaté
  /// en AX5 sur iPhone 11 : aucune des deux ne l'est) : la liste est celle du dock au premier plan, par identifiant.
  @MainActor
  fileprivate static func linesCut(at top: CGFloat, in app: XCUIApplication) -> Int {
    let shoppingEntry = app.textFields["shoppingEntry"]
    let stepDone = app.buttons["recipe.stepDone"]
    let id =
      stepDone.exists && stepDone.isHittable
      ? "recipeDetail" : shoppingEntry.exists && shoppingEntry.isHittable ? "shoppingList" : "itemList"
    let list = app.collectionViews[id]
    guard list.exists else { return 0 }
    return list.cells.allElementsBoundByIndex.filter { $0.frame.minY < top && $0.frame.maxY > top }.count
  }

  /// Passes de l'audit d'un écran. Leur réunion est `.all` : aucune catégorie n'est retirée.
  ///
  /// `testmanagerd` donne 15 s à chaque appel de `performAccessibilityAudit` (« timeout: 15.000000 » dans le journal
  /// du simulateur), sans réglage public. Les catégories d'un même appel s'exécutent en parallèle : sur un Mac rapide,
  /// l'appel dure autant que la plus lente (2,4 s pour `.all` contre 2,0 s pour le texte rogné seul, écran du mode
  /// courses). Sur le runner de CI, saturé par le simulateur, leurs coûts s'additionnent : `.all` y prend jusqu'à
  /// 12,6 s sur un passage réussi, et dépasse les 15 s au moindre pic de charge (code -56). Le Dynamic Type et le
  /// texte rogné, qui refont la mise en page de l'app, sont les deux catégories coûteuses : chacune a sa passe, avec
  /// ses 15 s. Mesuré sur un simulateur qui ne tourne que 10 % du temps (processus figés par cycles) : `.all` 15,0 s
  /// (délai dépassé), texte rogné 14,5 s, Dynamic Type 15,1 s, chacune des autres catégories moins de 2,3 s.
  private static let auditPasses: [(name: String, types: XCUIAccessibilityAuditType)] = [
    ("Dynamic Type", .dynamicType),
    ("texte rogné", .textClipped),
    ("autres catégories", XCUIAccessibilityAuditType.all.subtracting([.dynamicType, .textClipped])),
  ]

  /// Erreur « Audit failed to complete in time » de `performAccessibilityAudit`.
  private static func isAuditTimeout(_ error: NSError) -> Bool {
    error.domain == "com.apple.xcode.xctest.accessibilityAudit" && error.code == -56
  }

  /// Pause avant la nouvelle tentative d'une passe expirée : un pic de charge passager a le temps de retomber.
  private static let retryPause: TimeInterval = 5

  /// Audit de chauffe fait une fois par exécution de la suite.
  @MainActor private static var warmedUp = false

  /// Le premier audit d'un simulateur neuf charge les outils d'analyse (3 fois plus long : 7,4 s contre 2,4 s en
  /// local). Sur la CI, où chaque simulateur est neuf, il dépasse le délai : les quatre premiers essais de la suite
  /// ont expiré sur iOS 18 (run de 35299a2), puis tout est passé. Un audit de chauffe, dont les résultats sont
  /// ignorés, absorbe ce coût avant le premier audit réel, qui garde toutes ses catégories et sa seule nouvelle
  /// tentative. Sa durée est bornée à environ 2 min (plus l'essai en cours) : s'il n'aboutit pas, les audits réels
  /// échouent normalement.
  @MainActor
  private func warmUpAudit(_ app: XCUIApplication) {
    guard !Self.warmedUp else { return }
    Self.warmedUp = true
    let deadline = Date.now.addingTimeInterval(120)
    for (pass, types) in Self.auditPasses {
      while true {
        guard Date.now < deadline else {
          NSLog("AUDIT-CHAUFFE abandonnée à la passe « \(pass) » : 2 min écoulées")
          return
        }
        do {
          try app.performAccessibilityAudit(for: types) { _ in true }
          NSLog("AUDIT-CHAUFFE passe « \(pass) » terminée")
          break
        } catch let error as NSError where Self.isAuditTimeout(error) {
          NSLog("AUDIT-CHAUFFE passe « \(pass) » : délai dépassé")
          // Sans pause, les essais s'empilent : huit délais dépassés de suite, de 15,0 s chacun, sur iOS 18 (run de
          // 7636593), runner à 150 % de CPU seulement. L'audit réel du même écran est ensuite passé.
          Thread.sleep(forTimeInterval: Self.retryPause)
        } catch {
          // Erreur autre qu'un délai : l'audit réel la rencontrera et la signalera.
          NSLog("AUDIT-CHAUFFE passe « \(pass) » impossible : \(error)")
          return
        }
      }
    }
  }

  /// Problème signalé par une passe. L'élément est gardé pour lire son texte une fois l'audit terminé.
  private struct Problem {
    var message: String
    let element: XCUIElement?
    let type: XCUIElement.ElementType?
    let identifier: String
    let frame: CGRect
    var size: CGSize { frame.size }
    let audit: XCUIAccessibilityAuditType
    var text: String?

    @MainActor
    init(_ issue: XCUIAccessibilityAuditIssue, summary: String) {
      let element = issue.element
      let type = element?.elementType
      let identifier = element?.identifier ?? ""
      let frame = element?.frame ?? .zero
      let place = type.map { "\($0.rawValue) \(identifier) \(frame)" } ?? "écran"
      message = "\(summary) [\(place)] — \(issue.detailedDescription)"
      self.element = element
      self.type = type
      self.identifier = identifier
      self.frame = frame
      audit = issue.auditType
    }

    /// Même texte d'une mesure à l'autre. La position ne compte pas : la taille changée à chaud peut laisser la liste
    /// défilée autrement. Dans le doute, les deux problèmes sont tenus pour le même : élément non localisé, libellé
    /// illisible, ou libellé différent sur un texte de même taille, qui a pu changer entre les mesures. Ce dernier cas
    /// est exclu si l'autre libellé était déjà signalé à la première mesure (`firstTexts`) : c'est un autre texte.
    func matches(_ other: Problem, firstTexts: Set<String>) -> Bool {
      guard type != nil, other.type != nil else { return true }
      guard type == other.type, identifier == other.identifier else { return false }
      guard let text, !text.isEmpty, let otherText = other.text, !otherText.isEmpty else { return true }
      if text == otherText || !identifier.isEmpty { return true }
      return !firstTexts.contains(otherText) && abs(size.width - other.size.width) <= 1
        && abs(size.height - other.size.height) <= 1
    }
  }

  /// Pause avant la seconde mesure du Dynamic Type : l'app finit d'appliquer la taille de texte remise en place.
  private static let confirmationPause: TimeInterval = 2

  /// Seconde mesure de la passe Dynamic Type (#244), une seule, quand la première signale des textes. Quand l'app est
  /// lente, l'audit signale presque tous les textes d'un écran qui suivent pourtant Dynamic Type ; un texte à taille
  /// fixe, lui, l'est à chaque mesure. Un texte n'est levé que s'il a été mesuré de nouveau sans être signalé. Il reste
  /// bloquant s'il est signalé, même sous une exception (le défilement a pu le passer sous la barre de navigation),
  /// s'il est introuvable ou hors de l'écran, en haut, en bas ou sur un côté (bande de la semaine de l'accueil), donc
  /// non mesuré, ou si la seconde mesure n'aboutit pas. Une exception sans élément (2 bis, clavier ouvert) ne désigne
  /// aucun texte : elle ne confirme pas ceux de la première mesure, qu'un signalement non localisé, lui, confirme tous.
  @MainActor
  private static func confirmDynamicType(
    _ first: [Problem], _ app: XCUIApplication, _ screen: String, state: Screen, delay: String
  ) -> [Problem] {
    // `snapshot()` lève une erreur si l'élément a disparu, là où `label` ferait échouer le test.
    let read = { (problems: [Problem]) in
      problems.map { problem in
        var problem = problem
        problem.text = (try? problem.element?.snapshot())?.label
        return problem
      }
    }
    let name = { (problem: Problem) in "« \(problem.text ?? "?") » \(problem.identifier)" }
    // Par `%@` : un texte de l'app peut contenir « % ».
    let log = { (message: String) in NSLog("%@", "AUDIT-SECONDE-MESURE[\(screen)] \(message)") }
    let before = read(first)
    log("première mesure, \(delay), \(before.count) texte(s) : \(before.map(name).joined(separator: " ; "))")
    Thread.sleep(forTimeInterval: confirmationPause)
    let start = Date.now
    do {
      let result = try auditPass(
        app, .dynamicType, screen: state, cutLineQuota: 0, veiledTextQuota: 0, locatesExceptions: true)
      let duration = String(format: "%.1f s", Date.now.timeIntervalSince(start))
      for exception in result.exceptions { log("exception à la seconde mesure : \(exception)") }
      // Exception sans élément : elle ne dit rien des textes de la première mesure (voir plus haut).
      let after = read(result.problems + result.excepted.filter { $0.type != nil })
      let firstTexts = Set(before.compactMap(\.text))
      var confirmed: [Problem] = []
      for problem in before {
        let verdict: String
        if after.contains(where: { problem.matches($0, firstTexts: firstTexts) }) {
          verdict = "confirmé"
        } else if let frame = (try? problem.element?.snapshot())?.frame, !frame.isEmpty, frame.maxY > 0,
          frame.minY < state.bottom, frame.maxX > 0, frame.minX < state.right
        {
          log("levé : \(name(problem)) \(problem.message)")
          continue
        } else {
          verdict = "non mesuré, retenu"
        }
        log("\(verdict) : \(name(problem))")
        confirmed.append(problem)
      }
      log(
        "seconde mesure, \(duration), \(result.problems.count) texte(s), \(result.exceptions.count) exception(s), "
          + "\(confirmed.count) retenu(s) sur \(before.count)")
      return confirmed
    } catch {
      log("seconde mesure impossible, première mesure retenue : \(error)")
      return before
    }
  }

  /// Mesures des écrans de compte, une par écran et par exécution de la suite : clair, sombre et AX5 ont les mêmes
  /// textes.
  @MainActor private static var textGrowth: [AccountTextScreen: TextGrowth] = [:]

  /// Compte et À propos : l'audit signale des textes qui grandissent pourtant, ceux que la taille agrandie à chaud
  /// pousse hors de l'écran (« Dynamic Type font sizes are partially unsupported », sans élément localisé aussi sur
  /// iOS 18, où le texte rogné l'est de la même façon ; run 49944679547, et sur iOS 27.2). Le test
  /// mesure alors lui-même **tous** les textes de l'écran. Un signalement n'est levé que si tous grandissent et ont
  /// été mesurés, et s'il ne désigne aucun élément, ou un texte sorti de l'écran. Tout le reste est bloquant : contraste,
  /// texte resté à l'écran, texte rogné localisé, libellé illisible. Sur la page de Claude (#385), un texte rogné
  /// localisé est levé aux mêmes conditions : le haut de la page, agrandi, pousse hors de l'écran « Envoyer le lien
  /// vers mon ordinateur » et la note des offres, signalés rognés, alors que la mesure en AX5 les trouve entiers (187 pt
  /// pour 168, et 716 pour 702, iOS 27.2, 28/12/2026, avec la vidéo retirée depuis par #413).
  @MainActor
  private func confirmByMeasure(
    _ problems: [Problem], _ app: XCUIApplication, _ screen: String, texts: AccountTextScreen
  ) -> [String] {
    let growth: TextGrowth
    // Lancé en AX5, l'audit juge le rendu réel : un texte rogné localisé y reste bloquant.
    let measuresClipped = texts == .agentGuide && !app.launchArguments.contains(Self.ax5[1])
    // Libellé lu maintenant : la mesure relance l'app.
    let problems = problems.map { problem in
      guard measuresClipped, problem.audit == .textClipped, problem.text == nil else { return problem }
      var problem = problem
      problem.text = (try? problem.element?.snapshot())?.label
      return problem
    }
    let candidates = problems.filter { problem in
      problem.audit == .dynamicType || (problem.audit == .textClipped && (problem.type == nil || measuresClipped))
    }
    guard !candidates.isEmpty else { return problems.map(\.message) }
    let log = { (message: String) in NSLog("%@", "AUDIT-TEXTES[\(screen)] \(message)") }
    if let known = Self.textGrowth[texts] {
      growth = known
    } else {
      growth = measureTextGrowth(texts)
      // Un échec n'est pas gardé : un glissé perdu ne condamne pas les tests suivants.
      if growth.failures.isEmpty { Self.textGrowth[texts] = growth }
      // La mesure a relancé l'app : la suite du parcours retrouve la sienne.
      app.launch()
    }
    log("\(growth.count) texte(s) mesuré(s), lignes de \(Int(growth.row)) pt, \(growth.failures.count) échec(s)")
    log("hauteur/exigée et agrandissement : \(growth.heights.joined(separator: " ; "))")
    for failure in growth.failures { log("échec : \(failure)") }
    return problems.compactMap { problem in
      let isCandidate = candidates.contains { $0.message == problem.message }
      let isPushedOut = problem.type == nil || problem.text.map(growth.isPushedOut) ?? false
      guard isCandidate, isPushedOut, growth.failures.isEmpty else { return problem.message }
      log("levé par la mesure : \(problem.message)")
      return nil
    } + growth.failures
  }

  /// Compte et À propos : sur iOS 18, l'audit signale le contraste d'un long paragraphe immobile dont l'encre est à plus
  /// de 15:1 (run 50065413454). Le test mesure alors lui-même, aussitôt, la lettre la plus pâle du texte désigné. Le
  /// signalement n'est levé qu'à 4,5:1 au moins ; il reste bloquant s'il ne désigne pas un texte de la liste,
  /// entièrement visible, ou si la mesure n'est pas fiable.
  @MainActor
  private func confirmContrast(
    _ problems: [Problem], _ app: XCUIApplication, _ screen: String, list: String, state: Screen
  ) -> [Problem] {
    problems.compactMap { problem in
      guard problem.audit == .contrast else { return problem }
      var problem = problem
      let verdict: String
      do {
        let (label, contrast) = try measureContrast(
          of: problem.element, in: app, list: list, largestSize: state.launchedAtLargestSize,
          reported: (problem.type, problem.identifier, problem.frame))
        verdict = "« \(label) » : \(contrast.summary)"
        if contrast.ratio >= TextContrast.minimum {
          NSLog("%@", "AUDIT-CONTRASTE[\(screen)] levé par la mesure : \(verdict) — \(problem.message)")
          return nil
        }
      } catch {
        verdict = "non mesuré, \(error)"
      }
      NSLog("%@", "AUDIT-CONTRASTE[\(screen)] retenu : \(verdict) — \(problem.message)")
      problem.message += " — mesure : \(verdict)"
      return problem
    }
  }

  /// Une passe d'audit : problèmes bloquants, exceptions retenues, quota de lignes coupées restant, et temps écoulé
  /// avant le premier signalement, exception comprise. `locatesExceptions` : rend aussi les éléments des exceptions.
  @MainActor
  private static func auditPass(
    _ app: XCUIApplication, _ types: XCUIAccessibilityAuditType, screen: Screen, cutLineQuota: Int,
    veiledTextQuota: Int, locatesExceptions: Bool = false
  ) throws -> (
    problems: [Problem], exceptions: [String], excepted: [Problem], cutLineQuota: Int, veiledTextQuota: Int,
    firstIssue: TimeInterval?
  ) {
    var problems: [Problem] = []
    var excepted: [Problem] = []
    var exceptions: [String] = []
    var quota = cutLineQuota
    var veiled = veiledTextQuota
    var firstIssue: TimeInterval?
    let start = Date.now
    try app.performAccessibilityAudit(for: types) { issue in
      if firstIssue == nil { firstIssue = Date.now.timeIntervalSince(start) }
      // Exception : journal sans l'élément, pour ne pas le résoudre une fois de plus pendant l'audit.
      let summary = "\(issue.auditType): \(issue.compactDescription)"
      switch exception(for: issue, screen: screen) {
      case .known(let reason):
        exceptions.append("\(reason) — \(summary)")
        if locatesExceptions { excepted.append(Problem(issue, summary: summary)) }
        return true
      case .cutLine where quota > 0:
        quota -= 1
        let rule =
          screen.shoppingRecipeCutEdges > 0
          ? "2 septies ligne au bord de la feuille de recette"
          : issue.auditType == .elementDetection
            ? "2 octies ligne de la recette coupée par la barre de navigation" : "2 ter ligne coupée par le dock"
        exceptions.append("\(rule) — \(summary)")
        return true
      case .veiledText where veiled > 0:
        veiled -= 1
        let veil =
          screen.alertIsShown
          ? "2 quinquies texte voilé derrière une alerte"
          : screen.remainingSheetVeilsList
            ? "2 sexies texte voilé derrière une feuille à mi-hauteur"
            : "2 quater texte voilé derrière le panneau de l'article"
        exceptions.append("\(veil) — \(summary)")
        return true
      case .cutLine, .veiledText, nil:
        // Pas de `label` : le lire résoudrait l'élément pendant l'audit, ce qui le bloque.
        problems.append(Problem(issue, summary: summary))
        return true
      }
    }
    return (problems, exceptions, excepted, quota, veiled, firstIssue)
  }

  /// Audit complet d'un écran. Les problèmes sont réunis puis consignés après l'audit, pas depuis son gestionnaire :
  /// consigner un échec à l'intérieur du gestionnaire bloque l'audit (constaté sur Xcode 26/27, simulateurs
  /// iOS 26.5 et 27.0 : le test dépasse son délai).
  @MainActor
  private func audit(
    _ app: XCUIApplication, _ screen: String, modal: Bool = false,
    passes: [(name: String, types: XCUIAccessibilityAuditType)] = auditPasses, texts: AccountTextScreen? = nil,
    measuresPairing: Bool = false, file: StaticString = #filePath, line: UInt = #line
  ) {
    // Chauffe d'abord : son audit Dynamic Type remet la taille du texte en place, la pause qui suit laisse la mise en
    // page se stabiliser avant le relevé de l'écran.
    warmUpAudit(app)
    // Les feuilles s'animent à l'arrivée : l'audit lit les cadres pendant la transition sinon.
    Thread.sleep(forTimeInterval: 1)
    capture(app, "audit-\(screen)")
    let state = Screen(app, name: screen, modal: modal)
    // Avant et après les passes : l'audit change la taille du texte à chaud, puis la remet en place.
    let measuresRecipe = screen == "recette-liste-ingredient-ax5"
    let recipeBefore = measuresRecipe ? measureRecipeSheet(app) : nil
    var found: [Problem] = []
    var exceptions: [String] = []
    // Quota de l'écran, commun au contraste et au texte rogné, qui sont audités dans deux passes différentes.
    // 2 septies : un constat par bord qui traverse une cellule de la recette du mode courses.
    // 2 octies : un constat par ligne de la recette coupée par la barre de navigation.
    var cutLineQuota =
      state.linesCutByDock * Self.issuesPerCutLine + state.shoppingRecipeCutEdges
      + state.recipeLinesCutByNavigationBar
    // 2 quater : un constat (iOS 18 et 26). 2 sexies : un constat (iOS 27.2). 2 quinquies : sans quota, le nombre
    // varie d'une exécution à l'autre.
    var veiledTextQuota = state.alertIsShown ? Int.max : state.itemSheetIsShown || state.remainingSheetVeilsList ? 1 : 0
    for (pass, types) in passes {
      // Une passe qui dépasse son délai est relancée une fois, après une pause, et seulement sur ce code : tout
      // autre échec, ou un second dépassement, fait échouer le test. Les résultats d'un essai expiré sont jetés.
      for attempt in 1...2 {
        let start = Date.now
        // Durée de l'essai, à comparer aux 15 s du délai : la marge restante se lit dans les journaux de CI.
        let duration = { String(format: "%.1f s", Date.now.timeIntervalSince(start)) }
        do {
          let result = try Self.auditPass(
            app, types, screen: state, cutLineQuota: cutLineQuota, veiledTextQuota: veiledTextQuota)
          NSLog("AUDIT-DUREE[\(screen)] \(pass) : \(duration())")
          var reported = result.problems
          if types == .dynamicType, !reported.isEmpty {
            let first = result.firstIssue.map { String(format: ", premier signalement à %.1f s", $0) } ?? ""
            reported = Self.confirmDynamicType(reported, app, screen, state: state, delay: duration() + first)
          }
          if let texts { reported = confirmContrast(reported, app, screen, list: texts.list, state: state) }
          found += reported
          exceptions += result.exceptions
          cutLineQuota = result.cutLineQuota
          veiledTextQuota = result.veiledTextQuota
          break
        } catch let error as NSError where Self.isAuditTimeout(error) && attempt == 1 {
          NSLog("AUDIT[\(screen)] \(pass) : délai dépassé après \(duration()), nouvel essai")
          Thread.sleep(forTimeInterval: Self.retryPause)
        } catch {
          XCTFail("Audit d'accessibilité « \(screen) » (\(pass)) impossible après \(duration()) : \(error)")
          break
        }
      }
    }
    if measuresPairing { found = confirmPairing(confirmCloseButton(found, app, screen), app, screen) }
    if let recipeBefore {
      Thread.sleep(forTimeInterval: Self.confirmationPause)
      found = confirmRecipeSheet(found, screen, texts: [recipeBefore, measureRecipeSheet(app)])
    }
    if screen == "menus-ax5" { found = confirmMenusTitle(found, app, screen) }
    let problems = texts.map { confirmByMeasure(found, app, screen, texts: $0) } ?? found.map(\.message)
    // Journal : lisible dans la sortie de xcodebuild même si la consignation de l'échec est lente. Les exceptions
    // y figurent aussi, avec leur règle, pour qu'une exception trop large se voie à la relecture.
    for problem in problems { NSLog("AUDIT[\(screen)] \(problem)") }
    for exception in exceptions { NSLog("AUDIT-EXCEPTION[\(screen)] \(exception)") }
    guard !problems.isEmpty else { return }
    // Échec consigné sans pile d'appels : la symbolication de la pile bloque parfois XCTest en local (constaté
    // sur Xcode 26, le test dépasse alors son délai). L'emplacement suffit.
    let context = XCTSourceCodeContext(
      callStackAddresses: [], location: XCTSourceCodeLocation(filePath: String(describing: file), lineNumber: Int(line))
    )
    record(
      XCTIssue(
        type: .assertionFailure,
        compactDescription: "Audit d'accessibilité « \(screen) » :\n" + problems.joined(separator: "\n"),
        sourceCodeContext: context))
  }

  /// Écrans Listes (vide, puis remplie), Liste, À propos.
  @MainActor
  private func auditLists(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = launch(reset: true, launchArguments: arguments, dark: dark, settings: settings)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    audit(app, "listes-vide\(suffix)")

    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    // Alerte refermée avant l'audit : sinon il mesure ses textes, qui ne suivent pas Dynamic Type (constaté sur
    // iOS 18, run de 7636593 : saisie apparue après plus de 5 s, texte sans identifiant signalé).
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    audit(app, "liste-vide\(suffix)")
    for text in ["2 laits demi-écrémé", "tomates", "xyzzy"] {
      focus(entry)
      type(text + "\n", into: entry, app)
    }
    XCTAssertTrue(row(app, "laits demi-écrémé, 2", "non coché").waitForExistence(timeout: 15))
    row(app, "tomates", "non coché").tap()
    XCTAssertTrue(row(app, "tomates", "coché").waitForExistence(timeout: 15))
    audit(app, "liste-remplie\(suffix)")

    // Panneau de l'article (#110), ouvert par un appui long, puis refermé sans rien changer.
    let milk = row(app, "laits demi-écrémé, 2", "non coché")
    reveal(milk, in: app, betweenBars: true)
    milk.press(forDuration: 1.0)
    XCTAssertTrue(app.buttons["saveItem"].waitForExistence(timeout: 15))
    audit(app, "article\(suffix)", modal: true)
    app.buttons["cancelItem"].tap()
    XCTAssertTrue(app.buttons["saveItem"].waitForNonExistence(timeout: 15))

    app.navigationBars.buttons.firstMatch.tap()
    XCTAssertTrue(app.navigationBars["Mes listes"].waitForExistence(timeout: 15))
    audit(app, "listes\(suffix)")
  }

  @MainActor
  func testAuditLists() {
    auditLists(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditListsAX5() {
    auditLists(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditAbout() {
    let app = launch(reset: true)
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    openAbout(app)
    XCTAssertTrue(
      app.links["aboutOSMLink"].exists || app.buttons["aboutOSMLink"].exists
        || app.staticTexts["Données cartographiques"].exists)
    audit(app, "a-propos", texts: .aboutAnonymous)
  }

  @MainActor
  private func auditAccountTab(arguments: [String] = [], dark: Bool = false) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openTab("Compte", in: app)
    audit(app, "onglet-compte", texts: .account)
    openUserConnection(app)
    audit(app, "connexion-utilisateur", texts: .userConnection)
    openAbout(app)
    audit(app, "onglet-compte-a-propos", texts: .aboutEmail)
  }

  @MainActor
  func testAuditAccountTab() { auditAccountTab() }

  @MainActor
  func testAuditAccountTabDark() { auditAccountTab(dark: true) }

  @MainActor
  func testAuditAccountTabAX5() { auditAccountTab(arguments: Self.ax5) }

  /// Choix du magasin, mode courses, feuille « articles restants » et résumé.
  @MainActor
  private func auditShopping(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = enterShopping(
      confidenceQ: nil, items: ["2 laits", "tomates", "yaourts bio", "xyzzy"], launchArguments: arguments, dark: dark,
      settings: settings
    ) { app in
      self.audit(app, "choix-magasin\(suffix)", modal: true)
    }
    XCTAssertTrue(app.staticTexts["Vous tracez le premier trajet ici"].waitForExistence(timeout: 15))
    if settings == Self.reduceTransparency { checkOpaqueDock(app) }
    audit(app, "mode-courses\(suffix)", modal: true)

    let tomatoes = row(app, "tomates", "non coché", in: "shoppingList")
    reveal(tomatoes, in: app, betweenBars: true)
    tap(tomatoes, until: app.buttons["undo"])
    // Une coche, une seule : un second appui reçu (le premier arrivé en retard) aurait décoché les tomates et retiré
    // la bannière. Elle reste à l'écran, contrairement au panier, sous le dock en AX5.
    XCTAssertEqual(app.staticTexts.matching(identifier: "undoMessage").firstMatch.label, "tomates coché")
    audit(app, "mode-courses-annuler\(suffix)", modal: true)

    reveal(app.buttons["finish"], in: app)
    app.buttons["finish"].tap()
    XCTAssertTrue(app.buttons["keepRemaining"].waitForExistence(timeout: 15))
    audit(app, "articles-restants\(suffix)", modal: true)
    app.buttons["keepRemaining"].tap()
    XCTAssertTrue(app.buttons["closeSummary"].waitForExistence(timeout: 15))
    audit(app, "resume\(suffix)", modal: true)
  }

  /// Transparence réduite : le dock est l'aplat `paperEdge`, pas le verre ni le matériau. Sans cette mesure, un réglage
  /// simulé perdu en route laisserait passer un audit qui ne vérifie rien (#346).
  @MainActor
  private func checkOpaqueDock(_ app: XCUIApplication) {
    let finish = app.buttons["finish"].frame
    guard let pixels = Pixels(app.screenshot().image, points: app.windows.firstMatch.frame.size) else {
      return XCTFail("capture illisible")
    }
    // Marge du dock, sous « Terminer ». Matériau d'iOS 18 au même endroit : F7F4F1 ; aplat : F8E6CF (run 51667705348).
    let color = pixels[CGPoint(x: finish.midX, y: finish.maxY + 3)]
    XCTAssertLessThan(color.distance(to: Pixels.Color(hex: 0xF8E6CF)), 6, "dock translucide : \(color)")
  }

  @MainActor
  func testAuditShopping() {
    auditShopping(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditShoppingAX5() {
    auditShopping(arguments: Self.ax5, suffix: "-ax5")
  }

  /// Dictée (#166, lot 3) : panneau d'écoute, puis relecture, sur l'écran Liste. Faux moteur, écoute arrêtée par
  /// « Terminé » seulement. Pas de micro avant iOS 26 (D4).
  @MainActor
  private func auditDictation(arguments: [String], suffix: String, dark: Bool = false) throws {
    try XCTSkipUnless(
      ProcessInfo.processInfo.operatingSystemVersion.majorVersion >= 26, "pas de micro avant iOS 26")
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: [
        "PARCOURSES_TEST_DICTATION": "Du lait, trois yaourts nature et un kilo de pommes",
        "PARCOURSES_TEST_DICTATION_SILENCE": "600",
      ])
    XCTAssertTrue(app.staticTexts["Aucune liste"].waitForExistence(timeout: 15))
    app.buttons["Nouvelle liste"].tap()
    let name = app.alerts.textFields.firstMatch
    XCTAssertTrue(name.waitForExistence(timeout: 15))
    type("Semaine", into: name, app)
    let entry = app.textFields["quickEntry"]
    tap(app.alerts.buttons["Créer"], until: entry)
    XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: 15))
    focus(entry)
    type("tomates\n", into: entry, app)
    XCTAssertTrue(row(app, "tomates", "non coché").waitForExistence(timeout: 15))
    let microphone = app.buttons["dictate"]
    XCTAssertTrue(microphone.waitForExistence(timeout: 15))
    microphone.tap()
    let transcript = app.descendants(matching: .any)["dictationTranscript"]
    XCTAssertTrue(transcript.waitForExistence(timeout: 15))
    // Phrase entière à l'écran : l'audit ne mesure pas un texte qui change.
    let whole = NSPredicate(format: "label CONTAINS[c] %@", "pommes")
    XCTAssertTrue(app.descendants(matching: .any).matching(whole).firstMatch.waitForExistence(timeout: 15))
    audit(app, "dictee-ecoute\(suffix)", modal: true)
    app.buttons["dictationDone"].tap()
    XCTAssertTrue(app.buttons["dictationAdd"].waitForExistence(timeout: 15))
    // À la taille par défaut, sans le texte rogné, comme la fin de recette (règle 2) : la taille changée à chaud par
    // l'audit n'atteint pas la feuille, qui mesure alors « rogné » le libellé « yaourts nature » (« Text clipped »,
    // localisé, iOS 27.2 en local, en `List` comme en `ScrollView`, avec ou sans bouton, icône ou glisser). Rendu
    // réel en AX5 : le libellé passe sur deux lignes, la quantité sur la dernière ; `testAuditDictationAX5`, lancé à
    // la plus grande taille, audite le rognage.
    let passes =
      arguments == Self.ax5
      ? Self.auditPasses
      : Self.auditPasses.map { (name: $0.name, types: $0.types.subtracting(.textClipped)) }.filter { !$0.types.isEmpty }
    audit(app, "dictee-relecture\(suffix)", modal: true, passes: passes)
    app.buttons["cancelDictation"].tap()
    XCTAssertTrue(app.buttons["dictationAdd"].waitForNonExistence(timeout: 15))
  }

  @MainActor
  func testAuditDictation() throws {
    try auditDictation(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditDictationAX5() throws {
    try auditDictation(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditDictationDark() throws {
    try auditDictation(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Partage (#87, lot 87.4), sur le serveur en mémoire `UITestSharingGateway` : carte d'invitation de Mes listes,
  /// liste partagée (pastilles, marques d'auteur) et feuille « Partager la liste ».
  @MainActor
  private func auditSharing(arguments: [String], suffix: String, dark: Bool = false) {
    let invited = launch(
      reset: true, launchArguments: arguments, dark: dark, settings: ["PARCOURSES_TEST_SHARING": "invitation"])
    XCTAssertTrue(invited.descendants(matching: .any)["invitationCard"].waitForExistence(timeout: 15))
    audit(invited, "invitation\(suffix)")
    invited.terminate()

    let app = launch(
      reset: true, launchArguments: arguments, dark: dark, settings: ["PARCOURSES_TEST_SHARING": "owner"])
    openDirectoryList("Courses de la semaine", in: app)
    let members = app.buttons["listMembers"]
    XCTAssertTrue(members.waitForExistence(timeout: 15))
    // Même état que « liste-remplie » : saisie active, clavier ouvert. Clavier fermé, iOS 18 ne situe pas les éléments
    // système de l'écran (bouton retour, chariot, champ de saisie) et leurs problèmes connus ne trouvent pas leur
    // exception (3 bis, 9) ; constaté en CI sur iOS 18.6, run de dfffef2.
    let entry = app.textFields["quickEntry"]
    XCTAssertTrue(entry.waitForExistence(timeout: 15))
    entry.tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 15))
    audit(app, "liste-partagee\(suffix)")
    members.tap()
    XCTAssertTrue(app.textFields["shareEmailField"].waitForExistence(timeout: 15))
    XCTAssertTrue(app.buttons["member-Léa"].waitForExistence(timeout: 15))
    audit(app, "partager\(suffix)", modal: true)
  }

  @MainActor
  func testAuditSharing() {
    auditSharing(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditSharingAX5() {
    auditSharing(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditSharingDark() {
    auditSharing(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Onglet Compte d'un compte e-mail (#108, « invitation » : Léa).
  @MainActor
  private func auditAccount(arguments: [String], suffix: String, dark: Bool = false) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark, settings: ["PARCOURSES_TEST_SHARING": "invitation"])
    XCTAssertTrue(app.descendants(matching: .any)["invitationCard"].waitForExistence(timeout: 15))
    openAccount(app)
    XCTAssertTrue(app.buttons["userConnection"].waitForExistence(timeout: 15))
    audit(app, "onglet-compte\(suffix)", texts: .account)
  }

  @MainActor
  func testAuditAccount() {
    auditAccount(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditAccountAX5() {
    auditAccount(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditAccountDark() {
    auditAccount(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Compte suspendu, puis Connexion utilisateur et Connexion agents sans compte (#336).
  @MainActor
  private func auditAccountProblems(arguments: [String], suffix: String, dark: Bool = false) {
    let suspended = launch(
      reset: true, launchArguments: arguments, dark: dark, settings: Self.suspendedAccount)
    openAccount(suspended)
    XCTAssertTrue(suspended.descendants(matching: .any)["accountSuspended"].waitForExistence(timeout: 15))
    audit(suspended, "compte-suspendu\(suffix)", texts: .accountSuspended)
    suspended.terminate()

    let anonymous = launch(
      reset: true, launchArguments: arguments, dark: dark, settings: ["PARCOURSES_TEST_SHARING": "anonymous"])
    openUserConnection(anonymous)
    XCTAssertTrue(anonymous.textFields["accountEmailField"].waitForExistence(timeout: 15))
    audit(anonymous, "connexion-utilisateur-sans-compte\(suffix)")
    openAgents(anonymous)
    audit(anonymous, "connexion-agents-sans-compte\(suffix)", texts: .agentsAnonymous)
  }

  @MainActor
  func testAuditAccountProblems() { auditAccountProblems(arguments: [], suffix: "") }

  @MainActor
  func testAuditAccountProblemsDark() { auditAccountProblems(arguments: [], suffix: "-sombre", dark: true) }

  @MainActor
  func testAuditAccountProblemsAX5() { auditAccountProblems(arguments: Self.ax5, suffix: "-ax5") }

  /// Recette ouverte depuis l'écran Menus, en cuisine (#184) : cases, étape en cours, carte de fin. Feuille modale.
  @MainActor
  private func auditRecipe(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"].merging(settings) { $1 })
    // Accueil « Marché » (#202) avec ses menus : en-tête, « Aujourd'hui », semaine.
    XCTAssertTrue(app.descendants(matching: .any)["tonightDish"].waitForExistence(timeout: 15))
    audit(app, "accueil\(suffix)")
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    let first = app.switches["recipe.ingredient.0"]
    XCTAssertTrue(app.buttons["recipe.stepDone"].waitForExistence(timeout: 15))
    // En AX5, l'en-tête remplit l'écran : la liste ne crée la première ligne qu'en défilant.
    if !first.waitForExistence(timeout: 5) { app.swipeUp(velocity: .slow) }
    XCTAssertTrue(first.waitForExistence(timeout: 15))
    first.tap()
    let current = app.switches["recipe.step.1"]
    tapStep(app.switches["recipe.step.0"], in: app)
    // Retour en haut de la feuille : sur iOS 18, une liste défilée laisse son contenu sous la barre de navigation
    // translucide, et l'audit y mesure des pixels mélangés (« Fermer » et en-tête de section en « Contrast failed », AX5,
    // run 48417395874). Audit complet ici.
    let sheet = app.descendants(matching: .any)["recipeDetail"]
    // Cherché dans la feuille seule : l'écran Menus dessous affiche aussi « 2 parts » (carte du repas), et la requête
    // ambiguë n'était jamais « hittable » quand les animations sont coupées (#201) ; les gestes fermaient la feuille.
    // Puce « 2 parts » (un seul élément) : son cadre, pas `isHittable`, que XCUI ne sait pas calculer pour elle en AX5
    // (« Failed to determine hittability »).
    let top = sheet.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "2 parts")).firstMatch
    // Tout en haut : à mi-chemin, un texte à cheval sur la barre est mesuré sur des pixels mélangés.
    returnToTop(of: sheet, under: app.navigationBars["Spaghetti bolognaise"], showing: top)
    // Un geste de trop vers le bas ferme la feuille : l'audit passerait alors sur l'écran Menus.
    XCTAssertTrue(sheet.exists, "feuille de recette fermée avant l'audit")
    audit(app, "recette\(suffix)", modal: true)
    // En AX5, l'étape en cours est hors écran en haut de la feuille : second audit, limité au rognage et au Dynamic
    // Type, sur cette étape (numéro et « En cours » ; avant #202, « Étape 2 » et « En cours » rognés sur iOS 18). Le
    // contraste, faussé sous la barre translucide quand la liste est défilée, n'y est pas mesuré.
    revealStep(current, in: app)
    XCTAssertTrue(current.label.contains("en cours"), "étape auditée pas en cours : \(current.label)")
    audit(
      app, "recette-etape-en-cours\(suffix)", modal: true,
      passes: Self.auditPasses.filter { !$0.types.intersection([.dynamicType, .textClipped]).isEmpty })
    // Étape vraiment touchable : l'appui la coche. Après l'audit, qui la veut en cours.
    tapStep(current, in: app)
  }

  /// Partie de l'étape entre la barre de navigation et les boutons « Précédente » / « Étape faite », qui reçoivent les
  /// touches ; `nil` sous 44 pt de haut. Le cadre, pas `isHittable` : sur iOS 18.6, XCUI n'a pas su le calculer pour
  /// une étape pourtant entière à l'écran (run 49636399958, tentative 2 : « Failed to determine hittability »).
  @MainActor
  private func visiblePart(of step: XCUIElement, in app: XCUIApplication) -> CGRect? {
    guard step.exists else { return nil }
    let buttons = [app.buttons["recipe.previousStep"], app.buttons["recipe.stepDone"]].filter(\.exists)
    let top = app.navigationBars["Spaghetti bolognaise"].frame.maxY
    let bottom = buttons.map(\.frame.minY).min() ?? app.frame.maxY
    let part = step.frame.intersection(CGRect(x: 0, y: top, width: app.frame.width, height: max(0, bottom - top)))
    return part.isNull || part.height < 44 ? nil : part
  }

  @MainActor
  @discardableResult
  private func revealStep(_ step: XCUIElement, in app: XCUIApplication, line: UInt = #line) -> CGRect? {
    for swipe in 0..<8 {
      _ = step.waitForExistence(timeout: swipe == 0 ? 5 : 2)
      if let part = visiblePart(of: step, in: app) { return part }
      app.swipeUp()
    }
    XCTFail("étape introuvable entre les barres après défilement", line: line)
    return nil
  }

  /// Appuie au milieu de la partie visible de l'étape et vérifie qu'elle est cochée. Sur iOS 18, l'étape 1 restait sous
  /// « Étape faite » à la taille par défaut : l'appui ne la cochait pas, et l'audit ne voyait pas la bonne étape.
  @MainActor
  private func tapStep(_ step: XCUIElement, in app: XCUIApplication, line: UInt = #line) {
    guard let part = revealStep(step, in: app, line: line) else { return }
    app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: part.midX, dy: part.midY)).tap()
    let checked = expectation(for: NSPredicate(format: "value == %@", "cochée"), evaluatedWith: step)
    XCTAssertEqual(XCTWaiter().wait(for: [checked], timeout: 5), .completed, "étape non cochée par l'appui", line: line)
  }

  /// Titre d'une barre de navigation, à la taille par défaut (17 pt, demi-gras) : son cadre a la place de tout le texte.
  private static func isWholeBarTitle(_ label: String, width: CGFloat) -> Bool {
    let font = UIFont.systemFont(ofSize: 17, weight: .semibold)
    return !label.isEmpty && width >= (label as NSString).size(withAttributes: [.font: font]).width - 0.5
  }

  /// Titre de la recette en texte agrandi (#329) : celui de l'app, avec la place de tout le nom. Il est réduit jusqu'à
  /// 0,7 fois 23 pt avant d'être coupé ; le titre du système, lui, était coupé.
  @MainActor
  private func checkBarTitleIsWhole(_ app: XCUIApplication) {
    let title = app.staticTexts["recipeBarTitle"]
    XCTAssertTrue(title.waitForExistence(timeout: 15))
    XCTAssertEqual(title.label, "Spaghetti bolognaise")
    let frame = title.frame
    let font = UIFont.systemFont(ofSize: 23 * 0.7, weight: .semibold)
    let needed = (title.label as NSString).size(withAttributes: [.font: font]).width
    XCTAssertTrue(frame.height > 30 || frame.width >= needed, "titre rogné : \(frame), \(needed) pt sur une ligne")
  }

  /// Fin de recette « Marché » (#202, lot 3) : illustration, bilan, plat suivant, « Retour au menu », « Recommencer ».
  /// Feuille modale.
  @MainActor
  private func auditRecipeDone(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"].merging(settings) { $1 })
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    let done = app.buttons["recipe.stepDone"]
    XCTAssertTrue(done.waitForExistence(timeout: 15))
    if arguments == Self.ax5 { checkBarTitleIsWhole(app) }
    for _ in 0..<3 { done.tap() }
    let finished = app.descendants(matching: .any)["recipe.finished"]
    reveal(finished, in: app)
    XCTAssertTrue(finished.exists, "fin de recette absente")
    // Liste défilée jusqu'à la fin de recette : toutes les catégories sauf le contraste. Le
    // contraste y mesure les en-têtes de section passés sous la barre de navigation opaque (« Étapes », « 3 sur 3 »,
    // run 48983678678, iOS 18.6 et 27.2). Les couleurs de la fin de recette (`ink`, `accent` et `inkMuted` sur
    // `canvas`, `onHerbContainer` sur `herbContainer`, boutons `onAccent` sur `accent` et `onAccentContainer` sur
    // `accentContainer`, plat suivant sur `card`) sont calculées par `KitchenContrastTests`, en clair, en sombre et
    // en Contraste augmenté.
    //
    // À la taille par défaut, sans le texte rogné non plus : la taille changée à chaud par l'audit n'atteint pas la
    // feuille (« Dynamic Type font sizes are unsupported » sur chacun des textes de la fin de recette et du plat
    // suivant, règles 2 et 3), et l'audit les mesure alors « rognés » (« Text clipped », localisés sur iOS 27.2,
    // runs 48983678678 et 49009128081, et en local). Le rognage de cet écran est audité au rendu réel par
    // `testAuditRecipeDoneAX5`, lancé à la plus grande taille, comme le prévoit la règle 2.
    let removed: XCUIAccessibilityAuditType = arguments == Self.ax5 ? .contrast : [.contrast, .textClipped]
    let passes = Self.auditPasses.map { (name: $0.name, types: $0.types.subtracting(removed)) }
      .filter { !$0.types.isEmpty }
    audit(app, "recette-terminee\(suffix)", modal: true, passes: passes)
    // Boutons sous la fin de recette, plus bas que l'écran en grand texte : second audit.
    let reset = app.buttons["recipe.finished.reset"]
    reveal(reset, in: app)
    XCTAssertTrue(reset.isHittable, "« Recommencer » hors écran")
    audit(app, "recette-terminee-boutons\(suffix)", modal: true, passes: passes)
  }

  @MainActor
  func testAuditRecipeDone() {
    auditRecipeDone(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditRecipeDoneAX5() {
    auditRecipeDone(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditRecipeDoneDark() {
    auditRecipeDone(arguments: [], suffix: "-sombre", dark: true)
  }

  @MainActor
  func testAuditRecipeDoneIncreasedContrast() {
    auditRecipeDone(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  @MainActor
  func testAuditRecipeDoneIncreasedContrastDark() {
    auditRecipeDone(arguments: [], suffix: "-contraste-sombre", dark: true, settings: Self.increaseContrast)
  }

  /// Titre entier aussi juste sous les tailles d'accessibilité, où la barre grossit déjà (#329).
  @MainActor
  func testRecipeTitleIsWholeInLargeText() {
    let app = launch(
      reset: true, launchArguments: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryXXXL"],
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"])
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    checkBarTitleIsWhole(app)
    capture(app, "recette-titre-xxxl")
  }

  /// « Recommencer » et sa note en entier à la plus grande taille (#328), sur chaque iOS : l'audit à chaud les signale
  /// rognés à tort (règle 11). Un texte coupé, limité à une ligne ou à taille fixe tient moins de place qu'il n'en faut.
  @MainActor
  func testRecipeResetIsWholeAtLargestSize() {
    let app = launch(
      reset: true, launchArguments: Self.ax5,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"])
    openTab("Menus", in: app)
    let meal = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
    reveal(meal, in: app, betweenBars: true)
    meal.tap()
    XCTAssertTrue(app.buttons["recipe.stepDone"].waitForExistence(timeout: 15))
    let list = app.collectionViews["recipeDetail"]
    let check = { (element: XCUIElement, style: UIFont.TextStyle, bold: Bool, padding: CGFloat) in
      for _ in 0..<12 where !element.exists { list.swipeUp(velocity: .slow) }
      guard element.exists else { return XCTFail("texte absent de la fin de liste") }
      list.swipeUp(velocity: .slow)
      self.capture(app, "recette-recommencer-ax5-\(element.identifier)")
      let frame = element.frame
      let needed = TextGrowth.height(element.label, style, bold: bold, width: frame.width - 2 * padding)
      print("RECOMMENCER[\(element.identifier)] \(frame), \(needed) pt au moins")
      XCTAssertGreaterThanOrEqual(frame.height, needed * 0.9, "« \(element.label) » rogné en AX5")
    }
    // Marge du bouton : `Space.l` de chaque côté (`KitchenButtonStyle`).
    check(app.buttons["recipe.reset"], .body, true, 24)
    check(app.staticTexts["recipe.resetNote"], .footnote, false, 0)
  }

  @MainActor
  func testAuditRecipeIncreasedContrast() {
    auditRecipe(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  @MainActor
  func testAuditRecipeIncreasedContrastDark() {
    auditRecipe(arguments: [], suffix: "-contraste-sombre", dark: true, settings: Self.increaseContrast)
  }

  @MainActor
  func testAuditRecipe() {
    auditRecipe(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditRecipeAX5() {
    auditRecipe(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditRecipeDark() {
    auditRecipe(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Recette ouverte depuis le mode courses (#181) : feuille à mi-hauteur sur le ticket (grande en AX5), carte « Pour
  /// cette recette », « Aussi dans », puis l'ingrédient consulté, feuille agrandie.
  @MainActor
  private func auditRecipeFromList(arguments: [String], suffix: String, dark: Bool = false) {
    let app = enterShoppingWithRecipes(recipes: "served", arguments: arguments, dark: dark)
    let tomatoes = row(app, "Tomates, 6", "non coché", in: "shoppingList")
    reveal(tomatoes, in: app, betweenBars: true)
    let ratatouille = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Recette « Ratatouille »"))
      .firstMatch
    for _ in 0..<3 where !ratatouille.exists {
      tomatoes.press(forDuration: 1.2)
      if ratatouille.waitForExistence(timeout: 5) { break }
      app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.06)).tap()
    }
    XCTAssertTrue(ratatouille.exists, "menu de recette absent")
    ratatouille.tap()
    // Requêtes depuis la feuille : animations coupées (#201), l'écran recouvert reste dans la hiérarchie.
    let sheet = app.descendants(matching: .any)["recipeDetail"]
    XCTAssertTrue(sheet.descendants(matching: .any)["recipeUse"].waitForExistence(timeout: 15))
    audit(app, "recette-liste\(suffix)", modal: true)
    // Ingrédient consulté, feuille agrandie : rognage et Dynamic Type (le contraste sous la barre translucide d'une
    // liste défilée est faussé, comme pour la recette en cuisine).
    let highlighted = sheet.descendants(matching: .any)["recipe.highlighted.1"]
    for _ in 0..<6 where !(highlighted.exists && highlighted.isHittable) { sheet.swipeUp(velocity: .slow) }
    // Position fixe avant l'audit : le haut de l'ingrédient consulté juste sous la barre de navigation, par un glissé
    // tenu (sans élan). Laissée aux glissés, une ligne chevauchait parfois le bas de la barre, en plus de celle coupée
    // par le bas de l'écran : deux textes rognés non localisés, quand la règle 2 septies n'en admet qu'un (iOS 18.6,
    // runs 48960987360 et 48983678678, ligne « … le reste : Salade niçoise » coupée en haut sur la capture).
    let bar = app.navigationBars.firstMatch
    if bar.exists, highlighted.exists {
      let offset = highlighted.frame.minY - bar.frame.maxY
      if offset > 4 {
        let start = sheet.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.95))
        start.press(
          forDuration: 0.1, thenDragTo: start.withOffset(CGVector(dx: 0, dy: -offset)), withVelocity: .slow,
          thenHoldForDuration: 0.5)
      }
    }
    XCTAssertTrue(highlighted.isHittable, "ingrédient consulté hors écran")
    audit(
      app, "recette-liste-ingredient\(suffix)", modal: true,
      passes: Self.auditPasses.filter { !$0.types.intersection([.dynamicType, .textClipped]).isEmpty })
  }

  @MainActor
  func testAuditRecipeFromList() {
    auditRecipeFromList(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditRecipeFromListAX5() {
    auditRecipeFromList(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditRecipeFromListDark() {
    auditRecipeFromList(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Recette du mode courses en AX5, à l'ingrédient consulté : iOS 18.6 signale des textes rognés sans les situer, et leur
  /// nombre varie sur un même écran : un, deux, puis trois (runs 51687565416, 51750323674 et 51800145095, captures
  /// identiques pour les deux derniers), quand la règle 2 septies en admet un par bord. Le quota reste le même. Au-delà,
  /// un signalement n'est levé que sur iOS 18, s'il ne désigne aucun élément, et si `RecipeSheetTexts` ne trouve aucun
  /// texte visible à l'étroit, barre comprise, avant et après l'audit. La mesure est journalisée à chaque audit ; un
  /// échec ne bloque que s'il y a un signalement au-delà du quota.
  @MainActor
  private func confirmRecipeSheet(_ problems: [Problem], _ screen: String, texts: [RecipeSheetTexts]) -> [Problem] {
    let log = { (message: String) in NSLog("%@", "AUDIT-TEXTES[\(screen)] \(message)") }
    for (moment, measure) in zip(["avant", "après"], texts) {
      let sizes = measure.sizes.joined(separator: " ; ")
      log("\(moment) l'audit, \(measure.failures.count) échec(s), place/exigée : \(sizes)")
      for failure in measure.failures { log("échec \(moment) l'audit : \(failure)") }
    }
    let failures = texts.flatMap(\.failures)
    guard ProcessInfo.processInfo.operatingSystemVersion.majorVersion == 18 else { return problems }
    return problems.compactMap { problem in
      guard problem.audit == .textClipped, problem.type == nil else { return problem }
      guard !failures.isEmpty else {
        log("levé par la mesure : \(problem.message)")
        return nil
      }
      var problem = problem
      problem.message += " — mesure : \(failures.joined(separator: " ; "))"
      return problem
    }
  }

  /// Menus en AX5 : le nom du calendrier, « Menus du foyer », a été signalé « rogné » sur iOS 18 (run 51453375666), alors
  /// que la capture le montre entier, sur deux lignes, et que le même écran passait avant. Le signalement de ce seul
  /// titre n'est levé que si son cadre, entier entre la barre de navigation et le bas de l'écran, a la hauteur de tout
  /// son texte.
  @MainActor
  private func confirmMenusTitle(_ problems: [Problem], _ app: XCUIApplication, _ screen: String) -> [Problem] {
    let title = "Menus du foyer"
    return problems.compactMap { problem in
      guard problem.audit == .textClipped, problem.type == .staticText, let element = problem.element, element.exists,
        element.label == title
      else { return problem }
      let frame = problem.frame
      let needed = TextGrowth.height(title, .headline, width: frame.width)
      let isWhole =
        frame.height >= needed * 0.9 && frame.minY >= app.navigationBars.firstMatch.frame.maxY
        && frame.maxY <= app.windows.firstMatch.frame.maxY
      let measure = "« \(title) » \(frame), \(Int(needed)) pt au moins"
      NSLog("%@", "AUDIT-TEXTES[\(screen)] \(isWhole ? "levé par la mesure" : "retenu") : \(measure)")
      guard !isWhole else { return nil }
      var problem = problem
      problem.message += " — mesure : \(measure)"
      return problem
    }
  }

  /// Écran Menus « Marché » (#202, lot 3) : semaine (cartes de plat, soirée libre), puis vue du jour d'aujourd'hui.
  /// Onglet Menus (#212).
  @MainActor
  private func auditMenus(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: settings.merging(["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"]) { _, new in
        new
      })
    openTab("Menus", in: app)
    let week = app.descendants(matching: .any)["menusWeek"]
    XCTAssertTrue(week.waitForExistence(timeout: 15))
    XCTAssertTrue(
      week.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Spaghetti bolognaise")).firstMatch
        .waitForExistence(timeout: 15))
    audit(app, "menus\(suffix)")
    let today = week.descendants(matching: .any).matching(
      NSPredicate(format: "identifier BEGINSWITH 'menusDay.' AND label CONTAINS %@", "aujourd'hui")
    ).firstMatch
    // Entre les barres : en AX5, un jour « hittable » sous la carte des courses en bas de la feuille recevait l'appui
    // sur la carte, et la vue du jour ne s'ouvrait pas (runs 49009834532, iOS 18.6 et 27.2).
    reveal(today, in: app, betweenBars: true)
    today.tap()
    XCTAssertTrue(app.descendants(matching: .any)["menuDayHeader"].waitForExistence(timeout: 15))
    audit(app, "menus-jour\(suffix)")
  }

  @MainActor
  func testAuditMenus() {
    auditMenus(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditMenusAX5() {
    auditMenus(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditMenusDark() {
    auditMenus(arguments: [], suffix: "-sombre", dark: true)
  }

  @MainActor
  func testAuditMenusIncreasedContrast() {
    auditMenus(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  @MainActor
  func testAuditMenusIncreasedContrastDark() {
    auditMenus(arguments: [], suffix: "-contraste-sombre", dark: true, settings: Self.increaseContrast)
  }

  /// Dégage la ligne passée à moitié sous la barre de navigation : l'audit n'en mesure que la partie visible (« Changer
  /// de compte » en « Contrast failed », AX5, iOS 18, #328). La ligne descend sous la barre et reste auditée.
  @MainActor
  private func clearNavigationBar(in app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
    let list = app.collectionViews["pairingForm"]
    XCTAssertTrue(list.exists, file: file, line: line)
    let bar = app.navigationBars.firstMatch.frame.maxY
    let texts = NSPredicate(format: "elementType IN %@", [XCUIElement.ElementType.staticText, .button].map(\.rawValue))
    let hidden = { () -> CGFloat? in
      list.descendants(matching: .any).matching(texts).allElementsBoundByIndex.map(\.frame)
        // 3 pt au plus d'un côté ou de l'autre du bord : l'interligne, au plus le bout d'un accent ou d'un jambage.
        .filter { $0.minY < bar - 3 && $0.maxY > bar + 3 }.map { bar - $0.minY }.max()
    }
    for _ in 0..<3 {
      guard let height = hidden() else { return }
      // 11 pt de plus : le début du glissé ne fait pas défiler la liste (environ 10,3 pt sur iOS 27.2, 12,3 sur iOS 18).
      // Pas davantage : les lignes se touchent, un glissé trop long couperait la suivante.
      let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
      let to = from.withOffset(CGVector(dx: 0, dy: height + 11))
      from.press(forDuration: 0, thenDragTo: to, withVelocity: .slow, thenHoldForDuration: 0.3)
    }
    XCTAssertNil(hidden(), "ligne encore coupée par la barre de navigation", file: file, line: line)
  }

  /// Approbation d'une connexion d'agent (#158, lot 2) et l'annonce de la lecture des favoris (#320).
  @MainActor
  private func auditPairing(arguments: [String], suffix: String, dark: Bool = false) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token"])
    openAgents(app)
    audit(app, "connexion-agents\(suffix)", texts: .agents)
    // La mesure des textes relance l'app.
    if !app.collectionViews["agentsContent"].exists { openAgents(app) }
    // En AX5, la ligne n'existe qu'une fois la liste défilée : `reveal` la cherche en glissant.
    let entry = app.buttons["agentsApprove"]
    reveal(entry, in: app)
    entry.tap()
    let field = app.textFields["pairingCodeField"]
    XCTAssertTrue(field.waitForExistence(timeout: 15))
    field.tap()
    field.typeText("7k3m-9qxz")
    app.buttons["pairingCodeSubmit"].tap()
    XCTAssertTrue(app.staticTexts["pairingClient"].waitForExistence(timeout: 15))
    // Case cochée d'abord : « Autoriser » est audité actif. Désactivé, le système le grise, et l'audit d'iOS 18 le
    // signale, en AX5 aussi (run 51366402976).
    let confirm = app.switches["pairingConfirm"]
    reveal(confirm, in: app)
    switchOn(confirm)
    let approve = app.buttons["pairingApprove"]
    reveal(approve, in: app)
    XCTAssertTrue(approve.isEnabled)
    // Retour en haut du formulaire : une ligne passée derrière la barre translucide, floutée, y serait mesurée
    // (« Code », « Contrast failed » en sombre, iOS 27.2, en local). En AX5, les lignes au-dessus de la note restent
    // ainsi auditées : le texte rogné n'est contrôlé qu'à cette taille. À la taille par défaut, « Autoriser » reste à
    // l'écran sur l'iPhone de la CI iOS 18 (896 pt de haut) ; sur un écran moins haut, il est plus bas.
    let form = app.collectionViews["pairingForm"]
    let first = app.staticTexts["pairingClient"]
    let bar = app.navigationBars["Approuver une connexion"]
    let isAtTop = { first.exists && first.frame.minY >= bar.frame.maxY }
    let scrollToTop = {
      for _ in 0..<12 where form.exists && !isAtTop() { form.swipeDown(velocity: .slow) }
      // Un geste de trop fermerait la feuille : l'audit passerait alors sur l'écran Menus.
      XCTAssertTrue(form.exists && isAtTop(), "haut du formulaire")
    }
    scrollToTop()
    // Lignes que la suite fait passer sous la barre (6 quater). En AX5, elles restent dans l'audit final.
    if arguments != Self.ax5 {
      audit(app, "agents-approbation-haut\(suffix)", modal: true)
      // L'audit change la taille du texte à chaud, ce qui peut déplacer la liste ; `reveal` ne sait que descendre.
      scrollToTop()
    }
    let note = app.staticTexts["agentsFavoritesNote"]
    reveal(note, in: app)
    if arguments == Self.ax5 {
      // Mesurée directement, avant de dégager la barre du haut : en AX5, la ligne à dégager est si haute que la note
      // sort ensuite de l'écran, et l'audit ne la voit plus.
      let (label, frame) = (note.label, note.frame)
      let needed = TextGrowth.height(label, .footnote, width: frame.width - Self.pairingMargins)
      print("NOTE FAVORIS \(frame), \(needed) pt au moins")
      XCTAssertGreaterThanOrEqual(frame.height, needed * 0.9, "« \(label) » rogné en AX5")
    } else {
      // Entiers à l'écran : l'audit écarte sans bruit ce que le bas de l'écran coupe (règle 7).
      let bottom = app.windows.firstMatch.frame.maxY
      XCTAssertTrue(
        note.isHittable && note.frame.maxY <= bottom, "annonce des favoris hors de l'écran audité")
      if ProcessInfo.processInfo.operatingSystemVersion.majorVersion == 18, bottom >= 896 {
        XCTAssertTrue(approve.exists && approve.frame.maxY <= bottom, "« Autoriser » hors de l'écran audité")
      }
    }
    clearNavigationBar(in: app)
    XCTAssertTrue(form.exists && bar.exists, "formulaire d'approbation fermé avant l'audit")
    audit(app, "agents-approbation\(suffix)", modal: true, measuresPairing: arguments == Self.ax5)
  }

  /// Marges de côté d'une ligne du formulaire, 20 pt chacune. Sans elles, la note des favoris a le nombre de lignes
  /// affiché : 6 sur iPhone 17, 5 sur les écrans plus larges.
  private static let pairingMargins: CGFloat = 40

  /// Textes de l'approbation et leur style, pour la mesure en AX5. Les en-têtes sont mesurés au plus petit style.
  private static let pairingStyles: [String: (style: UIFont.TextStyle, bold: Bool)] = [
    "compte": (.footnote, false), "adresse e-mail": (.footnote, false), "changer de compte": (.body, false),
    "calendriers": (.footnote, false), "menus du foyer": (.body, false), "autoriser l’écriture": (.body, false),
    "j’ai lancé moi-même cette connexion": (.body, false), "autoriser": (.body, true), "refuser": (.body, false),
  ]

  /// Approbation en AX5 sur iOS 18 : « Fermer » signalé en « Contrast failed », alors que la capture de l'audit le montre
  /// noir sur #F7F8F7, à 19,7:1 (run 51750323674). Sa couleur fixe `.primary` ne change pas avec ce qui défile dessous. Le
  /// test mesure alors lui-même la lettre la plus pâle ; le signalement n'est levé qu'à 4,5:1 au moins, et reste
  /// bloquant si la mesure n'est pas fiable.
  @MainActor
  private func confirmCloseButton(_ problems: [Problem], _ app: XCUIApplication, _ screen: String) -> [Problem] {
    let id = "closePairing"
    return problems.compactMap { problem in
      guard problem.audit == .contrast, problem.type == .button, problem.identifier == id else { return problem }
      var problem = problem
      let verdict: String
      do {
        let (label, contrast) = try measureBarButtonContrast(id, in: app, reported: problem.frame)
        verdict = "« \(label) » : \(contrast.summary)"
        if contrast.ratio >= TextContrast.minimum {
          NSLog("%@", "AUDIT-CONTRASTE[\(screen)] levé par la mesure : \(verdict) — \(problem.message)")
          return nil
        }
      } catch {
        verdict = "non mesuré, \(error)"
      }
      NSLog("%@", "AUDIT-CONTRASTE[\(screen)] retenu : \(verdict) — \(problem.message)")
      problem.message += " — mesure : \(verdict)"
      return problem
    }
  }

  /// Approbation en AX5 : l'audit signale par moments un ou deux textes « rognés » sans désigner d'élément, selon la
  /// position du défilement, y compris quand aucun texte n'est rogné ni coupé par un bord (iOS 27.2, 24/12/2026). Le test
  /// mesure alors lui-même tous les textes du formulaire à l'écran. Ces signalements ne sont levés que si chacun a été
  /// mesuré et tient en entier (un seul cadre par libellé). Un signalement qui désigne un élément, ou d'un autre type,
  /// reste bloquant.
  @MainActor
  private func confirmPairing(_ problems: [Problem], _ app: XCUIApplication, _ screen: String) -> [Problem] {
    let isCandidate = { (problem: Problem) in problem.audit == .textClipped && problem.type == nil }
    guard problems.contains(where: isCandidate) else { return problems }
    let form = app.collectionViews["pairingForm"]
    let top = app.navigationBars.firstMatch.frame.maxY
    let bottom = app.windows.firstMatch.frame.maxY
    let types = [XCUIElement.ElementType.staticText, .button, .switch].map(\.rawValue)
    let texts = form.descendants(matching: .any).matching(NSPredicate(format: "elementType IN %@", types))
      .allElementsBoundByIndex.map { (type: $0.elementType, label: $0.label, frame: $0.frame) }
      .filter { !$0.label.isEmpty && $0.frame.maxY > top && $0.frame.minY < bottom }
    var measures: [String] = []
    var failures: [String] = []
    for (label, same) in Dictionary(grouping: texts, by: \.label) {
      // Le texte lui-même quand il est exposé. Sinon sa ligne, sans ses marges de côté ni l'interrupteur ; sa hauteur
      // garde environ 30 pt de marges.
      let own = same.filter { $0.type == .staticText }.min { $0.frame.height < $1.frame.height }
      guard let text = own ?? same.max(by: { $0.frame.height < $1.frame.height }) else { continue }
      let frame = text.frame
      let width = frame.width - (own != nil ? 0 : text.type == .switch ? 110 : Self.pairingMargins)
      let email = "hadrien@exemple.fr"
      let needed: CGFloat
      if let known = Self.pairingStyles[label.lowercased()] {
        needed = TextGrowth.height(label, known.style, bold: known.bold, width: width)
      } else if label.hasPrefix("Dans tous les cas") {
        // Son cadre comprend les marges de côté.
        needed = TextGrowth.height(label, .footnote, width: frame.width - Self.pairingMargins)
      } else if label.hasSuffix(email) {
        // Adresse seule, ou ligne qui la regroupe avec son titre.
        let title = label == email ? 0 : TextGrowth.height("Adresse e-mail", .footnote, width: width)
        needed = title + TextGrowth.height(email, .body, width: width)
      } else {
        failures.append("« \(label) » non mesuré")
        continue
      }
      let measure = "« \(label) » \(Int(frame.height)) pt pour \(Int(needed))"
      if frame.height >= needed * 0.9 { measures.append(measure) } else { failures.append(measure) }
    }
    let isWhole = failures.isEmpty && !measures.isEmpty
    NSLog("%@", "AUDIT-TEXTES[\(screen)] entiers : \(measures.sorted()) ; en échec : \(failures.sorted())")
    return problems.compactMap { problem in
      guard isCandidate(problem) else { return problem }
      if isWhole {
        NSLog("%@", "AUDIT-TEXTES[\(screen)] levé par la mesure : \(problem.message)")
        return nil
      }
      var problem = problem
      problem.message +=
        " — mesure : \(failures.isEmpty ? "aucun texte trouvé" : failures.sorted().joined(separator: ", "))"
      return problem
    }
  }

  @MainActor
  func testAuditPairing() {
    auditPairing(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditPairingAX5() {
    auditPairing(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditPairingDark() {
    auditPairing(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Écran Menus sans calendrier (#202, lot 3) : illustration, promesse, deux boutons, trois étapes. Onglet (#212).
  @MainActor
  private func auditMenusEmpty(arguments: [String], suffix: String, dark: Bool = false) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "empty"])
    openTab("Menus", in: app)
    XCTAssertTrue(app.staticTexts["Votre semaine en un coup d'œil"].waitForExistence(timeout: 15))
    audit(app, "menus-vide\(suffix)")
  }

  @MainActor
  func testAuditMenusEmpty() {
    auditMenusEmpty(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditMenusEmptyAX5() {
    auditMenusEmpty(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditMenusEmptyDark() {
    auditMenusEmpty(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Carte « agent » d'un calendrier vide, et pas à pas de Claude (#385).
  @MainActor
  private func auditMenusAgent(arguments: [String], suffix: String, dark: Bool = false) {
    for agents in ["none", "ask"] {
      let app = launch(
        reset: true, launchArguments: arguments, dark: dark,
        settings: [
          "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "token", "PARCOURSES_TEST_MENU_AGENTS": agents,
        ])
      openTab("Menus", in: app)
      let action = app.buttons["menusAgentCardAction"]
      reveal(action, in: app)
      audit(app, "menus-agent-\(agents)\(suffix)")
      if agents == "none" {
        openClaudeGuide(app)
        audit(app, "agents-claude\(suffix)", texts: .agentGuide)
        // La mesure des textes relance l'app.
        if !app.collectionViews["agentsGuideContent"].exists { openClaudeGuide(app) }
        reveal(app.descendants(matching: .any)["agentsStep.4"], in: app)
        audit(app, "agents-claude-etapes\(suffix)", texts: .agentGuide)
      }
      app.terminate()
    }
  }

  /// Page de Claude : chaque texte grandit et reste entier en AX5. Captures du bouton de partage et des notes.
  @MainActor
  func testAgentGuideTextsAreWhole() {
    let growth = measureTextGrowth(.agentGuide)
    NSLog("%@", "AUDIT-TEXTES[agentGuide] \(growth.heights.joined(separator: " ; "))")
    XCTAssertEqual(growth.failures, [])
    // App laissée en AX5, au bas de la page.
    let app = XCUIApplication()
    capture(app, "agents-claude-bas-ax5")
    let list = app.collectionViews["agentsGuideContent"]
    for index in 1...12 where !app.buttons["agentsClaudeOpen"].isHittable {
      list.swipeDown(velocity: .slow)
      capture(app, "agents-claude-ax5-\(index)")
    }
  }

  @MainActor
  func testAuditMenusAgent() { auditMenusAgent(arguments: [], suffix: "") }

  @MainActor
  func testAuditMenusAgentAX5() { auditMenusAgent(arguments: Self.ax5, suffix: "-ax5") }

  @MainActor
  func testAuditMenusAgentDark() { auditMenusAgent(arguments: [], suffix: "-sombre", dark: true) }

  /// Signaler et bloquer dans les menus (#173) : menu « … » et règles, sur une invitation puis dans « Partager les menus ».
  @MainActor
  private func auditMenusModeration(arguments: [String], suffix: String, dark: Bool = false) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: [
        "PARCOURSES_TEST_SHARING": "viewer", "PARCOURSES_TEST_MENUS": "fresh",
        "PARCOURSES_TEST_MENUS_SHARING": "invitation",
      ])
    openTab("Menus", in: app)
    XCTAssertTrue(app.buttons["menusInvitationMore"].waitForExistence(timeout: 15))
    audit(app, "menus-invitation\(suffix)")
    app.buttons["Actions du calendrier"].tap()
    app.buttons["Partager"].firstMatch.tap()
    XCTAssertTrue(app.navigationBars["Partager les menus"].waitForExistence(timeout: 15))
    audit(app, "menus-partage\(suffix)", modal: true)
    // « Inviter » inactif ci-dessus, puis actif : une adresse saisie change sa couleur. En AX5, il est sous l'écran.
    guard arguments != Self.ax5 else { return }
    let email = app.textFields["menusShareEmail"]
    email.tap()
    type("camille@exemple.fr\n", into: email, app)
    XCTAssertTrue(app.keyboards.firstMatch.waitForNonExistence(timeout: 10), "clavier encore à l'écran")
    XCTAssertTrue(app.buttons["menusInvite"].isEnabled)
    audit(app, "menus-partage-adresse\(suffix)", modal: true, passes: [("contraste", .contrast)])
  }

  @MainActor
  func testAuditMenusModeration() {
    auditMenusModeration(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditMenusModerationDark() {
    auditMenusModeration(arguments: [], suffix: "-sombre", dark: true)
  }

  @MainActor
  func testAuditMenusModerationAX5() {
    auditMenusModeration(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditMenusModerationAX5Dark() {
    auditMenusModeration(arguments: Self.ax5, suffix: "-ax5-sombre", dark: true)
  }

  /// Carnet de recettes (#202, lot 3, PR C), onglet Recettes (#212) : filtres, cartes, recherche.
  @MainActor
  private func auditRecipeBook(
    arguments: [String], suffix: String, dark: Bool = false, settings: [String: String] = [:]
  ) {
    let app = launch(
      reset: true, launchArguments: arguments, dark: dark,
      settings: ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"].merging(settings) { $1 })
    openTab("Recettes", in: app)
    let book = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(book.waitForExistence(timeout: 15))
    let all = book.buttons["recipeBookFilter.all"]
    // En AX5, « Ajouter une recette » (#423) pousse ce filtre sous la barre d'onglets ; un grand glissé le dépasse.
    reveal(all, in: app, betweenBars: true)
    all.tap()
    XCTAssertTrue(book.buttons["recipeCard.Spaghetti bolognaise"].waitForExistence(timeout: 15))
    audit(app, "carnet\(suffix)")
  }

  @MainActor
  func testAuditRecipeBook() {
    auditRecipeBook(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditRecipeBookAX5() {
    auditRecipeBook(arguments: Self.ax5, suffix: "-ax5")
  }

  @MainActor
  func testAuditRecipeBookDark() {
    auditRecipeBook(arguments: [], suffix: "-sombre", dark: true)
  }

  @MainActor
  func testAuditRecipeBookIncreasedContrast() {
    auditRecipeBook(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  @MainActor
  func testAuditRecipeBookIncreasedContrastDark() {
    auditRecipeBook(arguments: [], suffix: "-contraste-sombre", dark: true, settings: Self.increaseContrast)
  }

  /// Recadrage d'une photo importée (#423), plein écran et sans curseur.
  @MainActor
  private func auditRecipePhotoCrop(arguments: [String], suffix: String) {
    let app = launch(
      reset: true, launchArguments: arguments,
      settings: [
        "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
        "PARCOURSES_TEST_RECIPE_PHOTO": "landscape",
      ])
    openTab("Recettes", in: app)
    let photo = app.buttons["Recadrer la photo"]
    XCTAssertTrue(photo.waitForExistence(timeout: 15))
    photo.tap()
    XCTAssertTrue(app.descendants(matching: .any)["recipePhotoCrop"].waitForExistence(timeout: 10))
    audit(app, "recadrage\(suffix)", modal: true)
  }

  @MainActor
  func testAuditRecipePhotoCrop() {
    auditRecipePhotoCrop(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditRecipePhotoCropAX5() {
    auditRecipePhotoCrop(arguments: Self.ax5, suffix: "-ax5")
  }

  /// Carnet ouvert d'office sur « Favoris » (#235) : état vide, puis grille d'un favori.
  @MainActor
  private func auditRecipeBookFavorites(arguments: [String], suffix: String, dark: Bool = false, filled: Bool) {
    var settings = ["PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh"]
    if filled { settings["PARCOURSES_TEST_FAVORITES"] = "1" }
    let app = launch(reset: true, launchArguments: arguments, dark: dark, settings: settings)
    openTab("Recettes", in: app)
    let book = app.descendants(matching: .any)["recipeBook"]
    XCTAssertTrue(book.waitForExistence(timeout: 15))
    let shown =
      filled
      ? book.buttons["favoriteCard.Spaghetti bolognaise"] : app.descendants(matching: .any)["recipeBookFavoritesEmpty"]
    // En AX5, la carte du favori commence sous l'écran et n'existe qu'après un défilement (#423).
    if filled { reveal(shown, in: app) } else { XCTAssertTrue(shown.waitForExistence(timeout: 15)) }
    audit(app, "carnet-favoris\(filled ? "" : "-vide")\(suffix)")
  }

  @MainActor
  func testAuditRecipeBookFavoritesEmpty() {
    auditRecipeBookFavorites(arguments: [], suffix: "", filled: false)
  }

  @MainActor
  func testAuditRecipeBookFavoritesEmptyAX5() {
    auditRecipeBookFavorites(arguments: Self.ax5, suffix: "-ax5", filled: false)
  }

  @MainActor
  func testAuditRecipeBookFavoritesEmptyDark() {
    auditRecipeBookFavorites(arguments: [], suffix: "-sombre", dark: true, filled: false)
  }

  @MainActor
  func testAuditRecipeBookFavorites() {
    auditRecipeBookFavorites(arguments: [], suffix: "", filled: true)
  }

  @MainActor
  func testAuditRecipeBookFavoritesAX5() {
    auditRecipeBookFavorites(arguments: Self.ax5, suffix: "-ax5", filled: true)
  }

  @MainActor
  func testAuditRecipeBookFavoritesDark() {
    auditRecipeBookFavorites(arguments: [], suffix: "-sombre", dark: true, filled: true)
  }

  /// Purge qui échoue toujours (#129) : bandeau « Changement de compte inachevé » de l'écran Compte, puis alerte de la
  /// déconnexion au-delà du seuil, avec son message d'aide et « Nous écrire ». Toutes les purges échouent.
  @MainActor
  private func auditPurgeHelp(arguments: [String], suffix: String) {
    let app = launch(reset: true, launchArguments: arguments, settings: Self.blockedSwitch)
    openBlockedAccount(app)
    audit(app, "onglet-compte-changement-bloque\(suffix)", texts: .accountBlocked)
    // La mesure des textes relance l'app : retour au même état.
    if !app.descendants(matching: .any)["switchBlocked"].exists { openBlockedAccount(app) }

    openUserConnection(app)
    let signOut = app.buttons["signOut"]
    // Bouton entier à l'écran : en AX5, il ne dépassait que de 14 pt en bas et l'appui tombait à 7 pt du bord, sur la
    // barre d'accueil du système (iOS 18.6, run 49944679547), alors que XCUI le juge « hittable ».
    reveal(signOut, in: app, betweenBars: true)
    let confirm = app.alerts.buttons.matching(identifier: "confirmSignOut").firstMatch
    tap(signOut, until: confirm)
    // Appui perdu constaté sur « confirmSignOut » (CI iOS latest sur 40b1752 : alerte « Se déconnecter ? » encore
    // affichée 15 s plus tard), comme en #116 : appui rejoué tant que la confirmation reste à l'écran.
    let contact = app.alerts.buttons.matching(identifier: "contactSupport").firstMatch
    tap(confirm, until: contact)
    audit(app, "deconnexion-aide\(suffix)", modal: true)
  }

  @MainActor
  func testAuditPurgeHelp() {
    auditPurgeHelp(arguments: [], suffix: "")
  }

  @MainActor
  func testAuditPurgeHelpAX5() {
    auditPurgeHelp(arguments: Self.ax5, suffix: "-ax5")
  }

  /// Mode sombre : teinte, fonds opaques et textes secondaires sur fond sombre.
  @MainActor
  func testAuditListsDark() {
    auditLists(arguments: [], suffix: "-sombre", dark: true)
  }

  @MainActor
  func testAuditShoppingDark() {
    auditShopping(arguments: [], suffix: "-sombre", dark: true)
  }

  /// Contraste augmenté : variantes contrastées des couleurs système, texte secondaire en couleur principale.
  private static let increaseContrast = ["PARCOURSES_TEST_INCREASE_CONTRAST": "1"]

  /// Réduire la transparence : bannière « Annuler » et surimpressions sur fond opaque.
  private static let reduceTransparency = ["PARCOURSES_TEST_REDUCE_TRANSPARENCY": "1"]

  @MainActor
  func testAuditListsIncreasedContrast() {
    auditLists(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  /// Accueil « Marché » avec ses menus (#202), en Contraste augmenté : variantes `high` des jetons `kitchen`.
  @MainActor
  private func auditHomeIncreasedContrast(dark: Bool) {
    let settings = Self.increaseContrast.merging([
      "PARCOURSES_TEST_SHARING": "owner", "PARCOURSES_TEST_MENUS": "fresh",
    ]) { _, new in new }
    let app = launch(reset: true, dark: dark, settings: settings)
    XCTAssertTrue(app.descendants(matching: .any)["tonightDish"].waitForExistence(timeout: 15))
    audit(app, "accueil-contraste\(dark ? "-sombre" : "")")
  }

  @MainActor
  func testAuditHomeIncreasedContrast() {
    auditHomeIncreasedContrast(dark: false)
  }

  @MainActor
  func testAuditHomeIncreasedContrastDark() {
    auditHomeIncreasedContrast(dark: true)
  }

  @MainActor
  func testAuditShoppingIncreasedContrast() {
    auditShopping(arguments: [], suffix: "-contraste", settings: Self.increaseContrast)
  }

  /// Écrans du mode courses seulement : la bannière « Annuler » est le seul fond translucide maison.
  @MainActor
  func testAuditShoppingReducedTransparency() {
    auditShopping(arguments: [], suffix: "-transparence", settings: Self.reduceTransparency)
  }
}
