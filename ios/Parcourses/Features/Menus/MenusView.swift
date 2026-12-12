import SwiftUI

extension ListsView {
  func menus(_ model: MenusModel) -> ListsView {
    var view = self
    view.menusModel = model
    return view
  }
}

/// Feuille Menus ouverte depuis l'accueil : sur la semaine, ou directement sur la vue d'un jour (#202, lot 3).
enum MenusRoute: Identifiable, Hashable {
  case week
  case day(String)
  /// Carnet de recettes (#202, lot 3, PR C), poussé par-dessus la semaine.
  case recipes

  var id: String {
    switch self {
    case .week: "week"
    case .day(let day): "day.\(day)"
    case .recipes: "recipes"
    }
  }

  /// Jour à ouvrir, au format des menus.
  var day: String? {
    if case .day(let day) = self { day } else { nil }
  }
}

/// Vue d'un jour, poussée dans la pile de la feuille Menus.
struct MenuDayRoute: Hashable {
  let day: String
}

/// Carnet de recettes, poussé dans la feuille Menus.
struct RecipeBookRoute: Hashable {}

/// Écran Menus, direction « Marché » (#202, lot 3) : semaine du lundi au dimanche, cartes de plat, soirée libre,
/// jours passés repliés, vue jour, état vide illustré. Feuille ouverte depuis l'accueil, comme avant.
struct MenusView: View {
  @State var model: MenusModel
  let openList: (UUID) -> Void
  @Environment(\.dismiss) private var dismiss
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  /// Lundi de la semaine affichée.
  @State private var weekStart: Date
  @State private var path: NavigationPath
  /// Jours passés de la semaine en cours, repliés par défaut.
  @State private var showsPast = false
  /// Plats dont toutes les étapes sont cochées sur ce téléphone (« Cuisiné »).
  @State private var cooked: Set<UUID> = []
  @State private var detail: MenuEntry?
  @State private var creating = false
  @State private var name = "Menus du foyer"
  @State private var sharing = false
  @State private var email = ""
  @State private var role = "editor"
  @State private var period = false
  @State private var start = Date.now
  @State private var end = Date.now
  @State private var completing: MenuBatch?
  @State private var agents = false
  @State private var grants: [[String: String]] = []
  @State private var members: [[String: String]] = []

  /// `route` : écran ouvert d'emblée, poussé par-dessus la semaine (vue jour, carnet), sinon la semaine en cours.
  init(model: MenusModel, route: MenusRoute = .week, openList: @escaping (UUID) -> Void) {
    _model = State(initialValue: model)
    self.openList = openList
    _weekStart = State(initialValue: MenuWeek.start(of: route.day.flatMap { MenuWeek.date($0) } ?? .now))
    var path = NavigationPath()
    switch route {
    case .week: break
    case .day(let day): path.append(MenuDayRoute(day: day))
    case .recipes: path.append(RecipeBookRoute())
    }
    _path = State(initialValue: path)
  }

