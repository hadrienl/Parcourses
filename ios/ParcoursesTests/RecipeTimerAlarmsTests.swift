import AVFoundation
import Foundation
import Testing
import UIKit
import UserNotifications
import os

@testable import Parcourses

/// Moteur d'alarme des minuteurs (#308), sur un faux AlarmKit.
@MainActor @Suite(.serialized) struct RecipeTimerAlarmsTests {
  private let destination = RecipeDestination(
    accountId: UUID(), calendarId: UUID(), entryId: UUID(), revision: 2, source: RecipeDestination.stepTimer,
    stepIndex: 1)
  private let fallback = StepNotificationSpy()

  private func timer(seconds: Int = 600) -> RecipeStepTimer {
    RecipeStepTimer(durationSeconds: seconds, now: .now, title: "Gâteau 100 %", body: "Étape 2 terminée", step: "Repos")
  }

  private func wait(until condition: () -> Bool) async {
    for _ in 0..<1_000 where !condition() { try? await Task.sleep(for: .milliseconds(10)) }
  }

  @Test func authorizedAlarmReplacesTheNotification() async throws {
    let center = FakeAlarmCenter(.authorized)
    let defaults = Self.defaults()
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults)
    let running = timer()
    // Notification laissée par la version précédente.
    fallback.schedule(running, destination: destination)
    alarms.schedule(running, destination: destination)
    await wait { fallback.pending.isEmpty }
    #expect(center.scheduled.map(\.timer.id) == [running.id])
    #expect(fallback.pending.isEmpty)
    let alarm = try #require(center.scheduled.first)
    #expect(alarm.title == "Gâteau 100 % · étape 2")
    #expect(alarm.sound == RecipeAlarmDefaults.sound)
    #expect(alarm.destination == destination)
    // Retour dans la recette : l'alarme posée reste telle quelle.
    alarms.schedule(running, destination: destination)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.scheduled.count == 1)
    #expect(await alarms.alertState() == .alarm)

    // Parts changées (#243) : l'alarme vise la nouvelle révision.
    var changed = destination
    changed.revision = 3
    alarms.schedule(running, destination: changed)
    await wait { center.scheduled.count == 2 }
    #expect(center.scheduled.last?.destination == changed)
    #expect(center.removed == [running.id])
    // Autre sonnerie : posée de nouveau aussi.
    defaults.set(RecipeAlarmSound.verres.rawValue, forKey: RecipeAlarmSettings.soundKey)
    await wait { fallback.pending.isEmpty }
    try? await Task.sleep(for: .milliseconds(100))
    alarms.schedule(running, destination: changed)
    await wait { center.scheduled.count == 3 }
    #expect(center.scheduled.last?.sound == .verres)
    #expect(!center.touchedMainThread)
  }

  /// Aperçus de l'iPhone : seul « Jamais » cache le plat et l'étape.
  @Test func onlyNeverHidesTheRecipe() {
    #expect(RecipeAlarm.hidesRecipe(for: .never))
    #expect(!RecipeAlarm.hidesRecipe(for: .whenAuthenticated))
    #expect(!RecipeAlarm.hidesRecipe(for: .always))
    var alarm = RecipeAlarm(timer: timer(), destination: destination, sound: .minuterie)
    #expect(alarm.countdownRecipe == "Gâteau 100 %")
    #expect(alarm.countdownStep == 2)
    alarm.hidesRecipe = true
    #expect(alarm.title == "Minuteur terminé")
    #expect(alarm.countdownTitle == "Minuteur de recette")
    #expect(alarm.countdownRecipe == "Minuteur de recette")
    #expect(alarm.countdownStep == nil)
  }

  /// L'autorisation dépend des essais passés sur ce simulateur : le cas « jamais demandées » reste à voir sur iPhone.
  @available(iOS 26.0, *)
  @Test func theSystemDoesNotAnswerNeverByDefault() async {
    let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    let previews = await SystemRecipeAlarmCenter().previews()
    #expect(previews != .never, "autorisation \(status.rawValue)")
  }

  /// Réglage changé pendant un minuteur : l'alarme est reposée au retour dans l'app, une fois.
  @Test func aChangedPreviewSettingReplacesTheAlarm() async {
    let center = FakeAlarmCenter(.authorized)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.scheduled.count == 1 }
    try? await Task.sleep(for: .milliseconds(100))
    center.setPreviews(.never)
    alarms.schedule(running, destination: destination)
    await wait { center.scheduled.count == 2 }
    #expect(center.scheduled.last?.title == "Minuteur terminé")
    #expect(center.removed == [running.id])
    try? await Task.sleep(for: .milliseconds(100))
    alarms.schedule(running, destination: destination)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.scheduled.count == 2)
  }

  /// Recette modifiée pendant la demande d'autorisation : l'alarme posée vise la dernière révision.
  @Test func theLastDestinationWinsWhileAsking() async {
    let center = FakeAlarmCenter(.notDetermined)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let running = timer()
    var changed = destination
    changed.revision = 3
    alarms.schedule(running, destination: destination)
    alarms.schedule(running, destination: changed)
    await wait { !center.scheduled.isEmpty }
    #expect(center.scheduled.last?.destination == changed)
  }

  /// Liste d'AlarmKit illisible : l'alarme déjà posée n'est ni doublée ni remplacée par une notification.
  @Test func anUnreadableListNeverDoublesTheAlarm() async {
    let center = FakeAlarmCenter(.authorized, isUnreadable: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let running = timer()
    for _ in 0..<2 {
      alarms.schedule(running, destination: destination)
      try? await Task.sleep(for: .milliseconds(150))
    }
    #expect(center.scheduled.count == 1)
    #expect(center.removed.isEmpty)
    #expect(fallback.pending.isEmpty)
  }

  /// Alarmes coupées dans Réglages pendant un minuteur : l'alarme posée est retirée, une seule alerte reste.
  @Test func turningAlarmsOffWithdrawsTheOneAlreadySet() async {
    let center = FakeAlarmCenter(.authorized)
    let defaults = Self.defaults()
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults)
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.scheduled.count == 1 }
    try? await Task.sleep(for: .milliseconds(100))
    center.setStatus(.denied)
    alarms.schedule(running, destination: destination)
    await wait { !fallback.pending.isEmpty }
    #expect(center.removed == [running.id])
    #expect(fallback.pending == [running.id])
    #expect(defaults.dictionary(forKey: "menus.alarmSignatures") == nil)
    #expect(!center.touchedMainThread)
  }

  /// Alarme retirée puis refusée par le système : même avec une liste illisible, elle n'est pas crue encore posée.
  @Test func aFailedReplacementIsNotBelievedStillSet() async {
    let center = FakeAlarmCenter(.authorized, isUnreadable: true)
    let defaults = Self.defaults()
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults)
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.scheduled.count == 1 }
    try? await Task.sleep(for: .milliseconds(100))
    center.setFails(true)
    defaults.set(RecipeAlarmSound.verres.rawValue, forKey: RecipeAlarmSettings.soundKey)
    alarms.schedule(running, destination: destination)
    await wait { !fallback.pending.isEmpty }
    try? await Task.sleep(for: .milliseconds(100))
    // Retour à la première sonnerie, toujours en échec : la notification reste.
    defaults.set(RecipeAlarmDefaults.sound.rawValue, forKey: RecipeAlarmSettings.soundKey)
    alarms.schedule(running, destination: destination)
    try? await Task.sleep(for: .milliseconds(200))
    #expect(fallback.pending == [running.id])
    #expect(center.scheduled.count == 1)
  }

  /// Minuteur fini pendant la demande d'autorisation : l'alarme sonne dès l'accord.
  @Test func aTimerEndingWhileAskingRingsOnceAllowed() async {
    let center = FakeAlarmCenter(.notDetermined, delay: .milliseconds(1_200))
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let short = timer(seconds: 1)
    alarms.schedule(short, destination: destination)
    await wait { !center.scheduled.isEmpty }
    #expect(short.endsAt <= .now)
    try? await Task.sleep(for: .milliseconds(100))
    #expect(center.scheduled.map(\.timer.id) == [short.id])
  }

  /// Notifications déjà permises : elles couvrent la demande d'autorisation, puis cèdent la place à l'alarme.
  @Test func aNotificationCoversTheTimerWhileAsking() async {
    let center = FakeAlarmCenter(.notDetermined, holdsAnswer: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    fallback.isAllowed = true
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.isHolding }
    #expect(fallback.pending == [running.id])
    #expect(center.scheduled.isEmpty)
    center.release()
    await wait { fallback.pending.isEmpty }
    #expect(center.scheduled.map(\.timer.id) == [running.id])
    #expect(fallback.pending.isEmpty)
  }

  /// Fini pendant la demande, déjà signalé par sa notification : pas de seconde alerte à l'accord.
  @Test func aCoveredTimerEndingWhileAskingDoesNotRingTwice() async {
    let center = FakeAlarmCenter(.notDetermined, holdsAnswer: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    fallback.isAllowed = true
    let short = timer(seconds: 3)
    alarms.schedule(short, destination: destination)
    await wait { center.isHolding }
    #expect(fallback.pending == [short.id])
    await wait { short.endsAt <= .now }
    center.release()
    await wait { center.requests == 1 }
    try? await Task.sleep(for: .milliseconds(200))
    #expect(center.scheduled.isEmpty)
    #expect(fallback.pending == [short.id])
  }

  /// Alarmes refusées : la notification qui couvrait la demande reste la seule alerte.
  @Test func refusingAlarmsKeepsTheCoveringNotification() async {
    let center = FakeAlarmCenter(.notDetermined, answer: .denied, holdsAnswer: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    fallback.isAllowed = true
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.isHolding }
    #expect(fallback.pending == [running.id])
    center.release()
    await wait { center.requests == 1 }
    try? await Task.sleep(for: .milliseconds(200))
    #expect(center.scheduled.isEmpty)
    #expect(fallback.pending == [running.id])
  }

  /// Étape décochée pendant la demande : la notification est retirée, et l'accord ne pose rien.
  @Test func uncheckingWhileAskingLeavesNoAlert() async {
    let center = FakeAlarmCenter(.notDetermined, holdsAnswer: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    fallback.isAllowed = true
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.isHolding }
    #expect(fallback.pending == [running.id])
    alarms.cancel([running.id])
    center.release()
    await wait { center.requests == 1 }
    try? await Task.sleep(for: .milliseconds(200))
    #expect(center.scheduled.isEmpty)
    #expect(fallback.pending.isEmpty)
  }

  /// L'app sous test n'atteint jamais AlarmKit : son alarme sonnerait sur le Mac.
  @Test func theSharedEngineHasNoSystemAlarmInTests() {
    #expect(TestSound.isMuted)
    #expect(!RecipeTimerAlarms.shared.usesSystemAlarms)
  }

  /// Aucune alarme posée, minuteur déjà fini : la notification en place n'est pas retirée.
  @Test func anEndedTimerKeepsItsNotification() async {
    let center = FakeAlarmCenter(.authorized)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let ended = timer(seconds: 0)
    fallback.schedule(ended, destination: destination)
    alarms.schedule(ended, destination: destination)
    try? await Task.sleep(for: .milliseconds(200))
    #expect(center.scheduled.isEmpty)
    #expect(fallback.pending == [ended.id])
  }

  /// Déconnexion pendant la pose : ni alarme, ni trace de sa destination.
  @Test func cancellingWhileAddingKeepsNoSignature() async {
    let center = FakeAlarmCenter(.authorized, holds: true)
    let defaults = Self.defaults()
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults)
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.isHolding }
    alarms.cancel([running.id])
    center.release()
    await wait { center.removed.count == 2 }
    #expect(defaults.dictionary(forKey: "menus.alarmSignatures") == nil)
  }

  /// #412 : une alarme sans minuteur est retirée au retour dans l'app ; celles d'un minuteur en cours, ou fini et peut-être
  /// en train de sonner, restent.
  @Test func onlyAlarmsWithoutATimerAreRemoved() async throws {
    let center = FakeAlarmCenter(.authorized)
    let defaults = Self.defaults()
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults)
    let (running, finished, orphan) = (timer(), timer(seconds: 0), timer())
    for timer in [running, finished, orphan] {
      try await center.schedule(RecipeAlarm(timer: timer, destination: destination, sound: .minuterie))
    }
    // Signature restée derrière : elle ne protège pas l'orpheline.
    defaults.set([orphan.id.uuidString: "ancienne"], forKey: "menus.alarmSignatures")
    var progress = RecipeProgress(entryId: UUID(), revision: 1)
    progress.checkedSteps = [0]
    progress.stepTimers = [0: finished]
    try save(progress, in: defaults)
    // Coches d'un autre compte de l'iPhone : son minuteur en cours garde son alarme.
    var other = RecipeProgress(entryId: UUID(), revision: 1)
    other.checkedSteps = [0]
    other.stepTimers = [0: running]
    try save(other, in: defaults)

    await RecipeAlarmSettings.removeOrphanAlarms(defaults: defaults, alarms: alarms)?.value
    #expect(center.removed == [orphan.id])
    #expect(center.countdownSweeps == 1)
    #expect(!center.touchedMainThread)
  }

  /// #412 : alarmes ou coches illisibles, rien ne prouve qu'une alarme est de trop.
  @Test func nothingIsRemovedWhenInDoubt() async throws {
    let defaults = Self.defaults()
    let unreadable = FakeAlarmCenter(.authorized, isUnreadable: true)
    await RecipeAlarmSettings.removeOrphanAlarms(
      defaults: defaults, alarms: RecipeTimerAlarms(alarms: unreadable, fallback: fallback, defaults: defaults))?.value
    #expect(unreadable.removed.isEmpty && unreadable.countdownSweeps == 0)

    let center = FakeAlarmCenter(.authorized)
    try await center.schedule(RecipeAlarm(timer: timer(), destination: destination, sound: .minuterie))
    defaults.set(Data("abîmé".utf8), forKey: RecipeProgressStore.key(accountId: UUID()))
    await RecipeAlarmSettings.removeOrphanAlarms(
      defaults: defaults, alarms: RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: defaults))?.value
    #expect(center.removed.isEmpty && center.countdownSweeps == 0)
  }

  /// Coches écrites comme le fait `RecipeProgressStore`.
  private func save(_ progress: RecipeProgress, in defaults: UserDefaults) throws {
    let encoder = JSONEncoder()
    encoder.dateEncodingStrategy = .iso8601
    defaults.set(
      try encoder.encode([progress.entryId.uuidString.lowercased(): progress]),
      forKey: RecipeProgressStore.key(accountId: UUID()))
  }

  private static func defaults() -> UserDefaults {
    let name = "RecipeTimerAlarms"
    let defaults = UserDefaults(suiteName: name) ?? .standard
    defaults.removePersistentDomain(forName: name)
    return defaults
  }

  @Test func changingTheSoundRearmsRunningTimersOfTheAccount() throws {
    let defaults = Self.defaults()
    let account = UUID()
    let meal = try menuEntry(steps: ["Enfourner 45 min"])
    let store = RecipeProgressStore(accountId: account, defaults: defaults, notifications: fallback)
    let running = try #require(store.toggleStep(0, in: meal).stepTimers?[0])
    fallback.forget()
    #expect(RecipeAlarmSettings.sound(defaults) == .minuterie)
    RecipeAlarmSettings.setSound(.verres, defaults: defaults, notifications: fallback)
    #expect(RecipeAlarmSettings.sound(defaults) == .verres)
    #expect(fallback.pending == [running.id])
    // Même choix : rien à refaire.
    fallback.forget()
    RecipeAlarmSettings.setSound(.verres, defaults: defaults, notifications: fallback)
    #expect(fallback.pending.isEmpty)
  }

  @Test func severalTimersAskOnceAndRefusalFallsBackToNotifications() async {
    let center = FakeAlarmCenter(.notDetermined, answer: .denied)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let timers = [timer(), timer()]
    for timer in timers { alarms.schedule(timer, destination: destination) }
    await wait { fallback.pending.count == 2 }
    #expect(fallback.pending == Set(timers.map(\.id)))
    #expect(center.scheduled.isEmpty)
    #expect(center.requests == 1)
    #expect(await alarms.alertState() == .alarmsRefused)
    fallback.isOff = true
    #expect(await alarms.alertState() == .off)
  }

  @Test func aFailedAlarmFallsBackToTheNotification() async {
    let center = FakeAlarmCenter(.authorized, fails: true)
    let running = timer()
    RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults()).schedule(
      running, destination: destination)
    await wait { !fallback.pending.isEmpty }
    #expect(fallback.pending == [running.id])
  }

  @Test func withoutAlarmKitOnlyNotificationsAreUsed() async {
    let alarms = RecipeTimerAlarms(alarms: nil, fallback: fallback)
    let running = timer()
    alarms.schedule(running, destination: destination)
    #expect(fallback.pending == [running.id])
    #expect(await alarms.alertState() == .notification)
    alarms.cancel([running.id])
    #expect(fallback.pending.isEmpty)
  }

  /// Le retrait attend le système : il ne retient jamais le fil principal (#301).
  @Test func cancellingNeverWaitsOnTheMainThread() async {
    let center = FakeAlarmCenter(.authorized)
    let id = UUID()
    RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults()).cancel([id])
    await wait { !center.removed.isEmpty }
    #expect(center.removed == [id])
    #expect(!center.touchedMainThread)
  }

  @Test func uncheckingWhileTheAlarmIsBeingAddedRemovesIt() async {
    let center = FakeAlarmCenter(.authorized, holds: true)
    let alarms = RecipeTimerAlarms(alarms: center, fallback: fallback, defaults: Self.defaults())
    let running = timer()
    alarms.schedule(running, destination: destination)
    await wait { center.isHolding }
    alarms.cancel([running.id])
    await wait { center.removed.count == 1 }
    center.release()
    await wait { center.removed.count == 2 }
    #expect(center.removed == [running.id, running.id])
  }

  @Test func alarmButtonsOpenTheRecipeOrStopTheTimerAlone() async throws {
    let defaults = try #require(UserDefaults(suiteName: "RecipeAlarmActions"))
    defaults.removePersistentDomain(forName: "RecipeAlarmActions")
    let account = UUID()
    let router = RecipeNotificationRouter()
    let actions = RecipeAlarmActions(defaults: defaults, notifications: fallback, router: router)
    let store = RecipeProgressStore(accountId: account, defaults: defaults, notifications: fallback)
    let meal = try menuEntry(steps: ["Enfourner 45 min", "Repos 10 min"])
    store.toggleStep(0, in: meal)
    let timers = try #require(store.toggleStep(1, in: meal).stepTimers)
    let baking = try #require(timers[0])
    let resting = try #require(timers[1])

    await actions.stop(timerId: resting.id, accountId: account)
    #expect(store.progress(for: meal).checkedSteps == [0, 1])
    #expect(store.progress(for: meal).stepTimers?.keys.sorted() == [0])
    #expect(fallback.pending == [baking.id])

    await actions.open(timerId: baking.id, destination: destination.json)
    #expect(router.pending == destination)
    #expect(fallback.pending.isEmpty)
    #expect(store.progress(for: meal).checkedSteps == [0, 1])
  }

  /// Widget touché : la recette s'ouvre ; seul un minuteur fini est arrêté.
  @Test func theWidgetStopsOnlyAFinishedTimer() async throws {
    let folder = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: folder) }
    let publisher = RecipeTimersPublisher(file: RecipeTimersFile(folder: folder)) {}
    let router = RecipeNotificationRouter()
    let actions = RecipeAlarmActions(
      defaults: Self.defaults(), notifications: fallback, router: router, widget: publisher)
    let running = timer()
    let finished = timer(seconds: 0)
    for timer in [running, finished] { fallback.schedule(timer, destination: destination) }
    publisher.publish(
      [running, finished].map {
        RecipeTimerSummary(
          id: $0.id, recipe: "Gâteau", stepNumber: 2, step: "Repos", startedAt: .now, endsAt: $0.endsAt,
          destination: destination.json)
      })

    await actions.openFromWidget(running.id)
    #expect(router.consume() == destination)
    #expect(fallback.pending == [running.id, finished.id])

    await actions.openFromWidget(finished.id)
    #expect(router.consume() == destination)
    #expect(fallback.pending == [running.id])
    #expect(await !publisher.isFinished(running.id))

    // Minuteur inconnu de l'appareil : rien.
    await actions.openFromWidget(UUID())
    #expect(router.pending == nil)
  }

  private func menuEntry(steps: [String]) throws -> MenuEntry {
    let json: [String: Any] = [
      "id": UUID().uuidString, "calendar_id": UUID().uuidString, "date": "2026-12-22", "position": 0, "servings": 2,
      "ready": true, "shopping_outdated": false, "revision": 1,
      "recipe": [
        "name": "Gâteau", "recipeIngredient": [["name": "Farine", "value": 100, "unitCode": "GRM"]],
        "recipeInstructions": steps.map { ["text": $0] },
      ],
    ]
    return try JSONDecoder().decode(MenuEntry.self, from: JSONSerialization.data(withJSONObject: json))
  }
}

