import SwiftUI

/// Carte d'une invitation reçue (maquette, écran 5) : « Hadrien vous invite à « Courses de la semaine » », accès et
/// échéance, puis Refuser / Accepter. Lue comme un seul élément, suivi des deux boutons.
struct InvitationCard: View {
  private let theme = ListSurfaceTheme.market

  @State var model: InvitationCardModel
  /// Liste acceptée et descendue : à ouvrir.
  let onOpen: (UUID) -> Void
  /// « Se connecter » (compte anonyme) ou « Changer de compte » (autre adresse).
  var onSignIn: () -> Void = {
    // Sans parcours de connexion.
  }
  /// « Fermer » d'un état sans action (feuille ouverte par un lien).
  var onClose: (() -> Void)?
  var showsSectionTitle = true
  /// Message d'un signalement ou d'un blocage (#173), affiché par l'écran qui montre la carte. `nil` : Mes listes
  /// (`SharingCenter.announce`). La feuille d'un lien et l'écran Invitations recouvrent Mes listes : ils affichent
  /// le leur, sinon le message resterait caché dessous.
  var onNotice: ((String) -> Void)?

  @State private var confirmsDecline = false
  /// Feuille « Signaler » ou « Bloquer » ouverte depuis le menu « … » (#173).
  @State private var moderation: ModerationRequest?
  @State private var moderating = false
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    let shape = RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous)
    VStack(alignment: .leading, spacing: Space.s) {
      if showsSectionTitle {
        Text("Invitation")
          .font(theme.aisle)
          .tracking(theme.aisleTracking)
          .textCase(.uppercase)
          .foregroundStyle(theme.inkMuted)
          .accessibilityHidden(true)
      }
      content
    }
    .padding(Space.m)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(theme.paper, in: shape)
    .overlay { shape.strokeBorder(theme.accent, lineWidth: 1.5) }
    .task { if model.phase == .loading { await model.load() } }
    .alert("Refuser l'invitation ?", isPresented: $confirmsDecline) {
      Button("Annuler", role: .cancel) { confirmsDecline = false }
      Button("Refuser", role: .destructive) { Task { _ = await model.decline() } }
        .accessibilityIdentifier("confirmDecline")
    } message: {
      Text(
        "Elle disparaîtra. \(SharingFormat.inviterName(model.inviterName)) pourra vous en envoyer une autre.")
    }
    .moderationAlert($moderation) { request, choice in moderate(request, choice) }
  }

  /// Menu « … » de la carte (maquette #175) : « Signaler l'invitation », « Bloquer {prénom} ».
  @ViewBuilder private var moreMenu: some View {
    if model.canReport, let invitationId = model.invitationId {
      let inviter = model.inviter
      Menu {
        Button(ModerationTexts.reportInvitationMenu, systemImage: "flag") {
          moderation = .report(.invitation, targetId: invitationId, subject: nil, person: inviter)
        }
        Button(ModerationTexts.blockMenu(inviter.name), systemImage: "hand.raised", role: .destructive) {
          moderation = .block(inviter, from: .invitation, targetId: invitationId)
        }
      } label: {
        Group {
          if moderating {
            ProgressView()
          } else {
            Image(systemName: "ellipsis").font(.body.weight(.bold)).foregroundStyle(theme.ink)
          }
        }
        .frame(width: 44, height: 44)
        .contentShape(Rectangle())
      }
      .disabled(moderating)
      .accessibilityLabel("Autres actions pour l'invitation de \(inviter.name)")
      .accessibilityIdentifier("invitationMore")
    }
  }

  /// La tâche n'est pas liée à la vue : dans Mes listes ou Invitations, la carte disparaît dès que le blocage retire
  /// l'invitation, et la réponse doit quand même s'afficher. Elle ne touche alors plus qu'au modèle, au centre et à
  /// l'écran hôte.
  private func moderate(_ request: ModerationRequest, _ choice: ModerationChoice) {
    guard let center = model.center else { return }
    moderating = true
    let notify = onNotice ?? center.announce
    let inLinkSheet = onClose != nil
    let model = model
    Task {
      let outcome = await center.perform(request, choice: choice)
      moderating = false
      switch outcome {
      case .done(let blocked):
        let name = request.person?.name ?? ""
        guard blocked else { return notify(ModerationTexts.reported) }
        let message = choice == .block ? ModerationTexts.blocked(name) : ModerationTexts.reportedAndBlocked(name)
        if inLinkSheet {
          // Feuille d'un lien : elle reste ouverte sur la confirmation, avec « Fermer ». Fermée, son message
          // tomberait sous l'écran d'où l'on vient (liste, Invitations, À propos) sans être vu (#178, relecture).
          model.markBlocked(message)
          AccessibilityNotification.Announcement(message).post()
        } else {
          notify(message)
        }
      case .gone:
        model.markUnavailable()
        notify(ModerationTexts.goneError)
      case .failed(let message):
        notify(message)
      }
    }
  }

  @ViewBuilder private var content: some View {
    switch model.phase {
    case .loading:
      ProgressView().frame(maxWidth: .infinity, minHeight: 80)
    case .accepting:
      HStack(spacing: Space.s) {
        ProgressView()
        Text("Ouverture de la liste…").foregroundStyle(theme.ink)
      }
      .frame(minHeight: 50)
      .onAppear { AccessibilityNotification.Announcement("Ouverture de la liste…").post() }
    case .signInRequired:
      messageView
      primaryButton("Se connecter", identifier: "invitationSignIn", action: onSignIn)
    case .offline, .failed:
      messageView
      primaryButton("Réessayer", identifier: "invitationRetry") { Task { await model.retry() } }
    case .ready:
      readyContent
    }
  }

  @ViewBuilder private var readyContent: some View {
    switch model.state {
    case .acceptable:
      HStack(alignment: .top, spacing: Space.xs) {
        summary
        moreMenu
      }
      actions(acceptLabel: "Accepter")
      RulesNotice()
    case .otherAddress:
      CautionCard {
        Label {
          Text("Cette invitation était pour une autre adresse").bold().accessibilityAddTraits(.isHeader)
        } icon: {
          Image(systemName: "exclamationmark.triangle").foregroundStyle(theme.caution)
        }
        Text(model.otherAddressBody)
      }
      summary
      primaryButton("Accepter avec ce compte", identifier: "acceptInvitation") { accept() }
      RulesNotice()
      Button("Changer de compte", action: onSignIn)
        .frame(maxWidth: .infinity)
        .touchTarget()
    case .alreadyMember, .used, .expired, .invalid, .rateLimited:
      messageView
      if let onClose { primaryButton("Fermer", identifier: "closeInvitation", action: onClose) }
    }
  }

  private var summary: some View {
    HStack(alignment: .top, spacing: Space.s) {
      MemberAvatar(label: model.inviterInitial, size: 36, ring: false, scalesWithText: true)
      VStack(alignment: .leading, spacing: Space.xs) {
        Text(model.title)
          .font(theme.item.weight(.bold))
          .foregroundStyle(theme.ink)
          .fixedSize(horizontal: false, vertical: true)
        Text(model.meta(abbreviated: typeSize < .accessibility1))
          .font(theme.meta)
          .foregroundStyle(theme.inkMuted)
      }
    }
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(model.accessibilityLabel)
    .accessibilityIdentifier("invitationCard")
  }

  @ViewBuilder private var messageView: some View {
    if let message = model.message {
      Text(message)
        .foregroundStyle(theme.ink)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityIdentifier("invitationMessage")
    }
  }

  /// Refuser à gauche, Accepter à droite (pouce) ; empilés aux grandes tailles, Accepter en premier.
  @ViewBuilder private func actions(acceptLabel: String) -> some View {
    let layout =
      typeSize >= .accessibility1
      ? AnyLayout(VStackLayout(spacing: Space.xs)) : AnyLayout(HStackLayout(spacing: Space.xs))
    layout {
      if typeSize >= .accessibility1 { acceptButton(acceptLabel) }
      if model.canDecline {
        Button {
          confirmsDecline = true
        } label: {
          Text("Refuser").frame(maxWidth: .infinity, minHeight: 50)
        }
        .buttonStyle(.plain)
        .font(.body.weight(.bold))
        .foregroundStyle(theme.ink)
        .background(theme.paperEdge, in: Capsule())
        .accessibilityIdentifier("declineInvitation")
      }
      if typeSize < .accessibility1 { acceptButton(acceptLabel) }
    }
  }

  private func acceptButton(_ label: String) -> some View {
    Button(action: accept) {
      Text(label).frame(maxWidth: .infinity)
    }
    .prominentButton()
    .accessibilityIdentifier("acceptInvitation")
  }

  private func primaryButton(_ label: String, identifier: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(label).frame(maxWidth: .infinity)
    }
    .prominentButton()
    .accessibilityIdentifier(identifier)
  }

  private func accept() {
    Task {
      if let listId = await model.accept() { onOpen(listId) }
    }
  }
}

