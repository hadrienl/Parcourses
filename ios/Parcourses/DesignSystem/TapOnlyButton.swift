import SwiftUI

/// Durée de l'appui en cours ou du dernier appui, relevée par le style du bouton (`isPressed`), pour qu'un appui long
/// n'agisse jamais (#181).
///
/// Une ligne du mode courses est un `Button` muni d'un `.contextMenu`. Quand le menu s'ouvre, le système annule le
/// toucher du bouton. Quand il ne s'ouvre pas (ligne qui bouge sous le doigt, appui non reconnu, constaté en CI sur
/// iOS 18, run 48715905138), le bouton agit au relâcher, quelle que soit la durée de l'appui : l'appui long cochait ou
/// décochait l'article. Au-delà de `longPress`, la durée du système pour un appui long, l'action est ignorée.
///
/// VoiceOver, Contrôle de sélection et le clavier activent le bouton sans le presser : aucune durée n'est relevée, et
/// l'action passe.
@MainActor
final class PressHold {
  /// Durée d'un appui long pour le système (`UILongPressGestureRecognizer.minimumPressDuration`).
  static let longPress: TimeInterval = 0.5
  /// Délai au-delà duquel un relâcher n'est plus celui de l'action en cours : une activation plus tardive (VoiceOver)
  /// ne lui est pas rattachée.
  static let releaseWindow: TimeInterval = 0.5

  private var began: Date?
  private var heldFor: TimeInterval = 0
  private var released: Date?

  /// Le style signale chaque changement de `isPressed`.
  func pressChanged(_ isPressed: Bool, at now: Date = .now) {
    if isPressed {
      began = now
      released = nil
    } else if let began {
      heldFor = now.timeIntervalSince(began)
      released = now
      self.began = nil
    }
  }

  /// L'action du bouton peut-elle s'exécuter ? Selon l'ordre des mises à jour, le relâcher est déjà relevé ou non :
  /// les deux cas sont lus.
  func allowsAction(at now: Date = .now) -> Bool {
    defer {
      began = nil
      released = nil
    }
    if let began { return now.timeIntervalSince(began) < Self.longPress }
    guard let released, now.timeIntervalSince(released) < Self.releaseWindow else { return true }
    return heldFor < Self.longPress
  }
}

/// Bouton de ligne qui n'agit qu'au toucher, jamais sur un appui long (voir `PressHold`). Le style n'atténue rien.
/// `lanePressed` : la ligne du fil, dont le couloir s'enfonce au toucher (`\.lanePressed`) ; sinon, aucun effet
/// visuel, comme `.plain`.
struct TapOnlyButton<Label: View>: View {
  var lanePressed = false
  let action: () -> Void
  @ViewBuilder let label: () -> Label

  @State private var hold = PressHold()

  var body: some View {
    Button {
      if hold.allowsAction() { action() }
    } label: {
      label()
    }
    .buttonStyle(TapOnlyStyle(hold: hold, lanePressed: lanePressed))
  }
}

private struct TapOnlyStyle: ButtonStyle {
  let hold: PressHold
  let lanePressed: Bool

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .environment(\.lanePressed, lanePressed && configuration.isPressed)
      .onChange(of: configuration.isPressed) { _, isPressed in hold.pressChanged(isPressed) }
  }
}
