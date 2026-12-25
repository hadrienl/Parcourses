import SwiftUI

extension ListsView {
  func menus(_ model: MenusModel) -> ListsView {
    var view = self
    view.menusModel = model
    return view
  }
}

/// Onglet Menus (#212), direction « Marché » (#202, lot 3) : semaine du lundi au dimanche, cartes de plat, soirée
/// libre, jours passés repliés, vue jour, état vide illustré. La pile, la semaine affichée et la recette ouverte
/// appartiennent à la navigation de la racine : l'accueil y ouvre un jour ou une recette, et l'onglet les retrouve.
struct MenusView: View {
  @State var model: MenusModel
  @Bindable var navigation: AppNavigation
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  /// Jours passés de la semaine en cours, repliés par défaut.
  @State private var showsPast = false
  /// Plats dont toutes les étapes sont cochées sur ce téléphone (« Cuisiné »).
  @State private var cooked: Set<UUID> = []
  @State private var creating = false
  @State private var name = "Menus du foyer"
  /// Feuille de partage ouverte, liée à son calendrier (#368).
  @State private var sharing: MenuSharing?
  @State private var invitation = MenuInvitationDraft()
  @State private var role = "editor"
  @State private var period = false
  /// Calendrier pour lequel « Faire les courses » a été ouvert : une relecture peut changer la sélection (#368).
  @State private var periodCalendar: UUID?
  @State private var generating = false
  @State private var generatedList: UUID?
  @State private var start = Date.now
  @State private var end = Date.now
  private static let topId = "menusTop"

  init(model: MenusModel, navigation: AppNavigation) {
    _model = State(initialValue: model)
    self.navigation = navigation
  }

