import SwiftUI

/// Ce que la vue Compte et ses pages demandent (#108, #336) : les présentations vivent au niveau de l'onglet, une
/// feuille ou une alerte posée dans une ligne de `List` étant fragile.
@MainActor @Observable final class AccountPrompts {
  var confirmsSignOut = false
  var confirmsAnonymous = false
  var editsName = false
  var nameInput = ""
  var nameFailed = false
  /// Compté après la suspension de la synchro : des entrées (`pending` ou `failed`) restent dans la file.
  private(set) var losesChanges = false
  /// Bouton touché, synchro en cours de suspension : la confirmation suit.
  private var isPreparing = false
  /// Départ confirmé, jusqu'à son issue : l'alerte se ferme avant que `AccountSession` ne commence.
  private var isConfirmed = false

  /// La synchro est suspendue, ou va l'être : « Annuler » la reprend.
  var isLeaving: Bool { isPreparing || confirmsSignOut || confirmsAnonymous || isConfirmed }

  /// « Se déconnecter ».
  func signOut(_ account: AccountSession) {
    leave(account) { self.confirmsSignOut = true }
  }

  /// « Continuer sans compte ».
  func leaveWithoutAccount(_ account: AccountSession) {
    leave(account) { self.confirmsAnonymous = true }
  }

  /// Bouton de la confirmation : aucun instant sans blocage entre l'alerte et l'opération.
  func confirm(_ operation: @escaping () async -> Void) {
    isConfirmed = true
    Task {
      await operation()
      isConfirmed = false
    }
  }

  /// Synchro suspendue avant de compter ce qui reste dans la file.
  private func leave(_ account: AccountSession, confirm: @escaping () -> Void) {
    guard !isLeaving else { return }
    isPreparing = true
    Task {
      losesChanges = await account.prepareToLeave()
      confirm()
      isPreparing = false
    }
  }
}

extension View {
  /// Alertes de la vue Compte et de ses pages.
  func accountPrompts(_ prompts: AccountPrompts, account: AccountSession?) -> some View {
    modifier(AccountPromptsPresentation(prompts: prompts, account: account))
  }

  /// Confirmation de « Continuer sans compte ».
  func continueWithoutAccountConfirmation(_ prompts: AccountPrompts, account: AccountSession?) -> some View {
    modifier(ContinueWithoutAccountConfirmation(prompts: prompts, account: account))
  }
}

private struct ContinueWithoutAccountConfirmation: ViewModifier {
  @Bindable var prompts: AccountPrompts
  let account: AccountSession?

  func body(content: Content) -> some View {
    content.alert("Continuer sans compte ?", isPresented: $prompts.confirmsAnonymous) {
      Button("Continuer sans compte", role: .destructive) {
        prompts.confirm { await account?.continueWithoutAccount() }
      }
      .accessibilityIdentifier("confirmContinueWithoutAccount")
      Button("Annuler", role: .cancel) { account?.cancelLeaving() }
    } message: {
      Text(message)
    }
  }

  /// Les listes du compte restent sur le serveur, l'appareil repart vide (README des vecteurs).
  private var message: String {
    var sentences = [
      "Les listes de votre compte seront retirées de cet appareil, mais restent dans votre compte. Vous repartirez avec un compte anonyme vide."
    ]
    if prompts.losesChanges { sentences.append("Les modifications pas encore envoyées seront perdues.") }
    return sentences.joined(separator: " ")
  }
}

private struct AccountPromptsPresentation: ViewModifier {
  @Bindable var prompts: AccountPrompts
  let account: AccountSession?

