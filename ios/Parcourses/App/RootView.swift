import SwiftUI
import UserNotifications

/// Racine (#212) : cinq onglets, Aujourd'hui · Menus · Recettes · Listes · Compte, chacun avec sa propre pile.
/// Le choix du magasin, le mode courses, la carte d'invitation et la connexion sont présentés ici, au-dessus
/// des onglets. Le mode courses est un plein écran : la barre d'onglets n'y paraît pas.
struct RootView: View {
  let environment: AppEnvironment
  @Environment(SharingCenter.self) private var sharing: SharingCenter?
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(PairingCenter.self) private var pairing: PairingCenter?
  @State private var navigation = AppNavigation()
  @State private var chrome = RootChrome()
  /// Un seul modèle Menus pour l'accueil, Menus et le carnet : même calendrier choisi, mêmes données.
  @State private var menus: MenusModel
  /// Liste pour laquelle on choisit le magasin.
  @State private var pickingFor: PickerRequest?
  /// Choix fait, en attente de la fermeture de la sheet : deux présentations ne se chevauchent pas.
  @State private var pendingStart: PendingStart?
  @State private var session: ShoppingSession?
  @State private var didResume = false
  /// Préparation en cours (jusqu'à 3 s) : bloque tout second départ, source de visites en double.
  @State private var isStarting = false
  /// Notification de recette touchée (#235), en attente d'être ouverte.
  @State private var notifications = RecipeNotificationRouter.shared
  @State private var timersWidget = RecipeTimersWidgetRouter.shared
  @State private var notifiedRecipeUnavailable = false
  /// Ce qu'en dit l'alerte : recette disparue, ou pas encore chargée.
  @State private var notifiedRecipeFailure = RecipeDestinationOutcome.unavailable

  init(environment: AppEnvironment) {
    self.environment = environment
    _menus = State(initialValue: environment.makeMenusModel())
  }

