import AVFoundation
import SwiftUI
import UIKit
import os

/// Minuteur terminé dont la sonnerie joue dans l'app.
nonisolated struct RingingTimer: Identifiable, Equatable, Sendable {
  let id: UUID
  let title: String
  let body: String
  let destination: RecipeDestination?
}

/// Lecteur de la sonnerie, remplacé dans les tests.
@MainActor protocol RecipeAlarmPlaying {
  /// `onResult(false)` : le son ne peut pas jouer maintenant (dictée ou appel en cours). L'ordre des `start` et `stop`
  /// est gardé.
  func start(_ sound: RecipeAlarmSound, onResult: @escaping @MainActor (Bool) -> Void)
  func stop()
}

/// Sonnerie en boucle quand AlarmKit manque (iOS 18) ou est refusé, app ouverte (#308) : elle joue aussi en mode
/// silencieux, jusqu'à « Arrêter ». App en arrière-plan, le système ne la laisse pas jouer : les rappels de
/// `RecipeStepNotifications` prennent le relais.
@MainActor @Observable final class RecipeTimerRinger {
  static let shared = RecipeTimerRinger(player: RecipeAlarmPlayer())

  private(set) var ringing: [RingingTimer] = []
  @ObservationIgnored private let player: any RecipeAlarmPlaying
  @ObservationIgnored private let autoStop: TimeInterval
  @ObservationIgnored private var expirations: [UUID: Task<Void, Never>] = [:]
  @ObservationIgnored private var observers: [any NSObjectProtocol] = []

  init(player: any RecipeAlarmPlaying, autoStop: TimeInterval = RecipeAlarmDefaults.autoStop) {
    self.player = player
    self.autoStop = autoStop
    let center = NotificationCenter.default
    observers = [
      center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) {
        [weak self] _ in MainActor.assumeIsolated { self?.player.stop() }
      },
      // Pas `willEnterForeground` : l'app y est encore en arrière-plan, et le son serait refusé.
      center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) {
        [weak self] _ in MainActor.assumeIsolated { self?.resume() }
      },
      // Appel terminé : la sonnerie reprend.
      center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) {
        [weak self] notification in
        let type = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
        guard type == AVAudioSession.InterruptionType.ended.rawValue else { return }
        MainActor.assumeIsolated { self?.resume() }
      },
      center.addObserver(forName: MicrophoneUse.didEnd, object: nil, queue: .main) {
        [weak self] _ in MainActor.assumeIsolated { self?.resume() }
      },
    ]
  }

  /// Fait sonner `timer` ; `true` si le son joue ici, donc que la notification n'a pas à le jouer aussi.
  func ring(_ timer: RingingTimer) async -> Bool {
    if !ringing.contains(where: { $0.id == timer.id }) {
      ringing.append(timer)
      let autoStop = autoStop
      expirations[timer.id] = Task { [weak self] in
        try? await Task.sleep(for: .seconds(autoStop))
        if !Task.isCancelled { self?.silence([timer.id]) }
      }
    }
    // L'écoute d'une sonnerie dans les réglages laisse la place.
    RecipeSoundPreview.shared.stop()
    return await withCheckedContinuation { result in
      player.start(RecipeAlarmSettings.sound()) { result.resume(returning: $0) }
    }
  }

  /// Coupe ces minuteurs ; le son continue tant qu'un autre sonne.
  func silence(_ ids: [UUID]) {
    guard ringing.contains(where: { ids.contains($0.id) }) else { return }
    for id in ids { expirations.removeValue(forKey: id)?.cancel() }
    ringing.removeAll { ids.contains($0.id) }
    if ringing.isEmpty { player.stop() }
  }

  private func resume() {
    guard !ringing.isEmpty, UIApplication.shared.applicationState != .background else { return }
    player.start(RecipeAlarmSettings.sound()) { _ in }
  }
}