/// Sonnerie dans l'app, sans AlarmKit.
@MainActor @Suite(.serialized) struct RecipeTimerRingerTests {
  private func ringing() -> RingingTimer {
    RingingTimer(id: UUID(), title: "Gâteau", body: "Étape 1", destination: nil)
  }

  @Test func soundStopsOnlyWhenEveryTimerIsStopped() async {
    let player = FakePlayer()
    let ringer = RecipeTimerRinger(player: player)
    let first = ringing()
    let second = ringing()
    #expect(await ringer.ring(first))
    #expect(await ringer.ring(second))
    #expect(await ringer.ring(first))
    #expect(ringer.ringing == [first, second])
    ringer.silence([first.id])
    #expect(player.isPlaying)
    ringer.silence([second.id])
    #expect(!player.isPlaying)
    #expect(ringer.ringing.isEmpty)
  }

  @Test func soundStopsByItself() async {
    let player = FakePlayer()
    let ringer = RecipeTimerRinger(player: player, autoStop: 0.05)
    _ = await ringer.ring(ringing())
    for _ in 0..<1_000 where player.isPlaying { try? await Task.sleep(for: .milliseconds(10)) }
    #expect(ringer.ringing.isEmpty)
    #expect(!player.isPlaying)
  }

  /// Dictée en cours : la notification garde son propre son.
  @Test func presentationKeepsTheSystemSoundOnlyWhenTheAppCannotPlay() async {
    let player = FakePlayer()
    let ringer = RecipeTimerRinger(player: player)
    let notifications = RecipeStepNotifications(center: SilentCenter(), ringer: ringer)
    let timer = ringing()
    #expect(await notifications.present(timer, isFollowUp: false) == [.banner, .list])
    #expect(await notifications.present(timer, isFollowUp: true) == [])
    player.canPlay = false
    #expect(await notifications.present(timer, isFollowUp: true) == [.sound])
    // « Arrêter » ou décocher coupe la sonnerie.
    notifications.acknowledge(timer.id)
    #expect(ringer.ringing.isEmpty)
  }

