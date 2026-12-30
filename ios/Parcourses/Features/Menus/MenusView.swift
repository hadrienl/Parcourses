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
  @State private var name = MenusModel.defaultCalendarName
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
  /// Feuille « Signaler » ou « Bloquer » (#173), et sa réponse.
  @Environment(SharingCenter.self) private var sharingCenter: SharingCenter?
  @State private var moderation: ModerationRequest?
  @State private var moderating = false
  @State private var toast = ToastState()
  /// Écriture à confirmer pour l'agent de la carte (#385).
  @State private var granting: WritingGrant?
  private static let topId = "menusTop"

  private struct WritingGrant {
    let clientId: String
    let agent: String
    let calendar: MenuCalendar
  }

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
        // Un autre jour ouvert depuis l'accueil remplace celui-ci : vue neuve, sur le bon jour. Le même jour rouvert
        // garde la vue, qui y revient (`opening`, #391).
        MenuDayView(model: model, day: route.day, opening: navigation.menusDayOpening, cooked: cooked) {
          navigation.menusRecipe = $0.id
        }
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
            if canModerate, let calendar = model.calendar, calendar.role != "owner" {
              Section {
                Button(ModerationTexts.reportCalendarMenu, systemImage: "flag") {
                  moderation = .report(
                    .calendar, targetId: calendar.id, subject: calendar.name, person: model.calendarOwner)
                }
                if let owner = model.calendarOwner {
                  Button(ModerationTexts.blockMenu(owner.name), systemImage: "hand.raised", role: .destructive) {
                    moderation = .block(owner, from: .calendar, targetId: calendar.id)
                  }
                }
              }
              .disabled(moderating)
            }
          } label: {
            Image(systemName: "ellipsis.circle").accessibilityLabel("Actions du calendrier")
          }
        }
      }
      .floatingActionBar {
        if !model.snapshot.calendars.isEmpty { shoppingButton }
      }
      .sharingToast(toast.message, revision: toast.revision) { toast.dismiss() }
      .environment(\.listSurfaceTheme, .market)
      .moderationAlert($moderation) { request, choice in moderate(request, choice) }
      // Prénom du propriétaire d'un calendrier partagé avec moi, pour « Bloquer {prénom} » (#173).
      .task(id: model.calendarOwner?.userId.map { "\($0)#\(model.selected?.uuidString ?? "")" }) {
        await model.loadCalendarOwner()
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
      .alert(
        granting.map {
          "Autoriser \($0.agent) à ajouter, modifier et supprimer des plats dans « \($0.calendar.name) » ?"
        } ?? "",
        isPresented: Binding(get: { granting != nil }, set: { if !$0 { granting = nil } }), presenting: granting
      ) { grant in
        Button("Autoriser") { Task { await model.grantWriting(to: grant.clientId, calendar: grant.calendar.id) } }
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
    // Premiers plats d'un calendrier vide (#385) : posés une autre semaine, ils ne se verraient pas.
    .onChange(of: CalendarMeals(model.snapshot, calendarId: model.selected)) { old, new in
      let week = MenusAgentCard.firstMealWeek(
        wasEmpty: new.areFirst(after: old), dates: new.dates,
        shownWeek: HomeSummary.dayString(navigation.menusWeek), today: HomeSummary.dayString(model.today))
      if let week = week.flatMap({ MenuWeek.date($0) }) { navigation.menusWeek = week }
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
      if let card = MenusAgentCard.card(
        agents: model.snapshot.agents, calendar: model.calendar, entries: model.snapshot.entries)
      {
        MenusAgentCardView(card: card, isBusy: model.busy || model.isGranting) { act(on: card) }
      }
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

  private func act(on card: MenusAgentCard) {
    guard let clientId = card.grantClientId, let calendar = model.calendar,
      let agent = model.snapshot.agents?.first(where: { $0.clientId == clientId })
    else { return navigation.openAccount(.agents) }
    granting = WritingGrant(clientId: clientId, agent: agent.displayName, calendar: calendar)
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
          HStack(alignment: .top, spacing: Space.xs) {
            Text(invite.name)
              .font(Kitchen.Font.dishName)
              .foregroundStyle(Kitchen.ink)
              .frame(maxWidth: .infinity, minHeight: TicketMetrics.touchMin, alignment: .leading)
            if canModerate { invitationMenu(invite) }
          }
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
          RulesNotice()
        }
        .padding(.vertical, Space.s)
        .kitchenCard()
      }
    }
    .padding(.top, Space.xs)
  }

  /// Menu « … » d'une invitation (#173) : « Signaler l'invitation », « Bloquer {prénom} ».
  private func invitationMenu(_ invite: MenuInvitation) -> some View {
    let sender = ModerationRequest.Person(userId: invite.ownerId, name: SharingFormat.inviterName(invite.ownerName))
    return Menu {
      Button(ModerationTexts.reportInvitationMenu, systemImage: "flag") {
        moderation = .report(.invitation, targetId: invite.id, subject: nil, person: sender)
      }
      Button(ModerationTexts.blockMenu(sender.name), systemImage: "hand.raised", role: .destructive) {
        moderation = .block(sender, from: .invitation, targetId: invite.id)
      }
    } label: {
      ModerationMenuLabel()
    }
    .disabled(moderating)
    .accessibilityLabel("Autres actions pour l'invitation de \(sender.name), \(invite.name)")
    .accessibilityIdentifier("menusInvitationMore")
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

  private var canModerate: Bool { sharingCenter?.isAvailable == true }

  private func moderate(_ request: ModerationRequest, _ choice: ModerationChoice) {
    guard let sharingCenter else { return }
    moderating = true
    Task {
      let reply = await model.moderate(request, choice, center: sharingCenter)
      moderating = false
      toast.show(reply.message)
    }
  }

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
  @Environment(SharingCenter.self) private var sharingCenter: SharingCenter?
  @State private var moderation: ModerationRequest?
  /// Membre signalé ou bloqué, en attente du serveur (#173).
  @State private var moderating = false
  @State private var toast = ToastState()
  private static let errorId = "sharingError"
  private static let sentMessage = "Invitation envoyée."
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
      .navigationBarTitleDisplayMode(.inline)
      // Signalement ou blocage en route : la feuille attend sa réponse, qui s'affiche ici.
      .toolbar {
        Button("Fermer") { sharing = nil }.disabled(moderating).accessibilityIdentifier("closeMenusSharing")
      }
      .interactiveDismissDisabled(moderating)
      .holdsSheet(when: !invitation.email.isEmpty || moderating)
      .sharingToast(toast.message, revision: toast.revision) { toast.dismiss() }
      .environment(\.listSurfaceTheme, .market)
      .moderationAlert($moderation) { request, choice in moderate(request, choice) }
    }
  }

  /// Invitation envoyée : la feuille se ferme. Un signalement ou un blocage ouvert, en route ou dont l'issue s'affiche
  /// encore la garde, comme une autre adresse déjà saisie : elle le dit alors elle-même (#375).
  private func invited() {
    // La confirmation d'une invitation précédente ne garde pas la feuille.
    let outcome = toast.message == Self.sentMessage ? nil : toast.message
    if !moderating, moderation == nil, outcome == nil, invitation.email.isEmpty {
      sharing = nil
    } else if model.error == nil {
      // Une seule fois, même après plusieurs invitations.
      let isSaid = outcome?.hasSuffix(Self.sentMessage) == true
      toast.show([outcome, isSaid ? nil : Self.sentMessage].compactMap(\.self).joined(separator: " "))
    }
  }

  /// La feuille reste ouverte : un membre bloqué, ou parti entre-temps, quitte la liste.
  private func moderate(_ request: ModerationRequest, _ choice: ModerationChoice) {
    guard let sharingCenter else { return }
    moderating = true
    Task {
      let reply = await model.moderate(request, choice, center: sharingCenter)
      moderating = false
      if reply.targetLeft, isCurrent {
        sharing?.members.removeAll { $0["id"].flatMap(UUID.init(uuidString:)) == request.targetId }
      }
      // Une invitation confirmée à l'instant reste dite, après l'issue demandée.
      let sent = toast.message == Self.sentMessage ? toast.message : nil
      toast.show([reply.message, sent].compactMap(\.self).joined(separator: " "))
    }
  }

  /// L'échec d'une action précédente ne reste pas en tête, à côté de l'issue de celle-ci. Effacé avant l'alerte : celui
  /// qui arrive pendant qu'elle est ouverte reste à lire (#375).
  private func ask(_ request: ModerationRequest) {
    model.error = nil
    moderation = request
  }

  private func memberMenu(_ id: UUID, name: String) -> some View {
    let person = ModerationRequest.Person(userId: id, name: name)
    return Menu {
      Button(ModerationTexts.reportMemberMenu(name), systemImage: "flag") {
        ask(.report(.member, targetId: id, subject: name, person: person))
      }
      Button(ModerationTexts.blockMenu(name), systemImage: "hand.raised", role: .destructive) {
        ask(.block(person, from: .member, targetId: id))
      }
    } label: {
      ModerationMenuLabel()
    }
    .buttonStyle(.borderless)
    .disabled(moderating)
    .accessibilityLabel("Autres actions pour \(name)")
    .accessibilityIdentifier("menusMemberMore-\(name)")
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
      let canInvite = !model.busy && !moderating && invitation.email.contains("@")
      Button {
        let address = invitation.email
        Task {
          let sent = await model.perform("invite", ["email": address, "role": role], calendar: opened.calendarId)
          guard sent != nil else { return }
          invitation.sent(address, for: opened.calendarId)
          if isCurrent { invited() }
        }
      } label: {
        // Inactif, le gris du système était à 1,8:1 sur la ligne (audit de #374) : encre atténuée, lisible.
        Text("Inviter").foregroundStyle(canInvite ? Kitchen.accent : Kitchen.inkMuted)
      }
      .disabled(!canInvite)
      .accessibilityIdentifier("menusInvite")
      RulesNotice()
      ForEach(Array(members.enumerated()), id: \.offset) { _, member in
        if let id = member["id"] {
          let name = member["name"] ?? ModerationRequest.Person.unnamedMember
          HStack(spacing: Space.xs) {
            LabeledContent(name, value: member["role"] == "editor" ? "Éditeur" : "Lecteur")
            if sharingCenter?.isAvailable == true, let userId = UUID(uuidString: id) { memberMenu(userId, name: name) }
          }
          Button("Retirer l’accès", role: .destructive) {
            Task {
              let removed = await model.perform("member_remove", ["user_id": id], calendar: opened.calendarId)
              if removed != nil, isCurrent { sharing?.members.removeAll { $0["id"] == id } }
            }
          }
          .disabled(model.busy || moderating)
        }
      }
    }
  }
}

/// « … » d'une invitation ou d'un membre (#173), à la taille minimale de toucher.
private struct ModerationMenuLabel: View {
  var body: some View {
    Image(systemName: "ellipsis")
      .font(.body.weight(.bold))
      .foregroundStyle(Kitchen.ink)
      .frame(width: TicketMetrics.touchMin, height: TicketMetrics.touchMin)
      .contentShape(Rectangle())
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
