import SwiftUI

// La feuille de dictée est non modale (maquette #262 : on peut défiler et cocher dessous). Une autre présentation
// demandée pendant ce temps, depuis la liste (appui long, « Partager ») ou par l'app (erreur, fin de visite, accès
// perdu), serait refusée par SwiftUI : une feuille est déjà présentée. Elle attend donc : l'écran ferme la dictée sans
// rien ajouter, puis la présentation s'ouvre une fois la feuille partie (`onDismiss`).
extension Binding {
  /// Présentation retenue tant que `held` est vrai : SwiftUI la voit fermée, l'état demandé est gardé.
  func held<Wrapped>(_ held: Bool) -> Binding<Wrapped?> where Value == Wrapped? {
    Binding<Wrapped?>(get: { held ? nil : wrappedValue }, set: { wrappedValue = $0 })
  }
}

extension Binding where Value == Bool {
  /// Présentation retenue tant que `held` est vrai.
  func held(_ held: Bool) -> Binding<Bool> {
    Binding(get: { !held && wrappedValue }, set: { wrappedValue = $0 })
  }
}
