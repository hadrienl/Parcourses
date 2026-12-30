import Foundation
import Synchronization
import Testing

@testable import Parcourses

/// Premier calendrier créé pendant l'approbation d'un agent (#396), sans réseau : mêmes cas que `FirstCalendarTest` sur
/// Android.
@MainActor struct FirstCalendarTests {
  nonisolated private static let id = "99999999-9999-4999-8999-999999999999"

  /// Serveur en mémoire : ses calendriers, et les demandes sans réponse.
  nonisolated private final class Server: Sendable {
    struct State {
      var calendars: [String] = []
      var offline: Set<String> = []
      var actions: [String] = []
      /// Calendrier qui apparaît à la demande de création, même si sa réponse se perd.
      var appearing: String?
    }
    let state = Mutex(State())

    func answer(_ action: String) throws -> Data {
      try state.withLock { state in
        state.actions.append(action)
        if action == "calendar_create", let name = state.appearing { state.calendars = [name] }
        if state.offline.contains(action) { throw RemoteError.network }
        if action == "calendar_create" { return Data(#"{"calendar_id":"\#(FirstCalendarTests.id)"}"#.utf8) }
        let rows = state.calendars.map { #"{"id":"\#(FirstCalendarTests.id)","name":"\#($0)","role":"owner"}"# }
        return Data(
          #"{"calendars":[\#(rows.joined(separator: ","))],"entries":[],"batches":[],"invitations":[]}"#.utf8)
      }
    }

    var creations: Int { state.withLock { $0.actions.count { $0 == "calendar_create" } } }
    func change(_ body: @Sendable (inout State) -> Void) { state.withLock { body(&$0) } }
  }

  /// Service du jumelage : une réponse par décision, et les calendriers partagés par chacune.
  @MainActor private final class Pairing {
    var decisions: [Result<String, RemoteError>] = [.success(#"{"state":"approved"}"#)]
    var sent: [[String: Any]] = []
    var actions: [String] = []

    func answer(_ body: Data) throws -> Data {
      let request = try JSONSerialization.jsonObject(with: body) as? [String: Any] ?? [:]
      actions.append(request["action"] as? String ?? "")
      switch actions.last {
      case "claim":
        return Data(
          #"{"attempt_id":"a","client_name":"Claude","redirect_host":"claude.ai","scope":"","already_consented":false,"grants":[]}"#
            .utf8)
      case "decide":
        sent.append(request)
        return Data(try decisions.removeFirst().get().utf8)
      default: return Data(#"{"ok":true}"#.utf8)
      }
    }

    /// Droits du dernier accord : écriture par calendrier.
    var shared: [String: Bool] {
      let rows = sent.last?["calendars"] as? [[String: Any]] ?? []
      return Dictionary(
        uniqueKeysWithValues: rows.map { ($0["id"] as? String ?? "", $0["writable"] as? Bool ?? false) })
    }
  }

  private struct Screen {
    let server = Server()
    let pairing: Pairing
    let menus: MenusModel
    let first: FirstCalendar
    let model: PairingModel
    let gateway: ScriptedSyncGateway
  }

  private func open(_ prepare: @Sendable (inout Server.State) -> Void = { _ in }) async throws -> Screen {
    let screen = try makeScreen()
    screen.server.change(prepare)
    await screen.gateway.setMenus { [server = screen.server] in try server.answer($0) }
    await screen.first.read()
    await screen.model.claim(calendars: screen.first.calendars)
    screen.model.confirmed = true
    return screen
  }

  private func makeScreen() throws -> Screen {
    let gateway = ScriptedSyncGateway()
    let defaults = try #require(UserDefaults(suiteName: "FirstCalendarTests.\(UUID().uuidString)"))
    let menus = MenusModel(gateway: gateway, defaults: defaults)
    let pairing = Pairing()
    return Screen(
      pairing: pairing, menus: menus, first: FirstCalendar(menus: menus),
      model: PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { try pairing.answer($0) },
      gateway: gateway)
  }

  @Test func theFirstCalendarIsNamedCreatedAndShared() async throws {
    let screen = try await open()
    #expect(screen.first.isNeeded)
    #expect(screen.first.name == "Menus du foyer")
    screen.first.name = "  "
    #expect(!screen.model.canApprove(with: screen.first))
    await screen.model.approve(with: screen.first)
    #expect(screen.server.creations == 0)
    screen.first.name = "  Repas de Léa "
    #expect(screen.model.canApprove(with: screen.first))
    await screen.model.approve(with: screen.first)
    #expect(screen.model.phase == .approved)
    let arguments = try #require(await screen.gateway.menusArguments["calendar_create"])
    let sent = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
    #expect(sent?["name"] as? String == "Repas de Léa")
    #expect(screen.pairing.shared == [Self.id: true])
  }

  /// Accord perdu après la création, et relecture en échec : le calendrier reste coché, rien ne se crée deux fois.
  @Test func aFailedApprovalNeverCreatesASecondCalendar() async throws {
    let screen = try await open()
    screen.server.change { $0.offline = ["snapshot"] }
    screen.pairing.decisions = [.failure(.network), .success(#"{"state":"approved"}"#)]
    // Décochée avant l'envoi, l'écriture le reste.
    screen.first.writable = false
    await screen.model.approve(with: screen.first)
    #expect(screen.model.phase == .ready)
    #expect(screen.model.message != nil)
    #expect(!screen.first.isNeeded)
    let calendar = try #require(screen.first.calendars.first)
    #expect(screen.model.rights == [calendar.id: false])
    await screen.model.approve(with: screen.first)
    #expect(screen.model.phase == .approved)
    #expect(screen.server.creations == 1)
    #expect(screen.pairing.sent.count == 2)
    #expect(screen.pairing.shared == [Self.id: false])
  }

  /// Calendrier existant, même nommé comme le premier : proposé en lecture seule, comme avant.
  @Test func anExistingCalendarStaysReadOnly() async throws {
    let screen = try await open { $0.calendars = ["Menus du foyer"] }
    #expect(screen.first.foundRights == nil)
    #expect(screen.model.rights.values.map { $0 } == [false])
    screen.model.rights = [:]
    screen.model.calendarsRead(screen.first)
    #expect(screen.model.rights.values.map { $0 } == [false])
  }

  @Test func aDoubleTapCreatesOnce() async throws {
    let screen = try await open()
    async let first: Void = screen.model.approve(with: screen.first)
    async let second: Void = screen.model.approve(with: screen.first)
    _ = await (first, second)
    #expect(screen.server.creations == 1)
    #expect(screen.pairing.sent.count == 1)
    #expect(screen.model.phase == .approved)
  }

  @Test func refusingCreatesNothing() async throws {
    let screen = try await open()
    screen.pairing.decisions = [.success(#"{"state":"denied"}"#)]
    await screen.model.decide(approve: false)
    #expect(screen.model.phase == .denied)
    #expect(screen.server.creations == 0)
  }

  /// Dit ici, et non dans Menus ; le nom reste.
  @Test func aFailedCreationIsSaidHere() async throws {
    let screen = try await open { $0.offline = ["calendar_create"] }
    screen.first.name = "Maison"
    screen.first.writable = false
    await screen.model.approve(with: screen.first)
    #expect(screen.model.message == FirstCalendar.failure)
    #expect(screen.menus.error == nil)
    #expect(screen.first.isNeeded)
    #expect(screen.first.name == "Maison")
    #expect(!screen.first.writable)
    #expect(screen.pairing.sent.isEmpty)
  }

  /// Créé, mais la réponse s'est perdue : la liste relue le montre, l'accord part sans second calendrier.
  @Test func aCreationWhoseAnswerIsLostIsFoundAgain() async throws {
    let screen = try await open {
      $0.offline = ["calendar_create"]
      $0.appearing = "Menus du foyer"
    }
    await screen.model.approve(with: screen.first)
    #expect(screen.model.phase == .approved)
    #expect(screen.pairing.shared == [Self.id: true])
    #expect(screen.server.creations == 1)
  }

  /// Un autre calendrier est apparu : il n'est jamais partagé sans un nouvel appui.
  @Test func anUnexpectedCalendarIsNotSharedSilently() async throws {
    let screen = try await open {
      $0.offline = ["calendar_create"]
      $0.appearing = "Chalet"
    }
    await screen.model.approve(with: screen.first)
    #expect(screen.model.phase == .ready)
    #expect(screen.model.message == FirstCalendar.changed)
    #expect(screen.model.rights.values.map { $0 } == [false])
    #expect(screen.pairing.sent.isEmpty)
  }

  /// Avant la lecture, puis après une lecture en échec : jamais de champ.
  @Test func anUnreadListNeverAsksForAName() async throws {
    #expect(try !makeScreen().first.isNeeded)
    let screen = try await open { $0.offline = ["snapshot"] }
    #expect(screen.first.reading == .failed)
    #expect(!screen.first.isNeeded)
    #expect(!screen.model.canApprove(with: screen.first))
    screen.server.change { $0.offline = [] }
    await screen.first.read()
    #expect(screen.first.isNeeded)
  }

  /// Créé sans réponse, puis liste illisible : « Réessayer » le retrouve, avec l'écriture choisie.
  @Test func aCalendarFoundLaterKeepsItsWriting() async throws {
    let screen = try await open { $0.appearing = "Menus du foyer" }
    screen.server.change { $0.offline = ["calendar_create", "snapshot"] }
    await screen.model.approve(with: screen.first)
    #expect(screen.model.message == FirstCalendar.unsure)
    #expect(!screen.first.isNeeded)
    screen.server.change { $0.offline = [] }
    await screen.first.read()
    screen.model.calendarsRead(screen.first)
    #expect(screen.model.message == nil)
    #expect(screen.model.rights.values.map { $0 } == [true])
    #expect(screen.server.creations == 1)
  }

  /// Même chemin, écriture décochée : elle le reste.
  @Test func aCalendarFoundLaterStaysReadOnlyWhenAsked() async throws {
    let screen = try await open { $0.appearing = "Menus du foyer" }
    screen.server.change { $0.offline = ["calendar_create", "snapshot"] }
    screen.first.writable = false
    await screen.model.approve(with: screen.first)
    screen.server.change { $0.offline = [] }
    await screen.first.read()
    screen.model.calendarsRead(screen.first)
    #expect(screen.model.rights.values.map { $0 } == [false])
    #expect(screen.pairing.sent.isEmpty)
  }

  /// Autre compte : ni le nom ni le droit choisis avec l'ancien.
  @Test func anotherAccountStartsAfresh() throws {
    let first = try makeScreen().first
    first.name = "Maison"
    first.writable = false
    first.reset()
    #expect(first.name == MenusModel.defaultCalendarName)
    #expect(first.writable)
    #expect(!first.isNeeded)
  }

  /// Fermé pendant la création : la demande est rendue, rien n'est approuvé.
  @Test func closingDuringTheCreationApprovesNothing() async throws {
    let screen = try await open()
    let (gate, end) = AsyncStream.makeStream(of: Void.self)
    await screen.gateway.setMenus { [server = screen.server] action in
      if action == "calendar_create" { for await _ in gate {} }
      return try server.answer(action)
    }
    let approval = Task { await screen.model.approve(with: screen.first) }
    while !screen.menus.busy { await Task.yield() }
    await screen.model.release()
    end.finish()
    await approval.value
    #expect(screen.pairing.actions == ["claim", "release"])
  }

  @Test func theNameFollowsTheServerRules() throws {
    let first = try makeScreen().first
    #expect(first.problem == nil)
    first.name = "   "
    #expect(first.problem == FirstCalendar.nameNeeded)
    first.name = " " + String(repeating: "🍲", count: FirstCalendar.nameLimit) + " "
    #expect(first.problem == nil)
    first.name = String(repeating: "a", count: FirstCalendar.nameLimit + 1)
    #expect(first.problem == FirstCalendar.nameTooLong)
  }
}