/// Feuille d'une invitation ouverte par son lien (`parcourses://invitation#<jeton>`). Un compte anonyme se connecte
/// d'abord ; le jeton attend en mémoire, puis la carte se recharge.
struct InvitationLinkSheet: View {
  @State var model: InvitationCardModel
  let center: SharingCenter
  let onOpen: (UUID) -> Void
  @Environment(\.dismiss) private var dismiss
  @Environment(AccountSession.self) private var account: AccountSession?
  @State private var signIn: AccountLink?
  @State private var toast = ToastState()

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    NavigationStack {
      ScrollView {
        InvitationCard(
          model: model,
          onOpen: { listId in
            dismiss()
            onOpen(listId)
          }, onSignIn: { signIn = account?.makeLink() }, onClose: { dismiss() }, showsSectionTitle: false,
          onNotice: { toast.show($0) }
        )
        .id(model.id)
        .padding(Space.m)
      }
      .ticketBackground()
      .sharingToast(toast.message, revision: toast.revision) { toast.dismiss() }
      .navigationTitle("Invitation")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) {
          Button("Fermer", systemImage: "xmark") { dismiss() }
            .accessibilityIdentifier("closeInvitationSheet")
        }
      }
      .sheet(item: $signIn) { link in
        AccountSignInView(link: link, context: .invitation) {
          Task {
            await account?.linkDidFinish()
            await center.foreground()
            await model.load()
          }
        }
        .environment(\.listSurfaceTheme, .ticket)
        .tint(Palette.accent)
      }
    }
    .presentationDetents([.medium, .large])
  }
}

