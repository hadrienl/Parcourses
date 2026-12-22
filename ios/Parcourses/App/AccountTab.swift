import SwiftUI

/// Destination utilisateur : le compte existant, ou la connexion, et les informations de l'application.
struct AccountTab: View {
  let isActive: Bool
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(AccountDeletion.self) private var deletion: AccountDeletion?
  @Environment(RootChrome.self) private var chrome
  @Environment(AppNavigation.self) private var navigation
  @State private var accountIsBlocking = false

  var body: some View {
    Group {
      if let account, account.isAvailable, account.kind == .email {
        AccountView(account: account) { accountIsBlocking = $0 }
      } else {
        NavigationStack {
          List {
            if let account, account.isAvailable {
              Section {
                Button {
                  chrome.signIn = account.makeLink()
                } label: {
                  HStack {
                    Image(systemName: "person.crop.circle").accessibilityHidden(true)
                    Text("Se connecter")
                  }.touchTarget()
                }
                .disabled(account.isSignOutPending)
                .accessibilityIdentifier("userSignIn")
              }.kitchenRow()
            }
            Section { AccountAboutLink() }.kitchenRow()
          }
          .font(.body)
          .ticketBackground()
          .navigationTitle("Compte")
          .navigationBarTitleDisplayMode(.inline)
        }
      }
    }
    .marketListSurface()
    // Le message de fin suit le type de compte noté dans le drapeau de suppression (#122), pas `account.kind`, purgé.
    .accountDeletionPresentation(deletion, isHidden: !isActive)
    .signOutFailurePresentation(account, isHidden: !isActive)
    .overlay {
      if isActive, account?.isSigningOut == true { SignOutVeil() }
    }
    .onChange(of: isBlocking, initial: true) { _, _ in updateBlocking() }
    .onChange(of: isActive) { _, _ in updateBlocking() }
  }

  /// De la confirmation jusqu'au message de fin lu : c'est cet onglet qui les présente.
  private var isBlocking: Bool {
    accountIsBlocking || deletion?.isConfirming == true || (deletion?.status ?? .idle) != .idle
      || account?.isSigningOut == true || account?.signOutFailed == true
  }

  private func updateBlocking() {
    navigation.blocksTabChanges = isActive && isBlocking
  }
}

struct AccountAboutLink: View {
  var body: some View {
    NavigationLink {
      AboutView()
    } label: {
      HStack {
        Image(systemName: "info.circle").foregroundStyle(Kitchen.accent).accessibilityHidden(true)
        Text("À propos").foregroundStyle(Kitchen.ink)
      }.touchTarget()
    }
    .accessibilityIdentifier("about")
  }
}
