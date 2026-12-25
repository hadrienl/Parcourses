import SwiftUI
import TipKit
import UIKit

/// Mode courses, plein écran, habillé en ticket filé (B3, #6) : rayons dans l'ordre du trajet, fil du parcours qui
/// avance d'une perle à chaque coche, dock en verre dans la zone du pouce.
struct ShoppingView: View {
  private let theme = ListSurfaceTheme.market

  @State var session: ShoppingSession
  let onClose: () -> Void
  @State private var showsRemaining = false
  /// Style figé à l'ouverture de la confirmation : un changement de taille de texte pendant qu'elle est affichée
  /// (l'audit Dynamic Type le fait) ne la fait pas passer de la feuille au plein écran, ce qui la fermerait et la
  /// rouvrirait ; sous iOS 18, la feuille rouverte ne répondait plus.
  @State private var remainingFullScreenAtOpening: Bool?
  @State private var basketIsExpanded = false
  @State private var checkTrigger = 0
  @State private var uncheckTrigger = 0
  /// Rayons qui viennent de remonter en ordre appris (étiquette « ↑ appris »).
  @State private var learnedTags: [String: UUID] = [:]
  @ScaledMetric(relativeTo: .largeTitle) private var totalSize: CGFloat = 52
  @FocusState private var inputIsFocused: Bool
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOverEnabled
  @Environment(\.dynamicTypeSize) private var dynamicTypeSize
  @Environment(\.colorSchemeContrast) private var contrast
  /// Ligne sous le focus VoiceOver : elle le garde quand la liste se réordonne.
  @AccessibilityFocusState private var focusedRow: UUID?
  /// Panneau de l'article, ouvert par « Quantité et rayon » (#110, #186).
  @State private var editing: ItemEditTarget?
  /// Positions des perles, lues par le trait unique du fil (#115).
  @State private var thread = ThreadTrackModel()
  /// Ligne ouverte par le glisser (« Pas trouvé ») : une seule à la fois.
  @State private var openLane: String?
  /// Recette ouverte par l'appui long (#181), en feuille sur le mode courses : rien n'est écrit, la visite continue.
  @State private var recipeTarget: RecipeSheetTarget?
  /// Ligne d'où la recette a été ouverte : le focus y revient à la fermeture.
  @State private var lastRecipeItemId: UUID?
  private let recipeTip = RecipeTip()
  /// Dictée (#166) : absente avant iOS 26 et dans les aperçus.
  @Environment(DictationCenter.self) private var dictationCenter: DictationCenter?
  /// Écoute en cours, ou relecture des articles dictés.
  @State private var dictation: DictationModel?
  /// Feuille de dictée à l'écran, jusqu'à la fin de sa fermeture : les autres présentations attendent.
  @State private var dictationIsOnScreen = false

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    NavigationStack {
      if let summary = session.summary {
        ShoppingSummaryView(summary: summary, onClose: onClose)
      } else {
        shopping
      }
    }
    .onAppear { setScreenAlwaysOn(session.summary == nil) }
    // La confirmation plein écran (texte d'accessibilité) masque l'écran sans finir les courses : son
    // `onDisappear` arrive après le `.task` de la confirmation et rendormirait l'écran pendant le choix.
    .onDisappear { if !remainingPresentation(fullScreen: true).wrappedValue { setScreenAlwaysOn(false) } }
    .onChange(of: scenePhase) { _, phase in
      setScreenAlwaysOn(phase == .active && session.summary == nil)
      if phase == .active { session.foregrounded() }
    }
    .onChange(of: session.summary) { _, summary in
      if summary != nil { setScreenAlwaysOn(false) }
    }
  }

  private func setScreenAlwaysOn(_ value: Bool) {
    UIApplication.shared.isIdleTimerDisabled = value
  }

  private var shopping: some View {
    let sections = session.displayedSections
    let lines = TicketLine.lines(of: sections)
    // Article suivant : le premier non coché dans l'ordre affiché (rayons compris), pas dans `toBuy`.
    let nextId = lines.lazy.compactMap { line -> UUID? in
      if case .item(let row) = line, !row.isChecked { return row.id }
      return nil
    }.first
    // Le fil est parcouru jusqu'à l'article suivant ; tout l'est quand il n'y en a plus.
    let path = ThreadPath(
      ids: lines.map(\.id), next: lines.firstIndex { $0.id == nextId?.uuidString } ?? lines.count)
    return List {
      Section {
        ticketHeader.closesOpenLane(closeLane).ticketRow()
        if session.hasRecipes {
          TipView(recipeTip, arrowEdge: nil)
            .tipBackground(theme.paperEdge)
            .accessibilityIdentifier("recipeTip")
            .ticketRow()
        }
        ForEach(lines) { line in
          switch line {
          case .aisle(let section):
            aisleRow(section, threadId: line.id).threadLineRow()
          case .item(let row):
            itemRow(row, threadId: line.id, next: nextId)
          }
        }
      }
      if !session.notFound.isEmpty {
        Section {
          ForEach(session.notFound) { row in
            notFoundRow(row).ticketRow()
          }
        } header: {
          AisleTitle(title: "Introuvable").accessibilityAddTraits(.isHeader).padding(.top, Space.m)
        }
      }
      if !session.basket.isEmpty {
        Section {
          DisclosureGroup(isExpanded: basketExpansion) {
            ForEach(session.basket) { row in
              basketRow(row)
            }
          } label: {
            Text("Dans le panier (\(session.basket.count))")
              .font(theme.item)
              .foregroundStyle(theme.ink)
              .rowHeight()
          }
          .tint(theme.accent)
          .accessibilityIdentifier("basket")
          .ticketRow()
        }
      }
    }
    .listStyle(.plain)
    // Option A′ (#115, §9.2) : ni tri, ni départ, ni ajout ne sont animés. Les lignes changent de place d'un coup ; les
    // bouts du trait, mesurés après la mise en page, ne suivraient pas des cellules animées par UIKit. La coche reste
    // animée sur place (case, perle).
    .threadTrack(thread, path: path)
    .ticketBackground()
    .environment(\.defaultMinListRowHeight, 0)
    // Repère des tests UI (audit d'accessibilité) : la liste du mode courses, distincte de celle de l'écran Liste.
    .accessibilityIdentifier("shoppingList")
    .onChange(of: Self.openableLanes(lines)) { _, ids in
      // Ligne ouverte partie (panier, introuvable, retirée ailleurs) ou cochée : plus rien n'est ouvert.
      if let openLane, !ids.contains(openLane) { self.openLane = nil }
    }
    .onChange(of: session.toBuy.map(\.id)) { old, new in
      listDidChange(from: old, to: new)
      routeDidChange(from: old)
    }
    .onChange(of: session.undo) { _, undo in
      // Une coche se lit déjà dans la valeur de la ligne (« coché ») : seul « introuvable », qui déplace la ligne
      // dans une autre section, est annoncé.
      if let undo, undo.kind == .notFound { ReorderAnnouncement.post(undo.message) }
    }
    .scrollDismissesKeyboard(.interactively)
    .onScrollPhaseChange { _, phase in
      session.setScrolling(phase.isScrolling)
      if phase.isScrolling { closeLane() }
    }
    .onChange(of: inputIsFocused) { _, focused in session.setEditing(focused) }
    .onChange(of: session.input) { session.setEditing(inputIsFocused) }
    .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in session.syncDidChange() }
    // Le ticket porte son propre titre (le magasin, sinon la liste) : pas de barre de navigation au-dessus.
    .toolbar(.hidden, for: .navigationBar)
    .statusBarPaper()
    .sensoryFeedback(.success, trigger: checkTrigger)
    .sensoryFeedback(.impact(weight: .light), trigger: uncheckTrigger)
    .safeAreaInset(edge: .bottom) { dock }
    .opaqueBottomBar()
    // Article disparu (supprimé ailleurs, coché par un autre) ou courses arrêtées : le panneau se ferme.
    .onChange(of: editableIds) { _, ids in
      if let editing, !ids.contains(editing.id) { self.editing = nil }
    }
    // Recette disparue du cache relu, article supprimé, courses arrêtées : la feuille de recette se ferme.
    .onChange(of: recipeSheetIsValid) { _, valid in
      if !valid { recipeTarget = nil }
    }
    .onChange(of: session.hasRecipes, initial: true) { _, has in
      if has { RecipeTip.listHasRecipes = true }
    }
    .sheet(item: $recipeTarget.held(dictationIsOnScreen), onDismiss: recipeSheetDismissed) { target in
      recipeSheet(target)
    }
    .sheet(item: $editing.held(dictationIsOnScreen)) { target in
      ItemEditSheet(
        target: target, largeText: dynamicTypeSize.isAccessibilitySize,
        reanalyze: { session.resolving(session.entryAnalyzer.analyze(label: $0)) }
      ) { edit in
        session.save(edit, for: target.id)
      }
    }
    .sheet(item: $dictation, onDismiss: { dictationIsOnScreen = false }) { dictation in
      DictationSheet(
        model: dictation, largeText: dynamicTypeSize.isAccessibilitySize, onAdd: addDictated,
        onKeyboard: focusAfterDictation)
    }
    .task { await dictationCenter?.refresh() }
    // Courses arrêtées (accès perdu, fin, expiration) pendant l'écoute : le panneau se ferme, rien n'est ajouté.
    .onChange(of: canDictate) { _, can in
      if !can { dictation?.cancel() }
    }
    // Autre présentation demandée pendant l'écoute ou la relecture : la dictée se ferme d'abord.
    .onChange(of: wantsAnotherPresentation) { _, wants in
      if wants { dictation?.cancel() }
    }
    .onChange(of: remainingIsPresented.wrappedValue, initial: true) { _, presented in
      remainingFullScreenAtOpening = presented ? remainingFullScreen : nil
    }
    .sheet(isPresented: remainingPresentation(fullScreen: false).held(dictationIsOnScreen)) {
      remainingConfirmation
        .presentationDetents([.medium])
        .presentationBackground(theme.paper)
    }
    .fullScreenCover(isPresented: remainingPresentation(fullScreen: true).held(dictationIsOnScreen)) {
      // En texte d'accessibilité, le plein écran supprime la composition de la feuille avec le ticket réduit.
      // Les trois actions restent dans la même zone défilante ; aucun état métier n'est recréé.
      remainingConfirmation
        .background(theme.paper.ignoresSafeArea())
        .task { setScreenAlwaysOn(session.summary == nil) }
    }
    .alert("Erreur", isPresented: errorIsPresented.held(dictationIsOnScreen)) {
      Button("OK", role: .cancel) { session.errorMessage = nil }
    } message: {
      Text(session.errorMessage ?? "")
    }
    // Liste retirée pendant les courses : feuille non fermable, « Terminer » clôt la visite (#87 §1.5).
    .sheet(isPresented: accessLostIsPresented.held(dictationIsOnScreen)) {
      AccessLostSheet(end: session.accessEnd ?? .removed) { session.finish(keepRemaining: true) }
        // En grand texte, éviter la feuille à mi-hauteur et le ticket réduit visible derrière elle.
        .presentationDetents(dynamicTypeSize.isAccessibilitySize ? [.large] : [.medium])
        .presentationBackground(theme.paper)
        .interactiveDismissDisabled()
    }
  }

  private var accessLostIsPresented: Binding<Bool> {
    Binding(get: { session.accessLost && session.summary == nil }, set: { _ in })
  }

  /// Une feuille ou une alerte autre que la dictée est demandée.
  private var wantsAnotherPresentation: Bool {
    recipeTarget != nil || editing != nil || remainingIsPresented.wrappedValue || session.errorMessage != nil
      || accessLostIsPresented.wrappedValue
  }

  /// En ordre appris, un rayon qui remonte après un tri porte « ↑ appris » pendant 3 s : le mouvement s'explique.
  private func routeDidChange(from old: [UUID]) {
    guard !session.groupsByAisle else { return }
    let raised = TicketLine.raisedSections(previous: old, current: session.routeSections)
    guard !raised.isEmpty else { return }
    // Chaque remontée relance les 3 s : une étiquette n'est retirée que par la dernière remontée de son rayon.
    // Sans animation (option A′, #115) : l'étiquette peut changer la hauteur du rayon aux grandes tailles de texte, et
    // des lignes animées quitteraient le trait.
    let token = UUID()
    for id in raised { learnedTags[id] = token }
    Task {
      try? await Task.sleep(for: Motion.learnedTag)
      learnedTags = learnedTags.filter { $0.value != token }
    }
  }

  /// Réordonnancement : annonce discrète du prochain article, focus conservé sur la même ligne (ou sa voisine).
  private func listDidChange(from old: [UUID], to new: [UUID]) {
    if let focused = focusedRow,
      let target = ReorderAnnouncement.focusTarget(previous: old, current: new, focused: focused),
      old.contains(focused)
    {
      focusedRow = target
    }
    guard ReorderAnnouncement.didReorder(previous: old, current: new) else { return }
    let next = session.toBuy.first { !$0.isChecked }
    ReorderAnnouncement.post(ReorderAnnouncement.message(next: next?.accessibilityLabel))
  }

  private var remainingConfirmation: some View {
    RemainingItemsSheet(
      count: session.remainingCount, canCancel: !session.expired, largeText: remainingFullScreen,
      onKeep: { session.finish(keepRemaining: true) }, onDrop: { session.finish(keepRemaining: false) },
      onCancel: { showsRemaining = false }
    )
    .interactiveDismissDisabled(session.expired)
  }

  private func remainingPresentation(fullScreen: Bool) -> Binding<Bool> {
    Binding(
      get: { remainingIsPresented.wrappedValue && remainingFullScreen == fullScreen },
      set: { remainingIsPresented.wrappedValue = $0 })
  }

  /// Plein écran en texte d'accessibilité, selon la taille au moment de l'ouverture.
  private var remainingFullScreen: Bool {
    remainingFullScreenAtOpening ?? dynamicTypeSize.isAccessibilitySize
  }

  private var remainingIsPresented: Binding<Bool> {
    Binding(
      get: { session.summary == nil && (showsRemaining || session.expired) },
      set: { showsRemaining = $0 })
  }

  private var errorIsPresented: Binding<Bool> {
    Binding(get: { session.errorMessage != nil }, set: { if !$0 { session.errorMessage = nil } })
  }

  /// En-tête du ticket : le magasin (sinon la liste), ce que l'app sait du trajet, puis le compteur « RESTE 05 ».
  private var ticketHeader: some View {
    VStack(spacing: Space.xs) {
      VStack(spacing: 4) {
        Text(session.storeName ?? session.name)
          .font(theme.title)
          .tracking(theme.titleTracking)
          .textCase(nil)
          .foregroundStyle(theme.ink)
          .accessibilityLabel(Text(session.storeName ?? session.name))
          .accessibilityAddTraits(.isHeader)
        if session.storeName != nil {
          Text(session.name).font(theme.meta).foregroundStyle(theme.inkMuted)
        }
        Text(knowledgeText).font(theme.meta).foregroundStyle(theme.inkMuted)
      }
      .multilineTextAlignment(.center)
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity)
      DottedRule(dash: [5, 4], lineWidth: 2).padding(.vertical, 4)
      HStack(alignment: .lastTextBaseline) {
        Text("Reste")
          .font(theme.totalCaption)
          .tracking(theme.aisleTracking)
          .textCase(nil)
          .foregroundStyle(theme.inkMuted)
        Spacer(minLength: Space.s)
        Text(Self.counter(remaining))
          .font(theme.total(size: totalSize))
          .tracking(theme.totalTracking)
          .monospacedDigit()
          .foregroundStyle(theme.ink)
          .contentTransition(.numericText(countsDown: true))
          .animation(Motion.check(reduced: reduceMotion), value: remaining)
      }
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(remainingText)
      .accessibilityIdentifier("shoppingHeader")
      // Le magasin vient d'OpenStreetMap : l'attribution reste là où son nom s'affiche.
      if session.storeName != nil { OSMAttribution() }
    }
    .padding(.top, Space.m)
    .padding(.bottom, Space.xs)
  }

  /// Compteur du ticket, sur deux chiffres au moins.
  static func counter(_ value: Int) -> String {
    TicketCounter.text(value)
  }

  private var remaining: Int {
    session.toBuy.filter { !$0.isChecked }.count
  }

  private var remainingText: String {
    remaining <= 1 ? "\(remaining) restant" : "\(remaining) restants"
  }

  private var knowledgeText: String {
    switch session.knowledge {
    case .noStore: "Sans magasin : ordre par rayon"
    case .unknown: "Vous tracez le premier trajet ici"
    case .learning(let percent): "Trajet en apprentissage (\(percent) %)"
    case .learned(let percent): "Trajet connu à \(percent) %"
    }
  }

  /// Nœud d'un rayon sur le fil : lu comme un en-tête, avec le nombre d'articles à prendre.
  private func aisleRow(_ section: ShoppingSection, threadId: String) -> some View {
    AisleLine(
      aisleId: section.aisleId, title: section.title, accessibilityLabel: section.accessibilityLabel,
      identifier: "aisle-\(section.id)", threadId: threadId
    ) {
      if learnedTags[section.id] != nil {
        // Décoratif : le réordonnancement est déjà annoncé à VoiceOver.
        Text("↑ appris")
          .font(theme.meta)
          .foregroundStyle(theme.accent)
          .accessibilityHidden(true)
      }
    }
  }

  /// Article sur le fil : la perle reste dans la gouttière ; le couloir (case, libellé, quantité) seul s'enfonce au
  /// toucher, glisse vers « Pas trouvé » et se soulève sous le menu (#115).
  private func itemRow(_ row: ShoppingRow, threadId: String, next: UUID?) -> some View {
    let isNext = row.id == next
    let bead: BeadState = row.isChecked ? .done : (isNext ? .next : .idle)
    // Glisser complet permis, comme le balayage système qu'il remplace. Lignes à prendre seulement.
    let notFound =
      row.isChecked
      ? nil
      : LaneAction(
        title: "Pas trouvé", systemImage: "questionmark.circle", tint: theme.notFoundSwipe, allowsFullSwipe: true
      ) { session.markNotFound(row) }
    return ThreadRow(id: threadId, onGutterTap: { tapped(row) }) {
      Bead(state: bead)
    } lane: {
      RowLane(id: threadId, openId: $openLane, action: notFound) {
        // Toucher seulement : un appui long dont le menu ne s'ouvre pas ne coche pas l'article.
        TapOnlyButton(lanePressed: true) {
          tapped(row)
        } label: {
          // L'état se lit sans couleur : case pleine avec coche, et texte barré.
          ItemLine(
            label: row.label, quantity: row.quantity, isChecked: row.isChecked, isNext: isNext,
            authorMark: row.authorMark, aisleId: row.aisleId
          ) { text in
            // Élément posé sur le texte seul (`ItemLine`) : le double-toucher VoiceOver passe par son action.
            text
              .accessibilityElement(children: .combine)
              .accessibilityLabel(row.accessibilityLabel)
              .accessibilityValue(row.isChecked ? "coché" : "non coché")
              .accessibilityHint(row.isChecked ? "Décoche l'article" : "Coche l'article")
              .accessibilityAddTraits([.isButton, .isToggle])
              .accessibilityAction { tapped(row) }
              .accessibilityFocused($focusedRow, equals: row.id)
              // Chaque action n'est proposée que là où elle a un sens.
              .accessibilityActions {
                if row.isChecked {
                  Button("Décocher") { session.toggle(row) }
                } else {
                  Button("Pas trouvé") { session.markNotFound(row) }
                  Button("Modifier la quantité et le rayon") { edit(row) }
                }
                recipeActions(row, status: row.isChecked ? .checked : .toBuy)
              }
          }
          // Fond dans le bouton : l'aperçu soulevé du menu le garde. Surlignage de l'article ajouté dans le couloir
          // seul (D3), la gouttière reste papier.
          .background {
            ZStack {
              theme.paper
              if session.highlightedItemIds.contains(row.id) { highlight }
            }
          }
        }
        // Le bouton contient l'élément du texte au lieu d'en être un : son cadre engloberait la vignette.
        .accessibilityElement(children: .contain)
        // Aperçu soulevé : le couloir seul (D4). Le système le place à 16 pt du bord d'écran et la carte cache la perle
        // de sa ligne le temps du menu ; le fil, lui, ne bouge pas sous le voile.
        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: TicketMetrics.radius, style: .continuous))
        .contextMenu {
          // « Pas trouvé » et « Quantité et rayon » sur les lignes à prendre, puis les recettes (#181), aussi sur les cochées.
          rowMenuContent(row, status: row.isChecked ? .checked : .toBuy)
        }
      }
    }
    .threadLineRow()
  }

  /// Toucher une ligne coche ou décoche ; quand une ligne est ouverte par le glisser, il la referme seulement. Avec
  /// VoiceOver, le double-toucher referme et agit : l'utilisateur ne voit pas forcément la ligne ouverte.
  private func tapped(_ row: ShoppingRow) {
    if openLane != nil {
      closeLane()
      guard voiceOverEnabled else { return }
    }
    if row.isChecked { uncheckTrigger += 1 } else { checkTrigger += 1 }
    session.toggle(row)
  }

  /// Lignes qui peuvent être ouvertes par le glisser : les articles à prendre.
  private static func openableLanes(_ lines: [TicketLine]) -> Set<String> {
    Set(
      lines.compactMap { line in
        if case .item(let row) = line, !row.isChecked { return line.id }
        return nil
      })
  }

  /// Panier replié ou déplié sans animation (option A′, #115) : en bas de la liste, le replier ramène le contenu, et
  /// les lignes du fil glisseraient sous un trait qui, lui, ne suit que leur place finale.
  private var basketExpansion: Binding<Bool> {
    Binding(
      get: { basketIsExpanded },
      set: { expanded in
        var transaction = Transaction(animation: nil)
        transaction.disablesAnimations = true
        withTransaction(transaction) { basketIsExpanded = expanded }
      })
  }

  private func closeLane() {
    guard openLane != nil else { return }
    withAnimation(LaneMotion.settle(reduced: reduceMotion)) { openLane = nil }
  }

  /// Articles que le panneau peut modifier : ceux à prendre, tant que les courses continuent.
  private var editableIds: Set<UUID> {
    guard session.accessEnd == nil, !session.expired else { return [] }
    return Set(session.toBuy.filter { !$0.isChecked }.map(\.id))
  }

  /// Même panneau que l'écran Liste (#110).
  private func edit(_ row: ShoppingRow) {
    editing = session.editTarget(for: row)
  }

  // MARK: - Recettes (#181)

  /// Menu d'appui long d'une ligne : actions existantes, séparateur, puis les recettes. Vide : pas de menu.
  @ViewBuilder
  private func rowMenuContent(_ row: ShoppingRow, status: RowStatus) -> some View {
    let menu = session.rowMenu(for: row, status: status)
    if menu.items.contains(.notFound) {
      Button("Pas trouvé", systemImage: "questionmark.circle") { session.markNotFound(row) }
    }
    if menu.items.contains(.quantity) {
      Button("Quantité et rayon", systemImage: "number") { edit(row) }
    }
    let recipeItems = menu.items.filter { $0 != .notFound && $0 != .quantity }
    if !recipeItems.isEmpty {
      if status == .toBuy { Divider() }
      let entries = session.listRecipes?.uses(forItem: row.id) ?? []
      if recipeItems.count > 1 {
        Section("Recettes") {
          ForEach(Array(recipeItems.enumerated()), id: \.offset) { _, item in
            recipeMenuButton(item, row: row, entries: entries)
          }
        }
      } else if let item = recipeItems.first {
        recipeMenuButton(item, row: row, entries: entries)
      }
    }
  }

  @ViewBuilder
  private func recipeMenuButton(_ item: RowMenuItem, row: ShoppingRow, entries: [RecipeMenuEntry]) -> some View {
    switch item {
    case .recipe(let entryId):
      if let entry = entries.first(where: { $0.entryId == entryId }) {
        // Titre et sous-titre : « Recette « Ratatouille » », « 500 g · mardi 9 déc. · 4 parts ».
        Button {
          openRecipe(row, entryId: entryId)
        } label: {
          Label {
            Text("Recette « \(entry.name) »")
            Text(RecipeFormat.menuSubtitle(entry))
          } icon: {
            Image(systemName: "book.closed")
          }
        }
      }
    case .recipes(let count, let entryId):
      Button("Recettes (\(count))", systemImage: "book.closed") { openRecipe(row, entryId: entryId) }
    case .unavailable:
      Button {
      } label: {
        Label {
          Text("Recettes indisponibles")
          Text("Hors connexion, jamais chargées ici")
        } icon: {
          Image(systemName: "book.closed")
        }
      }
      .disabled(true)
    case .notFound, .quantity:
      EmptyView()
    }
  }

  /// Actions VoiceOver ajoutées après celles de la ligne : « Recette Ratatouille », ou « Recettes » au-delà de trois.
  @ViewBuilder
  private func recipeActions(_ row: ShoppingRow, status: RowStatus) -> some View {
    let menu = session.rowMenu(for: row, status: status)
    let entries = session.listRecipes?.uses(forItem: row.id) ?? []
    ForEach(Array(menu.accessibilityActions.enumerated()), id: \.offset) { _, item in
      switch item {
      case .recipe(let entryId):
        if let entry = entries.first(where: { $0.entryId == entryId }) {
          Button("Recette \(entry.name)") { openRecipe(row, entryId: entryId) }
        }
      case .recipes(_, let entryId):
        Button("Recettes") { openRecipe(row, entryId: entryId) }
      case .notFound, .quantity, .unavailable:
        EmptyView()
      }
    }
  }

  private func openRecipe(_ row: ShoppingRow, entryId: UUID) {
    closeLane()
    recipeTip.invalidate(reason: .actionPerformed)
    lastRecipeItemId = row.id
    recipeTarget = RecipeSheetTarget(itemId: row.id, entryId: entryId)
  }

  /// Toutes les lignes de la visite, où qu'elles soient (fil, panier, introuvables).
  private func shoppingRow(_ id: UUID) -> ShoppingRow? {
    session.toBuy.first { $0.id == id } ?? session.basket.first { $0.id == id }
      ?? session.notFound.first { $0.id == id }
  }

  /// Même règle que le panneau Quantité : courses arrêtées ou article disparu, la feuille laisse la place.
  private var recipeSheetIsValid: Bool {
    guard let recipeTarget else { return true }
    guard session.accessEnd == nil, !session.expired, session.summary == nil else { return false }
    return shoppingRow(recipeTarget.itemId) != nil && session.recipeSheet(recipeTarget) != nil
  }

  @ViewBuilder
  private func recipeSheet(_ target: RecipeSheetTarget) -> some View {
    if let sheet = session.recipeSheet(target), let recipe = session.listRecipes?.recipe(entryId: target.entryId),
      let row = shoppingRow(target.itemId)
    {
      RecipeDetail(
        entry: recipe.menuEntry, mode: .shopping, store: nil, highlighted: Set(sheet.entry.ingredientIndexes),
        header: AnyView(
          RecipeUseCard(
            date: recipe.date, servings: recipe.servings, sheet: sheet,
            itemLabel: row.label, itemQuantity: row.quantity
          ) { entryId in
            recipeTarget?.entryId = entryId
          }
          .marketListSurface())
      )
      .environment(\.listSurfaceTheme, .ticket)
      .tint(Palette.accent)
      // Une autre recette de la ligne : vue neuve, défilement en haut, focus sur son titre.
      .id(target.entryId)
      // Fond opaque, comme les autres feuilles du mode courses.
      .presentationBackground(theme.paper)
    }
  }

  /// Le focus VoiceOver revient sur la ligne d'origine.
  private func recipeSheetDismissed() {
    guard let itemId = lastRecipeItemId else { return }
    focusedRow = itemId
  }

  /// Article tout juste ajouté : repéré par un fond d'accent léger.
  private var highlight: Color {
    theme.accent.opacity(contrast == .increased ? 0.3 : 0.15)
  }

  /// Article du panier : hors du fil, aligné sur les articles du ticket.
  private func basketRow(_ row: ShoppingRow) -> some View {
    // Toucher seulement : un appui long dont le menu de recette ne s'ouvre pas ne décoche pas l'article.
    TapOnlyButton {
      uncheck(row)
    } label: {
      ItemLine(
        label: row.label, quantity: row.quantity, isChecked: row.isChecked, authorMark: row.authorMark,
        aisleId: row.aisleId
      ) { text in
        text
          .accessibilityElement(children: .combine)
          // « Lait entier, 2, dans le panier, par Léa » : l'article pris par un autre membre (#87).
          .accessibilityLabel(
            row.authorName.map { "\(row.accessibilityLabel), dans le panier, par \($0)" } ?? row.accessibilityLabel
          )
          .accessibilityValue(row.isChecked ? "coché" : "non coché")
          .accessibilityHint(row.isChecked ? "Décoche l'article" : "Coche l'article")
          .accessibilityAddTraits([.isButton, .isToggle])
          .accessibilityAction { uncheck(row) }
          .accessibilityFocused($focusedRow, equals: row.id)
          .accessibilityActions {
            if row.isChecked { Button("Décocher") { session.toggle(row) } }
            recipeActions(row, status: .checked)
          }
      }
    }
    .ticketRow()
    // Le bouton contient l'élément du texte (`ItemLine`) au lieu d'en être un : son cadre engloberait la vignette.
    .accessibilityElement(children: .contain)
    .contextMenu { rowMenuContent(row, status: .checked) }
  }

  /// Toucher un article du panier : il retourne dans le ticket.
  private func uncheck(_ row: ShoppingRow) {
    uncheckTrigger += 1
    session.toggle(row)
  }

  private func notFoundRow(_ row: ShoppingRow) -> some View {
    // Toucher seulement : un appui long dont le menu de recette ne s'ouvre pas ne remet pas l'article.
    TapOnlyButton {
      session.restore(row)
    } label: {
      ViewThatFits(in: .horizontal) {
        HStack(spacing: Space.s) {
          Image(systemName: "questionmark.circle")
          Text(row.label).font(theme.item).strikethrough()
          Spacer()
          Text("Remettre").font(theme.quantity.weight(.bold)).foregroundStyle(theme.accent)
        }
        VStack(alignment: .leading) {
          Label(row.label, systemImage: "questionmark.circle").font(theme.item)
          Text("Remettre").font(theme.quantity.weight(.bold)).foregroundStyle(theme.accent)
        }
      }
      .foregroundStyle(theme.inkMuted)
      .rowHeight()
    }
    .accessibilityElement(children: .combine)
    .accessibilityLabel(row.accessibilityLabel)
    .accessibilityValue("introuvable")
    .accessibilityHint("Remet l'article dans la liste")
    .accessibilityFocused($focusedRow, equals: row.id)
    .accessibilityActions { recipeActions(row, status: .notFound) }
    // Introuvable : c'est souvent là qu'on cherche un remplaçant dans la recette (#181).
    .contextMenu { rowMenuContent(row, status: .notFound) }
  }

  /// Dock flottant en verre, dans la zone du pouce : bannière « Annuler » au-dessus, saisie et « Terminer ».
  private var dock: some View {
    VStack(spacing: Space.xs) {
      if let undo = session.undo {
        ViewThatFits(in: .horizontal) {
          HStack(spacing: Space.s) {
            Text(undo.message).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("undoMessage")
            undoButton
          }
          VStack(alignment: .leading, spacing: 0) {
            Text(undo.message).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("undoMessage")
            undoButton
          }
        }
        .foregroundStyle(theme.ink)
        .padding(.horizontal, Space.m)
        .padding(.vertical, Space.xs / 2)
        .ticketBanner()
        .transition(.opacity)
      }
      if session.isEverythingChecked {
        Text("Tout est coché !")
          .font(theme.item.weight(.bold))
          .foregroundStyle(theme.ink)
          .padding(.horizontal, Space.m)
          .frame(minHeight: 44)
          .ticketBanner()
          .accessibilityIdentifier("allChecked")
      }
      // Aux grandes tailles de texte, « Terminer » passe sous le champ.
      ViewThatFits(in: .horizontal) {
        HStack(spacing: Space.xs) {
          entryField
          finishButton
        }
        VStack(spacing: Space.xs) {
          entryField
          finishButton
        }
      }
      .floatingDock()
    }
    .closesOpenLane(closeLane)
    .animation(Motion.fade, value: session.undo)
  }

  private var undoButton: some View {
    Button {
      session.performUndo()
    } label: {
      // Jamais tronqué : si la place manque, `ViewThatFits` passe le bouton sous le message.
      // Pastille pleine à l'accent, comme « Terminer » : le libellé à l'accent sur le papier mesure 7,7:1 sur capture,
      // mais l'audit de contraste d'iOS 26 le rejette en clair. La pastille garde une cible de 44 pt.
      Text("Annuler")
        .fontWeight(.bold)
        .foregroundStyle(theme.onAccent)
        .fixedSize()
        .padding(.horizontal, Space.s + 2)
        .frame(minHeight: 34)
        .background(theme.accent, in: Capsule())
        .touchTarget()
    }
    .buttonStyle(.plain)
    .accessibilityIdentifier("undo")
  }

  /// Champ du dock, avec le micro (champ vide) ou le « + » (texte saisi) dans le champ : « Terminer » garde sa place
  /// sur la même ligne (#166, choix validé de la maquette #262). Sans dictée, ni l'un ni l'autre : on valide au
  /// clavier, comme avant.
  private var entryField: some View {
    TextField(EntryPrompt.shortPlaceholder, text: $session.input, prompt: EntryPrompt.shortText(theme: theme))
      .padding(.trailing, dictationCenter?.isAvailable == true ? 34 : 0)
      .entryField(focus: $inputIsFocused)
      .submitLabel(.done)
      .accessibilityIdentifier("shoppingEntry")
      .onSubmit(submit)
      .overlay(alignment: .trailing) {
        if dictationCenter?.isAvailable == true { fieldButton.padding(.trailing, 4) }
      }
  }

  /// Bouton dans le champ : 36 pt visibles, cible de 44 pt.
  @ViewBuilder private var fieldButton: some View {
    let empty = session.input.allSatisfy(\.isWhitespace)
    Button {
      if empty { startDictation() } else { submit() }
    } label: {
      Image(systemName: empty ? "mic" : "plus")
        .font(.body.weight(.bold))
        .foregroundStyle(theme.onAccent)
        .frame(width: 36, height: 36)
        .background(theme.accent, in: Circle())
        .frame(width: 44, height: 44)
        .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .disabled(empty && !canDictate)
    .accessibilityLabel(empty ? DictationButton.label : "Ajouter")
    .accessibilityHint(empty ? DictationButton.hint : "")
    .accessibilityIdentifier(empty ? "dictate" : "addItem")
  }

  /// Ajouter est encore possible : courses en cours, liste modifiable ici.
  private var canDictate: Bool {
    session.summary == nil && !session.expired && !session.accessLost
  }

  /// Ouvre l'écoute ; touché à nouveau pendant l'écoute, il l'arrête (§7.2). Le clavier se ferme.
  private func startDictation() {
    if let dictation {
      dictation.finishListening()
      return
    }
    // Panneau précédent encore en train de partir : son `onDismiss` libérerait les présentations sous le nouveau.
    guard !dictationIsOnScreen else { return }
    guard canDictate,
      let next = dictationCenter?.makeModel(
        analyzer: session.entryAnalyzer, knownLabels: session.knownLabels, resolving: { session.resolving($0) })
    else { return }
    inputIsFocused = false
    closeLane()
    dictationIsOnScreen = true
    dictation = next
    next.start()
  }

  /// « Ajouter N articles » : chacun prend sa place estimée ; une seule annonce à la fin (§6.2).
  private func addDictated(_ entries: [AnalyzedEntry]) {
    Task {
      let count = await session.submit(entries: entries)
      if count > 0 { AccessibilityNotification.Announcement(DictationButton.added(count)).post() }
    }
  }

  /// « Ouvrir le clavier » : le champ reprend le focus une fois le panneau fermé, pour la dictée du clavier.
  private func focusAfterDictation() {
    Task {
      try? await Task.sleep(for: .milliseconds(400))
      inputIsFocused = true
    }
  }

  private var finishButton: some View {
    Button(action: finishTapped) {
      // Jamais tronqué : si la place manque, `ViewThatFits` passe le bouton sous le champ.
      Text("Terminer").fixedSize()
    }
    .prominentButton(size: .dock)
    // Le mode courses ne s'affiche qu'une fois prêt ; garde-fou si cela change (#54).
    .disabled(!session.isPrepared)
    .accessibilityIdentifier("finish")
  }

  private func submit() {
    Task {
      await session.submit()
      inputIsFocused = true
    }
  }

  private func finishTapped() {
    if session.remainingCount > 0 {
      showsRemaining = true
    } else {
      session.finish(keepRemaining: true)
    }
  }
}

