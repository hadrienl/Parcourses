import SwiftUI

/// Accueil (#202, lot 2, direction « Marché ») : en-tête du jour, plat du soir et semaine (menus d'un compte e-mail),
/// courses en cours, puis les listes : état vide, création, renommage, suppression. Racine de la pile, inchangée.
struct ListsView: View {
  @State private var model: ListsModel
  let onOpen: (UUID) -> Void
  /// « Invitations (n) » : écran des invitations reçues.
  let onInvitations: () -> Void

  @State private var isCreating = false
  @State private var renaming: ListSummary?
  @State private var nameInput = ""
  var menusModel: MenusModel?
  /// Feuille Menus ouverte, sur la semaine ou sur la vue d'un jour (#202, lot 3).
  @State private var menusRoute: MenusRoute?
  /// Plat du soir ouvert depuis la carte « Ce soir », en cuisine.
  @State private var cooking: MenuEntry?
  /// Hauteur du contenu de la carte des listes, qui ne défile pas d'elle-même.
  @State private var listsHeight: CGFloat = 0
  /// Hauteur du contenu de la carte des courses en cours, une `List` d'une ligne elle aussi.
  @State private var currentHeight: CGFloat = 0
  @State private var showsAbout = false
  @State private var showsAccount = false
  @State private var signIn: AccountLink?
  /// Absent sans serveur : aucune entrée de connexion.
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(SharingCenter.self) private var sharing: SharingCenter?
  /// Feuille « Membres » d'une liste partagée avec moi, ouverte par « Quitter la liste ».
  @State private var members: ShareListModel?

  init(
    model: ListsModel, onOpen: @escaping (UUID) -> Void,
    onInvitations: @escaping () -> Void = {
      // Sans écran d'invitations : aperçus et tests.
    }
  ) {
    _model = State(initialValue: model)
    self.onOpen = onOpen
    self.onInvitations = onInvitations
  }

