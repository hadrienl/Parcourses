import SwiftUI

/// « Connexion utilisateur » (#336). Avec un compte : adresse, prénom, déconnexion. Sans compte : le formulaire de
/// connexion. Dans les deux cas, « Vos données » suit. Android : `UserConnectionScreen`.
struct UserConnectionView: View {
  let account: AccountSession?
  /// Connexion en cours, tenue par `AccountTab` : elle survit à cette page.
  let form: AccountLink?
  let prompts: AccountPrompts
  /// Connexion terminée ; `true` : « Voir mes listes ».
  let onClose: (Bool) -> Void
  /// Absent dans les aperçus et les tests sans app : la section « Vos données » est alors masquée.
  @Environment(AccountDeletion.self) private var deletion: AccountDeletion?
  @Environment(\.dynamicTypeSize) private var typeSize
  @State private var confirmsDeletion = false
  /// Ce que la confirmation affichée annonce, et rien d'autre, sera effacé.
  @State private var request = DeletionRequest()
  /// Compte suspendu ou sans session : le serveur ne peut pas supprimer le compte d'ici.
  @State private var deviceOnly = false

  private struct DeletionRequest {
    var deviceOnly = false
    /// Une visite ouverte ajoute une phrase.
    var interruptsShopping = false
  }

  var body: some View {
    Group {
      if let form { signIn(form) } else { identity }
    }
    .navigationTitle("Connexion utilisateur")
    .navigationBarTitleDisplayMode(.inline)
    .marketListSurface()
    // Code en vérification, listes en rapprochement, puis dernier écran : ses boutons sont la seule issue.
    .navigationBarBackButtonHidden(form.map { $0.isBusy || $0.phase == .done } ?? false)
    .holdsSheet(when: form?.holdsInput == true)
    .accountDeletionConfirmation(
      $confirmsDeletion, deletion: deletion, deviceOnly: request.deviceOnly,
      message: AccountDeletionTexts.confirmation(
        deletesServerData: deletion?.deletesServerData ?? false, isEmailAccount: isEmailAccount,
        interruptsShopping: request.interruptsShopping, deviceOnly: request.deviceOnly)
    )
    // Prénom relu sur le serveur à l'ouverture ; portée de la suppression relue quand le compte change.
    .task { await account?.refresh() }
    .task(id: scopeKey) { deviceOnly = await account?.deletesDeviceOnly() ?? false }
  }

  private var isEmailAccount: Bool { account?.isAvailable == true && account?.kind == .email }

  private var scopeKey: [Bool] {
    [isEmailAccount, account?.needsSignIn == true, account?.isSuspended == true]
  }

  /// Suppression ou déconnexion en cours, ou doute sans réponse : rien d'autre ne se lance.
  private var isBlocking: Bool {
    deletion?.status == .deleting || deletion?.status == .failed(.unknown) || account?.isSigningOut == true
      || prompts.isLeaving
  }

  private func askDeletion() {
    guard let deletion, !deletion.isConfirming else { return }
    // Dès l'appui : l'onglet ne se quitte pas avant la confirmation.
    deletion.isConfirming = true
    Task {
      request = DeletionRequest(
        deviceOnly: await account?.deletesDeviceOnly() ?? false, interruptsShopping: deletion.interruptsShopping)
      deviceOnly = request.deviceOnly
      confirmsDeletion = true
    }
  }

  // MARK: - Sans compte

  /// L'étape du code, puis le rapprochement, prennent toute la page.
  private func signIn(_ form: AccountLink) -> some View {
    ScrollView {
      VStack(alignment: .leading, spacing: Space.xl) {
        AccountSignInForm(
          link: form, context: .signIn, opensKeyboard: false,
          onFinish: { Task { await account?.linkDidFinish() } }, onClose: onClose
        )
        // Déconnexion en attente de sa purge : un compte ouvert maintenant serait effacé.
        .disabled(account?.isSignOutPending == true)
        if form.phase == .enterEmail, let deletion {
          VStack(alignment: .leading, spacing: Space.xs) {
            Text("Vos données")
              .font(.subheadline.weight(.semibold))
              .foregroundStyle(Kitchen.inkMuted)
              .accessibilityAddTraits(.isHeader)
            DeleteMyDataButton(deviceOnly: false, isBlocked: isBlocking, action: askDeletion).kitchenCard()
            description(deletion).font(.footnote)
          }
        }
      }
      .padding(Space.m)
    }
    .scrollDismissesKeyboard(.interactively)
    .accessibilityIdentifier("userConnectionContent")
    .ticketBackground()
  }