/// « 2 articles non cochés : les garder pour la prochaine fois ? » (#6)
/// Accès retiré ou passé en lecture seule pendant les courses (maquette, écran 6) : le titre prend le focus,
/// « Terminer » clôt la visite.
private struct AccessLostSheet: View {
  @Environment(\.listSurfaceTheme) private var theme

  let end: ShoppingSession.AccessEnd
  let onFinish: () -> Void
  @AccessibilityFocusState private var titleFocused: Bool

  private var title: String {
    switch end {
    case .removed: "Vous n'avez plus accès à cette liste"
    case .readOnly(let ownerName): SharingFormat.downgradedTitle(ownerName: ownerName)
    }
  }

  var body: some View {
    VStack(alignment: .leading, spacing: Space.m) {
      Text(title)
        .font(.title2.weight(.bold))
        .foregroundStyle(theme.ink)
        .accessibilityAddTraits(.isHeader)
        .accessibilityFocused($titleFocused)
      Text("Les courses s'arrêtent ici. Vos coches comptent quand même pour le trajet du magasin.")
        .foregroundStyle(theme.ink)
        .fixedSize(horizontal: false, vertical: true)
      Button(action: onFinish) {
        Text("Terminer").frame(maxWidth: .infinity)
      }
      .prominentButton()
      .accessibilityIdentifier("finishAfterAccessLost")
    }
    .padding(Space.l)
    .onAppear { titleFocused = true }
    .accessibilityIdentifier("accessLost")
  }
}

