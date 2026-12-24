import ActivityKit
import AlarmKit
import AppIntents
import SwiftUI
import UIKit
import WidgetKit

/// Décompte d'un minuteur de recette (#308). AlarmKit l'exige : sans lui, le système peut supprimer l'alarme sans la
/// faire sonner. Pas de pause, comme dans la recette (#229) ; l'alerte finale, elle, est dessinée par le système.
@available(iOS 26.0, *)
struct RecipeTimerLiveActivity: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: AlarmAttributes<RecipeAlarmMetadata>.self) { context in
      TimerLockScreenView(metadata: context.attributes.metadata, state: context.state)
        .padding(Space.m)
        .activityBackgroundTint(Kitchen.card)
        .activitySystemActionForegroundColor(Kitchen.ink)
    } dynamicIsland: { context in
      let metadata = context.attributes.metadata
      return DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          TimerTitle(metadata: metadata).environment(\.colorScheme, .dark)
        }
        DynamicIslandExpandedRegion(.trailing) {
          TimerCountdown(state: context.state)
            .font(.title2.weight(.semibold))
            .environment(\.colorScheme, .dark)
        }
        DynamicIslandExpandedRegion(.bottom) {
          StopTimerButton(metadata: metadata, state: context.state).environment(\.colorScheme, .dark)
        }
      } compactLeading: {
        Image(systemName: "timer").foregroundStyle(timerIslandAccent).accessibilityLabel("Minuteur")
      } compactTrailing: {
        TimerCountdown(state: context.state)
          .frame(maxWidth: 56)
          .foregroundStyle(timerIslandAccent)
      } minimal: {
        Image(systemName: "timer").foregroundStyle(timerIslandAccent).accessibilityLabel("Minuteur de recette")
      }
      .keylineTint(timerIslandAccent)
    }
  }
}

/// La Dynamic Island est toujours noire : l'accent y prend sa valeur sombre.
private let timerIslandAccent = Color(
  uiColor: UIColor(Kitchen.accent).resolvedColor(with: UITraitCollection(userInterfaceStyle: .dark)))

@available(iOS 26.0, *)
private struct TimerLockScreenView: View {
  let metadata: RecipeAlarmMetadata?
  let state: AlarmPresentationState
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    VStack(alignment: .leading, spacing: Space.s) {
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
      layout {
        TimerTitle(metadata: metadata).frame(maxWidth: .infinity, alignment: .leading)
        TimerCountdown(state: state).font(.title.weight(.semibold))
      }
      if case .countdown(let countdown) = state.mode {
        let start = min(metadata?.startedAt ?? countdown.startDate, countdown.fireDate)
        ProgressView(timerInterval: start...countdown.fireDate, countsDown: false) {
          EmptyView()
        } currentValueLabel: {
          EmptyView()
        }
        .tint(Kitchen.accent)
        .accessibilityHidden(true)
      }
      StopTimerButton(metadata: metadata, state: state)
    }
    .foregroundStyle(Kitchen.ink)
  }
}

@available(iOS 26.0, *)
private struct TimerTitle: View {
  let metadata: RecipeAlarmMetadata?

  var body: some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(metadata?.recipe ?? "Minuteur de recette").font(.headline).lineLimit(1)
      if let number = metadata?.stepNumber {
        Text("Étape \(number)").font(.subheadline).foregroundStyle(Kitchen.inkMuted)
      }
    }
    .accessibilityElement(children: .combine)
  }
}

@available(iOS 26.0, *)
private struct TimerCountdown: View {
  let state: AlarmPresentationState

  var body: some View {
    if case .countdown(let countdown) = state.mode {
      Text(timerInterval: countdown.startDate...max(countdown.startDate, countdown.fireDate), countsDown: true)
        .monospacedDigit()
        .multilineTextAlignment(.trailing)
        .lineLimit(1)
        .minimumScaleFactor(0.7)
    } else {
      Text("Terminé").lineLimit(1).minimumScaleFactor(0.7)
    }
  }
}

@available(iOS 26.0, *)
private struct StopTimerButton: View {
  let metadata: RecipeAlarmMetadata?
  let state: AlarmPresentationState

  var body: some View {
    if case .countdown = state.mode, let metadata {
      Button(intent: StopRecipeTimerIntent(timerId: state.alarmID, accountId: metadata.accountId)) {
        Text("Arrêter le minuteur").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
      }
      .buttonStyle(.bordered)
      .tint(Kitchen.accent)
    }
  }
}
