import SwiftUI

extension View {
  /// Voile « Suppression… » et messages de fin de la suppression du compte (#68 §5.2). Le type du compte supprimé vient
  /// de l'issue, qui le tient du drapeau de suppression (#122) : la purge a déjà remis `account.kind` à zéro.
  func accountDeletionPresentation(_ deletion: AccountDeletion?, isHidden: Bool = false) -> some View {
    modifier(AccountDeletionPresentation(deletion: deletion, isHidden: isHidden))
  }
}

/// Issue présentée à la personne. Gardée à part du statut : une alerte qui se ferme ne doit pas réapparaître le temps
/// que l'action lancée par son bouton change le statut.
private struct AccountDeletionOutcome {
  enum Kind {
    /// « OK » : le message est lu, l'app continue (reconstruite après une suppression).
    case acknowledgement
    /// Compte e-mail resté sur nos serveurs : « Écrire un e-mail » (demande de suppression, #122) ou « OK ».
    case writeToUs
    /// Doute : seuls « Réessayer » et « Annuler » le referment, jamais un geste implicite.
    case doubt
  }

  let kind: Kind
  let title: String
  let message: String?

  /// Textes communs à iOS et Android (#68 §5.2, §5.7, relecture de 68.2, lot 87.8 et #122).
  init?(_ deletion: AccountDeletion) {
    let server = deletion.deletesServerData && !deletion.isDeviceOnly
    switch deletion.status {
    case .idle, .deleting:
      return nil
    case .deleted:
      kind = .acknowledgement
      title = "Vos données ont été supprimées."
      message = nil
    case .deletedFromDevice(_, deviceOnly: true):
      kind = .writeToUs
      title = AccountDeletionTexts.deviceOnlyDoneTitle
      message = AccountDeletionTexts.deviceOnlyDoneMessage
    case .deletedFromDevice(let isEmailAccount, deviceOnly: false):
      kind = isEmailAccount ? .writeToUs : .acknowledgement
      title = "Vos données ont été supprimées de cet appareil."
      message = AccountDeletionTexts.deletedFromDeviceMessage(isEmailAccount: isEmailAccount)
    case .failed(.offline):
      kind = .acknowledgement
      title = "Connexion requise."
      message = "Rien n'a été effacé."
    case .failed(.refused):
      kind = .acknowledgement
      title = "La suppression n'a pas abouti."
      message = "Rien n'a été effacé. Réessayez plus tard."
    case .failed(.suspended):
      kind = .acknowledgement
      title = AccountSuspendedTexts.title
      message = AccountDeletionTexts.suspendedMessage
    case .failed(.unknown) where !server:
      kind = .doubt
      title = "La suppression n'a pas abouti."
      message = "Réessayez, ou annulez pour garder ce qui reste sur cet appareil."
    case .failed(.unknown) where deletion.isCancelDeferred:
      kind = .doubt
      title = "La suppression n'a pas pu être confirmée."
      message = "Réessayez dans un instant."
    case .failed(.unknown):
      kind = .doubt
      title = "La suppression n'a pas pu être confirmée."
      message = "Vérifiez votre connexion, puis réessayez. Vos données sont peut-être encore sur nos serveurs."
    }
  }
}

private struct AccountDeletionPresentation: ViewModifier {
  let deletion: AccountDeletion?
  let isHidden: Bool
  @Environment(\.openURL) private var openURL
  @State private var outcome: AccountDeletionOutcome?
  /// « Réessayer » ou « Annuler » touché, action pas encore finie : le voile couvre l'écran, et l'alerte ne revient pas
  /// d'elle-même.
  @State private var isActing = false
  /// « Annuler » touché : le voile n'annonce pas une suppression.
  @State private var isCancelling = false
  /// Durée laissée à l'alerte pour se fermer. Même marge que `SignOutFailurePresentation` : iOS 27 abandonne sans rien
  /// dire une alerte représentée pendant sa fermeture.
  private static let dismissalDelay = Duration.seconds(1)

