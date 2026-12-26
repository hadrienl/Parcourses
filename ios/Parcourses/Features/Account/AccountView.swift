import SwiftUI

/// Vue Compte (#336) : quatre lignes, une page chacune, dans le même ordre que sur Android. Au-dessus, seulement en cas
/// de problème, des bandeaux : changement de compte inachevé (#129), compte suspendu ou session perdue.
/// Android : `AccountScreen`.
struct AccountView: View {
  let prompts: AccountPrompts
  /// Absent dans les aperçus et les tests ; sans serveur, `isAvailable` est faux.
  @Environment(AccountSession.self) private var account: AccountSession?

  var body: some View {
    List {
      if let account, account.isAvailable, account.kind == .email {
        // La synchronisation est arrêtée : le plus important d'abord.
        if account.isSwitchBlocked { SwitchBlockedSection(account: account).kitchenRow() }
        SessionLostSection(account: account, prompts: prompts)
      }
      Section {
        AccountRow(
          title: "Connexion utilisateur", systemImage: "person.crop.circle", route: .userConnection, value: userValue
        )
        .accessibilityIdentifier("userConnection")
        // Sans serveur, rien n'y fonctionnerait.
        if account?.isAvailable == true {
          AccountRow(title: "Connexion agents", systemImage: "key", route: .agents)
            .accessibilityIdentifier("agentConnections")
        }
        AccountRow(title: "Minuteries", systemImage: "timer", route: .recipeTimers)
          .accessibilityIdentifier("recipeAlarmSettings")
        AccountRow(title: "À propos", systemImage: "info.circle", route: .about)
          .accessibilityIdentifier("about")
      }.kitchenRow()
    }
    .redrawnWithMonth()
    .accessibilityIdentifier("accountContent")
    .font(.body)
    .ticketBackground()
    .navigationTitle("Compte")
    .navigationBarTitleDisplayMode(.inline)
    .task { await account?.refresh() }
  }

  private var userValue: String? {
    guard let account, account.isAvailable else { return nil }
    return account.kind == .email ? account.email : "Non connecté"
  }
}

/// Ligne qui ouvre une page. L'icône, décorative, s'efface aux tailles d'accessibilité.
private struct AccountRow: View {
  let title: String
  let systemImage: String
  let route: AccountRoute
  var value: String?
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    NavigationLink(value: route) {
      HStack(spacing: Space.s) {
        if !typeSize.isAccessibilitySize {
          Image(systemName: systemImage)
            .foregroundStyle(Kitchen.accent)
            .frame(minWidth: 28)
            .accessibilityHidden(true)
        }
        VStack(alignment: .leading, spacing: 2) {
          Text(title).foregroundStyle(Kitchen.ink)
          if let value { Text(value).font(.subheadline).foregroundStyle(Kitchen.inkMuted) }
        }
        .fixedSize(horizontal: false, vertical: true)
      }
      .padding(.vertical, Space.xs)
      .touchTarget(minHeight: TicketMetrics.rowMin)
    }
  }
}

/// Session perdue d'un compte e-mail, dans Compte, Connexion utilisateur et Connexion agents. Compte suspendu (#336) :
/// jamais « Se reconnecter », qui ne peut pas aboutir.
struct SessionLostSection: View {
  let account: AccountSession
  let prompts: AccountPrompts
  @Environment(RootChrome.self) private var chrome
  @Environment(\.openURL) private var openURL
  @Environment(\.dynamicTypeSize) private var typeSize
  /// Aucune app de messagerie : l'adresse s'affiche dans le bandeau.
  @State private var showsAddress = false

  var body: some View {
    if account.isSignOutPending {
      EmptyView()
    } else if account.isSuspended {
      suspended.kitchenRow()
    } else if account.needsSignIn {
      lost.kitchenRow()
    }
  }

  private var lost: some View {
    Section {
      heading("Reconnectez-vous pour synchroniser.", systemImage: "key").padding(.vertical, Space.xs)
      action("Se reconnecter") { chrome.signIn = account.makeLink() }
        .accessibilityIdentifier("accountReconnect")
    }
  }

  private var suspended: some View {
    Section {
      VStack(alignment: .leading, spacing: Space.xs) {
        heading(AccountSuspendedTexts.title, systemImage: "lock").font(.headline)
        Text(AccountSuspendedTexts.message)
      }
      .fixedSize(horizontal: false, vertical: true)
      .foregroundStyle(Kitchen.ink)
      .padding(.vertical, Space.xs)
      .accessibilityElement(children: .combine)
      .accessibilityIdentifier("accountSuspended")
      action(PurgeHelpTexts.contact) {
        guard let url = PrivacyLinks.suspension else { return }
        openURL(url) { accepted in
          if !accepted { showsAddress = true }
        }
      }
      .accessibilityIdentifier("accountSuspendedContact")
      if showsAddress { PurgeSupportAddress() }
      action("Continuer sans compte") { prompts.leaveWithoutAccount(account) }
        .accessibilityIdentifier("accountSuspendedAnonymous")
    }
  }

  /// Icône et texte côte à côte plutôt qu'un `Label` : titre rogné selon l'audit dans une ligne de `List`.
  private func heading(_ text: String, systemImage: String) -> some View {
    HStack(alignment: .firstTextBaseline, spacing: Space.xs) {
      if !typeSize.isAccessibilitySize { Image(systemName: systemImage).accessibilityHidden(true) }
      Text(text).fixedSize(horizontal: false, vertical: true)
    }
    .foregroundStyle(Kitchen.ink)
  }

  private func action(_ title: String, perform: @escaping () -> Void) -> some View {
    Button(action: perform) {
      Text(title).frame(maxWidth: .infinity, alignment: .leading).touchTarget()
    }
    .foregroundStyle(Kitchen.accent)
    .disabled(prompts.isLeaving || account.isSigningOut)
  }
}

/// Textes d'un compte suspendu (#336), les mêmes que sur Android et sur la page de connexion des agents.
nonisolated enum AccountSuspendedTexts {
  static let title = "Compte suspendu"
  static let message = "Ce compte est suspendu : il ne peut pas se connecter pour le moment."
}