  var body: some View {
    NavigationStack(path: $navigation.menus) {
      ScrollViewReader { proxy in
        ScrollView {
          VStack(alignment: .leading, spacing: Space.s) { content }
            .padding(.horizontal, Space.m)
            .padding(.bottom, Space.m)
            .id(Self.topId)
        }
        // Une erreur s'affiche en tête : y remonter, même pour un texte identique au précédent. Sinon une action lancée
        // du bas de l'écran échoue sans rien dire (#251).
        .onChange(of: model.errorCount) {
          guard let error = model.error else { return }
          proxy.scrollTo(Self.topId, anchor: .top)
          // La feuille de la période annonce elle-même la sienne ; un autre onglet n'a pas à lire celle-ci.
          if !period, navigation.tab == .menus { AccessibilityNotification.Announcement(error).post() }
        }
      }
      .background(Kitchen.canvas)
      .accessibilityIdentifier("menusWeek")
      .rootChrome()
      .navigationTitle("Mes menus")
      .navigationBarTitleDisplayMode(.inline)
      .navigationDestination(for: MenuDayRoute.self) { route in
        // Un autre jour ouvert depuis l'accueil remplace celui-ci : vue neuve, sur le bon jour.
        MenuDayView(model: model, day: route.day, cooked: cooked) { navigation.menusRecipe = $0.id }
          .id(route.day)
      }
      .toolbar {
        ToolbarItem(placement: .primaryAction) {
          Menu {
            Button("Nouveau calendrier", systemImage: "plus") { creating = true }
            Button("Partager", systemImage: "person.badge.plus") {
              Task {
                guard let loaded = await model.loadSharing() else { return }
                invitation.open(for: loaded.calendarId)
                sharing = loaded
              }
            }.disabled(model.busy || model.calendar?.role != "owner")
          } label: {
            Image(systemName: "ellipsis.circle").accessibilityLabel("Actions du calendrier")
          }
        }
      }
      .floatingActionBar {
        if !model.snapshot.calendars.isEmpty { shoppingButton }
      }
      .refreshable {
        model.error = nil
        await model.load()
      }
      .alert("Nouveau calendrier", isPresented: $creating) {
        TextField("Nom", text: $name)
        Button("Créer") { Task { _ = await model.perform("calendar_create", ["name": name]) } }
        Button("Annuler", role: .cancel) {}
      }
      .sheet(item: $sharing) {
        MenusSharingSheet(model: model, opened: $0, sharing: $sharing, invitation: $invitation, role: $role)
      }
      .sheet(
        isPresented: $period,
        onDismiss: {
          if let id = generatedList {
            generatedList = nil
            navigation.openGeneratedList(id)
          }
        }
      ) { periodSheet }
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
    // Sur la pile entière : la recette s'ouvre aussi depuis la vue jour, poussée par-dessus la semaine. La feuille
    // couvre la barre d'onglets : pendant la recette, pas d'onglets (#212).
    .recipeSheet(model, $navigation.menusRecipe, onDismiss: refreshCooked) {
      RecipeDetail(
        entry: $0, mode: .cooking, store: model.progressStore,
        upNext: MenuWeek.next(after: $0, in: model.snapshot, today: HomeSummary.dayString(model.today)),
        favorite: model.favoriteControl(for: $0), stepTarget: $navigation.stepTarget
      ) { navigation.menusRecipe = $0.id }
    }
    .recipeGoneNotice(model, $navigation.menusRecipe)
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
        from: navigation.menusWeek, snapshot: model.snapshot, calendarId: model.selected, today: model.today)
      let isCurrentWeek = days.contains(where: \.isToday)
      let past = isCurrentWeek ? days.filter(\.isPast) : []
      if !past.isEmpty {
        pastToggle(past)
        if showsPast { ForEach(past) { daySection($0) } }
      }
      ForEach(days.filter { !past.contains($0) }) { daySection($0) }
    } else if !model.busy {
      MenusEmptyState(onCreate: { creating = true }, onAgents: { navigation.openAccount(.agents) })
    }
  }

  private func notice(_ text: String) -> some View {
    Text(text)
      .font(Kitchen.Font.meta)
      .foregroundStyle(Kitchen.inkMuted)
      .frame(maxWidth: .infinity, alignment: .leading)
  }

  /// Calendrier et titre de la semaine. Le carnet est l'onglet Recettes (#212).
  private var header: some View { headerTitles }

  private var headerTitles: some View {
    VStack(alignment: .leading, spacing: 0) {
      Menu {
        Picker("Calendrier", selection: $model.selected) {
          ForEach(model.snapshot.calendars) { Text($0.name).tag(Optional($0.id)) }
        }
      } label: {
        HStack(spacing: 4) {
          // Sur plusieurs lignes, le libellé d'un `Menu` se centre de lui-même (#349).
          Text(model.calendar?.name ?? "Calendrier").multilineTextAlignment(.leading)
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
      Text(MenuWeek.title(start: navigation.menusWeek, today: model.today))
        .font(Kitchen.Font.screenTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("menusWeekTitle")
    }
    .padding(.top, Space.xs)
  }

  /// ‹ 8 – 14 décembre › ; hors de la semaine en cours, « Revenir à cette semaine ».
  private var weekNavigation: some View {
    let current = MenuWeek.start(of: model.today)
    return HStack(alignment: .center, spacing: Space.xs) {
      roundButton("chevron.left", label: "Semaine précédente", id: "menusPreviousWeek") { moveWeek(by: -1) }
      VStack(spacing: 0) {
        Text(MenuWeek.range(start: navigation.menusWeek))
          .font(.headline)
          .foregroundStyle(Kitchen.ink)
          .multilineTextAlignment(.center)
          .accessibilityLabel(MenuWeek.spokenRange(start: navigation.menusWeek))
          .accessibilityIdentifier("menusWeekRange")
        if navigation.menusWeek != current {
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
        // Texte agrandi : « AUJOURD'HUI » passe sous le jour, qui se coupait en plein mot (« Ven-dredi », AX5).
        let layout =
          typeSize.isAccessibilitySize
          ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
          : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: Space.xs))
        HStack(alignment: .center, spacing: Space.xs) {
          layout {
            Text(MenuWeek.dayTitle(day.date))
              .font(Kitchen.Font.dayTitle)
              .foregroundStyle(Kitchen.ink)
            if day.isToday { KitchenKicker(text: "Aujourd'hui") }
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
      if day.entries.isEmpty {
        FreeEveningCard(detail: day.isToday ? "Rien de prévu aujourd'hui." : "Rien de prévu ce jour-là.")
          .accessibilityIdentifier("menusFreeEvening.\(day.id)")
      }
      ForEach(day.entries) { entry in
        Button {
          navigation.menusRecipe = entry.id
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
    if day.isToday { parts.append("aujourd'hui") }
    parts.append(day.entries.isEmpty ? "soirée libre" : MenuWeek.dishCount(day.entries.count))
    return parts.joined(separator: ", ")
  }

  // MARK: - Invitations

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
            .disabled(model.busy)
            Button("Refuser", role: .destructive) {
              Task { _ = await model.perform("invitation_decline", ["id": invite.id.uuidString]) }
            }
            .kitchenButton(.tonal)
            .disabled(model.busy)
          }
        }
        .padding(.vertical, Space.s)
        .kitchenCard()
      }
    }
    .padding(.top, Space.xs)
  }

  /// Deux boutons côte à côte, l'un sous l'autre aux tailles d'accessibilité.
  private func twoButtons<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
      : AnyLayout(HStackLayout(spacing: Space.xs))
    return layout { content() }
  }

  /// « Faire les courses » : action flottante ; le contenu continue sous le verre.
  private var shoppingButton: some View {
    Button {
      let today = Calendar.current.startOfDay(for: .now)
      start = model.calendar?.suggestedStart.map(MenusModel.date) ?? max(navigation.menusWeek, today)
      end = Calendar.current.date(byAdding: .day, value: 7, to: start) ?? start
      model.error = nil
      periodCalendar = model.selected
      period = true
    } label: {
      KitchenButtonLabel(title: "Faire les courses", systemImage: "cart")
    }
    .floatingActionButton()
    .disabled(!model.canWrite || model.busy || model.offline)
    .accessibilityIdentifier("menusShopping")
    .padding(.horizontal, Space.m)
    .padding(.vertical, Space.xs)
  }

  // MARK: - Actions

  private func moveWeek(by weeks: Int) {
    setWeek(Calendar.current.date(byAdding: .day, value: 7 * weeks, to: navigation.menusWeek) ?? navigation.menusWeek)
  }

  private func setWeek(_ start: Date) {
    navigation.menusWeek = start
    showsPast = false
    AccessibilityNotification.Announcement(
      "\(MenuWeek.title(start: start, today: model.today)), \(MenuWeek.spokenRange(start: start))"
    ).post()
  }

  private func refreshCooked() {
    cooked = model.progressStore?.cookedEntryIds(model.snapshot.entries) ?? []
  }

  private var periodSheet: some View {
    NavigationStack {
      Form {
        DatePicker("Du", selection: $start, displayedComponents: .date)
        DatePicker("Au inclus", selection: $end, in: start..., displayedComponents: .date)
        Text(
          "Tous les plats de ces dates seront inclus. La liste sera partagée avec les membres du calendrier. Les changements ultérieurs des menus ne modifieront pas cette liste."
        )
        if let error = model.error { notice(error) }
        if generating { ProgressView("Création de la liste…") }
        Button("Créer la liste") {
          guard !generating, !model.busy else { return }
          generating = true
          Task {
            defer { generating = false }
            if let result = await model.perform(
              "shopping_generate", ["start_date": MenusModel.day(start), "end_date": MenusModel.day(end)],
              calendar: periodCalendar),
              let value = result["list_id"] as? String, let id = UUID(uuidString: value)
            {
              generatedList = id
              period = false
            }
          }
        }.disabled(generating || model.busy)
      }
      .disabled(generating)
      .navigationTitle("Faire les courses")
      .toolbar { Button("Annuler") { period = false }.disabled(generating) }
      .interactiveDismissDisabled(generating)
      .onChange(of: model.error) { _, error in
        if let error { AccessibilityNotification.Announcement(error).post() }
      }
    }
  }
}

/// « Partager les menus » : inviter, retirer l'accès. Vue à part, liée à l'état de l'écran : lue par la seule fermeture de
/// la feuille, la liste des membres pouvait s'afficher vide (#312).
private struct MenusSharingSheet: View {
  let model: MenusModel
  /// Partage pour lequel la feuille a été ouverte : ses actions visent ce calendrier, jamais la sélection (#368).
  let opened: MenuSharing
  @Binding var sharing: MenuSharing?
  @Binding var invitation: MenuInvitationDraft
  @Binding var role: String
  private static let errorId = "sharingError"
  /// Membres à jour ; ceux de l'ouverture pendant la fermeture de la feuille.
  private var members: [[String: String]] { (isCurrent ? sharing : nil)?.members ?? opened.members }
  /// Faux si la feuille a été fermée, ou rouverte pour un autre calendrier, pendant une action.
  private var isCurrent: Bool { sharing?.calendarId == opened.calendarId }

  var body: some View {
    NavigationStack {
      ScrollViewReader { proxy in
        form
          // En tête : visible au-dessus du clavier, même après « Retirer l'accès » en bas d'une longue liste (#312).
          .onChange(of: model.errorCount) {
            if model.error != nil { proxy.scrollTo(Self.errorId, anchor: .top) }
          }
      }
      .navigationTitle("Partager les menus")
      .toolbar { Button("Fermer") { sharing = nil } }
      .holdsSheet(when: !invitation.email.isEmpty)
    }
  }

  /// L'erreur est annoncée par l'écran Menus, dessous.
  private var form: some View {
    Form {
      if let error = model.error {
        Text(error)
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
          .id(Self.errorId)
          .accessibilityIdentifier("sharingError")
      }
      TextField("Adresse e-mail", text: $invitation.email)
        .textInputAutocapitalization(.never).keyboardType(.emailAddress)
        .accessibilityIdentifier("menusShareEmail")
      Picker("Rôle", selection: $role) {
        Text("Éditeur").tag("editor")
        Text("Lecteur").tag("viewer")
      }
      Text("L’invitation apparaîtra dans les menus de cette personne après connexion avec son compte e-mail.")
      Button("Inviter") {
        Task {
          let sent = await model.perform(
            "invite", ["email": invitation.email, "role": role], calendar: opened.calendarId)
          if sent != nil, isCurrent { sharing = nil }
        }
      }.disabled(model.busy || !invitation.email.contains("@"))
      ForEach(Array(members.enumerated()), id: \.offset) { _, member in
        if let id = member["id"] {
          LabeledContent(member["name"] ?? "Membre", value: member["role"] == "editor" ? "Éditeur" : "Lecteur")
          Button("Retirer l’accès", role: .destructive) {
            Task {
              let removed = await model.perform("member_remove", ["user_id": id], calendar: opened.calendarId)
              if removed != nil, isCurrent { sharing?.members.removeAll { $0["id"] == id } }
            }
          }
          .disabled(model.busy)
        }
      }
    }
  }
}

extension View {
  /// Recette en cuisine désignée par son identifiant (#212), résolue sur l'instantané courant : retirée des menus entre
  /// deux synchronisations, la feuille se ferme. Le plat suivant s'ouvre dans la même feuille, à la place : avec
  /// `sheet(item:)`, changer d'objet ferme la feuille pour en présenter une autre, et sur iOS 27 elle restait fermée.
  func recipeSheet<Content: View>(
    _ model: MenusModel, _ id: Binding<UUID?>, onDismiss: @escaping () -> Void,
    @ViewBuilder content: @escaping (MenuEntry) -> Content
  ) -> some View {
    let entry = { id.wrappedValue.flatMap { id in model.snapshot.entries.first { $0.id == id } } }
    return sheet(
      isPresented: Binding(get: { entry() != nil }, set: { if !$0 { id.wrappedValue = nil } }), onDismiss: onDismiss
    ) {
      if let entry = entry() {
        // Vue neuve pour un autre plat : ses coches et son défilement repartent de zéro.
        content(entry).id(entry.id).stoppedTimersBanner(model)
      }
    }
  }

  /// Recette ouverte retirée des menus (par un membre ou un agent) : on revient à l'écran d'où elle s'ouvrait, avec un
  /// message, sans rien garder de figé.
  func recipeGoneNotice(_ model: MenusModel, _ id: Binding<UUID?>) -> some View {
    modifier(RecipeGoneNotice(model: model, id: id))
  }
}

private struct RecipeGoneNotice: ViewModifier {
  let model: MenusModel
  @Binding var id: UUID?
  @State private var isShown = false

  func body(content: Content) -> some View {
    content
      .onChange(of: model.snapshot.entries.map(\.id)) { _, ids in
        guard let current = id, !ids.contains(current) else { return }
        id = nil
        isShown = true
      }
      .alert("Cette recette n'est plus au menu", isPresented: $isShown) {
        Button("OK", role: .cancel) {}
      } message: {
        Text("Elle a été retirée du calendrier depuis un autre appareil.")
      }
  }
}