  func body(content: Content) -> some View {
    content
      .overlay {
        if !isHidden, isActing || deletion?.status == .deleting {
          AccountDeletionVeil(isCancelling: isCancelling)
        }
      }
      // Chaque issue publiée, même identique à la précédente (« Réessayez dans un instant »), est présentée.
      .onChange(of: deletion?.revision) {
        outcome = isHidden ? nil : deletion.flatMap { AccountDeletionOutcome($0) }
      }
      .onChange(of: isHidden) { _, hidden in
        outcome = hidden ? nil : deletion.flatMap { AccountDeletionOutcome($0) }
      }
      // Alerte fermée sans bouton (par le système) : l'issue n'est pas lue et l'onglet Compte reste bloqué. Elle revient
      // tant que le statut n'a pas changé (#248).
      .task(id: isUnread) {
        guard isUnread else { return }
        try? await Task.sleep(for: Self.dismissalDelay)
        guard !Task.isCancelled, isUnread else { return }
        outcome = deletion.flatMap { AccountDeletionOutcome($0) }
      }
      .alert(outcome?.title ?? "", isPresented: isPresented, presenting: outcome) { outcome in
        switch outcome.kind {
        case .doubt:
          Button("Réessayer") { act { await deletion?.retry() } }
            .accessibilityIdentifier("retryDeletion")
          Button("Annuler", role: .cancel) {
            isCancelling = true
            act { await deletion?.cancel() }
          }
          .accessibilityIdentifier("abandonDeletion")
        case .writeToUs:
          // L'adresse est aussi dans le message : sans app Mail, elle reste lisible.
          if let url = PrivacyLinks.deletionRequest {
            Button("Écrire un e-mail") {
              openURL(url)
              deletion?.acknowledge()
            }
            .accessibilityIdentifier("writeDeletionRequest")
          }
          Button("OK", role: .cancel) { deletion?.acknowledge() }
            .accessibilityIdentifier("acknowledgeDeletion")
        case .acknowledgement:
          Button("OK", role: .cancel) { deletion?.acknowledge() }
            .accessibilityIdentifier("acknowledgeDeletion")
        }
      } message: { outcome in
        if let message = outcome.message { Text(message) }
      }
  }

  /// Une issue attend d'être lue et rien ne la montre.
  private var isUnread: Bool {
    outcome == nil && !isActing && !isHidden && deletion.flatMap { AccountDeletionOutcome($0) } != nil
  }

  /// L'action part une fois l'alerte fermée : refusée tout de suite, elle la représentait pendant sa fermeture (#248).
  private func act(_ action: @escaping () async -> Void) {
    isActing = true
    Task {
      try? await Task.sleep(for: Self.dismissalDelay)
      await action()
      isActing = false
      isCancelling = false
    }
  }

  private var isPresented: Binding<Bool> {
    Binding(get: { outcome != nil }, set: { if !$0 { outcome = nil } })
  }
}

/// Voile bloquant, non annulable : la requête est partie, l'interrompre laisserait un état inconnu.
private struct AccountDeletionVeil: View {
  /// « Annuler » vérifie d'abord que le compte existe encore.
  let isCancelling: Bool

  var body: some View {
    ZStack {
      Color.black.opacity(0.2).ignoresSafeArea()
      ProgressView(isCancelling ? "Vérification…" : "Suppression…")
        .padding()
        .parcoursesGlass(in: RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous))
    }
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isModal)
    .accessibilityIdentifier("accountDeletionProgress")
    .onAppear {
      AccessibilityNotification.Announcement(isCancelling ? "Vérification…" : "Suppression de vos données…").post()
    }
  }
}

/// Lancement avec une suppression inachevée (#68 §5.3) : elle reprend avant tout, l'app normale attend son issue.
struct AccountDeletionResumeView: View {
  let deletion: AccountDeletion
  /// Suppression annulée ou refusée : l'app démarre sur les données gardées.
  let onAbandon: () -> Void

