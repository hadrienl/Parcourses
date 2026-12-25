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
  private var hasAppeared = false

  init(account: AccountSession? = nil, deletion: AccountDeletion? = nil) throws {
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    window = UIWindow(windowScene: scene)
    navigation.select(.account)
    window.rootViewController = UIHostingController(
      rootView: AccountTab(menus: MenusModel(gateway: nil), isActive: true)
        .environment(navigation).environment(RootChrome()).environment(account).environment(deletion)
        .onAppear { [weak self] in self?.hasAppeared = true })
    window.makeKeyAndVisible()
  }

  /// Premier rendu fait : l'onglet observe désormais l'opération, qui peut commencer.
  func appears() async -> Bool { await waits { self.hasAppeared } }

  /// Pile de pages réellement affichée.
  var stack: UINavigationController? {
    func find(_ controller: UIViewController?) -> UINavigationController? {
      guard let controller else { return nil }
      if let found = controller as? UINavigationController { return found }
      return controller.children.lazy.compactMap(find).first
    }
    return find(window.rootViewController)
  }

  /// Titre de l'alerte présentée.
  var alertTitle: String? { alert?.title }

  var alert: UIAlertController? {
    var controller = window.rootViewController
    while let next = controller?.presentedViewController { controller = next }
    return controller as? UIAlertController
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
    #expect(await host.appears())
    #expect(!host.navigation.blocksTabChanges)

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

  /// Message de fin fermé par le système, sans bouton (#248) : il revient, sinon l'onglet resterait bloqué sans rien à
  /// l'écran.
  @Test func anUnreadOutcomeComesBackWhenItsAlertIsClosed() async throws {
    let app = try DeletionHarness()
    let deletion = app.makeDeletion()
    let host = try AccountTabHost(deletion: deletion)
    defer { host.close() }
    #expect(await host.appears())
    await deletion.delete()
    #expect(await host.waits(until: { host.alert != nil }))
    let first = try #require(host.alert)
    first.dismiss(animated: false)
    #expect(await host.waits(until: { host.alert != nil && host.alert !== first }))
    #expect(host.alertTitle == first.title)
    #expect(host.navigation.blocksTabChanges)

    deletion.acknowledge()
    #expect(await host.waits(until: { !host.navigation.blocksTabChanges }))
  }

  /// « Supprimer toutes vos données ? » affichée : un lien reçu ne présente pas sa carte par-dessus.
  @Test func confirmingADeletionHoldsTheTab() async throws {
    let deletion = try DeletionHarness().makeDeletion()
    let host = try AccountTabHost(deletion: deletion)
    defer { host.close() }
    #expect(await host.appears())

    deletion.isConfirming = true
    #expect(await host.waits(until: { host.navigation.blocksTabChanges }))
    #expect(host.navigation.presentable(OpenedInvitation(token: "jeton")) == nil)

    deletion.isConfirming = false
    #expect(await host.waits(until: { !host.navigation.blocksTabChanges }))
  }

  /// Second appui sur l'onglet pendant une opération : le système vide la pile, la page revient (#336).
  @Test func theSystemCannotPopAPageDuringAnOperation() async throws {
    let deletion = try DeletionHarness().makeDeletion()
    let host = try AccountTabHost(deletion: deletion)
    defer { host.close() }
    host.navigation.openAccount(.userConnection)
    #expect(await host.appears())
    #expect(await host.waits(until: { host.stack?.viewControllers.count == 2 }))
    deletion.isConfirming = true
    #expect(await host.waits(until: { host.navigation.blocksTabChanges }))

    host.stack?.popToRootViewController(animated: false)
    try await Task.sleep(for: .seconds(1))
    #expect(host.navigation.account == [.userConnection])
    #expect(host.stack?.viewControllers.count == 2)
  }

  /// Page ouverte pendant une suppression (#336) : aucun renvoi vers une autre page de Compte ne la quitte.
  @Test func theUserConnectionPageStaysOpenDuringADeletion() async throws {
    let app = try DeletionHarness()
    let deletion = app.makeDeletion()
    let host = try AccountTabHost(deletion: deletion)
    defer { host.close() }
    host.navigation.openAccount(.userConnection)
    #expect(await host.appears())
    await deletion.delete()
    #expect(await host.waits(until: { host.navigation.blocksTabChanges }))
    host.navigation.openAccount(.about)
    #expect(host.navigation.account == [.userConnection])
    deletion.acknowledge()
    #expect(await host.waits(until: { !host.navigation.blocksTabChanges }))
    host.navigation.openAccount(.about)
    #expect(host.navigation.account == [.about])
  }

  /// L'app reconstruite après une suppression garde le lien d'invitation reçu pendant celle-ci.
  @Test func restartKeepsTheOpenedInvitation() throws {
    let handler = CheckNextItemRouter.handler
    defer { CheckNextItemRouter.handler = handler }
    let defaults = try #require(UserDefaults(suiteName: "tests.restart.\(UUID().uuidString)"))
    let container = try PersistenceStack.makeContainer(storage: .inMemory)
    let app = AppModel(
      environment: try AppEnvironment(container: container),
      flags: UserDefaultsAccountDeletionFlagStore(defaults: defaults),
      signOutFlags: UserDefaultsAccountSignOutFlagStore(defaults: defaults))
    let before = try #require(app.sharing)
    let link = OpenedInvitation(token: "jeton")
    before.openedLink = link

    app.restart()
    #expect(app.generation == 1)
    let after = try #require(app.sharing)
    #expect(after !== before)
    #expect(after.openedLink == link)
  }
}
