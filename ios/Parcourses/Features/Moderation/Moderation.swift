import SwiftUI

/// Ce que la personne s'apprête à signaler ou à bloquer (#173 §2, §7) : de quoi écrire la feuille de confirmation.
struct ModerationRequest: Identifiable, Equatable {
  enum Action: Equatable {
    /// Feuille « Signaler » : « Signaler », « Signaler et bloquer {prénom} » (si `person`), « Annuler ».
    case report
    /// Feuille « Bloquer » : « Bloquer », « Annuler ».
    case block
  }

  /// Personne blocable : l'auteur du contenu.
  struct Person: Equatable {
    let userId: UUID?
    let name: String

    /// Membre ou propriétaire d'un calendrier sans prénom connu, comme sur Android.
    static let unnamedMember = "Un autre membre"
  }

  let action: Action
  let kind: ContentReportKind
  let targetId: UUID
  /// Nom de la liste ou du calendrier, prénom du membre ou libellé du produit, pour le titre.
  let subject: String?
  /// `nil` pour un produit : il est anonyme.
  let person: Person?

  var id: String { "\(action)-\(kind.rawValue)-\(targetId.uuidString)" }

  var title: String {
    switch action {
    case .report: ModerationTexts.reportTitle(kind: kind, name: subject)
    case .block: ModerationTexts.blockTitle(person?.name ?? "")
    }
  }

  var message: String {
    switch action {
    case .report: kind == .product ? ModerationTexts.productReportMessage : ModerationTexts.reportMessage
    case .block: ModerationTexts.blockMessage(person?.name ?? "")
    }
  }

  static func report(
    _ kind: ContentReportKind, targetId: UUID, subject: String?, person: Person? = nil
  ) -> ModerationRequest {
    ModerationRequest(action: .report, kind: kind, targetId: targetId, subject: subject, person: person)
  }

  /// « Bloquer {prénom} » : `kind` et `targetId` disent d'où vient le geste ; seul `person.userId` part au serveur.
  static func block(_ person: Person, from kind: ContentReportKind, targetId: UUID) -> ModerationRequest {
    ModerationRequest(action: .block, kind: kind, targetId: targetId, subject: person.name, person: person)
  }
}

/// Choix fait dans la feuille de confirmation.
enum ModerationChoice: Equatable {
  case report
  case reportAndBlock
  case block
}

/// Issue d'un signalement ou d'un blocage, tel que l'écran l'annonce.
enum ModerationOutcome: Equatable {
  /// Signalement enregistré, et l'auteur bloqué si `blocked`.
  case done(blocked: Bool)
  /// La cible n'existe plus (`not_found` : invitation expirée ou acceptée ailleurs, membre parti, produit dépublié).
  /// Réessayer échouerait toujours : l'écran la retire au lieu de proposer de réessayer.
  case gone
  case failed(String)
}

// MARK: - Appels

extension SharingCenter {
  /// Signale (et bloque si `block`) : réseau exigé, rien en file (#173 §4). Après un blocage, les listes dont la
  /// personne bloquée est propriétaire sont oubliées avant la descente, qui sinon annoncerait chacune comme un retrait
  /// (« n'est plus partagée avec vous ») alors que c'est moi qui pars (§6.3). `leaving` : liste de l'écran ouvert, à
  /// oublier aussi quand le propriétaire n'est pas connu de l'appareil.
  func perform(
    _ request: ModerationRequest, choice: ModerationChoice, leaving: UUID? = nil
  ) async -> ModerationOutcome {
    guard let gateway else { return .failed(ModerationTexts.error(.unknown, blocking: choice == .block)) }
    guard isOnline else { return .failed(ModerationTexts.offlineError) }
    var blockedUser = request.person?.userId
    do {
      switch choice {
      case .report:
        _ = try await gateway.reportContent(kind: request.kind, targetId: request.targetId, block: false)
      case .reportAndBlock:
        // Expéditeur d'une invitation : demandé avant, l'invitation disparaît avec le blocage. Sans réponse, le
        // signalement part quand même ; seules ses listes ne seraient pas oubliées avant la descente.
        if blockedUser == nil, request.kind == .invitation {
          blockedUser = try? await gateway.invitationSender(invitationId: request.targetId)
        }
        _ = try await gateway.reportContent(kind: request.kind, targetId: request.targetId, block: true)
      case .block:
        let userId = try await blockedUserId(request, gateway: gateway)
        blockedUser = userId
        try await gateway.blockUser(userId: userId)
      }
    } catch let error as SharingRequestError {
      if error.reportKind == .notFound {
        await forgetGone(request)
        return .gone
      }
      return .failed(ModerationTexts.error(error.reportKind, blocking: choice == .block))
    } catch {
      return .failed(ModerationTexts.error(.unknown, blocking: choice == .block))
    }
    let blocked = choice != .report
    if blocked {
      // Invitation de cette personne refusée par le serveur, listes quittées : relecture.
      if request.kind == .invitation { dropInvitation(request.targetId) }
      var left = Set(blockedUser.map(dependencies.listsOwnedBy) ?? [])
      if let leaving { left.insert(leaving) }
      for listId in left { dependencies.forgetList(listId) }
      dependencies.requestPull()
      await loadInvitations()
    }
    return .done(blocked: blocked)
  }