  var body: some View {
    NavigationStack {
      EmptyState(
        title: "Suppression de vos données", systemImage: "trash",
        description: "La suppression commencée avant la fermeture de l'app reprend."
      )
      .ticketBackground()
    }
    .accountDeletionPresentation(deletion)
    .task { await deletion.resumeIfNeeded() }
    .onChange(of: deletion.status) { _, status in
      // Après une suppression réussie, `acknowledge()` reconstruit l'app : seul l'abandon passe ici.
      if status == .idle, !deletion.isPending { onAbandon() }
    }
  }
}

/// Phrase de « Vos données » (#68), dans Connexion utilisateur (#336) : ce qui sera effacé, et où.
struct YourDataDescription: View {
  let text: String

  var body: some View {
    Text(text)
      .foregroundStyle(Kitchen.inkMuted)
      .fixedSize(horizontal: false, vertical: true)
      .accessibilityIdentifier("yourDataDescription")
  }
}

/// « Supprimer mes données… », ou « Effacer les données de cet appareil… » quand le serveur ne peut pas supprimer le
/// compte d'ici. La confirmation est posée sur l'écran par `accountDeletionConfirmation`.
struct DeleteMyDataButton: View {
  let deviceOnly: Bool
  /// Suppression ou déconnexion en cours : rien d'autre ne se lance.
  let isBlocked: Bool
  let action: () -> Void
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    Button(role: .destructive, action: action) {
      HStack(spacing: Space.s) {
        if !typeSize.isAccessibilitySize { Image(systemName: "trash").accessibilityHidden(true) }
        Text(deviceOnly ? AccountDeletionTexts.deviceOnlyAction : "Supprimer mes données…")
          .fixedSize(horizontal: false, vertical: true)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.vertical, Space.xs)
      .touchTarget(minHeight: TicketMetrics.rowMin)
    }
    .disabled(isBlocked)
    .accessibilityHint("Demande une confirmation avant d'effacer")
    .accessibilityIdentifier("deleteMyData")
  }
}