  var body: some View {
    content
      .scrollContentBackground(.hidden)
      .background(Kitchen.canvas)
      .tint(Kitchen.accent)
      // Titre gardé pour la pile (retour depuis une liste), masqué en tête : l'en-tête du jour le remplace.
      .navigationTitle("Mes listes")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .principal) {
          Color.clear.frame(width: 1, height: 1).accessibilityHidden(true)
        }
        // Bouton compte, visible dans tous les états (#108).
        if let account, account.isAvailable {
          ToolbarItem(placement: .topBarLeading) { accountButton(account) }
        }
        ToolbarItem(placement: .topBarTrailing) {
          if menusModel != nil {
            Button("Menus", systemImage: "calendar") { menusRoute = .week }
              .accessibilityIdentifier("menusCalendar")
          }
        }
        ToolbarItem(placement: .topBarTrailing) {
          Button("À propos", systemImage: "info.circle") { showsAbout = true }
            .accessibilityIdentifier("about")
        }
      }
      .onChange(of: account?.kind) { _, _ in
        closeMenus()
        loadMenus()
      }
      .onChange(of: account?.isSigningOut) { _, active in if active == true { closeMenus() } }
      .onReceive(NotificationCenter.default.publisher(for: .accountDeletionDidBegin)) { _ in closeMenus() }
      .sheet(item: $menusRoute) { route in
        if let menusModel {
          MenusView(model: menusModel, route: route) { id in
            menusRoute = nil
            onOpen(id)
          }
        }
      }
      .sheet(item: $cooking) { entry in
        RecipeDetail(
          entry: entry, mode: .cooking, store: menusModel?.progressStore,
          upNext: menusModel.flatMap {
            MenuWeek.next(after: entry, in: $0.snapshot, today: HomeSummary.dayString(.now))
          },
          backTitle: "Retour à l'accueil"
        ) { cooking = $0 }
      }
      .sheet(isPresented: $showsAbout) { AboutView() }
      .sheet(isPresented: $showsAccount) {
        if let account { AccountView(account: account) }
      }
      // Déconnexion interrompue au lancement, ou feuille fermée : l'alerte et le voile viennent ici. Une feuille
      // ouverte (Compte, À propos) les porte elle-même.
      .signOutFailurePresentation(account, isHidden: showsAccount || showsAbout)
      .overlay {
        if account?.isSigningOut == true, !showsAccount, !showsAbout { SignOutVeil() }
      }
      .sheet(item: $signIn) { link in
        AccountSignInView(link: link) { Task { await account?.linkDidFinish() } }
      }
      .safeAreaInset(edge: .top) {
        if let account, account.needsSignIn, !account.isSignOutPending {
          SessionLostBanner(account: account) { signIn = account.makeLink() }
        }
      }
      .safeAreaInset(edge: .bottom) { createButton }
      .opaqueBottomBar()
      // Relancé à chaque retour sur l'écran, pour des compteurs à jour.
      .task {
        model.load()
        loadMenus()
      }
      .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in
        model.load()
        loadMenus()
      }
      .sheet(item: $members) { members in
        if let sharing { ShareListSheet(model: members, center: sharing) }
      }
      .sharingToast(removalMessage, revision: sharing?.removedLists.count ?? 0) {
        if let removed = sharing?.removedLists.first { sharing?.acknowledgeRemoval(removed) }
      }
      .alert("Nouvelle liste", isPresented: $isCreating) {
        TextField("Nom de la liste", text: $nameInput)
        Button("Annuler", role: .cancel) { isCreating = false }
        Button("Créer") {
          if let id = model.create(name: nameInput) { onOpen(id) }
        }
        .disabled(!ListsModel.isValid(name: nameInput))
      }
      .alert("Renommer la liste", isPresented: isPresented($renaming), presenting: renaming) { list in
        TextField("Nom de la liste", text: $nameInput)
        Button("Annuler", role: .cancel) { renaming = nil }
        Button("Renommer") { model.rename(id: list.id, name: nameInput) }
          .disabled(!ListsModel.isValid(name: nameInput))
      }
      .alert("Erreur", isPresented: errorIsPresented) {
        Button("OK", role: .cancel) { model.errorMessage = nil }
      } message: {
        Text(model.errorMessage ?? "")
      }
  }

  /// Anonyme : « Se connecter » ouvre la liaison ou la connexion (#87, écran 4). Compte e-mail : la pastille de
  /// l'initiale ouvre l'écran Compte. Tant qu'une déconnexion attend sa purge, le bouton reste visible mais inactif :
  /// seul « Réessayer » est proposé.
  @ViewBuilder private func accountButton(_ account: AccountSession) -> some View {
    switch AccountEntry.of(kind: account.kind, displayName: account.displayName) {
    case .signIn:
      Button {
        signIn = account.makeLink()
      } label: {
        Label("Se connecter", systemImage: "person.crop.circle").labelStyle(.titleAndIcon)
      }
      .disabled(account.isSignOutPending)
      .accessibilityIdentifier("signIn")
    case .account(let initial):
      let label = AccountEntry.accountLabel(displayName: account.displayName, needsSignIn: account.needsSignIn)
      Button {
        showsAccount = true
      } label: {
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

  private var removalMessage: String? {
    guard let removed = sharing?.removedLists.first else { return nil }
    return "\(SharingFormat.removedTitle(removed.listName)). Elle a été retirée de cet appareil."
  }

  private var invitations: [ReceivedInvitation] { sharing?.invitations ?? [] }

  /// Menus d'un compte e-mail, avec au moins un calendrier : sections « Ce soir » et « Cette semaine ». Un compte
  /// anonyme n'a pas de menus ; son instantané, d'un compte précédent, n'est pas montré.
  private var menusSnapshot: MenusModel? {
    guard let menusModel, account?.kind != .anonymous, !menusModel.snapshot.calendars.isEmpty else { return nil }
    return menusModel
  }

  /// Défilement stable (`ScrollView`) : en-tête, cartes, puis les listes. Une `List` qui porterait tout l'écran
  /// recrée ses cellules sorties de l'écran quand le texte grandit, et l'audit Dynamic Type les rejette. Seules les
  /// lignes des listes et la carte des courses en cours sont dans une `List` (balayage natif « Supprimer »), sans
  /// défilement propre et à la hauteur de son contenu : toutes ses cellules restent dans son cadre.
  private var content: some View {
    let now = Date.now
    return ScrollView {
      VStack(alignment: .leading, spacing: Space.s) {
        HomeHeader(date: now)
          .padding(.top, Space.xs)
        if let menus = menusSnapshot {
          let today = HomeSummary.dayString(now)
          TonightCard(
            dishes: HomeSummary.tonight(in: menus.snapshot, calendarId: menus.selected, day: today),
            onCook: { cooking = $0 }, onMenus: { menusRoute = .week },
            onTomorrow: { menusRoute = .day(HomeSummary.tomorrow(after: now)) }
          )
          .kitchenCard()
          HomeSectionTitle(title: "Cette semaine") {
            Button("Menus") { menusRoute = .week }
              .font(.subheadline.weight(.semibold))
              .foregroundStyle(Kitchen.accent)
              .frame(minHeight: TicketMetrics.touchMin)
              .contentShape(Rectangle())
              .accessibilityLabel("Ouvrir les menus")
              .accessibilityIdentifier("homeMenus")
          }
          .padding(.top, Space.xs)
          WeekStrip(
            days: HomeSummary.week(containing: now, snapshot: menus.snapshot, calendarId: menus.selected),
            onDay: { menusRoute = .day($0) }
          )
          .kitchenCard()
          // Carnet de recettes (#202, lot 3) : toutes les recettes des menus.
          Button {
            menusRoute = .recipes
          } label: {
            KitchenButtonLabel(title: "Carnet de recettes", systemImage: "book")
          }
          .kitchenButton(.tonal)
          .accessibilityIdentifier("homeRecipes")
        }
        if let current = HomeSummary.currentShopping(model.lists) {
          HomeSectionTitle(title: "Courses en cours")
            .padding(.top, Space.xs)
          currentShoppingCard(current)
        }
        HomeSectionTitle(title: "Mes listes")
          .padding(.top, Space.xs)
        listsCard
      }
      .padding(.horizontal, Space.m)
      .padding(.bottom, Space.m)
    }
  }

  /// Courses en cours : une `List` d'une ligne, pour le même balayage et le même menu que les lignes de « Mes listes »
  /// (#213). Le nom de la liste y figure aussi.
  private func currentShoppingCard(_ current: ListSummary) -> some View {
    cardList(height: $currentHeight) {
      withActions(for: current) {
        Button {
          onOpen(current.id)
        } label: {
          ShoppingCard(list: current).frame(maxWidth: .infinity, alignment: .leading)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("currentShopping")
        .kitchenRow()
        .listRowSeparator(.hidden)
      }
    }
  }

  /// Carte des listes.
  private var listsCard: some View {
    cardList(height: $listsHeight) {
      invitationsEntry
      if model.lists.isEmpty && invitations.isEmpty {
        VStack(alignment: .leading, spacing: 4) {
          Text("Aucune liste")
            .font(Kitchen.Font.dishName)
            .foregroundStyle(Kitchen.ink)
          Text(emptyDescription)
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
        }
        .padding(.vertical, Space.s)
        .frame(maxWidth: .infinity, alignment: .leading)
        .kitchenRow()
      }
      ForEach(model.lists) { list in
        withActions(for: list) {
          Button {
            onOpen(list.id)
          } label: {
            row(list)
          }
          .buttonStyle(.plain)
          .kitchenRow()
        }
      }
    }
  }

  /// Carte faite d'une `List` simple, sans défilement, haute de tout son contenu : le balayage natif « Supprimer » sans
  /// `List` qui porterait tout l'écran (voir `content`).
  private func cardList<Rows: View>(height: Binding<CGFloat>, @ViewBuilder rows: () -> Rows) -> some View {
    List { rows() }
      .listStyle(.plain)
      .scrollContentBackground(.hidden)
      .contentMargins(.vertical, 0, for: .scrollContent)
      .scrollDisabled(true)
      .onScrollGeometryChange(for: CGFloat.self, of: { $0.contentSize.height }) { _, newHeight in
        height.wrappedValue = newHeight
      }
      .frame(height: max(height.wrappedValue, TicketMetrics.rowMin))
      .background(Kitchen.card)
      .clipShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }

  /// Compte anonyme : l'invitation attend une connexion avec l'adresse qui l'a reçue (§1.2).
  private var emptyDescription: String {
    if let account, account.isAvailable, account.kind == .anonymous {
      return
        "Créez votre première liste de courses. Vous avez reçu une invitation ? Connectez-vous avec l'adresse qui l'a reçue."
    }
    return "Créez votre première liste de courses."
  }

  /// Une invitation : sa carte en tête. Plusieurs : une ligne « Invitations (n) » (maquette, écran 5).
  @ViewBuilder private var invitationsEntry: some View {
    if let sharing, invitations.count == 1, let invitation = invitations.first {
      VStack(alignment: .leading, spacing: Space.xs) {
        Text("Invitations (1)")
          .font(Kitchen.Font.kicker)
          .textCase(.uppercase)
          .foregroundStyle(Kitchen.inkMuted)
          .accessibilityAddTraits(.isHeader)
        InvitationCard(model: sharing.makeCard(for: invitation), onOpen: onOpen, showsSectionTitle: false)
          .id(invitation.id)
      }
      .padding(.vertical, Space.s)
      .kitchenRow()
    } else if invitations.count > 1 {
      Button(action: onInvitations) {
        HStack {
          Label("Invitations (\(invitations.count))", systemImage: "envelope")
            .font(Kitchen.Font.dishName)
            .foregroundStyle(Kitchen.ink)
          Spacer()
          Image(systemName: "chevron.right").foregroundStyle(Kitchen.inkMuted).accessibilityHidden(true)
        }
        .frame(minHeight: 56)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .kitchenRow()
      .accessibilityIdentifier("invitationsEntry")
    }
  }

  /// Actions d'une liste, au balayage et au menu. « Supprimer » supprime la liste tout de suite, sans confirmation :
  /// le geste suffit (#213).
  @ViewBuilder private func actions(for list: ListSummary) -> some View {
    if list.access.capabilities.canDeleteList {
      Button("Supprimer", systemImage: "trash", role: .destructive) { model.delete(id: list.id) }
    }
    if list.access.capabilities.canRenameList {
      Button("Renommer", systemImage: "pencil") {
        nameInput = list.name
        renaming = list
      }
    }
    if list.access.capabilities.canLeave, let sharing {
      Button("Quitter la liste", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) {
        members = sharing.makeShareModel(listId: list.id, listName: list.name)
      }
    }
  }

  /// Ligne d'une liste, ou carte des courses en cours : mêmes actions au balayage et au menu.
  private func withActions(for list: ListSummary, @ViewBuilder content: () -> some View) -> some View {
    content()
      .swipeActions(edge: .trailing, allowsFullSwipe: false) { actions(for: list) }
      .contextMenu { actions(for: list) }
  }

  private func row(_ list: ListSummary) -> some View {
    HStack(spacing: Space.s) {
      VStack(alignment: .leading, spacing: 2) {
        Text(list.name).font(Kitchen.Font.dishName).foregroundStyle(Kitchen.ink)
        Text(list.subtitle).font(Kitchen.Font.meta).foregroundStyle(Kitchen.inkMuted)
        if let badge = list.badge {
          HStack(spacing: Space.xs) {
            SharingBadge(kind: badge)
            if list.access.isShared { AvatarStack(labels: list.access.pillLabels, size: 22, style: .kitchen) }
          }
          .padding(.top, 4)
        }
      }
      Spacer()
      Image(systemName: "chevron.right").foregroundStyle(Kitchen.inkMuted).accessibilityHidden(true)
    }
    .padding(.vertical, Space.s)
    .frame(minHeight: TicketMetrics.rowMin)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
    // Liste partagée : libellé de la maquette ; sinon le libellé combiné, inchangé.
    .accessibilityLabel(override: list.badge == nil ? nil : list.accessibilityLabel)
  }

  private var createButton: some View {
    Button {
      nameInput = ""
      isCreating = true
    } label: {
      Label("Nouvelle liste", systemImage: "plus")
        .frame(maxWidth: .infinity)
    }
    .kitchenButton(.primary)
    // Bouton plein, dans la zone du pouce, sur un pied opaque couleur du fond jusqu'au bas de l'écran : le contenu
    // passe dessous, au lieu de reparaître estompé par le fondu de bord du défilement dans la bande sous le bouton
    // (pastilles d'une liste partagée signalées au contraste par l'audit de l'accueil, iPhone 11). Le pied laisse
    // passer les appuis, comme la bande transparente d'avant : il n'est pas un élément d'accessibilité, et un appui
    // qu'il capterait manquerait la ligne que XCUI ou le Contrôle vocal visent sous lui.
    .padding(.horizontal, Space.m)
    .padding(.top, Space.xs)
    .padding(.bottom, Space.xs)
    .background(Kitchen.canvas.ignoresSafeArea(edges: .bottom).allowsHitTesting(false))
  }

  private func closeMenus() {
    menusRoute = nil
    cooking = nil
  }

  /// Menus de l'accueil : relus à l'arrivée, à chaque synchronisation et au changement de compte. Pas pour un compte
  /// anonyme, qui n'en a pas.
  private func loadMenus() {
    guard let menusModel, account?.kind != .anonymous else { return }
    Task { await menusModel.load() }
  }

  private var errorIsPresented: Binding<Bool> {
    Binding(get: { model.errorMessage != nil }, set: { if !$0 { model.errorMessage = nil } })
  }

  private func isPresented<T>(_ value: Binding<T?>) -> Binding<Bool> {
    Binding(get: { value.wrappedValue != nil }, set: { if !$0 { value.wrappedValue = nil } })
  }
}
