import SwiftUI

// Jetons de l'ambiance « cuisine », direction A « Marché » (#202), tirés de `design/202-tokens-proposition.json`
// (`kitchen.*`). Noms communs à iOS et Android. Depuis #213, listes, courses, magasin et partage réutilisent ces
// valeurs via `ListSurfaceTheme.market` ; `Palette` reste le défaut des autres surfaces et de l’extension.

/// Couleurs `kitchen.color.marche` : claires, sombres, et variantes Contraste augmenté (absentes de la proposition,
/// ajoutées par le lot 2 avec la règle de `Palette` : texte secondaire et accent à 7:1 au moins, traits à 3:1).
enum Kitchen {
  /// Fond des écrans.
  static let canvas = Palette.dynamic(light: 0xFBF3E6, dark: 0x1B1512)
  /// Fond des cartes.
  static let card = Palette.dynamic(light: 0xFFFDF8, dark: 0x271F1A)
  /// 14,6:1 sur `canvas` en clair, 15,6:1 en sombre.
  static let ink = Palette.dynamic(light: 0x2A1F17, dark: 0xF7EDE2, lightHigh: 0x1A120C, darkHigh: 0xFFF8F0)
  /// Texte secondaire : 6,1:1 sur `canvas` en clair (9,1:1 en contraste augmenté), 8,3:1 sur `card` en sombre.
  static let inkMuted = Palette.dynamic(light: 0x6B5849, dark: 0xC9B7A6, lightHigh: 0x4F3F33, darkHigh: 0xDCCDBF)
  /// Tomate : 5,2:1 sur `canvas` en clair (7,6:1 en contraste augmenté), 7,5:1 sur `card` en sombre.
  static let accent = Palette.dynamic(light: 0xB93A12, dark: 0xFF9468, lightHigh: 0x8F2A0A)
  static let onAccent = Palette.dynamic(light: 0xFFFFFF, dark: 0x3A1203)
  /// Herbe : coche, progression.
  static let herb = Palette.dynamic(light: 0x2F6B3A, dark: 0x93D3A0, lightHigh: 0x245530)
  static let onHerb = Palette.dynamic(light: 0xFFFFFF, dark: 0x10301A)
  static let accentContainer = Palette.dynamic(light: 0xFBDCCB, dark: 0x5A2814)
  static let onAccentContainer = Palette.dynamic(light: 0x6E1F05, dark: 0xFFDCCB)
  static let herbContainer = Palette.dynamic(light: 0xDCEBD3, dark: 0x1F3B27)
  static let onHerbContainer = Palette.dynamic(light: 0x1E4A27, dark: 0xC5ECCB)
  static let saffronContainer = Palette.dynamic(light: 0xFCE6B4, dark: 0x4A3612)
  static let onSaffronContainer = Palette.dynamic(light: 0x6A4300, dark: 0xFCE2A8)
  /// Contours de contrôles : 3,7:1 au moins.
  static let outline = Palette.dynamic(light: 0x8F7B69, dark: 0x9C8A7A, lightHigh: 0x6B5849, darkHigh: 0xB3A190)
  /// Filets décoratifs ; en contraste augmenté, 3:1 au moins pour se voir.
  static let divider = Palette.dynamic(light: 0xEADFCF, dark: 0x3A2F28, lightHigh: 0x8F7B69, darkHigh: 0x9C8A7A)
  /// Bandeaux et emplacements de photo vides.
  static let band = Palette.dynamic(light: 0xF8E6CF, dark: 0x2A211B)
  /// Fond mesuré des photos de #182 (en sombre : carreau tamisé).
  static let photoBackdrop = Palette.dynamic(light: 0xFDF4E6, dark: 0xE4DBCF)

  /// Rayons `kitchen.radius.marche` ; puces et boutons sont des capsules.
  enum Radius {
    static let card: CGFloat = 20
    static let photo: CGFloat = 14
  }

