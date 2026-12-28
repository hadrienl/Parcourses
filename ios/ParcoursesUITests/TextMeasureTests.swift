import UIKit
import XCTest

/// Calculs des mesures de Compte et À propos (`TextGrowth`, `TextContrast`), sans lancer l'app.
nonisolated final class TextMeasureTests: XCTestCase {
  // MARK: Hauteur

  private static let line: CGFloat = 62

  /// Cadres relevés en AX5 : en-têtes d'iOS 18.6 (run 50065413454), paragraphes d'iOS 27.2. Chacun tient dans sa
  /// hauteur, et plus dès qu'il perd une ligne.
  @MainActor
  func testALostLineIsSeen() {
    let privacy =
      "Pour apprendre l'ordre des rayons, Parcourses enregistre vos listes, les magasins où vous faites vos courses, l'heure de vos visites et les articles que vous cochez. Ces données sont rattachées à votre compte : votre adresse e-mail ne sert qu'à vous connecter, et seul votre prénom est montré aux membres de vos listes."
    for (label, height) in [
      ("DONNÉES CARTOGRAPHIQUES", 187.3), ("VOS DONNÉES", 125.3), ("Données cartographiques", 187.5),
      ("Politique de confidentialité", 141.5),
      // En-têtes de Connexion agents sur iOS 18.6, en `footnote` (run 51750323674).
      ("CONNECTER UN AGENT", 104.7), ("AGENTS CONNECTÉS", 104.7), ("PAS À PAS", 52.3),
      // Note de Connexion agents, pied de section en `footnote` (#385, iOS 27.2).
      ("Claude, Grok et ChatGPT ont chacun leur pas à pas.", 202.7),
      ("Parcourses ne vous suit pas et n'utilise aucun outil d'analyse tiers.", 327.5), (privacy, 1691.5),
    ] {
      let needed = TextGrowth.minimumHeight(
        TextMeasures.Text(label: label, size: CGSize(width: 374, height: height)), row: 374)
      NSLog("%@", "HAUTEUR \(label.prefix(30)) : \(height) pour \(needed)")
      XCTAssertGreaterThanOrEqual(height, needed, label)
      XCTAssertLessThan(height - Self.line, needed, "une ligne perdue passe : \(label)")
    }
  }

  /// Page de Claude (#385) : durée de la vidéo et notes des étapes, en `subheadline`. Hauteurs relevées en AX5 sur
  /// iOS 27.2, toutes multiples d'une ligne de 58,1 pt.
  @MainActor
  func testAgentGuideNotes() {
    let line: CGFloat = 58.1
    // Largeur laissée par la pastille du numéro : ligne de 36 à 366 pt, pastille « 4 » jusqu'à 87,3 pt, puis 12 pt. À
    // 266 pt, « connexion ». » passerait à la ligne dans le calcul, alors qu'il tient à l'écran.
    let notes: CGFloat = 266.6
    for (label, width, height) in [
      ("53 secondes, sans paroles", 338, 116.7), ("Si Claude affiche « Continuer », touchez-le d’abord.", notes, 290.7),
      ("Sans l’écriture, l’agent lit vos menus mais ne peut rien y ajouter.", notes, 348.7),
      (
        "Sur un ordinateur : scannez le QR code, ou saisissez le code dans « Approuver une connexion ».", notes, 522.7
      ),
      (
        "Claude peut vous demander d’accepter chaque ajout. S’il ne trouve pas Parcourses : « + », « Connecteurs », puis activez Parcourses.",
        notes, 754.7
      ),
    ] as [(String, CGFloat, CGFloat)] {
      let needed = TextGrowth.minimumHeight(
        TextMeasures.Text(label: label, size: CGSize(width: width, height: height)), row: 370)
      NSLog("%@", "HAUTEUR \(label.prefix(30)) : \(height) pour \(needed)")
      XCTAssertGreaterThanOrEqual(height, needed, label)
      XCTAssertLessThan(height - line, needed, "une ligne perdue passe : \(label)")
    }
  }

  // MARK: Contraste

  private static let paper: UInt32 = 0xFFFDF8
  private static let night: UInt32 = 0x1C1917
  private static let ink: UInt32 = 0x2A1F17

  /// Bouton sans pictogramme en AX5 : son texte, exposé sous l'identifiant du bouton, est apparié ; resté petit dans une
  /// ligne de 56 pt, il est signalé.
  @MainActor
  func testAButtonLosingItsIconIsStillMeasured() {
    func measures(_ key: String, _ label: String, _ size: CGSize) -> TextMeasures {
      var result = TextMeasures()
      result.isComplete = true
      result.row = 374
      result.texts[key] = .init(label: label, size: size)
      return result
    }
    let failures = { (label: String, height: CGFloat) in
      TextGrowth(
        .userConnection, standard: measures("|\(label)", label, CGSize(width: 60, height: 21)),
        largest: measures("id|\(label)", label, CGSize(width: 338, height: height))
      ).failures.filter { $0.contains(label) }
    }
    XCTAssertEqual(failures("Se déconnecter", 142), [])
    XCTAssertEqual(failures("Se déconnecter", 56).count, 1)
    // Une seule ligne en AX5 : la hauteur minimale de la ligne ne suffit pas.
    XCTAssertEqual(failures("À propos", 79), [])
    XCTAssertEqual(failures("À propos", 56).count, 1)
  }

  /// Compte sur iOS 18.6 (run 51750323674) : aucun texte n'occupe toute la ligne. La largeur vient des cellules, et
  /// « Connexion utilisateur » tient sur deux lignes ; avec une ligne perdue, il est signalé.
  @MainActor
  func testRowsWithoutAnyWideText() {
    func failures(_ height: CGFloat, row: CGFloat = 374) -> [String] {
      func measures(_ size: CGSize) -> TextMeasures {
        var result = TextMeasures()
        result.isComplete = true
        result.row = row
        result.texts["|Connexion utilisateur"] = .init(label: "Connexion utilisateur", size: size)
        return result
      }
      return TextGrowth(
        .account, standard: measures(CGSize(width: 163, height: 20.3)),
        largest: measures(CGSize(width: 260, height: height))
      ).failures.filter { !$0.contains("absent") }
    }
    XCTAssertEqual(failures(125.3), [])
    XCTAssertEqual(failures(62.7).count, 1)
    XCTAssertEqual(failures(125.3, row: 0).filter { $0.contains("largeur") }.count, 1, "largeur inconnue : bloquant")
  }

  /// Feuille de recette en AX5, cadres d'après la capture d'iOS 18.6 (run 51800145095), ingrédients exposés en un ou deux
  /// textes. Un texte qui perd une ligne, raccourci ou absent, et un titre de barre coupé sont signalés.
  @MainActor
  func testRecipeSheetTexts() {
    typealias Text = RecipeSheetTexts.Text
    // Encres lues sur la même capture.
    func text(_ label: String, _ width: CGFloat, _ height: CGFloat, ink: [CGFloat] = []) -> Text {
      Text(label: label, frame: CGRect(x: 40, y: 200, width: width, height: height), ink: ink)
    }
    let consulted = "Tomates, 4 pièce(s), ingrédient consulté"
    let common: [Text] = [
      text(consulted, 334, 125.3, ink: [236.7, 240.3]), text("PRÉPARATION", 334, 52.3),
      text("1. Couper les tomates en dés de 2 cm, garder le jus.", 334, 250.7),
    ]
    let split: [Text] = [
      text("Basilic", 155, 62.7), text("1 pièce(s)", 224, 62.7), text("Poivron", 176, 62.7), text("200 g", 146, 62.7),
    ]
    // La première bande est celle de la vignette, que le cadre peut comprendre ou non.
    let joined: [Text] = [
      text("Basilic, 1 pièce(s)", 334, 177.3, ink: [35.7, 139.3, 209]),
      text("Poivron, 200 g", 334, 125.3, ink: [160.3, 130]),
    ]
    func bar(_ close: CGFloat = 63.3, _ title: CGFloat = 108.3) -> [Text] {
      [
        Text(label: "Fermer", frame: CGRect(x: 20, y: 72, width: 73, height: 34), ink: [close]),
        Text(label: "Ratatouille", frame: CGRect(x: 146, y: 70, width: 111, height: 28), ink: [title]),
      ]
    }
    func failures(_ list: [Text], bar titles: [Text]? = nil, row: CGFloat = 374) -> [String] {
      RecipeSheetTexts(list: list, row: row, bar: titles ?? bar()).failures
    }
    // Ingrédient consulté exposé en deux textes, comme sur iOS 18.6 (run 51867188310).
    let apart = [text("▸ Tomates", 252, 63), text("4 pièce(s)", 252, 63)] + common.dropFirst() + split
    for list in [common + split, common + joined, apart] {
      XCTAssertEqual(failures(list), [])
      for index in list.indices {
        let whole = list[index]
        var shorter = list
        // Vignette comprise dans le cadre : elle remplace la ligne perdue, sur la hauteur et sur la capture.
        let lost: CGFloat = whole.label == "PRÉPARATION" ? 26 : 62.7
        shorter[index] = text(
          whole.label, whole.frame.width, whole.frame.height - lost, ink: Array(whole.ink.dropLast()))
        XCTAssertEqual(failures(shorter).count, 1, "une ligne perdue passe : \(whole.label)")
        shorter.remove(at: index)
        XCTAssertFalse(failures(shorter).isEmpty, "absent : \(whole.label)")
      }
    }
    // « ▸ Toma… » au-dessus de la quantité entière : le cadre commun ne change pas, l'encre si.
    var cut = common + split
    cut[0].ink[0] = 215.4
    XCTAssertEqual(failures(cut).count, 1)
    // « 4 pièce(… » exposé à part : en gras, 240 pt ne suffisent pas.
    cut = apart
    cut[1] = text("4 pièce(s)", 240, 63)
    XCTAssertEqual(failures(cut).count, 1)
    // « Poivr… » : une seule ligne, trop étroite pour le mot.
    cut = common + split
    cut[5] = text("Poivron", 110, 62.7)
    XCTAssertEqual(failures(cut).count, 1)
    XCTAssertFalse(failures(common + split, row: 0).isEmpty, "largeur inconnue : bloquant")
    XCTAssertFalse(failures(common + split, bar: []).isEmpty, "barre non lue : bloquant")
    XCTAssertEqual(failures(common + split, bar: bar(63.3, 84)).count, 1, "titre réduit puis coupé")
    XCTAssertEqual(failures(common + split, bar: bar(55, 108.3)).count, 1, "« Fermer » coupé")
  }

  /// Encre lue sur une image : deux lignes et un filet, en clair et en sombre.
  func testInkLines() throws {
    for (paper, ink) in [(UInt32(0xFFFFFF), UInt32(0x8A8A8E)), (0x1C1C1E, 0xFFFFFF)] {
      let format = UIGraphicsImageRendererFormat()
      format.scale = 2
      let image = UIGraphicsImageRenderer(size: CGSize(width: 300, height: 130), format: format).image { _ in
        Self.fill(paper, CGRect(x: 0, y: 0, width: 300, height: 130))
        Self.fill(ink, CGRect(x: 10, y: 10, width: 200, height: 40))
        Self.fill(ink, CGRect(x: 10, y: 70, width: 120, height: 40))
        Self.fill(ink, CGRect(x: 0, y: 128, width: 300, height: 1))
      }
      XCTAssertEqual(RecipeSheetTexts.inkLines(try XCTUnwrap(image.cgImage), scale: 2), [200, 120])
    }
  }

  /// Barre translucide : fond à ±3 près. Un texte noir y est mesuré, un texte pâle reste trop pâle, et un dégradé plus
  /// marqué est refusé.
  func testTextOnAHazyBar() throws {
    func bar(_ ink: UInt32, spread: UInt32) throws -> TextContrast {
      try measure([("Fermer", ink)], haze: TextContrast.barHaze) { rect in
        for x in 0..<Int(rect.width) {
          Self.fill(0xF7F7F7 - 0x010101 * (UInt32(x / 8) % (spread + 1)), CGRect(x: x, y: 0, width: 1, height: 400))
        }
      }
    }
    let black = try bar(0x000000, spread: 3)
    XCTAssertGreaterThan(black.ratio, 18)
    XCTAssertEqual(black.glyphs, 6)
    XCTAssertLessThan(try bar(0x9A938B, spread: 3).ratio, TextContrast.minimum)
    XCTAssertThrowsError(try bar(0x000000, spread: 60))
    XCTAssertThrowsError(try measure([("Fermer", 0)]) { Self.fill(0xF7F7F7, $0.insetBy(dx: 100, dy: 0)) })
  }

  func testHealthyTextInLightAndDark() throws {
    XCTAssertEqual(try measure([("Les articles que vous cochez restent privés.", Self.ink)]).ratio, 15.8, accuracy: 0.2)
    XCTAssertGreaterThan(try measure([("Les articles que vous cochez.", 0xF3EDE4)], on: Self.night).ratio, 10)
  }

  /// Vrais textes, aux deux échelles d'écran : à l'échelle 2, l'anticrénelage remplit le creux des petites lettres.
  func testRealTextsAtBothScales() throws {
    for scale: CGFloat in [2, 3] {
      for text in [
        "Vous pouvez effacer vos listes, vos visites et votre compte (adresse e-mail et prénom), sur cet appareil.",
        "Seule votre position GPS n'est pas conservée : elle sert une seule fois à trouver le magasin où vous êtes.",
        "© contributeurs OpenStreetMap (ODbL)",
      ] {
        let contrast = try measure([(text, Self.ink)], scale: scale)
        XCTAssertEqual(contrast.ratio, 15.8, accuracy: 0.3, "\(text) à l'échelle \(scale)")
      }
      let pale = try measure([("Les articles que vous ", Self.ink), ("cochez", 0x9A938B)], scale: scale)
      XCTAssertLessThan(pale.ratio, TextContrast.minimum)
    }
  }

  func testPaleTextInLightAndDark() throws {
    XCTAssertLessThan(try measure([("Les articles que vous cochez.", 0xB5AEA6)]).ratio, TextContrast.minimum)
    XCTAssertLessThan(
      try measure([("Les articles que vous cochez.", 0x5A544E)], on: Self.night).ratio, TextContrast.minimum)
  }

  /// Un seul mot pâle, dans un long paragraphe, puis presque de la couleur du fond.
  func testASinglePaleWordCounts() throws {
    for pale: UInt32 in [0x9A938B, 0xF6F3EE, 0xFCFAF5, 0xFFFDF7] {
      let contrast = try measure([
        ("Les articles que vous cochez et les magasins où vous faites vos ", Self.ink), ("courses", pale),
        (" restent privés, sur cet appareil comme sur nos serveurs.", Self.ink),
      ])
      XCTAssertEqual(contrast.ratio, TextContrast.ratio(pale, Self.paper), accuracy: 0.05)
      XCTAssertLessThan(contrast.ratio, TextContrast.minimum)
    }
  }

  /// Deux gris voisins, de part et d'autre de 4,5:1 sur ce papier : l'anticrénelage ne déplace pas la mesure.
  func testJustBelowAndJustAboveTheThreshold() throws {
    let grays = (0..<256).map { UInt32($0) * 0x010101 }
    let above = try XCTUnwrap(grays.last { TextContrast.ratio($0, Self.paper) >= TextContrast.minimum })
    let below = above + 0x010101
    let (over, under) = (try measure([("Articles cochés", above)]), try measure([("Articles cochés", below)]))
    NSLog("%@", "SEUIL \(over.summary) ; \(under.summary)")
    XCTAssertGreaterThanOrEqual(over.ratio, TextContrast.minimum)
    XCTAssertLessThan(under.ratio, TextContrast.minimum)
    XCTAssertEqual(over.ratio, under.ratio, accuracy: 0.1)
  }

  func testUnreliableImagesAreRefused() {
    let text = [("Les articles que vous cochez.", Self.ink)]
    let refused: [(String, (CGRect) -> Void)] = [
      ("second fond", { Self.fill(0xE8D9B8, CGRect(x: 0, y: 0, width: $0.width / 3, height: $0.height)) }),
      ("mot surligné", { _ in Self.fill(0xFFE08A, CGRect(x: 60, y: 14, width: 60, height: 22)) }),
      (
        "dégradé",
        { rect in
          for x in 0..<Int(rect.width) {
            Self.fill(0x010101 * UInt32(255 - x * 80 / Int(rect.width)), CGRect(x: x, y: 0, width: 1, height: 400))
          }
        }
      ),
      ("image", { _ in Self.fill(0x3366AA, CGRect(x: 200, y: 60, width: 30, height: 30)) }),
    ]
    for (name, draw) in refused {
      XCTAssertThrowsError(try measure(text, behind: draw), name) { NSLog("%@", "REFUS \(name) : \($0)") }
    }
    XCTAssertThrowsError(try measure([("Les articles", Self.paper)]), "texte de la couleur du fond")
    XCTAssertThrowsError(try measure(text, origin: CGPoint(x: -4, y: 12)), "texte coupé au bord")
  }

  private func measure(
    _ runs: [(String, UInt32)], on background: UInt32 = paper, origin: CGPoint = CGPoint(x: 16, y: 12),
    scale: CGFloat = 3, haze: Int = 0, behind: (CGRect) -> Void = { _ in }
  ) throws -> TextContrast {
    let format = UIGraphicsImageRendererFormat()
    format.scale = scale
    format.preferredRange = .standard
    let rect = CGRect(x: 0, y: 0, width: 372, height: 120)
    let text = NSMutableAttributedString()
    for (string, color) in runs {
      text.append(
        NSAttributedString(
          string: string, attributes: [.font: UIFont.systemFont(ofSize: 17), .foregroundColor: Self.color(color)]))
    }
    let image = UIGraphicsImageRenderer(bounds: rect, format: format).image { _ in
      Self.fill(background, rect)
      behind(rect)
      text.draw(in: CGRect(origin: origin, size: CGSize(width: 340, height: 100)))
    }
    return try TextContrast(XCTUnwrap(image.cgImage), em: 17 * scale, haze: haze)
  }

  private static func color(_ hex: UInt32) -> UIColor {
    UIColor(
      red: CGFloat(hex >> 16 & 255) / 255, green: CGFloat(hex >> 8 & 255) / 255, blue: CGFloat(hex & 255) / 255,
      alpha: 1)
  }

  private static func fill(_ hex: UInt32, _ rect: CGRect) {
    color(hex).setFill()
    UIRectFill(rect)
  }
}
