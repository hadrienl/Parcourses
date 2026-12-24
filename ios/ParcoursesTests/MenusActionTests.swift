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