  func body(content: Content) -> some View {
    content
      .continueWithoutAccountConfirmation(prompts, account: account)
      .alert("Se déconnecter ?", isPresented: $prompts.confirmsSignOut) {
        Button("Se déconnecter", role: .destructive) { prompts.confirm { await account?.signOut() } }
          .accessibilityIdentifier("confirmSignOut")
        Button("Annuler", role: .cancel) { account?.cancelLeaving() }
      } message: {
        Text(signOutMessage)
      }
      .alert("Prénom", isPresented: $prompts.editsName) {
        TextField("Prénom", text: $prompts.nameInput)
          .textContentType(.givenName)
        Button("Annuler", role: .cancel) {
          // La confirmation se referme, rien d'autre.
        }
        Button("Enregistrer") {
          let input = prompts.nameInput
          Task {
            let saved = await account?.updateDisplayName(input) ?? false
            prompts.nameFailed = !saved
          }
        }
        .disabled(AccountLink.validDisplayName(prompts.nameInput) == nil)
      } message: {
        Text("Les personnes avec qui vous partagez une liste verront ce prénom.")
      }
      .alert("Le prénom n'a pas été enregistré.", isPresented: $prompts.nameFailed) {
        Button("OK", role: .cancel) {
          // Message lu : le prénom reste modifiable.
        }
      } message: {
        Text("Vérifiez votre connexion, puis réessayez. Entre 1 et 40 caractères, sans adresse ni lien.")
      }
  }

  private var signOutMessage: String {
    var sentences = ["Vos listes restent dans votre compte. Elles seront retirées de cet appareil."]
    if prompts.losesChanges {
      sentences.append("Les modifications pas encore envoyées seront perdues.")
    }
    return sentences.joined(separator: " ")
  }
}

extension View {
  /// Purge de la déconnexion en échec : « Réessayer », seule issue. Reportée, elle reprendrait au lancement suivant et
  /// effacerait un compte ouvert entre-temps. À partir du seuil d'échecs (#129), le message dit quoi faire et « Nous
  /// écrire » s'ajoute. `isHidden` : une feuille est ouverte par-dessus, c'est elle qui présente l'alerte.
  func signOutFailurePresentation(_ account: AccountSession?, isHidden: Bool = false) -> some View {
    modifier(SignOutFailurePresentation(account: account, isHidden: isHidden))
  }
}

private struct SignOutFailurePresentation: ViewModifier {
  let account: AccountSession?
  let isHidden: Bool
  @Environment(\.openURL) private var openURL
  /// « Nous écrire » touché : l'alerte, fermée par son bouton, revient dès que le `mailto:` est parti (elle attend le
  /// retour dans l'app), ou à la fermeture de la feuille de l'adresse.
  @State private var isContacting = false
  /// Aucune app de messagerie : l'adresse s'affiche dans une feuille, en texte sélectionnable.
  @State private var showsAddress = false
  /// « Réessayer » touché : l'alerte reste masquée jusqu'à ce qu'un rendu observe le résultat de la tentative (voir
  /// `onChange` ci-dessous).
  @State private var isRetrying = false
  /// Durée laissée à l'alerte pour se fermer avant la nouvelle tentative, avec de la marge pour un appareil chargé.
  private static let dismissalDelay = Duration.seconds(1)

