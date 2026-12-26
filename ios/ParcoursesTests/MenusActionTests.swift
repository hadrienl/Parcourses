import Foundation
import Observation
import Synchronization
import Testing

@testable import Parcourses

/// Actions des menus (#251) : aucune ne se perd sans message, et chaque échec se voit.
@MainActor
struct MenusActionTests {
  private static func model(_ handler: @escaping @Sendable (String) async throws -> Data) async throws -> MenusModel {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus(handler)
    let defaults = try #require(UserDefaults(suiteName: "MenusActionTests.\(UUID().uuidString)"))
    return MenusModel(gateway: gateway, defaults: defaults)
  }

  nonisolated private static let snapshot = Data(
    """
    {"calendars":[{"id":"99999999-9999-4999-8999-999999999999","name":"Foyer","role":"owner"}],
     "entries":[],"batches":[],"invitations":[]}
    """.utf8)

  /// Une action demandée pendant une autre n'est pas envoyée : elle le dit.
  @Test func anActionRefusedWhileAnotherRunsSaysSo() async throws {
    let (gate, open) = AsyncStream.makeStream(of: Void.self)
    let model = try await Self.model { action in
      if action == "snapshot" { return Self.snapshot }
      for await _ in gate {}
      return Data("{}".utf8)
    }
    let first = Task { await model.perform("invitation_accept") != nil }
    while !model.busy { await Task.yield() }
    #expect(await model.perform("calendar_create") == nil)
    #expect(model.error == "Une autre action est en cours. Réessayez dans un instant.")
    model.error = nil
    // Le message ne survit pas à l'action qu'il attendait.
    #expect(await model.perform("calendar_create") == nil)
    #expect(model.error != nil)
    open.finish()
    #expect(await first.value)
    #expect(model.error == nil)
    #expect(!model.busy)
  }

  /// Deux échecs identiques se distinguent ; une réussite efface le dernier.
  @Test func everyFailureIsSignalledAndASuccessClearsIt() async throws {
    let model = try await Self.model { action in
      if action == "invite" { throw RemoteError.network }
      return action == "snapshot" ? Self.snapshot : Data("{}".utf8)
    }
    _ = await model.perform("invite")
    let message = try #require(model.error)
    let count = model.errorCount
    _ = await model.perform("invite")
    #expect(model.error == message)
    #expect(model.errorCount == count + 1)
    #expect(await model.perform("invitation_accept") != nil)
    #expect(model.error == nil)
  }

  /// Relus toutes les 3 s : des menus indisponibles ne se signalent qu'une fois.
  @Test func unavailableMenusAreSignalledOnce() async throws {
    let model = try await Self.model { _ in throw RemoteError.network }
    await model.load()
    #expect(model.error != nil)
    let count = model.errorCount
    await model.load()
    #expect(model.errorCount == count)
  }

  /// Même chose sans serveur configuré.
  @Test func menusWithoutAServerAreSignalledOnce() async throws {
    let defaults = try #require(UserDefaults(suiteName: "MenusActionTests.\(UUID().uuidString)"))
    let model = MenusModel(gateway: nil, defaults: defaults)
    await model.load()
    #expect(model.error != nil)
    let count = model.errorCount
    await model.load()
    #expect(model.errorCount == count)
  }

  /// Une action lancée pendant la relecture qui suit la précédente reste « en cours » quand celle-ci finit.
  @Test func anActionStartedDuringTheReloadKeepsTheModelBusy() async throws {
    let (reload, endReload) = AsyncStream.makeStream(of: Void.self)
    let (second, endSecond) = AsyncStream.makeStream(of: Void.self)
    let model = try await Self.model { action in
      if action == "snapshot" {
        for await _ in reload {}
        return Self.snapshot
      }
      if action == "calendar_create" { for await _ in second {} }
      return Data("{}".utf8)
    }
    let first = Task { await model.perform("invitation_accept") != nil }
    while !model.busy { await Task.yield() }
    while model.busy { await Task.yield() }
    let next = Task { await model.perform("calendar_create") != nil }
    while !model.busy { await Task.yield() }
    endReload.finish()
    #expect(await first.value)
    #expect(model.busy)
    endSecond.finish()
    #expect(await next.value)
    #expect(!model.busy)
  }