  @Test func followUpsBelongToTheirTimer() {
    let id = UUID()
    #expect(RecipeStepNotifications.keys(id).count == 1 + RecipeAlarmDefaults.followUps.count)
    #expect(RecipeStepNotifications.keys(id).allSatisfy { RecipeStepNotifications.timerId($0) == id })
    #expect(RecipeStepNotifications.timerId("recipe-favorite.\(id.uuidString)") == nil)
  }

  @Test func previewPlaysOneSoundAtATime() {
    let player = FakePlayer()
    let preview = RecipeSoundPreview(player: player)
    preview.toggle(.verres)
    #expect(preview.playing == .verres)
    preview.toggle(.casserole)
    #expect(preview.playing == .casserole)
    #expect(player.isPlaying)
    preview.toggle(.casserole)
    #expect(preview.playing == nil)
    #expect(!player.isPlaying)
  }

  @Test func aSoundThatCannotPlayIsNotShownAsPlaying() {
    let player = FakePlayer()
    player.canPlay = false
    let preview = RecipeSoundPreview(player: player)
    preview.toggle(.verres)
    #expect(preview.playing == nil)
  }

  /// La dictée ne rend que la session qu'elle avait prise ; la sonnerie reprend ensuite.
  @Test func ringingResumesAfterDictation() async {
    let player = FakePlayer()
    let ringer = RecipeTimerRinger(player: player)
    MicrophoneUse.begin()
    player.canPlay = false
    #expect(await !ringer.ring(ringing()))
    player.canPlay = true
    var releases = 0
    MicrophoneUse.end { releases += 1 }
    MicrophoneUse.end { releases += 1 }
    #expect(releases == 1)
    for _ in 0..<200 where !player.isPlaying { try? await Task.sleep(for: .milliseconds(10)) }
    #expect(player.isPlaying)
  }