  private func description(_ deletion: AccountDeletion) -> some View {
    YourDataDescription(
      text: AccountDeletionTexts.yourData(
        deletesServerData: deletion.deletesServerData, isEmailAccount: isEmailAccount, deviceOnly: deviceOnly))
  }

  // MARK: - Avec un compte, ou sans serveur

  private var identity: some View {
    List {
      if let account, isEmailAccount {
        SessionLostSection(account: account, prompts: prompts)
        Section {
          emailRow(account)
          nameRow(account)
          if !account.needsSignIn { signOutButton(account) }
        } footer: {
          Text(
            "Votre adresse sert à vous connecter et à recevoir vos invitations. Les membres de vos listes voient votre prénom."
          )
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
        }.kitchenRow()
      }
      if let deletion {
        Section {
          DeleteMyDataButton(deviceOnly: deviceOnly, isBlocked: isBlocking, action: askDeletion)
        } header: {
          Text("Vos données").foregroundStyle(Kitchen.inkMuted)
        } footer: {
          description(deletion)
        }.kitchenRow()
      }
    }
    .redrawnWithMonth()
    .accessibilityIdentifier("userConnectionContent")
    .font(.body)
    .ticketBackground()
  }

  /// Adresse en lecture, coupée n'importe où aux grandes tailles de texte.
  private func emailRow(_ account: AccountSession) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text("Adresse e-mail").font(.footnote).foregroundStyle(Kitchen.inkMuted)
      Text(account.email ?? "—")
        .foregroundStyle(Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
        .textSelection(.enabled)
    }
    .padding(.vertical, Space.xs)
    .frame(minHeight: TicketMetrics.rowMin, alignment: .leading)
    .accessibilityElement(children: .combine)
    .accessibilityIdentifier("accountEmail")
  }

  private func nameRow(_ account: AccountSession) -> some View {
    Button {
      prompts.nameInput = account.displayName ?? ""
      prompts.editsName = true
    } label: {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text("Prénom").font(.footnote).foregroundStyle(Kitchen.inkMuted)
          Text(account.displayName ?? "Ajouter un prénom").foregroundStyle(Kitchen.ink)
        }
        Spacer(minLength: 0)
        if !typeSize.isAccessibilitySize, !account.needsSignIn {
          Image(systemName: "pencil").foregroundStyle(Kitchen.accent).accessibilityHidden(true)
        }
      }
      .padding(.vertical, Space.xs)
      .frame(minHeight: TicketMetrics.rowMin)
      .contentShape(Rectangle())
    }
    .disabled(isBlocking || account.needsSignIn)
    .accessibilityHint("Modifie le prénom affiché aux membres de vos listes")
    .accessibilityIdentifier("accountName")
  }

  /// Couleur d'action ; seule sa confirmation est rouge.
  private func signOutButton(_ account: AccountSession) -> some View {
    Button {
      prompts.signOut(account)
    } label: {
      HStack(spacing: Space.s) {
        if !typeSize.isAccessibilitySize {
          Image(systemName: "rectangle.portrait.and.arrow.right").accessibilityHidden(true)
        }
        Text("Se déconnecter")
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .touchTarget(minHeight: TicketMetrics.rowMin)
    }
    .foregroundStyle(Kitchen.accent)
    .disabled(isBlocking)
    .accessibilityHint("Demande une confirmation avant de retirer vos listes de cet appareil")
    .accessibilityIdentifier("signOut")
  }
}
