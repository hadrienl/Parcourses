import Foundation
import Testing

@testable import Parcourses

/// Garde du toucher des lignes du mode courses (#181) : un appui long n'agit jamais, un toucher et une activation sans
/// appui (VoiceOver, clavier) agissent.
@MainActor
struct PressHoldTests {
  private let t0 = Date(timeIntervalSinceReferenceDate: 1_000)

  private func at(_ seconds: TimeInterval) -> Date { t0.addingTimeInterval(seconds) }

  @Test func aShortTapActsWhetherTheReleaseIsSeenBeforeOrAfterTheAction() {
    let released = PressHold()
    released.pressChanged(true, at: at(0))
    released.pressChanged(false, at: at(0.12))
    #expect(released.allowsAction(at: at(0.13)))

    let pending = PressHold()
    pending.pressChanged(true, at: at(0))
    #expect(pending.allowsAction(at: at(0.12)))
  }

  @Test func aLongPressNeverActsWhetherTheReleaseIsSeenBeforeOrAfterTheAction() {
    let released = PressHold()
    released.pressChanged(true, at: at(0))
    released.pressChanged(false, at: at(1.2))
    #expect(!released.allowsAction(at: at(1.21)))

    let pending = PressHold()
    pending.pressChanged(true, at: at(0))
    #expect(!pending.allowsAction(at: at(1.2)))
  }

  @Test func anActivationWithoutPressActs() {
    #expect(PressHold().allowsAction(at: at(0)))
  }

  /// Menu ouvert : le système annule le toucher du bouton, sans action. Une activation VoiceOver plus tardive agit.
  @Test func aLaterActivationIsNotTiedToAnEarlierLongPress() {
    let hold = PressHold()
    hold.pressChanged(true, at: at(0))
    hold.pressChanged(false, at: at(0.8))
    #expect(hold.allowsAction(at: at(3)))
  }

  /// Chaque décision vaut pour un seul appui : l'activation suivante, sans appui, agit.
  @Test func aRefusedLongPressDoesNotBlockTheNextActivation() {
    let hold = PressHold()
    hold.pressChanged(true, at: at(0))
    hold.pressChanged(false, at: at(1.2))
    #expect(!hold.allowsAction(at: at(1.21)))
    #expect(hold.allowsAction(at: at(1.25)))
  }
}