  /// Retour dans l'app, rappels passés : la sonnerie reprend.
  @Test func ringingResumesWhenTheAppIsBack() async {
    let player = FakePlayer()
    let ringer = RecipeTimerRinger(player: player)
    #expect(await ringer.ring(ringing()))
    NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
    for _ in 0..<200 where player.isPlaying { try? await Task.sleep(for: .milliseconds(10)) }
    #expect(!player.isPlaying)
    NotificationCenter.default.post(name: UIApplication.didBecomeActiveNotification, object: nil)
    for _ in 0..<200 where !player.isPlaying { try? await Task.sleep(for: .milliseconds(10)) }
    #expect(player.isPlaying)
    ringer.silence(ringer.ringing.map(\.id))
  }

  @Test func theRingerLeavesTheSessionToTheMicrophone() async {
    MicrophoneUse.begin()
    defer { MicrophoneUse.end {} }
    let session = AVAudioSession.sharedInstance()
    let category = session.category
    let options = session.categoryOptions
    let plays = await withCheckedContinuation { result in
      RecipeAlarmPlayer().start(.minuterie) { result.resume(returning: $0) }
    }
    #expect(!plays)
    #expect(session.category == category)
    #expect(session.categoryOptions == options)
  }

  /// Le vrai lecteur démarre, boucle et s'arrête ; en test, volume à zéro.
  @Test func theRealPlayerLoopsSilentlyInTests() async {
    #expect(TestSound.isMuted)
    let player = RecipeAlarmPlayer()
    let plays = await withCheckedContinuation { result in
      player.start(.minuterie) { result.resume(returning: $0) }
    }
    #expect(plays)
    #expect(await player.playback() == .init(isPlaying: true, loops: -1, volume: 0))
    player.stop()
    #expect(await player.playback() == nil)
  }