  var body: some View {
    NavigationStack(path: $path) {
      ScrollView {
        VStack(alignment: .leading, spacing: Space.s) { content }
          .padding(.horizontal, Space.m)
          .padding(.bottom, Space.m)
      }
      .background(Kitchen.canvas)
      .accessibilityIdentifier("menusWeek")
      .navigationTitle("Mes menus")
      .navigationBarTitleDisplayMode(.inline)
      .navigationDestination(for: MenuDayRoute.self) { route in
        MenuDayView(model: model, day: route.day, cooked: cooked) { detail = $0 }
      }
      .navigationDestination(for: RecipeBookRoute.self) { _ in
        RecipeBook(model: model, cooked: cooked) { detail = $0 }
      }
      .toolbar {
        // Sans capsule de verre (iOS 26 et plus) : texte accent directement sur `canvas` (5,19:1 en clair, 8,33:1 en
        // sombre). Avec la capsule, l'audit d'iOS 27 mesure la capsule contre le fond (1,04:1) et non le texte.
        if #available(iOS 26, *) {
          ToolbarItem(placement: .cancellationAction) { closeButton }.sharedBackgroundVisibility(.hidden)
        } else {
          ToolbarItem(placement: .cancellationAction) { closeButton }
        }
        ToolbarItem(placement: .primaryAction) {
          Menu {
            Button("Nouveau calendrier", systemImage: "plus") { creating = true }
            Button("Partager", systemImage: "person.badge.plus") {
              Task {
                if let result = await model.perform("sharing"), let rows = result["members"] as? [[String: Any]] {
                  members = rows.map {
                    [
                      "id": $0["user_id"] as? String ?? "", "name": $0["name"] as? String ?? "Membre",
                      "role": $0["role"] as? String ?? "",
                    ]
                  }
                }
                sharing = true
              }
            }.disabled(
              model.calendar?.role != "owner")
            Button("Agents autorisés", systemImage: "key") { agents = true }
          } label: {
            Image(systemName: "ellipsis.circle").accessibilityLabel("Actions du calendrier")
          }
        }
      }
      .safeAreaInset(edge: .bottom) {
        if !model.snapshot.calendars.isEmpty { shoppingButton }
      }
      .opaqueBottomBar()
      .refreshable {
        model.error = nil
        await model.load()
      }
      .alert("Nouveau calendrier", isPresented: $creating) {
        TextField("Nom", text: $name)
        Button("Créer") { Task { _ = await model.perform("calendar_create", ["name": name]) } }
        Button("Annuler", role: .cancel) {}
      }
      .sheet(isPresented: $sharing) { sharingSheet }
      .sheet(isPresented: $period) { periodSheet }
      .sheet(isPresented: $agents) { agentsSheet }
      .confirmationDialog(
        "Confirmer que les ingrédients sont disponibles ?",
        isPresented: Binding(get: { completing != nil }, set: { if !$0 { completing = nil } })
      ) {
        if let batch = completing {
          Button("Oui, les achats sont terminés") {
            completing = nil
            Task { _ = await model.perform("shopping_complete", ["id": batch.id.uuidString, "confirm_missing": true]) }
          }
        }
        Button("Annuler", role: .cancel) { completing = nil }
      } message: {
        Text(
          "Les plats concernés seront prêts à cuisiner. Confirmez uniquement si les ingrédients sont disponibles, même si certaines lignes ne sont pas cochées."
        )
      }
    }
    .tint(Kitchen.accent)
    // Sur la pile entière, et non sur la semaine : ouverte d'emblée sur une vue jour (depuis l'accueil), la semaine
    // n'apparaît qu'au retour, et ses modificateurs ne se déclencheraient pas avant.
    .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in Task { await model.load() } }
    .task(id: scenePhase) {
      guard scenePhase == .active else { return }
      while !Task.isCancelled {
        await model.load()
        try? await Task.sleep(for: .seconds(3))
      }
    }
    // Révision comprise : une recette modifiée par l'agent perd ses coches, donc « Cuisiné ».
    .onChange(of: model.snapshot.entries.map { "\($0.id)#\($0.currentRevision)" }, initial: true) { _, _ in
      refreshCooked()
    }
    // Sur la pile entière : la recette s'ouvre aussi depuis la vue jour, poussée par-dessus la semaine.
    .sheet(item: $detail, onDismiss: refreshCooked) {
      RecipeDetail(
        entry: $0, mode: .cooking, store: model.progressStore,
        upNext: MenuWeek.next(after: $0, in: model.snapshot, today: HomeSummary.dayString(.now))
      ) { detail = $0 }
    }
  }

  // MARK: - Semaine

  @ViewBuilder private var content: some View {
    if model.offline { notice("Hors connexion · dernière version reçue") }
    if let error = model.error { notice(error) }
    if !model.snapshot.invitations.isEmpty { invitations }
    if !model.snapshot.calendars.isEmpty {
      header
      weekNavigation
      let days = MenuWeek.days(
        from: weekStart, snapshot: model.snapshot, calendarId: model.selected, today: .now)
      let isCurrentWeek = days.contains(where: \.isToday)
      let past = isCurrentWeek ? days.filter(\.isPast) : []
      if !past.isEmpty {
        pastToggle(past)
        if showsPast { ForEach(past) { daySection($0) } }
      }
      ForEach(days.filter { !past.contains($0) }) { daySection($0) }
      batches
    } else if !model.busy {
      MenusEmptyState(onCreate: { creating = true }, onAgents: { agents = true })
    }
  }

  private func notice(_ text: String) -> some View {
    Text(text)
      .font(Kitchen.Font.meta)
      .foregroundStyle(Kitchen.inkMuted)
      .frame(maxWidth: .infinity, alignment: .leading)
  }

  /// Calendrier et titre de la semaine ; « Recettes » ouvre le carnet, à droite (en dessous dès xxLarge).
  private var header: some View {
    let layout =
      typeSize >= .xxLarge
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
      : AnyLayout(HStackLayout(alignment: .top, spacing: Space.xs))
    return layout {
      headerTitles
      if typeSize < .xxLarge { Spacer(minLength: 0) }
      Button {
        // Un seul carnet : deux appuis rapides n'en empilent pas deux.
        if path.isEmpty { path.append(RecipeBookRoute()) }
      } label: {
        Label("Recettes", systemImage: "book")
          .font(.subheadline.weight(.semibold))
          .foregroundStyle(Kitchen.ink)
          .padding(.horizontal, 14)
          .frame(minHeight: TicketMetrics.touchMin)
          .background(Kitchen.card, in: Capsule())
          .overlay(Capsule().strokeBorder(Kitchen.outline, lineWidth: 1))
          .contentShape(Capsule())
      }
      .buttonStyle(.plain)
      .accessibilityHint("Ouvre le carnet de recettes")
      .accessibilityIdentifier("menusRecipes")
      .padding(.top, Space.xs)
    }
  }

  private var headerTitles: some View {
    VStack(alignment: .leading, spacing: 0) {
      Menu {
        Picker("Calendrier", selection: $model.selected) {
          ForEach(model.snapshot.calendars) { Text($0.name).tag(Optional($0.id)) }
        }
      } label: {
        HStack(spacing: 4) {
          Text(model.calendar?.name ?? "Calendrier")
          Image(systemName: "chevron.down")
            .font(.caption.weight(.bold))
            .accessibilityHidden(true)
        }
        .font(.headline)
        .foregroundStyle(Kitchen.inkMuted)
        .frame(minHeight: TicketMetrics.touchMin)
        .contentShape(Rectangle())
      }
      .accessibilityLabel("Calendrier, \(model.calendar?.name ?? "aucun")")
      .accessibilityHint("Change de calendrier")
      .accessibilityIdentifier("menusCalendarPicker")
      Text(MenuWeek.title(start: weekStart, today: .now))
        .font(Kitchen.Font.screenTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("menusWeekTitle")
    }
    .padding(.top, Space.xs)
  }

  /// ‹ 8 – 14 décembre › ; hors de la semaine en cours, « Revenir à cette semaine ».
  private var weekNavigation: some View {
    let current = MenuWeek.start(of: .now)
    return HStack(alignment: .center, spacing: Space.xs) {
      roundButton("chevron.left", label: "Semaine précédente", id: "menusPreviousWeek") { moveWeek(by: -1) }
      VStack(spacing: 0) {
        Text(MenuWeek.range(start: weekStart))
          .font(.headline)
          .foregroundStyle(Kitchen.ink)
          .multilineTextAlignment(.center)
          .accessibilityLabel(MenuWeek.spokenRange(start: weekStart))
          .accessibilityIdentifier("menusWeekRange")
        if weekStart != current {
          Button("Revenir à cette semaine") { setWeek(current) }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Kitchen.accent)
            .frame(minHeight: TicketMetrics.touchMin)
            .accessibilityIdentifier("menusThisWeek")
        }
      }
      .frame(maxWidth: .infinity)
      roundButton("chevron.right", label: "Semaine suivante", id: "menusNextWeek") { moveWeek(by: 1) }
    }
  }

  private func roundButton(
    _ systemImage: String, label: String, id: String, action: @escaping () -> Void
  ) -> some View {
    Button(action: action) {
      Image(systemName: systemImage)
        .font(.body.weight(.semibold))
        .foregroundStyle(Kitchen.ink)
        .frame(width: TicketMetrics.touchMin, height: TicketMetrics.touchMin)
        .background(Kitchen.card, in: Circle())
        .overlay(Circle().strokeBorder(Kitchen.outline, lineWidth: 1))
        .contentShape(Circle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(label)
    .accessibilityIdentifier(id)
  }

  /// Jours passés de la semaine en cours, repliés : « Lun. et mar. · 2 plats ».
  private func pastToggle(_ past: [MenuDay]) -> some View {
    let summary = MenuWeek.pastSummary(past)
    return Button {
      if reduceMotion {
        showsPast.toggle()
      } else {
        withAnimation(.easeInOut(duration: 0.25)) { showsPast.toggle() }
      }
    } label: {
      HStack(spacing: Space.xs) {
        Image(systemName: "chevron.right")
          .font(.footnote.weight(.bold))
          .rotationEffect(.degrees(showsPast ? 90 : 0))
          .accessibilityHidden(true)
        Text(summary)
          .frame(maxWidth: .infinity, alignment: .leading)
      }
      .font(Kitchen.Font.meta)
      .foregroundStyle(Kitchen.inkMuted)
      .frame(minHeight: TicketMetrics.touchMin)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel("Jours passés, \(summary)")
    .accessibilityValue(showsPast ? "affichés" : "masqués")
    .accessibilityHint(showsPast ? "Masque les jours passés" : "Affiche les jours passés")
    .accessibilityIdentifier("menusPastDays")
  }

  /// Titre du jour (ouvre la vue jour), puis ses plats ou « Soirée libre ».
  private func daySection(_ day: MenuDay) -> some View {
    VStack(alignment: .leading, spacing: Space.xs) {
      NavigationLink(value: MenuDayRoute(day: day.id)) {
        // Texte agrandi : « CE SOIR » passe sous le jour, qui se coupait en plein mot (« Ven-dredi », AX5).
        let layout =
          typeSize.isAccessibilitySize
          ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
          : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: Space.xs))
        HStack(alignment: .center, spacing: Space.xs) {
          layout {
            Text(MenuWeek.dayTitle(day.date))
              .font(Kitchen.Font.dayTitle)
              .foregroundStyle(Kitchen.ink)
            if day.isToday { KitchenKicker(text: "Ce soir") }
          }
          .frame(maxWidth: .infinity, alignment: .leading)
          Image(systemName: "chevron.right")
            .font(.footnote.weight(.semibold))
            .foregroundStyle(Kitchen.inkMuted)
        }
        .frame(minHeight: TicketMetrics.touchMin)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(dayLabel(day))
      .accessibilityHint("Ouvre la journée")
      .accessibilityAddTraits([.isHeader, .isButton])
      .accessibilityIdentifier("menusDay.\(day.id)")
      if day.entries.isEmpty { FreeEveningCard() }
      ForEach(day.entries) { entry in
        Button {
          detail = entry
        } label: {
          DishCard(entry: entry, cooked: cooked.contains(entry.id))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(DishSpeech.label(entry, cooked: cooked.contains(entry.id)))
        .accessibilityHint("Ouvre la recette")
        .accessibilityIdentifier("menusDish.\(entry.id)")
      }
    }
    .padding(.top, Space.xs)
  }

  private func dayLabel(_ day: MenuDay) -> String {
    var parts = [MenuWeek.fullName(day.date)]
    if day.isToday { parts.append("ce soir") }
    parts.append(day.entries.isEmpty ? "soirée libre" : MenuWeek.dishCount(day.entries.count))
    return parts.joined(separator: ", ")
  }

  // MARK: - Invitations et courses préparées

  private var invitations: some View {
    VStack(alignment: .leading, spacing: Space.xs) {
      HomeSectionTitle(title: "Invitations")
      ForEach(model.snapshot.invitations) { invite in
        VStack(alignment: .leading, spacing: Space.xs) {
          Text(invite.name)
            .font(Kitchen.Font.dishName)
            .foregroundStyle(Kitchen.ink)
          twoButtons {
            Button("Accepter") {
              Task { _ = await model.perform("invitation_accept", ["id": invite.id.uuidString]) }
            }
            .kitchenButton(.primary)
            Button("Refuser", role: .destructive) {
              Task { _ = await model.perform("invitation_decline", ["id": invite.id.uuidString]) }
            }
            .kitchenButton(.tonal)
          }
        }
        .padding(.vertical, Space.s)
        .kitchenCard()
      }
    }
    .padding(.top, Space.xs)
  }

  @ViewBuilder private var batches: some View {
    let batches = model.snapshot.batches.filter { $0.calendarId == model.selected }
    if !batches.isEmpty {
      HomeSectionTitle(title: "Courses préparées")
        .padding(.top, Space.s)
      ForEach(batches) { batch in
        VStack(alignment: .leading, spacing: Space.xs) {
          Text(MenuWeek.period(start: batch.startDate, end: batch.endDate))
            .font(Kitchen.Font.dishName)
            .foregroundStyle(Kitchen.ink)
          if batch.completedAt != nil {
            Label("Achats terminés", systemImage: "checkmark.circle")
              .font(Kitchen.Font.meta)
              .foregroundStyle(Kitchen.herb)
          }
          twoButtons {
            if let id = batch.listId {
              Button("Ouvrir la liste") {
                dismiss()
                openList(id)
              }
              .kitchenButton(.tonal)
            }
            if batch.completedAt == nil, model.canWrite, batch.listId != nil {
              Button("Déclarer les achats terminés") { completing = batch }
                .kitchenButton(.tonal)
            }
          }
        }
        .padding(.vertical, Space.s)
        .kitchenCard()
      }
    }
  }

  /// Deux boutons côte à côte, l'un sous l'autre aux tailles d'accessibilité.
  private func twoButtons<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
      : AnyLayout(HStackLayout(spacing: Space.xs))
    return layout { content() }
  }

  /// « Fermer » de la feuille, en texte accent.
  private var closeButton: some View {
    Button("Fermer") { dismiss() }
      .foregroundStyle(Kitchen.accent)
      .frame(minWidth: TicketMetrics.rowMin, minHeight: TicketMetrics.rowMin)
      .accessibilityIdentifier("closeMenus")
  }

  /// « Faire les courses » : bouton plein dans la zone du pouce, sur un pied opaque couleur du fond.
  private var shoppingButton: some View {
    Button {
      let today = Calendar.current.startOfDay(for: .now)
      start = model.calendar?.suggestedStart.map(MenusModel.date) ?? max(weekStart, today)
      end = Calendar.current.date(byAdding: .day, value: 7, to: start) ?? start
      period = true
    } label: {
      KitchenButtonLabel(title: "Faire les courses", systemImage: "cart")
    }
    .kitchenButton(.primary)
    .disabled(!model.canWrite || model.busy || model.offline)
    .accessibilityIdentifier("menusShopping")
    .padding(.horizontal, Space.m)
    .padding(.vertical, Space.xs)
    // Fond qui reçoit les touches : un appui à côté du bouton ne doit pas ouvrir la carte cachée sous le pied.
    .background(Kitchen.canvas.ignoresSafeArea(edges: .bottom))
  }

  // MARK: - Actions

  private func moveWeek(by weeks: Int) {
    setWeek(Calendar.current.date(byAdding: .day, value: 7 * weeks, to: weekStart) ?? weekStart)
  }

  private func setWeek(_ start: Date) {
    weekStart = start
    showsPast = false
    AccessibilityNotification.Announcement(
      "\(MenuWeek.title(start: start, today: .now)), \(MenuWeek.spokenRange(start: start))"
    ).post()
  }

  private func refreshCooked() {
    cooked = model.progressStore?.cookedEntryIds(model.snapshot.entries) ?? []
  }

  private var sharingSheet: some View {
    NavigationStack {
      Form {
        TextField("Adresse e-mail", text: $email).textInputAutocapitalization(.never).keyboardType(.emailAddress)
        Picker("Rôle", selection: $role) {
          Text("Éditeur").tag("editor")
          Text("Lecteur").tag("viewer")
        }
        Text("L’invitation apparaîtra dans les menus de cette personne après connexion avec son compte e-mail.")
        Button("Inviter") {
          Task { if await model.perform("invite", ["email": email, "role": role]) != nil { sharing = false } }
        }.disabled(model.busy || !email.contains("@"))
        ForEach(Array(members.enumerated()), id: \.offset) { _, member in
          if let id = member["id"] {
            LabeledContent(member["name"] ?? "Membre", value: member["role"] == "editor" ? "Éditeur" : "Lecteur")
            Button("Retirer l’accès", role: .destructive) {
              Task {
                if await model.perform("member_remove", ["user_id": id]) != nil { members.removeAll { $0["id"] == id } }
              }
            }
          }
        }
      }.navigationTitle("Partager les menus").toolbar { Button("Fermer") { sharing = false } }
    }
  }
  private var periodSheet: some View {
    NavigationStack {
      Form {
        DatePicker("Du", selection: $start, displayedComponents: .date)
        DatePicker("Au inclus", selection: $end, in: start..., displayedComponents: .date)
        Text(
          "Tous les plats de ces dates seront inclus. La liste sera partagée avec les membres du calendrier. Les changements ultérieurs des menus ne modifieront pas cette liste."
        )
        Button("Créer la liste") {
          Task {
            if let result = await model.perform(
              "shopping_generate", ["start_date": MenusModel.day(start), "end_date": MenusModel.day(end)]),
              let value = result["list_id"] as? String, let id = UUID(uuidString: value)
            {
              period = false
              dismiss()
              openList(id)
            }
          }
        }.disabled(model.busy)
      }.navigationTitle("Faire les courses").toolbar { Button("Annuler") { period = false } }
    }
  }
  private var agentsSheet: some View {
    NavigationStack {
      List {
        Text(
          "Ajoutez le connecteur MCP Parcourses dans votre agent, puis choisissez les calendriers à autoriser lors de la connexion."
        )
        if let endpoint = model.endpoint {
          Text(endpoint.absoluteString).textSelection(.enabled)
          ShareLink("Copier ou partager l’adresse MCP", item: endpoint)
        }
        ForEach(Array(grants.enumerated()), id: \.offset) { _, grant in
          if let client = grant["client_id"] {
            Text(grant["name"] ?? client)
            Button("Révoquer", role: .destructive) {
              Task {
                _ = await model.perform("agent_revoke", ["client_id": client])
                agents = false
              }
            }
          }
        }
      }.navigationTitle("Agents autorisés").toolbar { Button("Fermer") { agents = false } }
        .task {
          // Le résultat contient aussi des booléens ; ne lire que l'identité à afficher.
          if let result = await model.perform("agent_grants"), let rows = result["grants"] as? [[String: Any]] {
            grants = rows.compactMap { row in
              (row["client_id"] as? String).map { ["client_id": $0, "name": row["client_name"] as? String ?? "Agent"] }
            }
          }
        }
    }
  }
}
