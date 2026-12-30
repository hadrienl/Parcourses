import SwiftUI

/// Rôle de l'écran des listes dans la racine à onglets (#212).
enum ListsRole {
  /// Onglet Aujourd'hui : en-tête du jour, menus, courses en cours, puis les listes.
  case today
  /// Onglet Listes : le répertoire complet.
  case lists
}

/// Racine des onglets Aujourd'hui et Listes (#212), direction « Marché » (#202). Aujourd'hui : en-tête du jour, plat du
/// soir et semaine (menus d'un compte e-mail), courses en cours, puis les listes. Listes : les invitations et toutes les
/// listes. Dans les deux : état vide, création, renommage, suppression, partage.
struct ListsView: View {
  @State private var model: ListsModel
  let role: ListsRole
  let onOpen: (UUID) -> Void
  /// « Invitations (n) » : écran des invitations reçues.
  let onInvitations: () -> Void

  @State private var isCreating = false
  @State private var renaming: ListSummary?
  @State private var nameInput = ""
  var menusModel: MenusModel?
  /// Plats dont toutes les étapes sont cochées sur ce téléphone (« Cuisiné ») : la carte « Aujourd'hui » met en avant
  /// le suivant (#392).
  @State private var cooked: Set<UUID> = []
  /// Hauteur du contenu de la carte des listes, qui ne défile pas d'elle-même.
  @State private var listsHeight: CGFloat = 0
  /// Hauteur du contenu de la carte des courses en cours, une `List` d'une ligne elle aussi.
  @State private var currentHeight: CGFloat = 0
  /// Absent sans serveur.
  @Environment(AccountSession.self) private var account: AccountSession?
  /// Menus, jours et recettes de l'accueil s'ouvrent dans l'onglet Menus. Absente dans les aperçus.
  @Environment(AppNavigation.self) private var navigation: AppNavigation?
  @Environment(SharingCenter.self) private var sharing: SharingCenter?
  /// Feuille « Membres » d'une liste partagée avec moi, ouverte par « Quitter la liste ».
  @State private var members: ShareListModel?

  init(
    model: ListsModel, role: ListsRole = .lists, onOpen: @escaping (UUID) -> Void,
    onInvitations: @escaping () -> Void = {
      // Sans écran d'invitations : aperçus et tests.
    }
  ) {
    _model = State(initialValue: model)
    self.role = role
    self.onOpen = onOpen
    self.onInvitations = onInvitations
  }