  /// Notifications des tests : sans son, le reste inchangé.
  @Test func testNotificationsCarryNoSound() {
    let content = UNMutableNotificationContent()
    content.title = "Gâteau"
    content.sound = .default
    let muted = MutedStepCenter.muted(UNNotificationRequest(identifier: "a", content: content, trigger: nil))
    #expect(muted.content.sound == nil)
    #expect(muted.content.title == "Gâteau")
    #expect(muted.identifier == "a")
    #expect(!TestSound.alertOptions.contains(.sound))
  }

  /// Au-delà de 30 s, ou introuvable, le système jouerait le son par défaut.
  @Test func everySoundIsInTheBundle() throws {
    for sound in RecipeAlarmSound.allCases {
      let url = try #require(Bundle.main.url(forResource: sound.fileName, withExtension: nil), "\(sound)")
      let file = try AVAudioFile(forReading: url)
      let seconds = Double(file.length) / file.processingFormat.sampleRate
      #expect(seconds > 25 && seconds < 30, "\(sound)")
    }
  }
}

@MainActor private final class FakePlayer: RecipeAlarmPlaying {
  var canPlay = true
  private(set) var isPlaying = false
  func start(_ sound: RecipeAlarmSound, onResult: @escaping @MainActor (Bool) -> Void) {
    isPlaying = canPlay
    onResult(canPlay)
  }
  func stop() { isPlaying = false }
}