  nonisolated private static let home = "11111111-1111-4111-8111-111111111111"
  nonisolated private static let holidays = "22222222-2222-4222-8222-222222222222"
  nonisolated private static let twoCalendars = Data(
    """
    {"calendars":[{"id":"\(home)","name":"Foyer","role":"owner"},{"id":"\(holidays)","name":"Vacances","role":"owner"}],
     "entries":[],"batches":[],"invitations":[]}
    """.utf8)
  nonisolated private static let members = Data(
    #"{"members":[{"user_id":"alice","name":"Alice","role":"editor"}]}"#.utf8)

  /// Deux calendriers, « Foyer » choisi ; `gateway` note le calendrier visé par chaque action.
  private static func twoCalendarsModel(
    _ handler: @escaping @Sendable (String) async throws -> Data
  ) async throws -> (model: MenusModel, gateway: ScriptedSyncGateway) {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { $0 == "snapshot" ? Self.twoCalendars : try await handler($0) }
    let defaults = try #require(UserDefaults(suiteName: "MenusActionTests.\(UUID().uuidString)"))
    let model = MenusModel(gateway: gateway, defaults: defaults)
    await model.load()
    #expect(model.selected == UUID(uuidString: home))
    return (model, gateway)
  }

  /// Chargement lent du partage, autre calendrier choisi entre-temps : la réponse tardive est ignorée (#368).
  @Test func aLateSharingAnswerForAnotherCalendarIsIgnored() async throws {
    let (gate, open) = AsyncStream.makeStream(of: Void.self)
    let (model, gateway) = try await Self.twoCalendarsModel { _ in
      for await _ in gate {}
      return Self.members
    }
    let asked = Task { await model.loadSharing() == nil }
    while !model.busy { await Task.yield() }
    model.selected = UUID(uuidString: Self.holidays)
    open.finish()
    #expect(await asked.value)
    #expect(model.selected == UUID(uuidString: Self.holidays))
    #expect(await gateway.menusTargets == ["sharing \(Self.home)"])
  }

  /// Même cas, lecture en échec : son message ne s'affiche pas au-dessus de l'autre calendrier.
  @Test func aLateSharingFailureSaysNothingOnAnotherCalendar() async throws {
    let (gate, open) = AsyncStream.makeStream(of: Void.self)
    let (model, _) = try await Self.twoCalendarsModel { _ in
      for await _ in gate {}
      throw RemoteError.network
    }
    let asked = Task { await model.loadSharing() == nil }
    while !model.busy { await Task.yield() }
    model.selected = UUID(uuidString: Self.holidays)
    open.finish()
    #expect(await asked.value)
    #expect(model.error == nil)
  }

  /// Feuille ouverte, puis sélection changée : « Inviter » et « Retirer l'accès » visent toujours le calendrier de la
  /// feuille, et l'écran garde le sien (#368).
  @Test func anOpenSharingSheetKeepsItsCalendar() async throws {
    let (model, gateway) = try await Self.twoCalendarsModel { action in
      action == "sharing" ? Self.members : Data(#"{"calendar_id":"\#(Self.home)","ok":true,"sent":true}"#.utf8)
    }
    let shared = try #require(await model.loadSharing())
    #expect(shared.calendarId == UUID(uuidString: Self.home))
    #expect(shared.members.map { $0["id"] } == ["alice"])
    model.selected = UUID(uuidString: Self.holidays)
    #expect(await model.perform("invite", ["email": "a@b.fr"], calendar: shared.calendarId) != nil)
    #expect(await model.perform("member_remove", ["user_id": "alice"], calendar: shared.calendarId) != nil)
    #expect(model.selected == UUID(uuidString: Self.holidays))
    #expect(
      await gateway.menusTargets == ["sharing \(Self.home)", "invite \(Self.home)", "member_remove \(Self.home)"])
  }

  /// Adresse saisie : gardée pour le même calendrier, vidée pour un autre, sans revenir ensuite (#368).
  @Test func theTypedAddressStaysWithItsCalendar() throws {
    let home = try #require(UUID(uuidString: Self.home))
    let holidays = try #require(UUID(uuidString: Self.holidays))
    var draft = MenuInvitationDraft()
    draft.open(for: home)
    draft.email = "a@b.fr"
    draft.open(for: home)
    #expect(draft.email == "a@b.fr")
    draft.open(for: holidays)
    #expect(draft.email.isEmpty)
    draft.open(for: home)
    #expect(draft.email.isEmpty)
  }

  /// Invitation envoyée : seule son adresse est vidée, jamais celle saisie depuis ou pour un autre calendrier (#375).
  @Test func aSentInvitationClearsOnlyItsAddress() throws {
    let home = try #require(UUID(uuidString: Self.home))
    let holidays = try #require(UUID(uuidString: Self.holidays))
    var draft = MenuInvitationDraft()
    draft.open(for: home)
    draft.email = "a@b.fr"
    draft.sent("a@b.fr", for: home)
    #expect(draft.email.isEmpty)
    draft.email = "c@d.fr"
    draft.sent("a@b.fr", for: home)
    #expect(draft.email == "c@d.fr")
    draft.open(for: holidays)
    draft.email = "a@b.fr"
    draft.sent("a@b.fr", for: home)
    #expect(draft.email == "a@b.fr")
  }

  /// Membres illisibles : la feuille s'ouvre sans ceux d'un calendrier vu avant (#368).
  @Test func aFailedSharingReadShowsNoMembers() async throws {
    let (model, _) = try await Self.twoCalendarsModel { _ in throw RemoteError.network }
    let shared = try #require(await model.loadSharing())
    #expect(shared.members.isEmpty)
    #expect(model.error != nil)
  }

  /// Relus toutes les 3 s : des menus inchangés ne signalent rien aux vues. Sinon le menu « … » ouvert est reconstruit
  /// et l'appui en cours sur une de ses lignes est perdu (#338).
  @Test func onlyAChangedSnapshotIsSignalled() async throws {
    let served = Mutex(Self.snapshot)
    let model = try await Self.model { _ in served.withLock { $0 } }
    await model.load()
    let signals = Mutex(0)
    withObservationTracking {
      _ = (model.snapshot, model.calendar, model.endpoint, model.selected, model.offline, model.error, model.busy)
    } onChange: {
      signals.withLock { $0 += 1 }
    }
    await model.load()
    #expect(signals.withLock { $0 } == 0)
    // Un vrai changement est toujours montré.
    let renamed = String(decoding: Self.snapshot, as: UTF8.self).replacingOccurrences(of: "Foyer", with: "Maison")
    served.withLock { $0 = Data(renamed.utf8) }
    await model.load()
    #expect(signals.withLock { $0 } == 1)
    #expect(model.calendar?.name == "Maison")
  }
}
