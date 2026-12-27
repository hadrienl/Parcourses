import AVKit
import CallKit
import SwiftUI

/// Vidéo d'aide d'un agent (#385) : une ligne, puis le lecteur du système après un toucher. Rien n'est téléchargé avant.
/// Hors connexion ou en échec, le pas à pas écrit dit la même chose.
struct AgentVideoRow: View {
  let client: AgentClient
  let video: AgentGuide.Video
  @Environment(SharingCenter.self) private var sharing: SharingCenter?
  @Environment(\.dynamicTypeSize) private var typeSize
  @State private var isPlaying = false
  @State private var hasFailed = false

  static let failure = "La vidéo n’a pas pu s’ouvrir. Suivez le pas à pas ci-dessous."

  private var isOnline: Bool { sharing?.isOnline != false && Self.testValue != "offline" }

  var body: some View {
    // Lecteur posé sur la ligne entière : réseau coupé, la vidéo ouverte continue, et rien ne la relance au retour.
    VStack(alignment: .leading, spacing: Space.s) { content }
      .fullScreenCover(isPresented: $isPlaying) {
        AgentVideoPlayer(client: client, url: Self.address(video)) {
          isPlaying = false
          hasFailed = true
          AccessibilityNotification.Announcement(Self.failure).post()
        }
      }
  }

  @ViewBuilder private var content: some View {
    if isOnline {
      Button {
        hasFailed = false
        isPlaying = true
      } label: {
        row(title: "Voir comment ça marche", detail: "\(video.seconds) secondes, sans paroles", isPlayable: true)
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Voir comment ça marche, vidéo de \(video.seconds) secondes, sans paroles")
      .accessibilityHint("Le pas à pas écrit dit la même chose.")
      .accessibilityIdentifier("agentsVideo")
      if hasFailed {
        Text(Self.failure)
          .font(.subheadline)
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
          .accessibilityIdentifier("agentsVideoFailed")
      }
    } else {
      row(
        title: "Vidéo indisponible hors connexion", detail: "Suivez le pas à pas ci-dessous.", isPlayable: false
      )
      .accessibilityElement(children: .combine)
      .accessibilityIdentifier("agentsVideo")
    }
  }

  private func row(title: String, detail: String, isPlayable: Bool) -> some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.s)) : AnyLayout(HStackLayout(spacing: Space.s))
    return layout {
      Image("agent.video.\(client.rawValue)")
        .resizable()
        .scaledToFill()
        .frame(width: 84, height: 105)
        .overlay {
          if isPlayable {
            Image(systemName: "play.fill")
              .font(.system(size: 18))
              .foregroundStyle(.white)
              .frame(width: 42, height: 42)
              .background(.black.opacity(0.85), in: Circle())
          }
        }
        .clipShape(RoundedRectangle(cornerRadius: Kitchen.Radius.photo, style: .continuous))
        .accessibilityHidden(true)
      VStack(alignment: .leading, spacing: 2) {
        Text(title).font(.headline).foregroundStyle(Kitchen.ink)
        Text(detail).font(.subheadline).foregroundStyle(Kitchen.inkMuted)
      }
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .contentShape(Rectangle())
  }

  /// Tests UI (Debug seulement) : adresse à la place du site, ou `offline`.
  private static var testValue: String? {
    #if DEBUG
      ProcessInfo.processInfo.environment["PARCOURSES_TEST_AGENT_VIDEO"]
    #else
      nil
    #endif
  }

  private static func address(_ video: AgentGuide.Video) -> URL? { URL(string: testValue ?? video.url) }
}

/// Lecteur plein écran, commandes du système, sans boucle.
private struct AgentVideoPlayer: View {
  let client: AgentClient
  let url: URL?
  let onFailure: () -> Void
  @Environment(\.dismiss) private var dismiss
  @State private var playback = AgentVideoPlayback()

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment: .leading, spacing: Space.m) {
          PlayerController(player: playback.player)
            .aspectRatio(4 / 5, contentMode: .fit)
          Text("Les écrans de \(client.title) peuvent avoir changé. Le pas à pas écrit est sur la page précédente.")
            .font(.subheadline)
            .foregroundStyle(.white.opacity(0.85))
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, Space.m)
        }
      }
      .background(.black)
      .navigationTitle(client.title)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        Button("Fermer") { dismiss() }.tint(.primary).accessibilityIdentifier("agentsVideoClose")
      }
      .toolbarColorScheme(.dark, for: .navigationBar)
    }
    .environment(\.colorScheme, .dark)
    .accessibilityIdentifier("agentsVideoPlayer")
    .task { await play() }
    .onDisappear { playback.player?.pause() }
    // Cette notification peut arriver hors du fil principal.
    .onReceive(
      NotificationCenter.default.publisher(for: AVPlayerItem.failedToPlayToEndTimeNotification)
        .receive(on: DispatchQueue.main)
    ) {
      if playback.isReady, let item = playback.player?.currentItem, $0.object as? AVPlayerItem === item { onFailure() }
    }
    // Au retour, un appel ou un autre son a pu commencer. Un son déjà coupé le reste.
    .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
      if mixWithOtherSounds() { playback.player?.isMuted = true }
    }
    // Un minuteur sonne : son bouton « Arrêter » est sous le lecteur.
    .onChange(of: RecipeTimerRinger.shared.ringing.isEmpty) { _, isQuiet in if !isQuiet { dismiss() } }
  }

  private func play() async {
    // Retour du plein écran du système : la lecture reprend où elle en était, ou le chargement interrompu recommence.
    guard !playback.isReady else { return }
    guard let url else { return onFailure() }
    if await !playback.play(isMuted: mixWithOtherSounds(), asset: { AVURLAsset(url: url) }) { onFailure() }
  }

  /// Le son en cours continue, seul : la musique de la vidéo se tait alors, et le bouton du lecteur peut la remettre.
  /// `.ambient` suit aussi le mode silencieux. Une sonnerie en cours ou une dictée garde sa session ; une sonnerie
  /// finie laisse la sienne en `.playback`, à remplacer.
  /// Rend `true` si la vidéo doit démarrer sans son.
  private func mixWithOtherSounds() -> Bool {
    let session = AVAudioSession.sharedInstance()
    let isOtherPlaying = session.isOtherAudioPlaying
    let isRinging = !RecipeTimerRinger.shared.ringing.isEmpty || RecipeSoundPreview.shared.playing != nil
    if !isRinging { _ = try? MicrophoneUse.whileFree { try session.setCategory(.ambient) } }
    // Un appel n'est pas toujours compté comme un autre son.
    let isOnCall = CXCallObserver().calls.contains { !$0.hasEnded }
    return AgentVideoPlayback.startsMuted(
      isOtherPlaying: isOtherPlaying, isOnCall: isOnCall, isAmbient: session.category == .ambient)
  }
}

