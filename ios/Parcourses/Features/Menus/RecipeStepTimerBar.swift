import SwiftUI
import UIKit

struct RecipeStepTimerBar: View {
  let timer: RecipeStepTimer
  let index: Int
  /// Notifications ou alarmes refusées : le minuteur ne sonnera pas, ou pas en mode silencieux, et la barre le dit tant
  /// qu'il est en cours.
  var alerts = RecipeAlertState.alarm
  /// « Changer la sonnerie » : la recette ouvre la feuille, qui survit ainsi à la fin ou à l'arrêt du minuteur.
  let changeSound: () -> Void

  @Environment(\.openURL) private var openURL

  var body: some View {
    TimelineView(.periodic(from: .now, by: 1)) { context in
      let remaining = timer.remainingSeconds(at: context.date)
      VStack(alignment: .leading, spacing: 4) {
        progress(remaining, at: context.date)
        if remaining > 0 { soundButton }
        if remaining > 0 {
          switch alerts {
          case .alarm, .notification: EmptyView()
          case .alarmsRefused:
            settingsButton(
              "Alarmes désactivées : muet en mode silencieux · Réglages", hint: "Ouvre les réglages de Parcourses",
              url: UIApplication.openSettingsURLString
            )
            .accessibilityIdentifier("recipe.timer.alarmsRefused.\(index)")
          case .off:
            settingsButton(
              "Notifications désactivées · Réglages", hint: "Ouvre les réglages de notification de Parcourses",
              url: UIApplication.openNotificationSettingsURLString
            )
            .accessibilityIdentifier("recipe.timer.alertsOff.\(index)")
          }
        }
      }
    }
  }

  /// Réglage de la sonnerie, depuis un minuteur en cours (#308).
  private var soundButton: some View {
    Button(action: changeSound) {
      Text("Changer la sonnerie")
        .font(.subheadline)
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(.rect)
    }
    .buttonStyle(.plain)
    .foregroundStyle(Kitchen.accent)
    .accessibilityIdentifier("recipe.timer.sound.\(index)")
  }

  private func settingsButton(_ title: String, hint: String, url: String) -> some View {
    Button {
      if let url = URL(string: url) { openURL(url) }
    } label: {
      Text(title)
        .font(.subheadline)
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(.rect)
    }
    .buttonStyle(.plain)
    .foregroundStyle(Kitchen.ink)
    .underline()
    .accessibilityHint(hint)
  }

  private func progress(_ remaining: Int, at date: Date) -> some View {
    ProgressView(value: timer.elapsedFraction(at: date)) {
      Text(remaining == 0 ? "Terminé" : Self.display(remaining))
        .font(.subheadline.monospacedDigit())
        .foregroundStyle(Kitchen.ink)
    }
    .tint(Kitchen.ink)
    .accessibilityLabel("Minuteur de l’étape \(index + 1)")
    .accessibilityValue(remaining == 0 ? "Terminé" : Self.spoken(remaining))
    .accessibilityIdentifier("recipe.timer.\(index)")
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

/// « Minuteur arrêté » (#229) : une modification du calendrier a arrêté un minuteur en cours. Posé en tête de l'écran
/// ouvert (onglets et recette), jusqu'à « OK » ; une alerte se heurterait à celle de la recette retirée du menu.
private struct StoppedTimersBanner: ViewModifier {
  let model: MenusModel

  func body(content: Content) -> some View {
    content.safeAreaInset(edge: .top, spacing: 0) {
      if !model.stoppedTimers.isEmpty {
        HStack(alignment: .top, spacing: Space.s) {
          VStack(alignment: .leading, spacing: 4) {
            Text(model.stoppedTimers.count > 1 ? "Minuteurs arrêtés" : "Minuteur arrêté").font(.headline)
            ForEach(model.stoppedTimers) { Text($0.message).font(.subheadline) }
          }
          .accessibilityElement(children: .combine)
          .accessibilityIdentifier("recipe.timer.stopped")
          Spacer(minLength: 0)
          Button("OK") { model.stoppedTimers = [] }
            .bold()
            .frame(minWidth: 44, minHeight: 44)
            .accessibilityIdentifier("recipe.timer.stopped.ok")
        }
        .foregroundStyle(Kitchen.ink)
        .padding()
        .background(Kitchen.card, in: .rect(cornerRadius: 14))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Kitchen.divider, lineWidth: 1))
        .padding(.horizontal)
        .padding(.vertical, 8)
      }
    }
  }
}

extension View {
  func stoppedTimersBanner(_ model: MenusModel) -> some View {
    modifier(StoppedTimersBanner(model: model)).modifier(RingingTimersBanner())
  }
}