  var body: some View {
    tabs
      .sheet(item: $pickingFor, onDismiss: beginPendingShopping) { request in
        StorePickerView(
          model: environment.makeStorePickerModel { outcome in
            // Pas `request.listId` : la liste a pu changer d'identifiant pendant le choix.
            pendingStart = PendingStart(listId: pickingFor?.listId ?? request.listId, outcome: outcome)
            pickingFor = nil
          })
      }
      // Lien d'invitation ouvert dans l'app : la carte, en feuille. Acceptée, la liste s'ouvre dans l'onglet Listes.
      .sheet(item: presentedLink) { opened in
        if let sharing {
          InvitationLinkSheet(model: sharing.makeCard(token: opened.token), center: sharing) { listId in
            navigation.openList(listId)
          }
        }
      }
      // Connexion d'agent ouverte par un lien (#158, lot 2) ; fermée, la demande est abandonnée.
      .sheet(isPresented: presentedPairing) {
        if let pairing, let secret = pairing.secret {
          PairingSheet(
            secret: secret, menus: menus,
            switchAccount: {
              pairing.keep(secret)
              navigation.openAccount(.userConnection)
            }, close: { pairing.clear() })
        }
      }
      .onChange(of: account?.email) { pairing?.accountChanged() }
      // Compte relu (connexion, déconnexion) : canal temps réel et invitations suivent.
      .onChange(of: account?.kind) {
        navigation.closeMenusRoutes()
        Task { await sharing?.foreground() }
      }
      .onChange(of: account?.needsSignIn) { Task { await sharing?.foreground() } }
      // Compte suspendu (#336) : la session vient d'être refusée, le compte est relu sans attendre un retour dans l'app.
      .onReceive(NotificationCenter.default.publisher(for: .accountDidGetSuspended).receive(on: DispatchQueue.main)) {
        _ in Task { await account?.refresh() }
      }
      .onChange(of: account?.isSigningOut) { _, active in
        if active == true { navigation.closeAccountRoutes() }
      }
      .fullScreenCover(item: $session) { session in
        shopping(session)
      }
      .onReceive(NotificationCenter.default.publisher(for: .accountDeletionDidBegin)) { _ in
        // Suppression du compte : le mode courses se ferme sans « Terminer », donc sans clore la visite.
        navigation.closeShoppingRecipe()
        session = nil
        pickingFor = nil
        pendingStart = nil
        navigation.closeAccountRoutes()
      }
      .onReceive(NotificationCenter.default.publisher(for: .syncDidRekeyData)) { notification in
        guard let remap = IdentifierRemap(notification: notification) else { return }
        navigation.remap(remap)
        pickingFor?.listId = remap[pickingFor?.listId ?? UUID()]
        pendingStart?.listId = remap[pendingStart?.listId ?? UUID()]
      }
      .task {
        guard !didResume else { return }
        didResume = true
        isStarting = true
        session = await environment.resumeShopping()
        environment.endOrphanActivities(keeping: session?.visitId)
        isStarting = false
      }
      #if DEBUG
        // Tests UI (#173) : synchronisation simulée en continu, pour qu'un rechargement tombe pendant l'appui long.
        .task {
          guard let raw = ProcessInfo.processInfo.environment["PARCOURSES_TEST_SYNC_PULSE_MS"], let ms = Int(raw)
          else { return }
          while !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(ms))
            NotificationCenter.default.post(name: .syncDidChangeData, object: nil)
          }
        }
      #endif
      // Widget des minuteurs, vide (#308) : l'onglet Menus. Pendant les courses, l'app s'ouvre où elle en était.
      .onChange(of: timersWidget.opensMenus && !isStarting, initial: true) { _, opens in
        guard opens else { return }
        timersWidget.opensMenus = false
        guard session == nil else { return }
        Task {
          // Une feuille cacherait Menus : fermée d'abord, sauf si elle doit rester (saisie, alerte).
          if !PresentedSheets.areLocked(overShopping: false) { await PresentedSheets.close(overShopping: false) }
          navigation.openWeek()
        }
      }
      // Notification de recette touchée (#235) : ouverte une fois les menus relus, à froid comme à chaud. Pendant les
      // courses, elle s'ouvre par-dessus, sans les arrêter.
      .onChange(of: canOpenNotifiedRecipe, initial: true) { _, ready in
        if ready { Task { await openNotifiedRecipe() } }
      }
      #if DEBUG
        .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
          notifications.receiveUITestNotification()
        }
        .task {
          // Tests UI (#391) : app ouverte par l'appui sur le rappel, depuis l'état arrêté.
          if ProcessInfo.processInfo.environment["PARCOURSES_TEST_NOTIFIED_COLD"] != nil {
            notifications.receiveUITestNotification()
          }
        }
        .task {
          // EXPLORATION #391 (temporaire) : vraie notification locale, posée au premier passage en arrière-plan.
          guard let raw = ProcessInfo.processInfo.environment["X391_LOCAL"], let delay = Double(raw) else { return }
          let center = UNUserNotificationCenter.current()
          _ = try? await center.requestAuthorization(options: [.alert])
          for await _ in NotificationCenter.default.notifications(
            named: UIApplication.didEnterBackgroundNotification
          ).map({ _ in () }) {
            let content = UNMutableNotificationContent()
            content.title = "Rappel X391"
            content.userInfo =
              RecipeDestination(
                accountId: UITestSharingGateway.hadrien, entryId: UITestSharingGateway.menusEntryId, revision: 1,
                source: "favorite_reminder"
              ).userInfo
            try? await center.add(
              UNNotificationRequest(
                identifier: "x391", content: content,
                trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)))
            return
          }
        }
      #endif
      .alert(notifiedRecipeFailure.alertTitle, isPresented: unavailable(overShopping: false)) {
        Button("OK", role: .cancel) {}
      } message: {
        Text(notifiedRecipeFailure.alertMessage)
      }
  }

  private var canOpenNotifiedRecipe: Bool {
    notifications.pending != nil && !isStarting && pickingFor == nil && pendingStart == nil
      && !navigation.blocksTabChanges
  }

  /// Visite expirée ou liste retirée : les courses demandent une décision, qui passe avant la recette.
  private var needsShoppingDecision: Bool {
    guard let session, session.summary == nil else { return false }
    return session.expired || session.accessLost
  }

  /// Menus relus d'abord : le plat a pu changer ou disparaître depuis la notification. Sans réponse rapide du serveur,
  /// la recette gardée sur l'appareil s'ouvre.
  private func openNotifiedRecipe() async {
    let isFresh = await RecipeNotificationRouter.readAndWait(
      // Alerte sans réponse, feuille non fermable ou décision des courses : la recette attend.
      isBlocked: {
        canOpenNotifiedRecipe && (needsShoppingDecision || PresentedSheets.areLocked(overShopping: session != nil))
      },
      read: { await menus.load(within: RecipeNotificationRouter.readLimit) })
    guard canOpenNotifiedRecipe, let destination = notifications.consume() else { return }
    let outcome = RecipeDestinationOutcome.resolve(
      destination, accountId: menus.accountId, snapshot: menus.snapshot, isFresh: isFresh,
      // Refusée par cette relecture : le compte ne l'a peut-être pas encore constaté.
      sessionLost: isSessionLost || menus.sessionRefused)
    if session != nil {
      await openOverShopping(outcome, destination)
    } else {
      await openInTabs(outcome, destination)
    }
  }

  /// Plus de compte e-mail connecté : la recette d'une notification ne s'ouvre pas.
  private var isSessionLost: Bool {
    guard let account else { return false }
    return account.kind != .email || account.needsSignIn || account.isSigningOut
  }

  /// Pendant les courses : la recette s'ouvre par-dessus, en feuille. La visite continue, la fermer y ramène.
  private func openOverShopping(_ outcome: RecipeDestinationOutcome, _ destination: RecipeDestination) async {
    switch outcome {
    case .openEntry(let id) where navigation.shoppingRecipe == id,
      .openFavorite(let id) where navigation.shoppingFavorite == id:
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      return
    default: break
    }
    await PresentedSheets.close(overShopping: true)
    navigation.closeShoppingRecipe()
    await letRoutesClose()
    // Visite expirée ou liste retirée pendant la fermeture : la décision passe encore avant la recette. Sa feuille doit
    // aussi avoir fini de se fermer, sinon SwiftUI pourrait ignorer celle de la recette.
    while needsShoppingDecision || (session != nil && PresentedSheets.areLocked(overShopping: true)) {
      try? await Task.sleep(for: .milliseconds(300))
    }
    // Courses finies entre-temps : la recette s'ouvre dans les onglets.
    guard session != nil else { return await openInTabs(outcome, destination) }
    switch outcome {
    case .openEntry(let id):
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.shoppingRecipe = id
    case .openFavorite(let id):
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.shoppingFavorite = id
    case .unavailable, .notLoaded: failNotifiedRecipe(outcome)
    }
  }

  /// Laisse SwiftUI voir les routes vides avant la suivante. D'une recette à l'autre, la même feuille passerait sinon de
  /// « ouverte » à « ouverte » : fermée par UIKit, elle pourrait ne jamais revenir (même piège que
  /// `SignOutFailurePresentation`).
  private func letRoutesClose() async {
    try? await Task.sleep(for: .milliseconds(200))
  }

  private func openInTabs(_ outcome: RecipeDestinationOutcome, _ destination: RecipeDestination) async {
    // La recette visée est déjà ouverte : on la montre, à l'étape de la notification, sans la rouvrir.
    switch outcome {
    case .openEntry(let id) where navigation.menusRecipe == id:
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.select(.menus)
      return
    case .openEntry(let id) where navigation.bookRecipe == id:
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.select(.recipes)
      return
    case .openFavorite(let id) where navigation.bookFavorite == id:
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.select(.recipes)
      return
    default:
      break
    }
    // Une feuille est ouverte (autre recette, compte, partage, agents) : elle se ferme d'abord, une seconde ne
    // pourrait pas s'y superposer.
    await PresentedSheets.close(overShopping: false)
    navigation.menusRecipe = nil
    navigation.bookRecipe = nil
    navigation.bookFavorite = nil
    await letRoutesClose()
    switch outcome {
    case .openEntry(let id):
      guard let entry = menus.snapshot.entries.first(where: { $0.id == id }) else { return }
      // Le jour ouvert sous la recette montre le calendrier choisi : celui du plat.
      menus.selected = entry.calendarId
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      // Comme « Cuisiner » depuis l'accueil : le jour du plat, puis sa recette ; la fermer ramène au jour.
      navigation.cook(entry)
    case .openFavorite(let id):
      guard navigation.select(.recipes) else { return }
      navigation.stepTarget = RecipeStepTarget(destination, recipeId: id)
      navigation.bookFavorite = id
    case .unavailable, .notLoaded:
      navigation.select(.menus)
      failNotifiedRecipe(outcome)
    }
  }

  /// Mode courses, avec la recette d'une notification par-dessus.
  private func shopping(_ session: ShoppingSession) -> some View {
    ShoppingView(session: session) {
      navigation.closeShoppingRecipe()
      self.session = nil
      // Fin des courses : la liste, dans l'onglet Listes (une visite reprise au lancement partait de l'accueil).
      navigation.openList(session.listId)
      // Les écrans déjà ouverts relisent coches, ajouts et retraits.
      NotificationCenter.default.post(name: .syncDidChangeData, object: nil)
    }
    // Minuteur qui sonne pendant les courses (#308).
    .modifier(RingingTimersBanner())
    .recipeSheet(menus, $navigation.shoppingRecipe, onDismiss: {}) {
      RecipeDetail(
        entry: $0, mode: .cooking, store: menus.progressStore, backTitle: "Retour aux courses",
        favorite: menus.favoriteControl(for: $0), stepTarget: $navigation.stepTarget,
        keepsScreenOnAfter: { shoppingKeepsScreenOn(session) })
    }
    .recipeGoneNotice(menus, $navigation.shoppingRecipe)
    .favoriteSheet(menus, $navigation.shoppingFavorite) {
      RecipeDetail(
        entry: $0.menuEntry, mode: .cooking, store: menus.progressStore, backTitle: "Retour aux courses",
        favorite: menus.favoriteControl(for: $0.menuEntry, isCopy: true), stepTarget: $navigation.stepTarget,
        keepsScreenOnAfter: { shoppingKeepsScreenOn(session) })
    }
    // Visite expirée ou liste retirée : les courses demandent une décision, dans leur propre feuille.
    .onChange(of: session.expired || session.accessLost) { _, needsDecision in
      if needsDecision { navigation.closeShoppingRecipe() }
    }
    .alert(notifiedRecipeFailure.alertTitle, isPresented: unavailable(overShopping: true)) {
      Button("OK", role: .cancel) {}
    } message: {
      Text(notifiedRecipeFailure.alertMessage)
    }
  }

  /// Recette fermée : les courses en cours gardent l'écran allumé.
  private func shoppingKeepsScreenOn(_ session: ShoppingSession) -> Bool {
    self.session != nil && session.summary == nil
  }

  private func failNotifiedRecipe(_ outcome: RecipeDestinationOutcome) {
    notifiedRecipeFailure = outcome
    notifiedRecipeUnavailable = true
  }

  /// L'alerte vient de l'écran visible : sous le mode courses, celle de la racine ne pourrait pas s'afficher.
  private func unavailable(overShopping: Bool) -> Binding<Bool> {
    Binding(
      get: { notifiedRecipeUnavailable && (session != nil) == overShopping },
      set: { if !$0 { notifiedRecipeUnavailable = false } })
  }

  /// Une opération de compte qui bloquait la fermeture de la feuille bloque aussi le départ vers un autre onglet.
  private var tabSelection: Binding<AppTab> {
    Binding(get: { navigation.tab }, set: { navigation.select($0) })
  }

  /// Lien d'invitation ouvert. Retenu pendant une opération de compte, il n'est pas effacé : sa carte vient après.
  private var presentedLink: Binding<OpenedInvitation?> {
    Binding(
      get: { navigation.presentable(sharing?.openedLink) },
      set: { if !navigation.blocksTabChanges { sharing?.openedLink = $0 } })
  }

  /// Navigateur intégré ouvert : c'est lui qui présente l'approbation (`AgentBrowserSheet`, #335).
  private var presentedPairing: Binding<Bool> {
    Binding(
      get: { pairing?.isPresented == true && pairing?.isBrowserOpen == false && !navigation.blocksTabChanges },
      set: {
        guard !$0, let pairing, pairing.isPresented, !pairing.isBrowserOpen, !navigation.blocksTabChanges else {
          return
        }
        pairing.clear()
      })
  }

  private var tabs: some View {
    TabView(selection: tabSelection) {
      Tab("Aujourd'hui", systemImage: "house", value: AppTab.today) { todayTab }
        .locked(navigation.blocksTabChanges)
      Tab("Menus", systemImage: "calendar", value: AppTab.menus) {
        MenusView(model: menus, navigation: navigation)
      }
      .locked(navigation.blocksTabChanges)
      Tab("Recettes", systemImage: "book", value: AppTab.recipes) {
        RecipesTab(model: menus, navigation: navigation)
      }
      .locked(navigation.blocksTabChanges)
      Tab("Listes", systemImage: "list.bullet", value: AppTab.lists) { listsTab }
        .badge(sharing?.invitations.count ?? 0)
        .locked(navigation.blocksTabChanges)
      Tab("Compte", systemImage: "person.crop.circle", value: AppTab.account) {
        AccountTab(menus: menus, isActive: navigation.tab == .account)
      }
    }
    .stoppedTimersBanner(menus)
    // Onglet choisi à l'accent « Marché » ; les écrans « ticket » (liste, invitations) reprennent le leur.
    .tint(Kitchen.accent)
    .environment(navigation)
    .environment(chrome)
    .overlay {
      if isStarting {
        ZStack {
          Color.black.opacity(0.2).ignoresSafeArea()
          ProgressView("Préparation de vos courses…")
            .padding()
            .parcoursesGlass(in: RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous))
        }
        .accessibilityIdentifier("shoppingPreparation")
      }
    }
    .onChange(of: navigation.tab, initial: true) { _, tab in chrome.isAccountTabSelected = tab == .account }
    .recipeStartPermissionPrompt(
      entries: account?.kind == .email && account?.isSigningOut != true && account?.needsSignIn != true
        && menus.hasSnapshot ? menus.snapshot.entries : nil
    )
    .accountPresentations(account, chrome: chrome)
  }

  /// Aujourd'hui : en-tête du jour, menus, courses en cours et listes. Ouvrir une liste passe sur l'onglet Listes.
  private var todayTab: some View {
    NavigationStack {
      ListsView(
        model: environment.makeListsModel(), role: .today, onOpen: { navigation.openList($0) },
        onInvitations: { navigation.openInvitations() }
      )
      .menus(menus)
      .rootChrome()
    }
  }

  /// Listes : le répertoire, puis le détail d'une liste ou les invitations reçues.
  private var listsTab: some View {
    NavigationStack(path: $navigation.lists) {
      ListsView(
        model: environment.makeListsModel(), role: .lists, onOpen: { navigation.openList($0) },
        onInvitations: { navigation.openInvitations() }
      )
      .rootChrome()
      .navigationDestination(for: Route.self) { route in
        switch route {
        case .invitations:
          if let sharing {
            ReceivedInvitationsScreen(center: sharing) { listId in navigation.openList(listId) }
          }
        case .list(let id):
          // L'identifiant vient du modèle, qui suit la liste : celui de la route a pu changer.
          ListDetailView(model: environment.makeListDetailModel(listId: id)) { listId in
            guard !isStarting, session == nil, pendingStart == nil else { return }
            pickingFor = PickerRequest(listId: listId)
          }
          .sharingToast(
            navigation.generatedListConfirmation == id
              ? String(localized: "C’est parti pour faire les courses !") : nil,
            revision: 0
          ) { navigation.generatedListConfirmation = nil }
          .onDisappear {
            if navigation.generatedListConfirmation == id { navigation.generatedListConfirmation = nil }
          }
        }
      }
    }
    // Écrans « ticket » : l'accent du ticket, comme avant les onglets.
    .tint(Palette.accent)
  }

  private func beginPendingShopping() {
    guard let start = pendingStart else { return }
    pendingStart = nil
    // Passée en lecture seule (ou retirée) pendant le choix du magasin : pas de courses, l'écran Liste le montre déjà.
    guard environment.canShop(listId: start.listId) else { return }
    isStarting = true
    var storeId: UUID?
    if case .store(let id) = start.outcome { storeId = id }
    // Créée avant toute suspension : dès cet instant, la session suit un changement d'identifiant.
    let prepared = environment.makeSession(listId: start.listId, storeId: storeId)
    Task {
      await prepared.start()
      session = prepared
      isStarting = false
    }
  }
}

