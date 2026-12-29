import AVFoundation
import Foundation
import Testing

@testable import Parcourses

private final class AgentVideoBundleToken {}

/// Chargement qui ne répond pas, puis échoue sur demande.
@MainActor
private final class StalledVideo: NSObject, AVAssetResourceLoaderDelegate {
  private var requests: [AVAssetResourceLoadingRequest] = []

  func asset() throws -> AVURLAsset {
    let asset = AVURLAsset(url: try #require(URL(string: "parcourses-test://video.mp4")))
    asset.resourceLoader.setDelegate(self, queue: .main)
    return asset
  }

  /// Rend `true` si un chargement était en cours.
  func fail() -> Bool {
    defer { requests = [] }
    for request in requests { request.finishLoading(with: URLError(.networkConnectionLost)) }
    return !requests.isEmpty
  }

  nonisolated func resourceLoader(
    _ resourceLoader: AVAssetResourceLoader,
    shouldWaitForLoadingOfRequestedResource loadingRequest: AVAssetResourceLoadingRequest
  ) -> Bool {
    // Appelé sur la file principale, donnée à `setDelegate`.
    nonisolated(unsafe) let request = loadingRequest
    MainActor.assumeIsolated { requests.append(request) }
    return true
  }
}

/// Lecture des vidéos d'aide (#385), sans son ni réseau.
@MainActor
@Suite(.serialized)
struct AgentVideoPlaybackTests {
  private static func video() throws -> AVURLAsset {
    AVURLAsset(
      url: try #require(
        Bundle(for: AgentVideoBundleToken.self).url(forResource: "claude", withExtension: "mp4")))
  }

  @Test("App quittée pendant le chargement : l'attente repart du début au retour")
  func waitingStopsWhileAway() async throws {
    let stalled = StalledVideo()
    let asset = try stalled.asset()
    let playback = AgentVideoPlayback()
    var polls = 0
    let isOpen = await playback.play(
      isMuted: true, checks: 5, every: .milliseconds(10),
      isAway: {
        polls += 1
        return (3...40).contains(polls)
      }, asset: { asset })
    #expect(!isOpen)
    // 2 relevés, 38 hors de l'app, puis de nouveau 5.
    #expect(polls == 45)
    // Garde le chargement jusqu'ici (référence faible d'AVFoundation), et prouve qu'il attendait.
    #expect(stalled.fail())
  }

  @Test("Chargement coupé hors de l'app : il recommence au retour, sans échec affiché")
  func aLoadCutWhileAwayStartsAgain() async throws {
    let stalled = StalledVideo()
    var assets = [try stalled.asset(), try Self.video()]
    let playback = AgentVideoPlayback()
    var hasFailed = false
    var pollsAfterFailure = 0
    let isOpen = await playback.play(
      isMuted: true, checks: 1000, every: .milliseconds(20),
      isAway: {
        if !hasFailed { hasFailed = stalled.fail() }
        if hasFailed { pollsAfterFailure += 1 }
        return pollsAfterFailure < 50
      }, asset: { assets.removeFirst() })
    #expect(isOpen)
    #expect(playback.isReady)
    #expect(assets.isEmpty)
    #expect(playback.player?.rate == 0)
    playback.player?.pause()
  }

  @Test("Attente interrompue par le plein écran : la vidéo prête entre-temps n'est pas rechargée")
  func anInterruptedWaitKeepsTheReadyVideo() async throws {
    let asset = try Self.video()
    let playback = AgentVideoPlayback()
    let wait = Task {
      await playback.play(isMuted: true, every: .seconds(60), isAway: { false }, asset: { asset })
    }
    for _ in 0..<150 where playback.player?.currentItem?.status != .readyToPlay {
      try await Task.sleep(for: .milliseconds(100))
    }
    wait.cancel()
    #expect(await wait.value)
    #expect(!playback.isReady)
    let player = try #require(playback.player)
    #expect(await playback.play(isMuted: true, isAway: { false }, asset: { asset }))
    #expect(playback.isReady)
    #expect(playback.player === player)
    player.pause()
  }

  @Test("Appel, autre son ou session gardée : la vidéo démarre sans son")
  func aCallStartsTheVideoMuted() {
    #expect(AgentVideoPlayback.startsMuted(isOtherPlaying: false, isOnCall: true, isAmbient: true))
    #expect(AgentVideoPlayback.startsMuted(isOtherPlaying: true, isOnCall: false, isAmbient: true))
    #expect(AgentVideoPlayback.startsMuted(isOtherPlaying: false, isOnCall: false, isAmbient: false))
    #expect(!AgentVideoPlayback.startsMuted(isOtherPlaying: false, isOnCall: false, isAmbient: true))
  }

  @Test("Vidéo finie : elle attend au début")
  func aFinishedVideoGoesBackToItsStart() async throws {
    let asset = try Self.video()
    let playback = AgentVideoPlayback()
    #expect(await playback.play(isMuted: true, isAway: { false }, asset: { asset }))
    let player = try #require(playback.player)
    let end = try await asset.load(.duration)
    await player.seek(
      to: end - CMTime(seconds: 0.5, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
    #expect(player.currentTime().seconds > 50)
    player.play()
    for _ in 0..<150 where player.currentTime().seconds > 1 { try await Task.sleep(for: .milliseconds(100)) }
    #expect(player.currentTime().seconds < 1)
    #expect(player.rate == 0)
  }
}