  var body: some View {
    content
      .accessibilityIdentifier(role == .today ? "todayContent" : "listsIndex")
      .scrollContentBackground(.hidden)
      .background(Kitchen.canvas)
      .tint(Kitchen.accent)
      .navigationTitle(role == .today ? "Aujourd'hui" : "Mes listes")
      .navigationBarTitleDisplayMode(titleDisplayMode)
      .toolbar {
        // Accueil : titre masqué en tête, l'en-tête du jour le remplace.
        if role == .today {
          ToolbarItem(placement: .principal) {
            Color.clear.frame(width: 1, height: 1).accessibilityHidden(true)
          }
        }
      }
      .onChange(of: account?.kind) { _, _ in loadMenus() }
      .onChange(of: cookedInputs, initial: true) { _, _ in refreshCooked() }
      .floatingActionBar { createButton }
      // Seules les alertes de cet écran ont un champ de saisie, et elles évitent le clavier d'elles-mêmes. Derrière
      // elles, « Nouvelle liste » garde sa place : le clavier le recouvre sans le faire monter.
      .ignoresSafeArea(.keyboard, edges: .bottom)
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
      // Signalement ou blocage (#173) : « Merci… », « Vous avez bloqué… ».
      .sharingToast(sharing?.notice, revision: sharing?.noticeRevision ?? 0) { sharing?.dismissNotice() }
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

  /// Grand titre pour l'onglet Listes, à partir d'iOS 26 seulement. Sur iOS 18, revenir d'une liste vers ce grand titre
  /// bloquait l'app (plus d'une minute sans retour au repos, en CI sur iOS 18.6, run 48986128685) : le titre y reste en
  /// ligne, comme avant les onglets.
  private var titleDisplayMode: NavigationBarItem.TitleDisplayMode {
    guard role == .lists else { return .inline }
    if #available(iOS 26, *) { return .large }
    return .inline
  }

  private var removalMessage: String? {
    guard let removed = sharing?.removedLists.first else { return nil }
    return "\(SharingFormat.removedTitle(removed.listName)). Elle a été retirée de cet appareil."
  }

  private var invitations: [ReceivedInvitation] { sharing?.invitations ?? [] }

  /// Menus d'un compte e-mail, avec au moins un calendrier : sections « Aujourd'hui » et « Cette semaine ». Un compte
  /// anonyme n'a pas de menus ; son instantané, d'un compte précédent, n'est pas montré.
  private var menusSnapshot: MenusModel? {
    guard let menusModel, account?.kind != .anonymous, !menusModel.snapshot.calendars.isEmpty else { return nil }
    return menusModel
  }

  /// Ce qui peut changer « Cuisiné » : compte, plats et révisions (une recette modifiée perd ses coches), et l'onglet
  /// choisi, car une recette se coche toujours hors de l'accueil.
  private var cookedInputs: [String] {
    guard role == .today, let menusModel else { return [] }
    return ["\(navigation?.tab == .today)", "\(menusModel.accountId?.uuidString ?? "")"]
      + menusModel.snapshot.entries.map { "\($0.id)#\($0.currentRevision)" }
  }

  private func refreshCooked() {
    guard role == .today, let menusModel else { return }
    cooked = menusModel.progressStore?.cookedEntryIds(menusModel.snapshot.entries) ?? []
  }

  /// Défilement stable (`ScrollView`) : en-tête, cartes, puis les listes. Une `List` qui porterait tout l'écran
  /// recrée ses cellules sorties de l'écran quand le texte grandit, et l'audit Dynamic Type les rejette. Seules les
  /// lignes des listes et la carte des courses en cours sont dans une `List` (balayage natif « Supprimer »), sans
  /// défilement propre et à la hauteur de son contenu : toutes ses cellules restent dans son cadre.
  private var content: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: Space.s) {
        switch role {
        case .today: today
        case .lists: listsCard.padding(.top, Space.xs)
        }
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

  /// Accueil : jour, menus (ouverts dans l'onglet Menus), courses en cours, puis les listes.
  @ViewBuilder private var today: some View {
    // Suivi à minuit (#348).
    let now = menusModel?.today ?? CurrentDay.shared.date
    HomeHeader(date: now, hour: Calendar.current.component(.hour, from: .now))
      .padding(.top, Space.xs)
    if let menus = menusSnapshot {
      let today = HomeSummary.dayString(now)
      RecipeStartBanner(day: today, entries: menus.snapshot.entries, open: { navigation?.cook($0) })
      TonightCard(
        dishes: HomeSummary.cookedLast(
          HomeSummary.tonight(in: menus.snapshot, calendarId: menus.selected, day: today), cooked: cooked),
        onCook: { navigation?.cook($0) }, onMenus: { navigation?.openWeek() },
        onTomorrow: { navigation?.openDay(HomeSummary.tomorrow(after: now)) }
      )
      .kitchenCard()
      HomeSectionTitle(title: "Cette semaine") {
        Button("Menus") { navigation?.openWeek() }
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
        onDay: { navigation?.openDay($0) }
      )
      .kitchenCard()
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

  /// Carte des listes : `List` simple, sans défilement, haute de tout son contenu.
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
      .redrawnWithMonth()
      .listStyle(.plain)
      .scrollContentBackground(.hidden)
      .contentMargins(.vertical, 0, for: .scrollContent)
      .scrollDisabled(true)
      .onScrollGeometryChange(for: CGFloat.self, of: { $0.contentSize.height }) { _, newHeight in
        // Une hauteur oscillant d'une fraction de point ne doit pas relancer la mise en page sans fin.
        if abs(newHeight - height.wrappedValue) >= 1 { height.wrappedValue = newHeight }
      }
      // Un point de moins : le filet sous la dernière ligne, quelle qu'elle soit, dépasserait au bas de la carte.
      .frame(height: max(height.wrappedValue, TicketMetrics.rowMin) - 1)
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
    .floatingActionButton()
    .accessibilityIdentifier("newList")
    .padding(.horizontal, Space.m)
    .padding(.top, Space.xs)
    .padding(.bottom, Space.xs)
  }

  /// Menus de l'accueil : relus à l'arrivée, à chaque synchronisation et au changement de compte. Pas pour un compte
  /// anonyme, qui n'en a pas, ni pour l'onglet Listes, qui ne les montre pas.
  private func loadMenus() {
    guard role == .today, let menusModel, account?.kind != .anonymous else { return }
    Task { await menusModel.load() }
  }

  private var errorIsPresented: Binding<Bool> {
    Binding(get: { model.errorMessage != nil }, set: { if !$0 { model.errorMessage = nil } })
  }

  private func isPresented<T>(_ value: Binding<T?>) -> Binding<Bool> {
    Binding(get: { value.wrappedValue != nil }, set: { if !$0 { value.wrappedValue = nil } })
  }
}