/// Micro pris par la dictée (#166) : la sonnerie ne lui reprend pas la session audio.
nonisolated enum MicrophoneUse {
  private static let state = OSAllocatedUnfairLock(initialState: false)
  static let didEnd = Notification.Name("app.parcourses.microphoneUseDidEnd")

  static func begin() { state.withLock { $0 = true } }

  /// Session audio prise ou rendue par la sonnerie, seulement micro libre ; la dictée attend qu'elle ait fini, puis
  /// pose la sienne. Limite : lancée à cet instant, la dictée fait attendre le fil principal le temps de cet appel.
  /// `false` : micro pris.
  static func whileFree(_ body: () throws -> Void) rethrows -> Bool {
    try state.withLockUnchecked { active in
      if active { return false }
      try body()
      return true
    }
  }

  /// `release` rend la session, seulement si la dictée l'avait prise ; un minuteur qui sonne reprend ensuite.
  static func end(release: () -> Void) {
    let wasActive = state.withLock { active in
      defer { active = false }
      return active
    }
    guard wasActive else { return }
    release()
    NotificationCenter.default.post(name: didEnd, object: nil)
  }
}

/// `AVAudioPlayer` en boucle. La session audio attend le système : tout passe par une file, jamais par le fil principal.
@MainActor final class RecipeAlarmPlayer: RecipeAlarmPlaying {
  nonisolated private final class Loop: @unchecked Sendable {
    /// Lu et écrit sur `queue` seulement.
    var player: AVAudioPlayer?
    /// Commune à l'alarme et à l'écoute des réglages : la fin de l'une ne coupe pas la session prise par l'autre.
    static let queue = DispatchQueue(label: "app.parcourses.recipe-ringer", qos: .userInitiated)
  }
  private let loop = Loop()

  func start(_ sound: RecipeAlarmSound, onResult: @escaping @MainActor (Bool) -> Void) {
    guard let url = Bundle.main.url(forResource: sound.fileName, withExtension: nil) else { return onResult(false) }
    let loop = loop
    Loop.queue.async {
      var plays = false
      defer { DispatchQueue.main.async { [plays] in onResult(plays) } }
      do {
        // Relu ici : la dictée a pu commencer depuis la demande.
        let isFree = try MicrophoneUse.whileFree {
          let session = AVAudioSession.sharedInstance()
          try session.setCategory(.playback, options: .duckOthers)
          try session.setActive(true)
        }
        guard isFree else { return }
        let player = try loop.player ?? AVAudioPlayer(contentsOf: url)
        player.numberOfLoops = -1
        if TestSound.isMuted { player.volume = 0 }
        plays = player.play()
        loop.player = player
      } catch {
        Logger(subsystem: "app.parcourses", category: "RecipeAlarm")
          .error("Sonnerie impossible : \(error.localizedDescription)")
      }
    }
  }

  func stop() {
    let loop = loop
    Loop.queue.async {
      guard let player = loop.player else { return }
      player.stop()
      loop.player = nil
      // La dictée a pu commencer entre-temps : sa session reste la sienne.
      _ = MicrophoneUse.whileFree {
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
      }
    }
  }
}

#if DEBUG
  extension RecipeAlarmPlayer {
    nonisolated struct Playback: Equatable, Sendable {
      let isPlaying: Bool
      let loops: Int
      let volume: Float
    }

    /// Lecture en cours, pour les tests ; `nil` : aucune.
    func playback() async -> Playback? {
      let loop = loop
      return await withCheckedContinuation { result in
        Loop.queue.async {
          result.resume(
            returning: loop.player.map {
              Playback(isPlaying: $0.isPlaying, loops: $0.numberOfLoops, volume: $0.volume)
            })
        }
      }
    }
  }
#endif

/// Minuteurs qui sonnent dans l'app : « Arrêter » coupe le son, l'étape reste cochée.
struct RingingTimersBanner: ViewModifier {
  var ringer = RecipeTimerRinger.shared

  func body(content: Content) -> some View {
    content.safeAreaInset(edge: .top, spacing: 0) {
      if !ringer.ringing.isEmpty {
        VStack(spacing: Space.s) {
          ForEach(ringer.ringing) { timer in
            HStack(alignment: .top, spacing: Space.s) {
              VStack(alignment: .leading, spacing: 4) {
                Text(timer.title).font(.headline)
                Text(timer.body).font(.subheadline).lineLimit(2)
              }
              .accessibilityElement(children: .combine)
              Spacer(minLength: 0)
              Button("Arrêter") { RecipeStepNotifications.shared.acknowledge(timer.id) }
                .bold()
                .frame(minWidth: 44, minHeight: 44)
                .accessibilityLabel("Arrêter la sonnerie, \(timer.title)")
                .accessibilityIdentifier("recipe.timer.ringing.stop")
            }
          }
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
