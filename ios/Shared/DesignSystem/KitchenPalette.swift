import SwiftUI

// Palettes du mois (#285). Valeurs de `shared/test-vectors/monthly-theme/001-palettes.json`, communes avec Android et
// comparées à ce fichier par `MonthlyThemeTests`. Les couleurs qui portent un sens (herbe, safran, rouge, rayons) et
// l'encre ne changent pas : elles restent dans `Kitchen`.

/// Thème de base (« Marché »), puis un thème par mois.
nonisolated enum KitchenPalette: String, CaseIterable, Sendable {
  case base
  case january, february, march, april, may, june
  case july, august, september, october, november, december

  /// `month` : de 1 à 12.
  init(month: Int) { self = Self.allCases[month] }

  var colors: KitchenPaletteColors {
    switch self {
    case .base: .base
    case .january: .january
    case .february: .february
    case .march: .march
    case .april: .april
    case .may: .may
    case .june: .june
    case .july: .july
    case .august: .august
    case .september: .september
    case .october: .october
    case .november: .november
    case .december: .december
    }
  }
}

/// Jetons de `Kitchen` qui suivent le mois.
nonisolated struct KitchenPaletteColors: Sendable {
  let canvas: Color
  let card: Color
  let band: Color
  let divider: Color
  let photoBackdrop: Color
  let accent: Color
  let onAccent: Color
  let accentContainer: Color
  let onAccentContainer: Color

  /// Valeurs claire, puis sombre ; `accentHigh` : accent clair en contraste augmenté.
  fileprivate init(
    canvas: (UInt32, UInt32), card: (UInt32, UInt32), band: (UInt32, UInt32), divider: (UInt32, UInt32),
    photoBackdrop: (UInt32, UInt32), accent: (UInt32, UInt32), accentHigh: UInt32, onAccent: (UInt32, UInt32),
    accentContainer: (UInt32, UInt32), onAccentContainer: (UInt32, UInt32)
  ) {
    self.canvas = Palette.dynamic(light: canvas.0, dark: canvas.1)
    self.card = Palette.dynamic(light: card.0, dark: card.1)
    self.band = Palette.dynamic(light: band.0, dark: band.1)
    // Contraste augmenté : le même filet toute l'année, 3:1 au moins.
    self.divider = Palette.dynamic(light: divider.0, dark: divider.1, lightHigh: 0x8F7B69, darkHigh: 0x9C8A7A)
    self.photoBackdrop = Palette.dynamic(light: photoBackdrop.0, dark: photoBackdrop.1)
    self.accent = Palette.dynamic(light: accent.0, dark: accent.1, lightHigh: accentHigh)
    self.onAccent = Palette.dynamic(light: onAccent.0, dark: onAccent.1)
    self.accentContainer = Palette.dynamic(light: accentContainer.0, dark: accentContainer.1)
    self.onAccentContainer = Palette.dynamic(light: onAccentContainer.0, dark: onAccentContainer.1)
  }
}