  func body(content: Content) -> some View {
    content
      // Alerte fermée par « Réessayer » ou « Nous écrire » : un article ajouté serait effacé avec le reste.
      .overlay {
        if isRetrying || isContacting, !isHidden { SignOutVeil() }
      }
      .alert(PurgeHelpTexts.signOutTitle, isPresented: isPresented) {
        Button(PurgeHelpTexts.retry) {
          isRetrying = true
          let failures = account?.purgeFailureCount
          Task {
            // La tentative part une fois l'alerte fermée : une purge qui échoue tout de suite la représentait pendant
            // son animation de fermeture, et iOS 27 abandonne cette présentation sans rien dire (constaté au 3ᵉ échec,
            // une fois sur deux, en local sur iOS 27.0).
            try? await Task.sleep(for: Self.dismissalDelay)
            await account?.retrySignOut()
            // Tentative abandonnée sans rien changer (une autre opération en cours) : aucun `onChange` ne viendra.
            // Après un échec ou une réussite, c'est `onChange` qui rend la main, jamais cette tâche : elle peut finir
            // avant le rendu et effacerait la transition.
            if account?.purgeFailureCount == failures && account?.signOutFailed == true { isRetrying = false }
          }
        }
        .accessibilityIdentifier("retrySignOut")
        if needsHelp {
          Button(PurgeHelpTexts.contact) { contact() }
            .accessibilityIdentifier("contactSupport")
        }
      } message: {
        Text(needsHelp ? PurgeHelpTexts.signOutHelpMessage : PurgeHelpTexts.signOutMessage)
      }
      .sheet(isPresented: $showsAddress, onDismiss: { isContacting = false }, content: PurgeSupportSheet.init)
      // Une purge rejouée qui échoue repasse `signOutFailed` de faux à vrai sans rendu entre les deux : le getter
      // restait vrai, et SwiftUI, qui ne voyait aucune transition, ne présentait plus l'alerte qu'UIKit venait de
      // fermer (constaté sur iOS 27, au 2ᵉ ou 3ᵉ échec ; iOS 18 et 26 la présentaient de nouveau). Masquée pendant la
      // tentative, l'alerte n'est rendue de nouveau qu'après ce rendu-ci, où elle est fausse : la transition existe.
      // Chaque échec incrémente `purgeFailureCount`, une réussite le remet à zéro.
      .onChange(of: account?.purgeFailureCount) { isRetrying = false }
      .onChange(of: account?.signOutFailed) { isRetrying = false }
  }

  private var needsHelp: Bool { account?.needsPurgeHelp == true }

  private var failure: PurgeFailure {
    account?.lastPurgeFailure ?? PurgeFailure(operation: .signOut, step: .unknown)
  }

  private func contact() {
    isContacting = true
    openURL(failure.supportMailto) { accepted in
      if accepted {
        isContacting = false
      } else {
        showsAddress = true
      }
    }
  }

  /// « Réessayer » change l'état du compte, « Nous écrire » celui de l'écran : la fermeture de l'alerte n'a rien à
  /// écrire.
  private var isPresented: Binding<Bool> {
    Binding(
      get: { account?.signOutFailed == true && !isHidden && !isContacting && !showsAddress && !isRetrying },
      set: { _ in })
  }
}

/// Bandeau en tête des autres onglets : un compte e-mail dont la session a disparu ne crée plus de compte anonyme
/// (vecteur `009`), la synchro attend la reconnexion. Compte suspendu (#336) : pas de « Se reconnecter ».
struct SessionLostBanner: View {
  let account: AccountSession
  let onReconnect: () -> Void
  @State private var prompts = AccountPrompts()

  var body: some View {
    VStack(alignment: .leading, spacing: Space.xs) {
      if account.isSuspended {
        Label(AccountSuspendedTexts.message, systemImage: "lock")
          .foregroundStyle(Palette.ink)
      } else {
        Label("Reconnectez-vous pour synchroniser.", systemImage: "key")
          .foregroundStyle(Palette.ink)
        Button(action: onReconnect) {
          Text("Se reconnecter").frame(maxWidth: .infinity)
        }
        .prominentButton()
        .accessibilityIdentifier("reconnect")
      }
      Button("Continuer sans compte") { prompts.leaveWithoutAccount(account) }
        .frame(maxWidth: .infinity)
        .touchTarget()
        .accessibilityIdentifier("continueWithoutAccount")
    }
    .padding(Space.s)
    .background(Palette.paper, in: RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous))
    .overlay {
      RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous)
        .strokeBorder(Palette.paperEdge, lineWidth: 1)
    }
    .padding(.horizontal, Space.m)
    .padding(.bottom, Space.xs)
    .continueWithoutAccountConfirmation(prompts, account: account)
  }
}

/// Voile « Déconnexion… », non annulable : la purge de l'appareil suit.
struct SignOutVeil: View {
  var body: some View {
    ZStack {
      Color.black.opacity(0.2).ignoresSafeArea()
      ProgressView("Déconnexion…")
        .padding()
        .parcoursesGlass(in: RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous))
    }
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isModal)
    .accessibilityIdentifier("signOutProgress")
    .onAppear { AccessibilityNotification.Announcement("Déconnexion…").post() }
  }
}