private struct RemainingItemsSheet: View {
  @Environment(\.listSurfaceTheme) private var theme

  let count: Int
  let canCancel: Bool
  /// Présentée en plein écran, en texte d'accessibilité : libellés sur plusieurs lignes et cibles en pleine largeur.
  /// La feuille à mi-hauteur garde sa mise en page d'origine, que l'audit d'iOS 18 accepte.
  let largeText: Bool
  let onKeep: () -> Void
  let onDrop: () -> Void
  let onCancel: () -> Void

  var body: some View {
    ScrollView {
      VStack(spacing: 16) {
        Text(count == 1 ? "1 article non coché" : "\(count) articles non cochés")
          .font(theme.title)
          .foregroundStyle(theme.ink)
          .wrapsLines(largeText)
        Text("Les garder pour la prochaine fois ?")
          .font(.system(.body, design: theme.fontDesign))
          .foregroundStyle(theme.ink)
          .wrapsLines(largeText)
        Button(action: onKeep) {
          Text("Les garder").wrapsLines(largeText)
        }
        .prominentButton()
        .accessibilityIdentifier("keepRemaining")
        Button(role: .destructive, action: onDrop) {
          // Rouge plus soutenu que le rouge système (≈ 3,6:1 sur blanc) : 5,4:1 en clair, 6:1 en sombre.
          Text("Les retirer de la liste")
            .foregroundStyle(Color("DestructiveText"))
            .fullWidthLabel(largeText)
            .touchTarget()
        }
        .plainButtonStyle(largeText)
        if canCancel {
          Button(action: onCancel) {
            Text("Continuer mes courses")
              .fontWeight(.semibold)
              .foregroundStyle(theme.accent)
              .fullWidthLabel(largeText)
              .touchTarget()
          }
          .plainButtonStyle(largeText)
        }
      }
      .multilineTextAlignment(.center)
      .frame(maxWidth: largeText ? .infinity : nil)
      .padding()
    }
    .scrollBounceBehavior(.basedOnSize)
    .ticketBackground()
  }
}