/// Onglet Recettes : le carnet, et la recette en cuisine par-dessus, sans changer d'onglet.
private struct RecipesTab: View {
  let model: MenusModel
  @Bindable var navigation: AppNavigation
  /// Plats dont toutes les étapes sont cochées sur ce téléphone (« Cuisiné »).
  @State private var cooked: Set<UUID> = []

  var body: some View {
    NavigationStack {
      RecipeBook(
        model: model, cooked: cooked, onOpen: { navigation.bookRecipe = $0.id },
        onOpenFavorite: { navigation.bookFavorite = $0.id }
      )
      .rootChrome()
    }
    .tint(Kitchen.accent)
    .task { await model.load() }
    .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in Task { await model.load() } }
    // Révision comprise : une recette modifiée par l'agent perd ses coches, donc « Cuisiné ».
    .onChange(of: model.snapshot.entries.map { "\($0.id)#\($0.currentRevision)" }, initial: true) { _, _ in
      refreshCooked()
    }
    // La feuille couvre la barre d'onglets : pendant la recette, pas d'onglets.
    .recipeSheet(model, $navigation.bookRecipe, onDismiss: refreshCooked) {
      RecipeDetail(
        entry: $0, mode: .cooking, store: model.progressStore,
        upNext: MenuWeek.next(after: $0, in: model.snapshot, today: HomeSummary.dayString(model.today)),
        backTitle: "Retour au carnet", favorite: model.favoriteControl(for: $0),
        stepTarget: $navigation.stepTarget
      ) { navigation.bookRecipe = $0.id }
    }
    .recipeGoneNotice(model, $navigation.bookRecipe)
    // Copie privée d'une recette favorite (#235) : ses coches lui sont propres, sans plat suivant.
    .favoriteSheet(model, $navigation.bookFavorite) {
      RecipeDetail(
        entry: $0.menuEntry, mode: .cooking, store: model.progressStore, backTitle: "Retour au carnet",
        favorite: model.favoriteControl(for: $0.menuEntry, isCopy: true), stepTarget: $navigation.stepTarget)
    }
  }

  private func refreshCooked() {
    cooked = model.progressStore?.cookedEntryIds(model.snapshot.entries) ?? []
  }
}

