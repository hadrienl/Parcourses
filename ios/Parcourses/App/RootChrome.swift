import SwiftUI

/// Compte et À propos (#212), communs aux quatre onglets : les boutons sont en tête de chaque racine ; les feuilles, le
/// voile et l'alerte d'échec de déconnexion sont présentés une seule fois, par la racine, au-dessus des onglets.
@MainActor @Observable final class RootChrome {
  var showsAbout = false
  var showsAccount = false
  var signIn: AccountLink?

  /// Une feuille Compte ou À propos est ouverte : c'est elle qui porte le voile et l'alerte de déconnexion.
  var isSheetShown: Bool { showsAbout || showsAccount }
}

extension View {
  /// En tête d'une racine d'onglet : bouton Compte (#108) à gauche, À propos à droite, bandeau de session perdue.
  func rootChrome() -> some View {
    modifier(RootChromeToolbar())
  }

  /// Présentations du compte, une seule fois pour toute la racine.
  func accountPresentations(_ account: AccountSession?, chrome: RootChrome) -> some View {
    modifier(AccountPresentations(account: account, chrome: chrome))
  }
}

private struct RootChromeToolbar: ViewModifier {
  @Environment(RootChrome.self) private var chrome
  /// Absent sans serveur : aucune entrée de connexion.
  @Environment(AccountSession.self) private var account: AccountSession?

  func body(content: Content) -> some View {
    content
      .toolbar {
        // Bouton compte, visible dans tous les états (#108).
        if let account, account.isAvailable {
          ToolbarItem(placement: .topBarLeading) {
            RootAccountButton(account: account) {
              chrome.signIn = account.makeLink()
            } onAccount: {
              chrome.showsAccount = true
            }
          }
        }
        ToolbarItem(placement: .topBarTrailing) {
          Button("À propos", systemImage: "info.circle") { chrome.showsAbout = true }
            .accessibilityIdentifier("about")
        }
      }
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
      .sheet(isPresented: $chrome.showsAbout) { AboutView() }
      .sheet(isPresented: $chrome.showsAccount) {
        if let account { AccountView(account: account) }
      }
      .sheet(item: $chrome.signIn) { link in
        AccountSignInView(link: link) { Task { await account?.linkDidFinish() } }
      }
      // Déconnexion interrompue au lancement, ou feuille fermée : l'alerte et le voile viennent ici. Une feuille
      // ouverte (Compte, À propos) les porte elle-même.
      .signOutFailurePresentation(account, isHidden: chrome.isSheetShown)
      .overlay {
        if account?.isSigningOut == true, !chrome.isSheetShown { SignOutVeil() }
      }
  }
}

/// Anonyme : « Se connecter » ouvre la liaison ou la connexion (#87, écran 4). Compte e-mail : la pastille de
/// l'initiale ouvre l'écran Compte. Tant qu'une déconnexion attend sa purge, le bouton reste visible mais inactif :
/// seul « Réessayer » est proposé.
private struct RootAccountButton: View {
  let account: AccountSession
  let onSignIn: () -> Void
  let onAccount: () -> Void

  var body: some View {
    switch AccountEntry.of(kind: account.kind, displayName: account.displayName) {
    case .signIn:
      Button(action: onSignIn) {
        Label("Se connecter", systemImage: "person.crop.circle").labelStyle(.titleAndIcon)
      }
      .disabled(account.isSignOutPending)
      .accessibilityIdentifier("signIn")
    case .account(let initial):
      let label = AccountEntry.accountLabel(displayName: account.displayName, needsSignIn: account.needsSignIn)
      Button(action: onAccount) {
        // Même pastille que celles des membres (maquette, « Avatars »), dessinée : la barre ne suit pas Dynamic Type.
        Group {
          if let initial {
            BarAvatarStack(labels: [initial])
          } else {
            Image(systemName: "person.crop.circle.fill").font(.title2).foregroundStyle(Palette.accent)
          }
        }
        .frame(minWidth: 44, minHeight: 44)
        .contentShape(Rectangle())
        // Style simple : l'état inactif ne se voit pas de lui-même.
        .opacity(account.isSignOutPending ? 0.38 : 1)
      }
      .buttonStyle(.plain)
      .disabled(account.isSignOutPending)
      .accessibilityLabel(label)
      .accessibilityHint("Ouvre votre compte")
      // Visionneuse de grand contenu (appui long), comme les boutons système de la barre.
      .accessibilityShowsLargeContentViewer {
        Label(label, systemImage: "person.crop.circle")
      }
      .accessibilityIdentifier("account")
    }
  }
}