/// Textes de la suppression, communs à iOS et Android (#68 §5.2,
/// §5.7, #108, #87 lot 87.8, #122). Sans utilisation, nos serveurs suppriment un compte anonyme après 365 jours, un
/// compte e-mail après 3 ans, prévenu par e-mail au moins 30 jours avant (#118).
nonisolated enum AccountDeletionTexts {
  /// Compte e-mail : l'adresse et le prénom partent aussi.
  static func accountWords(isEmailAccount: Bool) -> String {
    isEmailAccount ? "votre compte (adresse e-mail et prénom)" : "votre identifiant anonyme"
  }

  /// Compte suspendu ou sans session (#336) : le compte reste sur le serveur, l'app le dit avant et après.
  static let deviceOnlyAction = "Effacer les données de cet appareil…"
  static let deviceOnlyConfirmationTitle = "Effacer les données de cet appareil ?"
  static let deviceOnlyDoneTitle = "Les données de cet appareil ont été effacées."
  static let deviceOnlyDoneMessage =
    "\(accountStays) Pour demander leur suppression, écrivez à parcourses@hadrien.eu depuis l'adresse de votre compte, avec l'objet « Supprimer mes données »."
  static let suspendedMessage =
    "Ce compte est suspendu. Rien n'a été effacé. Vous pouvez encore effacer les données de cet appareil seulement."
  private static let accountStays =
    "Votre compte et ses données restent sur nos serveurs tant que votre demande écrite n'est pas traitée."

  /// Section « Vos données ».
  static func yourData(deletesServerData: Bool, isEmailAccount: Bool, deviceOnly: Bool = false) -> String {
    if deviceOnly { return "Vous pouvez effacer les données de cet appareil seulement. \(accountStays)" }
    return deletesServerData
      ? "Vous pouvez effacer vos listes, vos visites et \(accountWords(isEmailAccount: isEmailAccount)), sur cet appareil et sur nos serveurs."
      : "Vous pouvez effacer vos listes et vos visites de cet appareil."
  }

  /// Message de « Supprimer toutes vos données ? ». Une liste partagée passe à l'un de ses membres (lot 87.8) : seul un
  /// compte e-mail peut partager une liste, la phrase n'est que pour lui (#122).
  static func confirmation(
    deletesServerData: Bool, isEmailAccount: Bool, interruptsShopping: Bool, deviceOnly: Bool = false
  ) -> String {
    var sentences: [String]
    if deviceOnly {
      sentences = [
        "Vos listes, vos visites et vos articles cochés seront effacés de cet appareil seulement.", accountStays,
        "Vous pourrez nous écrire juste après.",
      ]
    } else if deletesServerData {
      sentences = [
        "Vos listes, vos visites et vos articles cochés seront effacés de cet appareil et de nos serveurs, ainsi que \(accountWords(isEmailAccount: isEmailAccount))."
      ]
      if isEmailAccount { sentences.append("Une liste que vous partagez avec d'autres passe à l'un de ses membres.") }
      sentences += ["Votre contribution anonyme au plan des rayons des magasins est conservée.", "C'est définitif."]
    } else {
      sentences = ["Vos listes et vos visites seront effacées de cet appareil."]
    }
    if interruptsShopping { sentences.append("Vos courses en cours seront interrompues.") }
    return sentences.joined(separator: " ")
  }

  /// Message sous « Vos données ont été supprimées de cet appareil. » : le compte serveur était hors d'atteinte. Il y
  /// sera supprimé sans utilisation, après 365 jours (compte anonyme) ou 3 ans (compte e-mail). Un compte e-mail peut
  /// aussi en demander la suppression par écrit, comme sur `/supprimer-mes-donnees/` : bouton « Écrire un e-mail »
  /// (`PrivacyLinks.deletionRequest`). Mêmes textes qu'Android (`about_account_done_local_body`, `…_email`).
  static func deletedFromDeviceMessage(isEmailAccount: Bool) -> String {
    isEmailAccount
      ? "Pour les supprimer aussi de nos serveurs, écrivez à parcourses@hadrien.eu depuis l'adresse de votre compte, avec l'objet « Supprimer mes données ». Sinon, elles le seront après 3 ans sans utilisation."
      : "Celles de nos serveurs seront supprimées après 365 jours sans utilisation."
  }
}

extension View {
  /// Alerte « Supprimer toutes vos données ? » de la section « Vos données ». `deviceOnly` : elle annonce l'appareil
  /// seulement, et rien d'autre ne sera touché.
  func accountDeletionConfirmation(
    _ isPresented: Binding<Bool>, deletion: AccountDeletion?, deviceOnly: Bool, message: String
  ) -> some View {
    alert(
      deviceOnly ? AccountDeletionTexts.deviceOnlyConfirmationTitle : "Supprimer toutes vos données ?",
      isPresented: isPresented
    ) {
      Button(deviceOnly ? "Effacer" : "Supprimer", role: .destructive) {
        guard let deletion else { return }
        Task { await deletion.delete(deviceOnly: deviceOnly) }
      }
      .accessibilityIdentifier("confirmDeletion")
      Button("Annuler", role: .cancel) {}
        .accessibilityIdentifier("cancelDeletion")
    } message: {
      Text(message)
    }
    .onChange(of: isPresented.wrappedValue) { _, shown in
      if shown {
        deletion?.isConfirming = true
      } else {
        // Après la tâche lancée par « Supprimer », donc une fois le statut passé à `.deleting` : le blocage de l'onglet
        // Compte ne se lève pas entre les deux.
        Task { deletion?.isConfirming = false }
      }
    }
    .onDisappear { deletion?.isConfirming = false }
  }
}
