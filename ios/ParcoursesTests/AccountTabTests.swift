import SwiftUI
import Testing
import UIKit

@testable import Parcourses

/// Onglet Compte dans une vraie fenêtre (#233) : son blocage de la navigation suit l'opération réelle, et c'est lui qui
/// présente le message de fin.
@MainActor
final class AccountTabHost {
  let navigation = AppNavigation()
  private let window: UIWindow

  init(account: AccountSession? = nil, deletion: AccountDeletion? = nil) throws {
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    window = UIWindow(windowScene: scene)
    navigation.select(.account)
    window.rootViewController = UIHostingController(
      rootView: AccountTab(isActive: true)
        .environment(navigation).environment(RootChrome()).environment(account).environment(deletion))
    window.makeKeyAndVisible()
  }

  /// Titre de l'alerte présentée.
  var alertTitle: String? {
    var controller = window.rootViewController
    while let next = controller?.presentedViewController { controller = next }
    return (controller as? UIAlertController)?.title
  }

  /// Attend un rendu qui remplit `condition`, au plus 10 s.
  func waits(until condition: () -> Bool) async -> Bool {
    for _ in 0..<200 {
      if condition() { return true }
      try? await Task.sleep(for: .milliseconds(50))
    }
    return condition()
  }

  func close() {
    window.rootViewController?.dismiss(animated: false)
    window.isHidden = true
    window.rootViewController = nil
  }
}

@MainActor
@Suite(.serialized) struct AccountTabTests {
  /// Suppression réussie : l'onglet reste bloqué tant que le message de fin n'est pas lu, sinon il le perdrait.
  @Test func deletionHoldsTheTabUntilItsMessageIsRead() async throws {
    let app = try DeletionHarness()
    let deletion = app.makeDeletion()
    let host = try AccountTabHost(deletion: deletion)
    defer { host.close() }
    #expect(await host.waits(until: { !host.navigation.blocksTabChanges }))

    await deletion.delete()
    #expect(deletion.status != .idle)
    #expect(await host.waits(until: { host.navigation.blocksTabChanges && host.alertTitle != nil }))
    #expect(!host.navigation.select(.today))
    host.navigation.openList(UUID())
    #expect(host.navigation.tab == .account)

    deletion.acknowledge()
    #expect(await host.waits(until: { !host.navigation.blocksTabChanges }))
    #expect(host.navigation.select(.today))
  }
}
