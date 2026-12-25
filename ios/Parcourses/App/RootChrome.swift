import SwiftUI

/// État du compte partagé par la racine (#212) : le compte et la connexion s'ouvrent depuis l'onglet Compte, jamais
/// depuis la barre des autres onglets. Ceux-ci ne montrent que le bandeau d'une session perdue.
@MainActor @Observable final class RootChrome {
  var signIn: AccountLink?
  var isAccountTabSelected = false
}

extension View {
  /// En tête d'une racine d'onglet : bandeau de session perdue, sans bouton de compte.
  func rootChrome() -> some View {
    modifier(RootSessionBanner())
  }

  /// Présentations du compte, une seule fois pour toute la racine.
  func accountPresentations(_ account: AccountSession?, chrome: RootChrome) -> some View {
    modifier(AccountPresentations(account: account, chrome: chrome))
  }
}

private struct RootSessionBanner: ViewModifier {
  @Environment(RootChrome.self) private var chrome
  /// Absent sans serveur : aucune session à rétablir.
  @Environment(AccountSession.self) private var account: AccountSession?

  func body(content: Content) -> some View {
    content
      .safeAreaInset(edge: .top) {
        if let account, account.needsSignIn, !account.isSignOutPending {
          SessionLostBanner(account: account) { chrome.signIn = account.makeLink() }
        }
      }
  }
}

private struct AccountPresentations: ViewModifier {
  let account: AccountSession?
  @Bindable var chrome: RootChrome

  func body(content: Content) -> some View {
    content
      .sheet(item: $chrome.signIn) { link in
        AccountSignInView(link: link) { Task { await account?.linkDidFinish() } }
          .modifier(RingingTimersBanner())
      }
      // Déconnexion interrompue au lancement : l'alerte et le voile viennent ici. L'onglet Compte actif les porte
      // lui-même.
      .signOutFailurePresentation(account, isHidden: chrome.isAccountTabSelected)
      .overlay {
        if account?.isSigningOut == true, !chrome.isAccountTabSelected { SignOutVeil() }
      }
  }
}