nonisolated private struct SilentCenter: RecipeStepCenter {
  func authorizationStatus() async -> UNAuthorizationStatus { .authorized }
  func requestAuthorization(options: UNAuthorizationOptions) async throws -> Bool { true }
  func add(_ request: UNNotificationRequest) async throws {}
  func removePendingNotificationRequests(withIdentifiers identifiers: [String]) {}
  func removeDeliveredNotifications(withIdentifiers identifiers: [String]) {}
}

nonisolated private final class FakeAlarmCenter: RecipeAlarmCenter {
  private struct State {
    var status: RecipeAlarmAuthorization
    var requests = 0
    /// Toutes les poses, dans l'ordre ; `active`, celles encore là.
    var scheduled: [RecipeAlarm] = []
    var active: Set<UUID> = []
    var removed: [UUID] = []
    var touchedMainThread = false
    var countdownSweeps = 0
    var previews = UNShowPreviewsSetting.whenAuthenticated
    var holding: CheckedContinuation<Void, Never>?
    var fails: Bool
  }
  private struct Refused: Error {}
  private let state: OSAllocatedUnfairLock<State>
  private let answer: RecipeAlarmAuthorization
  private let delay: Duration
  private let holds: Bool
  private let isUnreadable: Bool
  /// La demande d'autorisation attend `release()`.
  private let holdsAnswer: Bool

  init(
    _ status: RecipeAlarmAuthorization, answer: RecipeAlarmAuthorization = .authorized, fails: Bool = false,
    holds: Bool = false, isUnreadable: Bool = false, delay: Duration = .milliseconds(50),
    holdsAnswer: Bool = false
  ) {
    state = OSAllocatedUnfairLock(uncheckedState: State(status: status, fails: fails))
    self.answer = answer
    self.delay = delay
    self.holds = holds
    self.isUnreadable = isUnreadable
    self.holdsAnswer = holdsAnswer
  }

  var requests: Int { state.withLock { $0.requests } }
  var scheduled: [RecipeAlarm] { state.withLock { $0.scheduled } }
  var removed: [UUID] { state.withLock { $0.removed } }
  var touchedMainThread: Bool { state.withLock { $0.touchedMainThread } }
  var countdownSweeps: Int { state.withLock { $0.countdownSweeps } }
  func endOrphanCountdowns() async { state.withLock { $0.countdownSweeps += 1 } }
  var isHolding: Bool { state.withLock { $0.holding != nil } }

  func release() {
    let holding = state.withLock { state in
      defer { state.holding = nil }
      return state.holding
    }
    holding?.resume()
  }

  func authorization() async -> RecipeAlarmAuthorization { state.withLock { $0.status } }

  func requestAuthorization() async -> RecipeAlarmAuthorization {
    let answer = answer
    if holdsAnswer {
      await withCheckedContinuation { hold in state.withLock { $0.holding = hold } }
    } else {
      // Laisse le second minuteur arriver pendant la demande.
      try? await Task.sleep(for: delay)
    }
    return state.withLock {
      $0.requests += 1
      $0.status = answer
      return answer
    }
  }

  func setStatus(_ status: RecipeAlarmAuthorization) { state.withLock { $0.status = status } }
  func setFails(_ fails: Bool) { state.withLock { $0.fails = fails } }
  func setPreviews(_ previews: UNShowPreviewsSetting) { state.withLock { $0.previews = previews } }
  func previews() async -> UNShowPreviewsSetting { state.withLock { $0.previews } }

  func scheduledIds() async -> Set<UUID>? {
    isUnreadable ? nil : state.withLock { $0.active }
  }

  func schedule(_ alarm: RecipeAlarm) async throws {
    if state.withLock({ $0.fails }) { throw Refused() }
    if holds { await withCheckedContinuation { hold in state.withLock { $0.holding = hold } } }
    state.withLock {
      $0.scheduled.append(alarm)
      $0.active.insert(alarm.timer.id)
    }
  }

  func remove(_ id: UUID) {
    let isMain = Thread.isMainThread
    state.withLock {
      $0.removed.append(id)
      $0.active.remove(id)
      $0.touchedMainThread = $0.touchedMainThread || isMain
    }
  }
}
