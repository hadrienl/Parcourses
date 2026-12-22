import SwiftUI
import UIKit

/// Feuilles ouvertes par-dessus la racine ou le mode courses. Une notification de recette (#235) doit s'afficher quelle
/// que soit la feuille en place : SwiftUI n'en présente pas une seconde depuis la même vue. Chaque écran garde l'état de
/// ses feuilles ; les fermer par UIKit évite de tous les relier à la racine, et SwiftUI remet leur état à jour.
@MainActor enum PresentedSheets {
  /// Vues dont la fermeture perdrait quelque chose : voir `holdsSheet(when:)`.
  private static var holds: Set<UUID> = []

  fileprivate static func setHold(_ id: UUID, _ active: Bool) {
    if active { holds.insert(id) } else { holds.remove(id) }
  }

  /// Vrai tant qu'une présentation doit rester : saisie non enregistrée ou secret affiché, alerte sans réponse, feuille
  /// non fermable (opération de compte, liste retirée pendant les courses) ou animation en cours.
  static func areLocked(overShopping: Bool) -> Bool {
    guard holds.isEmpty else { return true }
    guard let base = base(overShopping: overShopping), !base.isBeingPresented, !base.isBeingDismissed else {
      return true
    }
    return chain(above: base).contains { controller in
      if controller is UIAlertController || controller.isModalInPresentation { return true }
      if controller.isBeingPresented || controller.isBeingDismissed { return true }
      guard let presentation = controller.presentationController else { return false }
      return presentation.delegate?.presentationControllerShouldDismiss?(presentation) == false
    }
  }

  /// Ferme tout ce qui est au-dessus de la racine, ou du mode courses, et attend la fin de l'animation.
  static func close(overShopping: Bool) async {
    guard let base = base(overShopping: overShopping), base.presentedViewController != nil else { return }
    await withCheckedContinuation { continuation in
      base.dismiss(animated: UIView.areAnimationsEnabled) { continuation.resume() }
    }
  }

  /// Racine de la fenêtre, ou plein écran des courses, première présentation au-dessus d'elle.
  private static func base(overShopping: Bool) -> UIViewController? {
    let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
    let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
    let root =
      scene?.windows.first(where: \.isKeyWindow)?.rootViewController ?? scene?.windows.first?.rootViewController
    return overShopping ? root?.presentedViewController : root
  }

  private static func chain(above base: UIViewController) -> [UIViewController] {
    Array(sequence(first: base, next: \.presentedViewController).dropFirst())
  }
}

extension View {
  /// Tant que `active` est vrai, l'app ne ferme pas d'elle-même la feuille de cette vue. La personne, elle, le peut
  /// toujours : ce n'est pas `interactiveDismissDisabled`.
  func holdsSheet(when active: Bool) -> some View { modifier(SheetHold(active: active)) }
}

private struct SheetHold: ViewModifier {
  let active: Bool
  @State private var id = UUID()

  func body(content: Content) -> some View {
    content
      .onAppear { PresentedSheets.setHold(id, active) }
      .onChange(of: active) { _, active in PresentedSheets.setHold(id, active) }
      .onDisappear { PresentedSheets.setHold(id, false) }
  }
}