private struct PickerRequest: Identifiable {
  /// Distinct de `listId` : un changement d'identifiant de la liste ne doit pas rouvrir la sheet.
  let id = UUID()
  var listId: UUID
}

private struct PendingStart {
  var listId: UUID
  let outcome: StorePickerOutcome
}

extension TabContent {
  /// Onglet inactif pendant une opération de compte. Le refus de `AppNavigation.select(_:)` ne suffit pas : la barre
  /// affiche quand même l'onglet touché (iOS 27.2). Avant iOS 18.4, `AccountTab` masque la barre.
  @TabContentBuilder<TabValue> fileprivate func locked(_ isLocked: Bool) -> some TabContent<TabValue> {
    if #available(iOS 18.4, *) { disabled(isLocked && !TabLock.hidesTabBar) } else { self }
  }
}

/// Façon d'empêcher un changement d'onglet pendant une opération de compte.
enum TabLock {
  /// Avant iOS 18.4, un onglet ne se désactive pas : la barre est masquée. Un article ajouté ailleurs pendant une
  /// déconnexion serait effacé avec le reste, sans avertissement.
  static let hidesTabBar: Bool = {
    #if DEBUG
      // Tests UI : même comportement sur un iOS plus récent.
      if ProcessInfo.processInfo.environment["PARCOURSES_TEST_TABS_BEFORE_18_4"] != nil { return true }
    #endif
    if #available(iOS 18.4, *) { return false }
    return true
  }()
}
