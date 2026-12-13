import SwiftUI

struct RecipeStepTimerBar: View {
  let timer: RecipeStepTimer
  let index: Int

  var body: some View {
    TimelineView(.periodic(from: .now, by: 1)) { context in
      let remaining = timer.remainingSeconds(at: context.date)
      ProgressView(value: timer.elapsedFraction(at: context.date)) {
        Text(remaining == 0 ? "Terminé" : Self.display(remaining))
          .font(.subheadline.monospacedDigit())
          .foregroundStyle(Kitchen.ink)
      }
      .tint(Kitchen.ink)
      .accessibilityLabel("Minuteur de l’étape \(index + 1)")
      .accessibilityValue(remaining == 0 ? "Terminé" : Self.spoken(remaining))
      .accessibilityIdentifier("recipe.timer.\(index)")
    }
  }

  private static func display(_ seconds: Int) -> String {
    let hours = seconds / 3600
    let minutes = seconds / 60 % 60
    let rest = seconds % 60
    return hours > 0
      ? String(format: "%d:%02d:%02d", hours, minutes, rest)
      : String(format: "%d:%02d", minutes, rest)
  }

  private static func spoken(_ seconds: Int) -> String {
    let formatter = DateComponentsFormatter()
    formatter.allowedUnits = [.hour, .minute, .second]
    formatter.unitsStyle = .full
    var calendar = Calendar.current
    calendar.locale = Locale(identifier: "fr")
    formatter.calendar = calendar
    return formatter.string(from: Double(seconds)) ?? "\(seconds) secondes"
  }
}
