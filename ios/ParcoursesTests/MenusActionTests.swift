import Foundation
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
    // L'appelant montre lui-même l'échec : le message des menus n'est pas touché.
    model.error = nil
    #expect(await model.perform("agent_favorites_set", reportsError: false) == nil)
    #expect(model.error == nil)
    open.finish()
    #expect(await first.value)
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
}