  /// Cible disparue : l'invitation quitte l'écran, et la descente relit listes et membres.
  private func forgetGone(_ request: ModerationRequest) async {
    switch request.kind {
    case .invitation:
      dropInvitation(request.targetId)
      await loadInvitations()
    case .list, .member, .calendar:
      dependencies.requestPull()
    case .product:
      break
    }
  }

  /// Compte à bloquer : celui du membre, ou l'expéditeur d'une invitation demandé au serveur (`invitation_sender`) ;
  /// `my_invitations` ne le donne pas.
  private func blockedUserId(_ request: ModerationRequest, gateway: any RemoteGateway) async throws -> UUID {
    if let userId = request.person?.userId { return userId }
    guard request.kind == .invitation else { throw SharingRequestError(error: "not_found") }
    return try await gateway.invitationSender(invitationId: request.targetId)
  }

  /// Message bref affiché par Mes listes et l'écran Invitations (capsule de 4 s).
  func announce(_ message: String) {
    notice = message
    noticeRevision += 1
  }

  func dismissNotice() {
    notice = nil
  }
}

// MARK: - Feuilles de confirmation

extension View {
  /// Feuille « Signaler » ou « Bloquer » (alerte native, maquette #175), puis `onChoice`. Pas de motif à choisir.
  func moderationAlert(
    _ request: Binding<ModerationRequest?>, onChoice: @escaping (ModerationRequest, ModerationChoice) -> Void
  ) -> some View {
    alert(
      request.wrappedValue?.title ?? "",
      isPresented: Binding(get: { request.wrappedValue != nil }, set: { if !$0 { request.wrappedValue = nil } }),
      presenting: request.wrappedValue
    ) { shown in
      switch shown.action {
      case .report:
        Button(ModerationTexts.reportButton) { onChoice(shown, .report) }
          .accessibilityIdentifier("confirmReport")
        if let person = shown.person, shown.kind != .product {
          Button(ModerationTexts.reportAndBlockButton(person.name), role: .destructive) {
            onChoice(shown, .reportAndBlock)
          }
          .accessibilityIdentifier("confirmReportAndBlock")
        }
      case .block:
        Button(ModerationTexts.blockButton, role: .destructive) { onChoice(shown, .block) }
          .accessibilityIdentifier("confirmBlock")
      }
      Button(ModerationTexts.cancelButton, role: .cancel) { request.wrappedValue = nil }
    } message: { shown in
      Text(shown.message)
    }
  }
}

/// « En partageant, vous acceptez les règles d'utilisation. » sous « Envoyer l'invitation » et « Accepter » (#173 §7) :
/// phrase passive, lien vers `/regles/`.
struct RulesNotice: View {
  @Environment(\.openURL) private var openURL

  var body: some View {
    if let url = ModerationLinks.rules {
      // Bouton plutôt que `Link` : sa zone de toucher suit le cadre de 44 pt, que l'audit d'accessibilité mesure.
      Button {
        openURL(url)
      } label: {
        Text(ModerationTexts.rulesNotice)
          .font(.footnote)
          .underline()
          .foregroundStyle(Kitchen.inkMuted)
          .multilineTextAlignment(.leading)
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityAddTraits(.isLink)
      .accessibilityRemoveTraits(.isButton)
      .accessibilityHint("Ouvre les règles d'utilisation dans le navigateur")
      .accessibilityIdentifier("rulesNotice")
    }
  }
}