/// Créées une fois : `Kitchen` les relit à chaque rendu.
nonisolated extension KitchenPaletteColors {
  static let base = KitchenPaletteColors(
    canvas: (0xFBF3E6, 0x1B1512), card: (0xFFFDF8, 0x271F1A),
    band: (0xF8E6CF, 0x2A211B), divider: (0xEADFCF, 0x3A2F28),
    photoBackdrop: (0xFDF4E6, 0xE4DBCF),
    accent: (0xB93A12, 0xFF9468), accentHigh: 0x8F2A0A,
    onAccent: (0xFFFFFF, 0x3A1203),
    accentContainer: (0xFBDCCB, 0x5A2814),
    onAccentContainer: (0x6E1F05, 0xFFDCCB))
  static let january = KitchenPaletteColors(
    canvas: (0xEAF5FD, 0x10171C), card: (0xF9FDFF, 0x192228),
    band: (0xDAEAF7, 0x1D262C), divider: (0xD4E2EC, 0x2A343C),
    photoBackdrop: (0xECF6FD, 0xE4DBCF),
    accent: (0x29599F, 0x95B3F1), accentHigh: 0x254F8D,
    onAccent: (0xFFFFFF, 0x0B1F3B),
    accentContainer: (0xD3E4FE, 0x233B5E),
    onAccentContainer: (0x15396D, 0xD6E6FE))
  static let february = KitchenPaletteColors(
    canvas: (0xF5F0FD, 0x18141C), card: (0xFDFBFE, 0x221E27),
    band: (0xECE4F7, 0x26222C), divider: (0xE3DCEC, 0x35303C),
    photoBackdrop: (0xF7F2FE, 0xE4DBCF),
    accent: (0x5739A5, 0xB4A8F5), accentHigh: 0x4F3594,
    onAccent: (0xFFFFFF, 0x201939),
    accentContainer: (0xE2DFFE, 0x3B3163),
    onAccentContainer: (0x402A7B, 0xE4E0FF))
  static let march = KitchenPaletteColors(
    canvas: (0xFAF4D4, 0x19160A), card: (0xFEFCF6, 0x242112),
    band: (0xF3E9B9, 0x282516), divider: (0xE9E1B9, 0x373321),
    photoBackdrop: (0xFBF5D9, 0xE4DBCF),
    accent: (0x8B5C00, 0xE5A74B), accentHigh: 0x6E4700,
    onAccent: (0xFFFFFF, 0x2E1B00),
    accentContainer: (0xF6DFC2, 0x4E350F),
    onAccentContainer: (0x513400, 0xF7E1C4))
  static let april = KitchenPaletteColors(
    canvas: (0xFEEEF2, 0x1C1316), card: (0xFFFBFC, 0x281D20),
    band: (0xFAE0E7, 0x2C2124), divider: (0xEFD9DF, 0x3D2E32),
    photoBackdrop: (0xFEF0F4, 0xE4DBCF),
    accent: (0xB3306E, 0xF197B9), accentHigh: 0x921F57,
    onAccent: (0xFFFFFF, 0x341120),
    accentContainer: (0xFED7E4, 0x5C253C),
    onAccentContainer: (0x710A40, 0xFFD9E5))
  static let may = KitchenPaletteColors(
    canvas: (0xEDF7E6, 0x131810), card: (0xFAFDF8, 0x1D2219),
    band: (0xDFEDD5, 0x21271C), divider: (0xD8E4D0, 0x2E3629),
    photoBackdrop: (0xEFF8E9, 0xE4DBCF),
    accent: (0x8548BA, 0xC9A1F3), accentHigh: 0x6B3598,
    onAccent: (0xFFFFFF, 0x261735),
    accentContainer: (0xEBDBFF, 0x462D5D),
    onAccentContainer: (0x502176, 0xECDDFD))
  static let june = KitchenPaletteColors(
    canvas: (0xFFEFEC, 0x1D1312), card: (0xFEFBFB, 0x291D1B),
    band: (0xFDE0DC, 0x2D211F), divider: (0xF2D9D6, 0x3E2F2C),
    photoBackdrop: (0xFFF1EF, 0xE4DBCF),
    accent: (0xB91C52, 0xFD92A7), accentHigh: 0x9C1043,
    onAccent: (0xFFFFFF, 0x36111A),
    accentContainer: (0xFFD7DD, 0x5E2432),
    onAccentContainer: (0x76002F, 0xFEDADF))
  static let july = KitchenPaletteColors(
    canvas: (0xFCF2DA, 0x1A160B), card: (0xFFFCF5, 0x252013),
    band: (0xF6E7C2, 0x292417), divider: (0xEBDFC0, 0x393222),
    photoBackdrop: (0xFDF4DE, 0xE4DBCF),
    accent: (0x4B54BF, 0xA0AEF3), accentHigh: 0x3E45A2,
    onAccent: (0xFFFFFF, 0x171C3B),
    accentContainer: (0xDAE1FF, 0x2E3566),
    onAccentContainer: (0x2B2F7F, 0xDDE3FE))
  static let august = KitchenPaletteColors(
    canvas: (0xFBF2E3, 0x1A150E), card: (0xFEFCF7, 0x252016),
    band: (0xF4E6D0, 0x2A241A), divider: (0xE9DECC, 0x393226),
    photoBackdrop: (0xFCF3E6, 0xE4DBCF),
    accent: (0x006B8F, 0x67BCE4), accentHigh: 0x015674,
    onAccent: (0xFFFFFF, 0x002331),
    accentContainer: (0xC8E9FA, 0x134053),
    onAccentContainer: (0x004057, 0xC7EBFD))
  static let september = KitchenPaletteColors(
    canvas: (0xFEF0E4, 0x1B140E), card: (0xFEFBF9, 0x271F17),
    band: (0xF9E4D2, 0x2C221B), divider: (0xEEDCCE, 0x3C3027),
    photoBackdrop: (0xFFF2E7, 0xE4DBCF),
    accent: (0x782C63, 0xE19DCA), accentHigh: 0x6D2A5A,
    onAccent: (0xFFFFFF, 0x311228),
    accentContainer: (0xFBD7ED, 0x522B46),
    onAccentContainer: (0x5D234D, 0xFADAEE))
  static let october = KitchenPaletteColors(
    canvas: (0xFFF0E2, 0x1D140B), card: (0xFFFBF9, 0x291E13),
    band: (0xFFE2C7, 0x2D2217), divider: (0xF7DABD, 0x3E3022),
    photoBackdrop: (0xFEF2E7, 0xE4DBCF),
    accent: (0x9D4000, 0xFA9B59), accentHigh: 0x873701,
    onAccent: (0xFFFFFF, 0x351404),
    accentContainer: (0xFFDAC9, 0x5C2A10),
    onAccentContainer: (0x652600, 0xFEDCCD))
  static let november = KitchenPaletteColors(
    canvas: (0xFAF1EB, 0x1B1411), card: (0xFEFBFA, 0x271F1A),
    band: (0xF3E5DC, 0x2B221D), divider: (0xE9DDD6, 0x3B302A),
    photoBackdrop: (0xFBF2ED, 0xE4DBCF),
    accent: (0x724529, 0xDBA788), accentHigh: 0x684027,
    onAccent: (0xFFFFFF, 0x351501),
    accentContainer: (0xF4DED1, 0x4C3426),
    onAccentContainer: (0x53311B, 0xFEDDCA))
  static let december = KitchenPaletteColors(
    canvas: (0xEAF6EF, 0x101814), card: (0xF9FDFB, 0x1A231E),
    band: (0xDBEDE2, 0x1D2722), divider: (0xD5E4DB, 0x2A362F),
    photoBackdrop: (0xEDF8F1, 0xE4DBCF),
    accent: (0x900E32, 0xEC9DA3), accentHigh: 0x82132F,
    onAccent: (0xFFFFFF, 0x361116),
    accentContainer: (0xFED8DA, 0x5F252D),
    onAccentContainer: (0x711128, 0xFFDADC))
}
