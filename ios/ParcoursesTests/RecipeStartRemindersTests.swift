import Foundation
import Testing
import UserNotifications

@testable import Parcourses

/// Rappels « à lancer la veille » (#225) : retraits hors du fil principal, avant les ajouts, et attendus (#245) ; relus
/// sans écran et ouvrant leur recette (#364).
@Suite(.serialized)
@MainActor
struct RecipeStartRemindersTests {
  /// 14/12/2026, avant tout déclenchement.
  private static let now = Date(timeIntervalSince1970: 1_797_206_400)

  private static let account = UUID()

  /// Plat à lancer la veille : 12 h avant de passer à table.
  private static func dish(id: UUID = UUID(), date: String = "2026-12-18", name: String = "Bœuf mariné") -> MenuEntry {
    MenuEntry(
      id: id, calendarId: UUID(), date: date, position: 0, servings: 4,
      recipe: MenuRecipe(
        name: name, recipeIngredient: [], recipeInstructions: [MenuStep(text: "Mariner.")],
        prepTime: "PT20M", cookTime: "PT15M", totalTime: "PT12H35M"),
      ready: false, shoppingOutdated: false, revision: 1, favoriteId: nil)
  }

  private static func key(_ dish: MenuEntry) throws -> String {
    try #require(
      RecipeStart.startReminders(now: RecipeStart.localStamp(now), entries: [RecipeStart.Entry(dish)]).first?.id)
  }

  /// Réglages d'un compte e-mail ouvert, propres au test.
  private static func defaults(_ name: String = "RecipeStartRemindersTests.\(UUID().uuidString)") -> UserDefaults {
    let defaults = UserDefaults(suiteName: name) ?? .standard
    defaults.removePersistentDomain(forName: name)
    UserDefaultsAccountKindStore(defaults: defaults).save(.email)
    return defaults
  }

  private static func schedule(
    _ entries: [MenuEntry], accountId: UUID = Self.account, readAt: Date = .now, now: Date = Self.now,
    timeZone: TimeZone = .current, defaults: UserDefaults = Self.defaults(), center: FakeFavoriteCenter
  ) async {
    await RecipeStartReminders.schedule(
      entries: entries, accountId: accountId, readAt: readAt, now: now, timeZone: timeZone, defaults: defaults,
      center: center)
  }

  /// Heure locale du 17/12/2026, jour où lancer le plat du 18.
  private static func startDay(hour: Int) throws -> Date {
    try #require(
      DateComponents(calendar: Calendar(identifier: .gregorian), year: 2026, month: 12, day: 17, hour: hour).date)
  }

  /// Service de notifications qui ne répond pas : l'app n'est pas figée, et le nouveau rappel attend le retrait.
  @Test(.timeLimit(.minutes(1))) func aStalledSystemNeverFreezesTheAppAndRemovalsComeFirst() async throws {
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old", "timer"], delivered: [])
    let dish = Self.dish()
    let key = try Self.key(dish)
    center.stall()
    let scheduling = Task { await Self.schedule([dish], center: center) }
    try? await Task.sleep(for: .milliseconds(300))
    #expect(center.events.isEmpty, "aucun ajout avant la fin du retrait")
    center.release()
    await scheduling.value
    #expect(center.events == ["-recipe-start-old", "+\(key)"])
    #expect(!center.touchedMainThread)
  }

  @Test(.timeLimit(.minutes(1))) func cancelAllWaitsForItsRemovals() async {
    let center = FakeFavoriteCenter(
      status: .authorized, pending: ["recipe-start-a", "timer"], delivered: ["recipe-start-b", "timer"])
    center.stall()
    var isDone = false
    let cancelling = Task {
      await RecipeStartReminders.cancelAll(center: center)
      isDone = true
    }
    try? await Task.sleep(for: .milliseconds(300))
    #expect(!isDone, "les retraits ne sont pas terminés")
    center.release()
    await cancelling.value
    #expect(center.removed == ["recipe-start-a"])
    #expect(center.deliveredRemoved == ["recipe-start-b"])
    #expect(!center.touchedMainThread)
  }

  /// Déconnexion pendant une programmation retenue par le système : elle passe après, et rien ne reste.
  @Test(.timeLimit(.minutes(1))) func cancelAllFollowsAStalledSchedule() async throws {
    let dish = Self.dish()
    let key = try Self.key(dish)
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old", key], delivered: [])
    center.stall()
    let scheduling = Task { await Self.schedule([dish], center: center) }
    try? await Task.sleep(for: .milliseconds(100))
    let cancelling = Task { await RecipeStartReminders.cancelAll(center: center) }
    center.release()
    await scheduling.value
    await cancelling.value
    #expect(center.events == ["-recipe-start-old", "+\(key)", "-recipe-start-old", "-\(key)"])
  }

  /// Les purges des autres tests appellent le vrai centre de notifications. S'il ne répond pas, cette suite n'attend pas
  /// derrière elles (run 51453375666).
  @Test(.timeLimit(.minutes(1))) func anotherCenterWithoutAnswerHoldsNothingBack() async throws {
    let (answer, answering) = AsyncStream.makeStream(of: Void.self)
    let silent = FakeFavoriteCenter(status: .denied, pending: [], delivered: [])
    silent.onStatus = { for await _ in answer {} }
    let dish = Self.dish()
    let waiting = Task { await Self.schedule([dish], center: silent) }
    try? await Task.sleep(for: .milliseconds(100))
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    await RecipeStartReminders.cancelAll(center: center)
    #expect(center.events == ["-recipe-start-old"])
    answering.finish()
    await waiting.value
  }

  /// Premier calendrier après un lancement, sans rappel devenu inutile : aucun retrait n'est demandé au système.
  @Test func nothingToRemoveNeverCallsTheSystem() async throws {
    let center = FakeFavoriteCenter(status: .authorized, pending: ["timer"], delivered: [])
    let dish = Self.dish()
    let key = try Self.key(dish)
    await Self.schedule([dish], center: center)
    #expect(center.events == ["+\(key)"])
  }

  @Test func withoutPermissionNothingIsScheduled() async {
    let center = FakeFavoriteCenter(status: .denied, pending: [], delivered: [])
    await Self.schedule([Self.dish()], center: center)
    #expect(center.events.isEmpty)
  }

  // MARK: - Recette ouverte au toucher (#364)

  @Test func reminderCarriesItsTextAndItsRecipe() throws {
    let dish = Self.dish()
    let reminder = try #require(
      RecipeStart.startReminders(now: RecipeStart.localStamp(Self.now), entries: [RecipeStart.Entry(dish)]).first)
    let request = try #require(RecipeStartReminders.request(reminder, accountId: Self.account))
    #expect(request.identifier == "recipe-start-\(dish.id.uuidString)")
    #expect(request.content.title == "Bœuf mariné")
    #expect(request.content.body == "À lancer ce soir, pour demain : 12 h 35 avant de passer à table")
    #expect(request.content.sound == nil, "aucun son pendant les tests")
    let trigger = try #require(request.trigger as? UNCalendarNotificationTrigger)
    #expect(trigger.dateComponents.day == 17)
    #expect(trigger.dateComponents.hour == 18)
    let evening = try Self.startDay(hour: 18)
    #expect(RecipeStartReminders.components(reminder.fireAt)?.date == evening, "18 h à l'heure de l'appareil")
    let destination = try #require(RecipeDestination(userInfo: request.content.userInfo))
    #expect(destination == RecipeDestination(accountId: Self.account, entryId: dish.id, source: "start_reminder"))
    #expect(RecipeStepTarget(destination, recipeId: dish.id) == nil, "aucune étape visée")
  }

  /// Le rappel suit le parcours des autres notifications : la recette, ou « Recette indisponible » dans Menus.
  @Test func touchedReminderOpensItsRecipeOrSaysItIsGone() {
    let dish = Self.dish()
    let destination = RecipeDestination(
      accountId: Self.account, entryId: dish.id, source: RecipeDestination.startReminder)
    let resolve = { (entries: [MenuEntry]) in
      RecipeDestinationOutcome.resolve(
        destination, accountId: Self.account, snapshot: MenuSnapshot(entries: entries), isFresh: true)
    }
    #expect(resolve([dish]) == .openEntry(dish.id))
    #expect(resolve([]) == .unavailable)
    #expect(RecipeDestinationOutcome.unavailable.alertTitle == "Recette indisponible")
  }

  // MARK: - Mise à jour par différence (#364)

  @Test func remindersAreOnlyTouchedWhenSomethingChanged() async throws {
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    let defaults = Self.defaults()
    let dish = Self.dish()
    let key = try Self.key(dish)
    let added = "+\(key)"
    let paris = try #require(TimeZone(identifier: "Europe/Paris"))
    let tokyo = try #require(TimeZone(identifier: "Asia/Tokyo"))
    await Self.schedule([dish], timeZone: paris, defaults: defaults, center: center)
    await Self.schedule([dish], timeZone: paris, defaults: defaults, center: center)
    #expect(center.events == [added], "mêmes menus : rien n'est reposé")
    await Self.schedule([dish], timeZone: tokyo, defaults: defaults, center: center)
    #expect(center.events == [added, added], "fuseau changé")
    await Self.schedule([dish], accountId: UUID(), timeZone: tokyo, defaults: defaults, center: center)
    #expect(center.events == [added, added, added], "autre compte : la destination change")
    await Self.schedule(
      [Self.dish(id: dish.id, name: "Bœuf au vin")], timeZone: tokyo, defaults: defaults, center: center)
    #expect(center.events.count == 4, "nom changé")
  }

  /// Passé 18 h, le rappel du soir peut être en train de s'afficher : il n'est pas retiré. Un plat retiré du menu, si.
  @Test func tonightsReminderIsNotRemovedOnceDue() async throws {
    let dish = Self.dish()
    let gone = Self.dish()
    let key = try Self.key(dish)
    let goneKey = try Self.key(gone)
    let center = FakeFavoriteCenter(status: .authorized, pending: [key, goneKey], delivered: [])
    await Self.schedule([dish], now: try Self.startDay(hour: 18), center: center)
    #expect(center.events == ["-\(goneKey)"])
  }

  /// Hors ligne, les menus gardés sur l'appareil ne défont pas ce qu'une relecture plus récente a posé.
  @Test func olderMenusNeverReplaceNewerOnes() async throws {
    let old = Self.dish()
    let new = Self.dish()
    let newKey = try Self.key(new)
    let defaults = Self.defaults()
    let center = FakeFavoriteCenter(status: .authorized, pending: [newKey], delivered: [])
    await Self.schedule([new], defaults: defaults, center: center)
    await Self.schedule([old], readAt: .distantPast, defaults: defaults, center: center)
    #expect(center.events == ["+\(newKey)"])
    // Compte quitté : la date part avec ses rappels, et ne retient pas ceux du suivant.
    await RecipeStartReminders.cancelAll(defaults: defaults, center: center)
    await Self.schedule([old], readAt: .distantPast, defaults: defaults, center: center)
    let key = try Self.key(old)
    #expect(center.events.last == "+\(key)")
  }

  /// Horloge reculée depuis la dernière lecture : les menus suivants ne sont pas ignorés jusqu'à cette date.
  @Test func aReadingFromTheFutureHoldsNothingBack() async throws {
    let dish = Self.dish()
    let defaults = Self.defaults()
    defaults.set(Date.now.addingTimeInterval(86_400), forKey: RecipeStartReminders.readAtKey)
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    await Self.schedule([dish], defaults: defaults, center: center)
    let key = try Self.key(dish)
    #expect(center.events == ["+\(key)"])
  }

  /// Rappels posés en partie : les menus gardés sur l'appareil peuvent encore les compléter.
  @Test func anIncompleteUpdateIsNotRemembered() async throws {
    let dish = Self.dish()
    let defaults = Self.defaults()
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    center.failsToAdd = true
    await Self.schedule([dish], defaults: defaults, center: center)
    #expect(defaults.object(forKey: RecipeStartReminders.readAtKey) == nil)
    center.failsToAdd = false
    await Self.schedule([dish], readAt: .distantPast, defaults: defaults, center: center)
    let key = try Self.key(dish)
    #expect(center.events == ["+\(key)"])
  }

  /// Plat déplacé par un proche, relu sans écran, puis remis à sa place : l'écran relit les menus qu'il montrait déjà.
  @Test func remindersReplacedWithoutAScreenAreScheduledAgain() async throws {
    let dish = Self.dish()
    let defaults = Self.defaults()
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    func restore() async {
      await RecipeStartReminders.restore(
        entries: [dish], accountId: Self.account, readAt: .now, now: Self.now, defaults: defaults, center: center)
    }
    await restore()
    #expect(center.events.isEmpty, "aucun rappel posé dans ce lancement : l'écran s'en charge")
    await Self.schedule([dish], defaults: defaults, center: center)
    await restore()
    #expect(center.events.count == 1, "rappels en place")
    await Self.schedule([Self.dish(id: dish.id, date: "2026-12-20")], defaults: defaults, center: center)
    await restore()
    #expect(center.events.count == 3)
  }

  // MARK: - Relecture sans écran (#364)

  private static func answer(_ entries: [MenuEntry]) throws -> Data {
    try JSONEncoder().encode(MenuSnapshot(entries: entries))
  }

  @Test func menusReadWithoutAScreenUpdateTheReminders() async throws {
    let dish = Self.dish()
    let data = try Self.answer([dish])
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in data }
    let defaults = Self.defaults()
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old", "timer"], delivered: [])
    let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
    #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .updated)
    let key = try Self.key(dish)
    #expect(center.events == ["-recipe-start-old", "+\(key)"])
    let cached = defaults.dictionaryRepresentation().keys.filter { $0.hasPrefix("menus.cache") }
    #expect(cached.isEmpty, "le cache des menus reste à MenusModel")
  }

  /// Panne, ou réponse sans plats lisibles : les rappels restent tels quels.
  @Test func withoutAnAnswerTheRemindersStay() async {
    let gateway = ScriptedSyncGateway()
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    let menus = RecipeStartMenus(gateway: gateway, defaults: Self.defaults())
    await gateway.setMenus { _ in throw RemoteError.network }
    #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .noAnswer)
    await gateway.setMenus { _ in Data(#"{"calendars":[]}"#.utf8) }
    #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .noAnswer)
    #expect(center.events.isEmpty)
  }

  @Test(.timeLimit(.minutes(1))) func aSlowServerIsNotAwaitedForLong() async {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in
      try await Task.sleep(for: .seconds(600))
      return Data()
    }
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    let menus = RecipeStartMenus(gateway: gateway, defaults: Self.defaults())
    #expect(await RecipeStartRefresh.run(menus, within: .milliseconds(50), center: center) == .noAnswer)
    #expect(center.events.isEmpty)
  }

  /// Sans compte e-mail, ou pendant une sortie de compte, le serveur n'est même pas interrogé.
  @Test func aClosedAccountIsNeverRead() async {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in
      Issue.record("menus relus")
      throw RemoteError.unexpected
    }
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    let closings: [(UserDefaults) -> Void] = [
      { UserDefaultsAccountKindStore(defaults: $0).save(.anonymous) },
      { UserDefaultsAccountSignOutFlagStore(defaults: $0).save() },
      { UserDefaultsAccountSwitchFlagStore(defaults: $0).save() },
      {
        UserDefaultsAccountDeletionFlagStore(defaults: $0).save(
          AccountDeletionFlag(accountId: nil, phase: .requested, rpcAttempted: false))
      },
    ]
    for close in closings {
      let defaults = Self.defaults()
      close(defaults)
      let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
      #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .closed)
    }
    #expect(center.events.isEmpty)
  }

  /// Déconnexion pendant la lecture : sa réponse nommerait les plats du compte quitté.
  @Test func anAnswerAfterThePurgeIsIgnored() async throws {
    let data = try Self.answer([Self.dish()])
    let name = "RecipeStartRemindersTests.\(UUID().uuidString)"
    let defaults = Self.defaults(name)
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in
      UserDefaults(suiteName: name)?.removeObject(forKey: "menus.purge-marker")
      return data
    }
    let center = FakeFavoriteCenter(status: .authorized, pending: [], delivered: [])
    let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
    #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .closed)
    #expect(center.events.isEmpty)
  }

  /// Déconnexion entre la réponse du serveur et la mise à jour des rappels.
  @Test func aPurgeJustBeforeTheUpdateStopsIt() async throws {
    let data = try Self.answer([Self.dish()])
    let name = "RecipeStartRemindersTests.\(UUID().uuidString)"
    let defaults = Self.defaults(name)
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in data }
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    center.onStatus = { UserDefaults(suiteName: name)?.removeObject(forKey: "menus.purge-marker") }
    let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
    #expect(await RecipeStartRefresh.run(menus, now: Self.now, center: center) == .closed)
    #expect(center.events.isEmpty)
    #expect(defaults.object(forKey: RecipeStartReminders.readAtKey) == nil)
  }

  /// Fin du temps accordé en arrière-plan, pendant la lecture : la main est rendue tout de suite.
  @Test(.timeLimit(.minutes(1))) func cancellingEndsTheReading() async {
    let gateway = ScriptedSyncGateway()
    let (asked, asking) = AsyncStream.makeStream(of: Void.self)
    await gateway.setMenus { _ in
      asking.finish()
      try await Task.sleep(for: .seconds(600))
      return Data()
    }
    let center = FakeFavoriteCenter(status: .authorized, pending: ["recipe-start-old"], delivered: [])
    let menus = RecipeStartMenus(gateway: gateway, defaults: Self.defaults())
    let run = Task { await RecipeStartRefresh.run(menus, within: .seconds(600), center: center) }
    for await _ in asked {}
    run.cancel()
    #expect(await run.value == .noAnswer)
    #expect(center.events.isEmpty)
  }

  /// Ce que montre l'app ouverte : bannière, ou rien.
  @Test func anOpenAppShowsOrHidesTheReminder() async throws {
    let gateway = ScriptedSyncGateway()
    let destination = RecipeDestination(
      accountId: await gateway.account, entryId: UUID(), source: RecipeDestination.startReminder)
    let defaults = Self.defaults()
    let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
    let notifications = RecipeStepNotifications.shared
    #expect(await notifications.presentStartReminder(destination, menus: nil) == [.banner, .list, .sound])
    UserDefaultsAccountSignOutFlagStore(defaults: defaults).save()
    #expect(await notifications.presentStartReminder(destination, menus: menus) == [])
  }

  /// App ouverte à 18 h : plat retiré ou déplacé, le rappel ne s'affiche pas ; sans réponse, il vaut tel quel.
  @Test func anOpenAppChecksTheReminderBeforeShowingIt() async throws {
    let gateway = ScriptedSyncGateway()
    let account = await gateway.account
    let defaults = Self.defaults()
    let menus = RecipeStartMenus(gateway: gateway, defaults: defaults)
    let dish = Self.dish()
    let evening = try Self.startDay(hour: 18)
    let destination = RecipeDestination(accountId: account, entryId: dish.id, source: RecipeDestination.startReminder)
    func isDue(_ destination: RecipeDestination?) async -> Bool {
      await RecipeStartReminders.isStillDue(destination, menus: menus, now: evening, within: .seconds(20))
    }
    let kept = try Self.answer([Self.dish(), dish])
    await gateway.setMenus { _ in kept }
    #expect(await isDue(destination))
    #expect(await isDue(nil), "rappel d'une version antérieure")
    #expect(await isDue(RecipeDestination(accountId: UUID(), entryId: dish.id, source: "start_reminder")) == false)
    let moved = try Self.answer([Self.dish(id: dish.id, date: "2026-12-20")])
    await gateway.setMenus { _ in moved }
    #expect(await isDue(destination) == false, "déplacé")
    let removed = try Self.answer([Self.dish()])
    await gateway.setMenus { _ in removed }
    #expect(await isDue(destination) == false, "retiré")
    await gateway.setMenus { _ in throw RemoteError.network }
    #expect(await isDue(destination), "sans réponse")
    UserDefaultsAccountSignOutFlagStore(defaults: defaults).save()
    #expect(await isDue(destination) == false, "compte quitté")
  }

  /// La date de lecture suit les menus gardés sur l'appareil, d'un lancement à l'autre.
  @Test func theDateOfTheMenusIsKeptWithThem() async throws {
    let data = try Self.answer([Self.dish()])
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { _ in data }
    let defaults = Self.defaults()
    let first = MenusModel(gateway: gateway, defaults: defaults)
    #expect(first.snapshotReadAt == nil)
    let start = Date.now
    await first.load()
    let readAt = try #require(first.snapshotReadAt)
    #expect(readAt >= start)
    await gateway.setMenus { _ in throw RemoteError.network }
    let next = MenusModel(gateway: gateway, defaults: defaults)
    await next.load()
    #expect(next.hasSnapshot)
    #expect(next.snapshotReadAt == readAt)
  }
}