/// Lecture d'une vidéo d'aide : attente de la première image, puis retour au début une fois finie.
@Observable
final class AgentVideoPlayback {
  private(set) var player: AVPlayer?
  /// Première image obtenue. Avant elle, seul `play` décide de l'échec.
  private(set) var isReady = false

  static func startsMuted(isOtherPlaying: Bool, isOnCall: Bool, isAmbient: Bool) -> Bool {
    isOtherPlaying || isOnCall || !isAmbient
  }

  /// Rend `false` si la vidéo ne s'ouvre pas en `checks` relevés (15 s), app au premier plan. Quitter l'app remet
  /// l'attente à zéro et met en pause ; un chargement coupé pendant ce temps recommence au retour.
  func play(
    isMuted: Bool, checks: Int = 75, every pause: Duration = .milliseconds(200),
    isAway: () -> Bool = { UIApplication.shared.applicationState == .background }, asset: () -> AVURLAsset
  ) async -> Bool {
    // Attente interrompue, mais vidéo prête depuis : elle continue où elle en est.
    if player?.currentItem?.status == .readyToPlay {
      isReady = true
      return true
    }
    let player = AVPlayer()
    player.isMuted = isMuted
    self.player = player
    var hasLeft = false
    while true {
      let item = AVPlayerItem(asset: asset())
      NotificationCenter.default.addObserver(
        self, selector: #selector(didFinish), name: AVPlayerItem.didPlayToEndTimeNotification, object: item)
      player.replaceCurrentItem(with: item)
      // Après un passage hors de l'app, la lecture attend un nouvel appui.
      if !hasLeft { player.play() }
      hasLeft = false
      var count = 0
      while item.status == .unknown, count < checks {
        try? await Task.sleep(for: pause)
        if Task.isCancelled { return true }
        if isAway() {
          player.pause()
          hasLeft = true
          count = 0
        } else {
          count += 1
        }
      }
      if item.status == .readyToPlay {
        isReady = true
        return true
      }
      player.pause()
      guard hasLeft, item.status == .failed else { return false }
      while isAway() {
        try? await Task.sleep(for: pause)
        if Task.isCancelled { return true }
      }
    }
  }

  /// Vidéo finie : l'appui suivant sur lecture la reprend du début. La notification peut arriver hors du fil principal.
  @objc nonisolated private func didFinish(_ notification: Notification) {
    Task { @MainActor in _ = await player?.seek(to: .zero) }
  }
}

private struct PlayerController: UIViewControllerRepresentable {
  let player: AVPlayer?

  func makeUIViewController(context: Context) -> AVPlayerViewController {
    let controller = AVPlayerViewController()
    controller.allowsPictureInPicturePlayback = false
    controller.updatesNowPlayingInfoCenter = false
    return controller
  }

  func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {
    if controller.player !== player { controller.player = player }
  }
}

/// Pas à pas numéroté d'un agent. Chaque étape est lue d'un bloc.
struct AgentSteps: View {
  let steps: [AgentGuide.Step]

  var body: some View {
    Section("Pas à pas") {
      ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
          Text("\(index + 1)")
            .font(.subheadline.weight(.heavy))
            .foregroundStyle(Kitchen.onAccentContainer)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Kitchen.accentContainer, in: Capsule())
          VStack(alignment: .leading, spacing: 4) {
            Text(step.text).foregroundStyle(Kitchen.ink)
            if let note = step.note {
              Text(note).font(.subheadline).foregroundStyle(Kitchen.inkMuted)
            }
          }
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
          "Étape \(index + 1) sur \(steps.count) : \(step.text)" + (step.note.map { " \($0)" } ?? "")
        )
        .accessibilityIdentifier("agentsStep.\(index + 1)")
      }
    }
  }
}
