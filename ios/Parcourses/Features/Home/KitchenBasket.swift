import SwiftUI

/// Panier de l'accueil et de la vue d'un jour (#285) : contenu du mois en cours, et accessoire autour d'une fête, posé
/// dessus dans le même cadre. Décoratif.
struct KitchenBasket: View {
  let width: CGFloat
  var look: MonthlyLook = MonthlyTheme.shared.look

  var body: some View {
    ZStack {
      ForEach(Self.images(look), id: \.self) { Image($0).resizable().scaledToFit() }
    }
    .frame(width: width)
    .accessibilityHidden(true)
  }

  static func images(_ look: MonthlyLook) -> [String] {
    let basket = look.palette == .base ? "kitchen.home" : "kitchen.basket.\(look.palette.rawValue)"
    return [basket] + (look.celebration.map { ["kitchen.basket.\($0.rawValue)"] } ?? [])
  }
}