/// Écran « Invitations (n) » : toutes les invitations reçues, quand il y en a plusieurs.
struct ReceivedInvitationsScreen: View {
  private let theme = ListSurfaceTheme.market

  let center: SharingCenter
  let onOpen: (UUID) -> Void
  @State private var toast = ToastState()

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    ScrollView {
      VStack(spacing: Space.m) {
        ForEach(center.invitations) { invitation in
          InvitationCard(
            model: center.makeCard(for: invitation), onOpen: onOpen, showsSectionTitle: false,
            onNotice: { toast.show($0) }
          )
          .id(invitation.id)
        }
        if center.invitations.isEmpty {
          let none = SharingFormat.noInvitation(email: center.dependencies.accountEmail())
          VStack(alignment: .leading, spacing: Space.xs) {
            Text(none.title).font(.body.weight(.bold)).foregroundStyle(theme.ink)
            Text(none.body).foregroundStyle(theme.inkMuted)
          }
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, alignment: .leading)
          .accessibilityElement(children: .combine)
          .accessibilityIdentifier("noInvitation")
        }
      }
      .padding(Space.m)
    }
    .ticketBackground()
    .navigationTitle("Invitations")
    .sharingToast(toast.message, revision: toast.revision) { toast.dismiss() }
    .task { await center.loadInvitations() }
    .refreshable { await center.loadInvitations() }
  }
}