extension View {
  /// Texte d'accessibilité : le libellé passe à la ligne au lieu d'être rogné (audit « Text clipped » en AX5).
  @ViewBuilder fileprivate func wrapsLines(_ active: Bool) -> some View {
    if active { fixedSize(horizontal: false, vertical: true) } else { self }
  }

  /// Texte d'accessibilité : libellé sur plusieurs lignes, centré, et cible en pleine largeur.
  @ViewBuilder fileprivate func fullWidthLabel(_ active: Bool) -> some View {
    if active {
      fixedSize(horizontal: false, vertical: true)
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
    } else {
      self
    }
  }

  @ViewBuilder fileprivate func plainButtonStyle(_ active: Bool) -> some View {
    if active { buttonStyle(.plain) } else { self }
  }
}

/// Fin des courses : « 12 articles en 18 min » et la contribution.
struct ShoppingSummaryView: View {
  @Environment(\.listSurfaceTheme) private var theme

  let summary: ShoppingSummary
  let onClose: () -> Void
  @State private var appeared = false
  /// Grand chiffre du résumé : 40 pt à la taille par défaut, mis à l'échelle comme le grand titre.
  @ScaledMetric(relativeTo: .largeTitle) private var totalSize: CGFloat = 40

  var body: some View {
    // Centré quand il tient dans l'écran, ouvert en haut quand il déborde (grandes tailles de texte).
    GeometryReader { proxy in
      ScrollView {
        summaryContent
          .frame(maxWidth: .infinity, minHeight: proxy.size.height)
      }
      .scrollBounceBehavior(.basedOnSize)
    }
    .safeAreaInset(edge: .bottom) {
      Button("Retour aux listes", action: onClose)
        .prominentButton()
        .accessibilityIdentifier("closeSummary")
        .padding()
    }
    .background(theme.paper.ignoresSafeArea())
    .toolbar(.hidden, for: .navigationBar)
    .statusBarPaper()
    .sensoryFeedback(.success, trigger: appeared)
    .onAppear { appeared = true }
  }

  private var summaryContent: some View {
    VStack(spacing: 16) {
      Text(summary.checkedCount <= 1 ? "\(summary.checkedCount) article" : "\(summary.checkedCount) articles")
        .font(theme.total(size: totalSize))
        .foregroundStyle(theme.ink)
      Text("en \(summary.minutes) min").font(theme.title).foregroundStyle(theme.ink)
      DottedRule(dash: [5, 4], lineWidth: 2).frame(maxWidth: 240).padding(.vertical, Space.xs)
      if let contribution {
        Text(contribution)
          .font(.system(.body, design: theme.fontDesign))
          .multilineTextAlignment(.center)
          .foregroundStyle(theme.inkMuted)
          .accessibilityIdentifier("contribution")
      }
      if summary.storeName != nil { OSMAttribution() }
    }
    .multilineTextAlignment(.center)
    .padding()
  }

  private var contribution: String? {
    guard let store = summary.storeName else { return nil }
    switch summary.knowledge {
    case .noStore: return nil
    case .unknown: return "Vous avez tracé le premier trajet à \(store), merci."
    case .learning(let percent), .learned(let percent): return "\(store) est cartographié à \(percent) %, merci."
    }
  }
}