  /// Tailles `kitchen.size` et `kitchen.photo`.
  enum Metrics {
    /// Vignette du plat de la carte « Ce soir » (`photo.tonight`), sans photo pour l'instant.
    static let tonight: CGFloat = 96
    /// Pastille d'un jour de la bande de la semaine (`photo.weekStrip`).
    static let weekStrip: CGFloat = 24
    static let weekDayMinWidth: CGFloat = 44
    static let weekDayMinHeight: CGFloat = 72
    /// Illustration de l'en-tête d'accueil (`illustration.size.home`).
    static let homeIllustration: CGFloat = 104
    static let progressHeight: CGFloat = 8
    /// Vignette d'une carte de plat de l'écran Menus (`photo.dishCard`), qui suit le texte jusqu'à `dishCardMax`.
    static let dishCard: CGFloat = 58
    static let dishCardMax: CGFloat = 88
    /// Bandeau photo d'une carte de la vue jour (`photo.dayCard.bandHeight`).
    static let dayBand: CGFloat = 118
    /// Marque « ingrédients » d'une vignette composée (`photo.dishComposite.mark`), dès `markMinSize`.
    static let mark: CGFloat = 16
    static let markMinSize: CGFloat = 44
    /// Illustrations `freeEvening` et `emptyCalendar` (`illustration.size`).
    static let freeEvening: CGFloat = 40
    static let emptyCalendar: CGFloat = 200
    /// Grand numéro de la vue jour (`type.dayNumber`), relatif à `.largeTitle`.
    static let dayNumber: CGFloat = 56
    /// Vignette composée de l'en-tête de recette, dans son bandeau (`photo.recipeHeader`).
    static let recipeHeader: CGFloat = 150
    /// Case d'un ingrédient et numéro d'une étape (`size.checkBox`, `size.stepNumber`), qui suivent le texte jusqu'à
    /// `checkBoxMax`.
    static let checkBox: CGFloat = 28
    static let stepNumber: CGFloat = 32
    static let checkBoxMax: CGFloat = 48
    /// Anneau de progression d'un en-tête de section de la recette.
    static let progressRing: CGFloat = 22
    /// Illustration de la fin de recette (`illustration.size.recipeDone`).
    static let recipeDone: CGFloat = 220
  }

  /// Typographie `kitchen.type`, sur les styles de texte (Dynamic Type). Titres en SF Pro Rounded (Marché).
  enum Font {
    /// « Bonsoir », au-dessus de la date.
    static let greeting = SwiftUI.Font.subheadline.weight(.semibold)
    /// Date du jour, en tête de l'accueil.
    static let dateTitle = SwiftUI.Font.system(.largeTitle, design: .rounded).weight(.heavy)
    /// Titre de section (« Cette semaine »).
    static let sectionTitle = SwiftUI.Font.system(.title3, design: .rounded).weight(.heavy)
    /// Nom du plat de la carte « Ce soir ».
    static let tonightTitle = SwiftUI.Font.system(.title2, design: .rounded).weight(.heavy)
    static let dishName = SwiftUI.Font.headline
    /// Surtitre en capitales (« CE SOIR »), à l'accent.
    static let kicker = SwiftUI.Font.caption.weight(.heavy)
    static let meta = SwiftUI.Font.subheadline
    static let chip = SwiftUI.Font.footnote.weight(.bold)
    /// Titre d'un jour dans l'écran Menus (« Mercredi 10 »).
    static let dayTitle = SwiftUI.Font.system(.headline, design: .rounded).weight(.heavy)
    /// Titre de la recette, sous son bandeau (`type.recipeTitle`).
    static let recipeTitle = SwiftUI.Font.system(.title, design: .rounded).weight(.heavy)
    /// Titre d'écran (« Cette semaine », état vide).
    static let screenTitle = SwiftUI.Font.system(.title, design: .rounded).weight(.heavy)
  }
}
