import SwiftUI

/// Onglet Compte (#212, #336) : la vue Compte, puis une page par ligne. Il porte ce qui bloque la navigation, les
/// messages de fin et le formulaire de connexion en cours, que ses pages ne perdent donc pas.
struct AccountTab: View {
  let menus: MenusModel
  let isActive: Bool
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(AccountDeletion.self) private var deletion: AccountDeletion?
  @Environment(AppNavigation.self) private var navigation
  @Environment(PairingCenter.self) private var pairing: PairingCenter?
  @State private var prompts = AccountPrompts()
  /// Formulaire de Connexion utilisateur, tant que sa page est ouverte.
  @State private var form: AccountLink?
  /// Jeton personnel en cours de création (#396).
  @State private var isCreatingToken = false

  var body: some View {
    NavigationStack(path: path) {
      AccountView(prompts: prompts)
        .navigationDestination(for: AccountRoute.self) { page($0) }
    }
    .toolbar(TabLock.hidesTabBar && navigation.blocksTabChanges ? .hidden : .visible, for: .tabBar)
    .marketListSurface()
    .accountPrompts(prompts, account: account)
    // Le message de fin suit le type de compte noté dans le drapeau de suppression (#122), pas `account.kind`, purgé.
    .accountDeletionPresentation(deletion, isHidden: !isActive)
    .signOutFailurePresentation(account, isHidden: !isActive)
    .overlay {
      if isActive, account?.isSigningOut == true { SignOutVeil() }
    }
    .onChange(of: isBlocking, initial: true) { _, _ in updateBlocking() }
    .onChange(of: isActive) { _, _ in updateBlocking() }
    .onChange(of: needsForm, initial: true) { _, needed in updateForm(needed) }
    // Connexion terminée : le compte ouvert, `needsForm` ne change plus. C'est la page quittée qui retire le formulaire.
    .onChange(of: navigation.account.contains(.userConnection)) { _, _ in updateForm(needsForm) }
    // Page quittée pendant l'envoi du code : le formulaire part à l'issue de la requête.
    .onChange(of: form?.isBusy) { _, _ in updateForm(needsForm) }
  }

  // MARK: - Pages

  /// Pendant une opération de compte ou la création d'un jeton, la page affichée reste, même si l'onglet est retouché.
  private var path: Binding<[AccountRoute]> {
    Binding(
      get: { navigation.account },
      set: { if !navigation.blocksTabChanges, !isCreatingToken { navigation.account = $0 } })
  }

  @ViewBuilder private func page(_ route: AccountRoute) -> some View {
    switch route {
    case .userConnection:
      UserConnectionView(account: account, form: visibleForm, prompts: prompts) { showsLists in
        navigation.account = []
        if showsLists { navigation.select(.lists) }
      }
    case .agents:
      AgentsView(model: menus, prompts: prompts)
    case .agentSteps(let client):
      if let endpoint { AgentConnectDetail(client: client, endpoint: endpoint, model: menus) }
    case .agentToken(let client):
      if let endpoint {
        AgentTokenDetail(client: client, endpoint: endpoint, model: menus, creating: $isCreatingToken)
      }
    case .agentCode:
      PairingCodeEntry { secret in
        // La racine présente la demande, par-dessus « Connexion agents ».
        navigation.account = [.agents]
        pairing?.present(secret)
      }
    case .recipeTimers:
      RecipeAlarmSettingsView()
    case .about:
      AboutView()
    }
  }

  private var endpoint: String? { menus.endpoint?.absoluteString }

  // MARK: - Formulaire de connexion

  private var isEmailAccount: Bool { account?.isAvailable == true && account?.kind == .email }

  private var needsForm: Bool {
    navigation.account.contains(.userConnection) && account?.isAvailable == true && !isEmailAccount
  }

  /// Le compte devient un compte e-mail dès le code accepté : le formulaire reste jusqu'à sa dernière étape. Connecté
  /// d'ailleurs (« Partager », une invitation), un code demandé ici ne sert plus : l'accepter remplacerait ce compte sans
  /// l'avertissement ni la purge d'un changement de compte.
  private var visibleForm: AccountLink? {
    guard let form, !isEmailAccount || form.isBusy || form.phase == .done else { return nil }
    return form
  }

  private func updateForm(_ needed: Bool) {
    if needed {
      if form == nil { form = account?.makeFormLink() }
    } else if !navigation.account.contains(.userConnection), form?.isBusy != true {
      form = nil
    }
  }

  // MARK: - Blocage

  /// De la confirmation jusqu'au message de fin lu : c'est cet onglet qui les présente. « Se déconnecter » et « Continuer
  /// sans compte » suspendent la synchro : l'onglet ne se quitte pas avant leur « Annuler », qui la reprend.
  private var isBlocking: Bool {
    form?.isBusy == true || prompts.isLeaving || deletion?.isConfirming == true
      || (deletion?.status ?? .idle) != .idle || account?.isSigningOut == true || account?.signOutFailed == true
  }

  private func updateBlocking() {
    navigation.blocksTabChanges = isActive && isBlocking
  }
}
