import SwiftUI
import UIKit

/// Écoute d'une sonnerie avant de la choisir : une seule à la fois, toujours à la demande.
@MainActor @Observable final class RecipeSoundPreview {
  static let shared = RecipeSoundPreview(player: RecipeAlarmPlayer())

  private(set) var playing: RecipeAlarmSound?
  @ObservationIgnored private let player: any RecipeAlarmPlaying

  init(player: any RecipeAlarmPlaying) { self.player = player }

  func toggle(_ sound: RecipeAlarmSound) {
    let wasPlaying = playing
    stop()
    // Un minuteur sonne déjà dans l'app : l'écoute attendra.
    guard wasPlaying != sound, RecipeTimerRinger.shared.ringing.isEmpty else { return }
    playing = sound
    player.start(sound) { [weak self] plays in
      if !plays, self?.playing == sound { self?.playing = nil }
    }
  }

  func stop() {
    guard playing != nil else { return }
    playing = nil
    player.stop()
  }
}

/// « Minuteurs de recette » (#308) : la sonnerie, et ce que le téléphone autorise. Ouvert depuis Compte ou depuis un
/// minuteur en cours. Android : `RecipeAlarmSettingsScreen`.
struct RecipeAlarmSettingsView: View {
  @State private var sound = RecipeAlarmSettings.sound()
  @State private var alerts = RecipeAlertState.alarm
  @State private var preview = RecipeSoundPreview.shared
  @Environment(\.openURL) private var openURL
  @Environment(\.scenePhase) private var scenePhase

  var body: some View {
    List {
      if let notice {
        Section {
          VStack(alignment: .leading, spacing: Space.xs) {
            Text(notice.title).font(.headline)
            Text(notice.text).font(.subheadline).fixedSize(horizontal: false, vertical: true)
          }
          .foregroundStyle(Kitchen.ink)
          .accessibilityElement(children: .combine)
          .accessibilityIdentifier("recipeAlarm.notice")
          if let settings = notice.settings {
            Button("Ouvrir les réglages") {
              if let url = URL(string: settings) { openURL(url) }
            }
            .foregroundStyle(Kitchen.accent)
            .frame(minHeight: 44)
          }
        }
        .kitchenRow()
      }
      Section {
        ForEach(RecipeAlarmSound.allCases) { row($0) }
      } header: {
        Text("Sonnerie")
      } footer: {
        Text("Vaut aussi pour les minuteurs en cours. Sur cet appareil.").fixedSize(horizontal: false, vertical: true)
      }
      .kitchenRow()
    }
    .ticketBackground()
    .navigationTitle("Minuteurs de recette")
    .navigationBarTitleDisplayMode(.inline)
    .marketListSurface()
    .task(id: scenePhase) {
      if scenePhase == .active { alerts = await RecipeTimerAlarms.shared.alertState() } else { preview.stop() }
    }
    .onDisappear { preview.stop() }
  }

  private func row(_ item: RecipeAlarmSound) -> some View {
    HStack(spacing: Space.s) {
      Button {
        sound = item
        RecipeAlarmSettings.setSound(item)
      } label: {
        HStack(spacing: Space.s) {
          Image(systemName: sound == item ? "checkmark.circle.fill" : "circle")
            .foregroundStyle(sound == item ? Kitchen.accent : Kitchen.outline)
            .accessibilityHidden(true)
          Text(item.title).foregroundStyle(Kitchen.ink)
          Spacer(minLength: 0)
        }
        .frame(minHeight: 44)
        .contentShape(.rect)
      }
      .accessibilityAddTraits(sound == item ? .isSelected : [])
      .accessibilityIdentifier("recipeAlarm.sound.\(item.rawValue)")
      Button {
        preview.toggle(item)
      } label: {
        Image(systemName: preview.playing == item ? "stop.fill" : "play.fill")
          .foregroundStyle(Kitchen.accent)
          .frame(width: 44, height: 44)
          .contentShape(.rect)
      }
      .accessibilityLabel("\(preview.playing == item ? "Arrêter" : "Écouter") \(item.title)")
      .accessibilityIdentifier("recipeAlarm.play.\(item.rawValue)")
    }
    // Deux boutons dans la ligne : sans style propre, `List` les déclencherait ensemble.
    .buttonStyle(.plain)
  }

  private var notice: (title: String, text: String, settings: String?)? {
    switch alerts {
    case .alarm: nil
    case .notification:
      (
        "Pas d’alarme sur cette version d’iOS",
        "La fin d’un minuteur sonne 28 secondes, avec deux rappels. Elle reste muette en mode silencieux, sauf si "
          + "Parcourses est ouverte.", nil
      )
    case .alarmsRefused:
      (
        "Alarmes non autorisées",
        "La fin d’un minuteur s’affiche en notification, muette en mode silencieux, sauf si Parcourses est ouverte.",
        UIApplication.openSettingsURLString
      )
    case .off:
      (
        "Alarmes et notifications non autorisées", "Un minuteur ne sonnera pas : son décompte reste dans la recette.",
        UIApplication.openNotificationSettingsURLString
      )
    }
  }
}

struct RecipeAlarmSettingsLink: View {
  var body: some View {
    NavigationLink {
      RecipeAlarmSettingsView()
    } label: {
      HStack {
        Image(systemName: "timer").foregroundStyle(Kitchen.accent).accessibilityHidden(true)
        Text("Minuteurs de recette").foregroundStyle(Kitchen.ink)
      }.touchTarget()
    }
    .accessibilityIdentifier("recipeAlarmSettings")
  }
}
