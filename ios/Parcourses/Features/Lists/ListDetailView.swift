import SwiftUI
import TipKit

/// Une ligne du ticket de l'écran Liste : le nœud d'un rayon, ou un article.
private enum ListLine: Identifiable {
  case aisle(ItemSection)
  case item(ItemRow)

  var id: String {
    switch self {
    case .aisle(let section): "aisle:\(section.id)"
    case .item(let row): row.id.uuidString
    }
  }
}

/// Écran Liste : ticket groupé par rayon sur le fil (encore à parcourir), saisie rapide dans un dock en verre en bas.
struct ListDetailView: View {
  private let theme = ListSurfaceTheme.market

  @State private var model: ListDetailModel
  @FocusState private var inputIsFocused: Bool
  @ScaledMetric(relativeTo: .largeTitle) private var totalSize: CGFloat = 52
  private let onShop: (UUID) -> Void
  /// Absents sans serveur : ni partage ni membres.
  @Environment(SharingCenter.self) private var sharing: SharingCenter?
  @Environment(AccountSession.self) private var account: AccountSession?
  /// Dictée (#166) : absente avant iOS 26 et dans les aperçus.
  @Environment(DictationCenter.self) private var dictationCenter: DictationCenter?
  /// Écoute en cours, ou relecture des articles dictés.
  @State private var dictation: DictationModel?
  /// Feuille de dictée à l'écran, jusqu'à la fin de sa fermeture : les autres présentations attendent.
  @State private var dictationIsOnScreen = false
  @Environment(\.dismiss) private var dismiss
  @State private var shareModel: ShareListModel?
  @State private var signIn: AccountLink?
  /// Lecteur : la capsule « Lecture seule… » ne s'affiche qu'une fois par ouverture.
  @State private var readOnlyNoticeShown = false
  @State private var toast: String?
  @State private var toastRevision = 0
  @AccessibilityFocusState private var badgeFocused: Bool
  /// Panneau de l'article ouvert par un appui long (#110).
  @State private var editing: ItemEditTarget?
  /// Article à ranger (#186) : pastille du dock, ou action VoiceOver de sa ligne.
  @State private var choosing: AisleTarget?
  /// Le clavier était ouvert avant la feuille des rayons : il revient après.
  @State private var refocusesInput = false
  /// Article qui vient d'être rangé : VoiceOver y revient quand la feuille est partie.
  @State private var filedItem: UUID?
  @AccessibilityFocusState private var focusedItem: UUID?
  @Environment(\.accessibilityVoiceOverEnabled) private var voiceOverEnabled
  /// Ligne sous le doigt pendant l'appui long : elle s'enfonce légèrement.
  @State private var pressedRow: UUID?
  /// Retour de l'appui long, au plus près du « tic » du menu de « Mes listes » : moteur démarré dès que le doigt se
  /// pose, choc joué au déclenchement, avant la feuille (`PressHaptic`, #115). Seule haptique de l'appui long : la
  /// coche et le balayage ont les leurs, qui ne jouent pas ici.
  @State private var editHaptic = PressHaptic()
  /// Positions des perles, lues par le trait unique du fil (#115).
  @State private var thread = ThreadTrackModel()
  /// Ligne ouverte par le glisser (« Supprimer ») : une seule à la fois.
  @State private var openLane: String?
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var dynamicTypeSize
  private let quantityTip = QuantityTip()

  init(
    model: ListDetailModel,
    onShop: @escaping (UUID) -> Void = { _ in
      // Sans navigation : aperçus et tests.
    }
  ) {
    _model = State(initialValue: model)
    self.onShop = onShop
  }

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    let lines = model.sections.flatMap { section in
      [ListLine.aisle(section)] + section.items.map(ListLine.item)
    }
    // Écran de préparation : le fil est tracé, rien n'est encore parcouru (la perle suivante est la première).
    let path = ThreadPath(ids: lines.map(\.id), next: 0)
    List {
      if !model.isMissing { titleLine.closesOpenLane(closeLane).ticketRow() }
      if let change = accessChange { accessBanner(change).ticketRow() }
      if isOffline { offlineBanner.ticketRow() }
      if model.access.isReadOnly {
        SharingBadge(kind: .readOnly)
          .padding(.top, Space.xs)
          .accessibilityFocused($badgeFocused)
          .ticketRow()
      }
      if !model.isEmpty {
        header.closesOpenLane(closeLane).ticketRow()
        lastChangeLine.ticketRow()
        if model.access.capabilities.canEditItems {
          TipView(quantityTip, arrowEdge: nil)
            .tipBackground(theme.paperEdge)
            .padding(.top, Space.xs)
            .accessibilityIdentifier("quantityTip")
            .ticketRow()
        }
      }
      ForEach(lines) { line in
        switch line {
        case .aisle(let section):
          aisleRow(section, threadId: line.id).threadLineRow()
        case .item(let row):
          itemRow(row, threadId: line.id)
        }
      }
    }
    .listStyle(.plain)
    .threadTrack(thread, path: path)
    .ticketBackground()
    .environment(\.defaultMinListRowHeight, 0)
    // Repère des tests UI (audit d'accessibilité) : la liste de l'écran Liste.
    .accessibilityIdentifier("itemList")
    .scrollDismissesKeyboard(.interactively)
    .onScrollPhaseChange { _, phase in
      if phase.isScrolling { closeLane() }
    }
    .onChange(of: openableLanes(lines)) { _, ids in
      // Ligne ouverte partie (supprimée ici ou ailleurs), ou liste passée en lecture seule : plus rien n'est ouvert.
      if let openLane, !ids.contains(openLane) { self.openLane = nil }
    }
    .overlay {
      if model.wasRemoved {
        removedState
      } else if model.isMissing {
        EmptyState(
          title: "Liste introuvable", systemImage: "questionmark.folder", description: "Cette liste a été supprimée.")
      } else if model.isLoaded && model.isEmpty {
        EmptyState(
          title: "Liste vide", systemImage: "basket",
          description: "Ajoutez un article, par exemple « 2 laits demi-écrémé ».")
      }
    }
    // Titre dans le ticket (`titleLine`), pas dans la barre : elle porte les pastilles et le chariot, un titre y serait
    // tronqué (maquette sharing-v1, décision « Titre de la liste sur iOS »).
    .navigationBarTitleDisplayMode(.inline)
    .navigationBarBackButtonHidden(model.wasRemoved)
    .toolbar {
      ToolbarItemGroup(placement: .primaryAction) {
        if !model.isMissing {
          membersButton
          if model.access.capabilities.canShop {
            Button("Faire mes courses", systemImage: "cart") { onShop(model.listId) }
              .labelStyle(.titleAndIcon)
              .disabled(model.isEmpty)
              .accessibilityIdentifier("startShopping")
          }
        }
      }
    }
    .floatingActionBar {
      if !model.isMissing {
        if model.access.capabilities.canEditItems { dock } else { readOnlyNote }
      }
    }
    .sharingToast(toast, revision: toastRevision) { toast = nil }
    .onReceive(NotificationCenter.default.publisher(for: .syncDidChangeData)) { _ in model.load() }
    .task {
      model.load()
      inputIsFocused = model.isEmpty && !model.isMissing && model.access.capabilities.canEditItems
      await model.refreshRecipes()
    }
    // À part : l'interrogation du moteur de dictée ne doit pas retarder les recettes.
    .task { await dictationCenter?.refresh() }
    // Liste passée en lecture seule ou retirée pendant l'écoute : le panneau se ferme, rien n'est ajouté.
    .onChange(of: model.access.capabilities.canEditItems && !model.isMissing && !model.wasRemoved) { _, editable in
      if !editable { dictation?.cancel() }
    }
    // Autre présentation demandée pendant l'écoute ou la relecture : la dictée se ferme d'abord.
    .onChange(of: wantsAnotherPresentation) { _, wants in
      if wants { dictation?.cancel() }
    }
    // Moteur haptique de l'appui long : arrêté hors de l'écran, redémarré au prochain toucher.
    // Pastille « Ranger… » : oubliée en quittant l'écran (courses, retour) ; une feuille ouverte ne compte pas.
    .onDisappear {
      editHaptic.stop()
      model.dismissAisleOffer()
    }
    // « Quitter la liste » : retour à Mes listes (la feuille se ferme d'elle-même).
    .onChange(of: model.didLeave) { _, left in if left { dismiss() } }
    .onChange(of: accessChange) { _, change in
      // Accès changé : annonce de la bannière, puis focus sur le badge « Lecture seule » (maquette, écran 1).
      guard let change else { return }
      model.load()
      AccessibilityNotification.Announcement(accessMessage(change)).post()
      if model.access.isReadOnly { badgeFocused = true }
    }
    // Article disparu (supprimé ailleurs, liste retirée) ou édition plus permise (passé lecteur) : le panneau se ferme,
    // plutôt que d'échouer ou de perdre la saisie en silence à l'enregistrement.
    .onChange(of: editableIds) { _, ids in
      if let editing, !ids.contains(editing.id) { self.editing = nil }
      if let choosing, !ids.contains(choosing.id) { self.choosing = nil }
    }
    .sheet(item: $editing.held(dictationIsOnScreen)) { target in
      ItemEditSheet(
        target: target, largeText: dynamicTypeSize.isAccessibilitySize,
        reanalyze: { model.resolving(model.entryAnalyzer.analyze(label: $0)) }
      ) { edit in
        model.save(edit, for: target.id)
      }
    }
    .sheet(item: $choosing.held(dictationIsOnScreen), onDismiss: aisleSheetDismissed) { target in
      AisleSheet(target: target, largeText: dynamicTypeSize.isAccessibilitySize) { file(target, in: $0) }
    }
    .sheet(item: $dictation, onDismiss: { dictationIsOnScreen = false }) { dictation in
      DictationSheet(
        model: dictation, largeText: dynamicTypeSize.isAccessibilitySize,
        onAdd: addDictated,
        onKeyboard: focusAfterDictation)
    }
    .sheet(item: $shareModel.held(dictationIsOnScreen)) { share in
      if let sharing { ShareListSheet(model: share, center: sharing) }
    }
    .sheet(item: $signIn.held(dictationIsOnScreen)) { link in
      AccountSignInView(link: link, context: .share) {
        Task {
          await account?.linkDidFinish()
          await sharing?.foreground()
          // Adresse liée : la feuille « Partager » s'ouvre ensuite.
          if sharing?.isEmailAccount == true { openShare() }
        }
      }
      .environment(\.listSurfaceTheme, .ticket)
      .tint(Palette.accent)
    }
    .alert("Erreur", isPresented: errorIsPresented.held(dictationIsOnScreen)) {
      Button("OK", role: .cancel) { model.errorMessage = nil }
    } message: {
      Text(model.errorMessage ?? "")
    }
  }

  /// Nom de la liste en titre arrondi Marché, comme le magasin du mode courses ; passe sur plusieurs
  /// lignes plutôt que d'être tronqué. Lu comme l'en-tête de l'écran, avec la casse saisie.
  private var titleLine: some View {
    Text(model.name)
      .font(theme.title)
      .tracking(theme.titleTracking)
      .textCase(nil)
      .foregroundStyle(theme.ink)
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.top, Space.xs)
      .accessibilityLabel(Text(model.name))
      .accessibilityAddTraits(.isHeader)
      .accessibilityIdentifier("listTitle")
  }

  /// Compteur du ticket : « ARTICLES 06 ».
  private var header: some View {
    let count = model.sections.reduce(0) { $0 + $1.items.count }
    return HStack(alignment: .lastTextBaseline) {
      Text("Articles")
        .font(theme.totalCaption)
        .tracking(theme.aisleTracking)
        .textCase(nil)
        .foregroundStyle(theme.inkMuted)
      Spacer(minLength: Space.s)
      Text(ShoppingView.counter(count))
        .font(theme.total(size: totalSize))
        .tracking(theme.totalTracking)
        .monospacedDigit()
        .foregroundStyle(theme.ink)
    }
    .padding(.top, Space.xs)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(count <= 1 ? "\(count) article" : "\(count) articles")
  }

  /// « Modifiée par Léa · il y a 2 min », sous le compteur ; masquée si la dernière modification est la mienne.
  @ViewBuilder private var lastChangeLine: some View {
    if let change = model.lastChange {
      TimelineView(.periodic(from: .now, by: 30)) { context in
        Text(SharingFormat.modifiedBy(change.name, at: change.date, now: context.date))
          .font(theme.meta)
          .foregroundStyle(theme.inkMuted)
          // Passe à la ligne aux grandes tailles au lieu d'être rognée.
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity, alignment: .leading)
          .accessibilityLabel(SharingFormat.modifiedByAccessibility(change.name, at: change.date, now: context.date))
      }
      .accessibilityIdentifier("lastChange")
    }
  }

  /// Nœud d'un rayon sur le fil, lu comme un en-tête.
  private func aisleRow(_ section: ItemSection, threadId: String) -> some View {
    AisleLine(
      aisleId: section.categoryId, title: section.title, identifier: "aisle-\(section.categoryId)",
      threadId: threadId)
  }

  @ViewBuilder private func itemRow(_ row: ItemRow, threadId: String) -> some View {
    if model.access.isReadOnly {
      readOnlyRow(row, threadId: threadId)
    } else {
      editableRow(row, threadId: threadId)
    }
  }

  /// `pressed` : appui en cours (#110). Seuls la case et le texte de l'article s'enfoncent (`ItemLine`) ; le fil, sa
  /// perle dans la gouttière (`ThreadRow`) et la marque d'auteur restent immobiles.
  /// `element` : élément d'accessibilité de la ligne, posé sur son texte seul (`ItemLine`).
  private func itemLine(
    _ row: ItemRow, readOnly: Bool, pressed: Bool = false,
    @ViewBuilder element: @escaping (ItemLineText) -> some View
  ) -> some View {
    // L'état se lit sans couleur : case pleine avec coche, et texte barré.
    ItemLine(
      label: row.label, quantity: row.quantity, isChecked: row.isChecked, authorMark: row.authorMark,
      readOnly: readOnly, pressed: pressed, aisleId: row.categoryId, element: element)
  }

  /// Toucher coche, glisser supprime, maintenir ouvre le panneau de l'article (#110). Pendant l'appui, la case et le
  /// texte s'enfoncent (pas le fil) ; au déclenchement, une vibration. Pas de `Button` : son action partirait aussi au
  /// relâcher de l'appui long. Le glisser maison ne décale que le couloir (#115) ; « Supprimer » reste aussi une
  /// action VoiceOver, et son bouton, qui n'existe que ligne ouverte, est hors de l'élément de la ligne.
  private func editableRow(_ row: ItemRow, threadId: String) -> some View {
    let pressed = pressedRow == row.id
    let delete = LaneAction(
      title: "Supprimer", systemImage: "trash", tint: deleteTint.fill, foreground: deleteTint.icon,
      allowsFullSwipe: false
    ) { self.delete(row) }
    return ThreadRow(id: threadId) {
      // Préparation : rien n'est parcouru, la case seule porte l'état coché.
      Bead(state: .idle)
    } lane: {
      // Appui long calé sur le menu natif de « Mes listes » (`LaneHoldRecognizer`, #115) : la ligne s'enfonce, puis la
      // feuille s'ouvre à 0,4 s du toucher, avec le retour haptique préparé au toucher.
      RowLane(
        id: threadId, openId: $openLane, action: delete, onLongPress: { edit(row) },
        onPressing: { pressing in
          if pressing {
            editHaptic.prepare()
            pressedRow = row.id
          } else if pressedRow == row.id {
            pressedRow = nil
          }
        }
      ) {
        itemLine(row, readOnly: false, pressed: pressed) { text in
          text
            .accessibilityElement(children: .combine)
            .accessibilityLabel(row.accessibilityLabel)
            .accessibilityValue(row.accessibilityState)
            .accessibilityHint(row.isChecked ? "Décoche l'article" : "Coche l'article")
            .accessibilityFocused($focusedItem, equals: row.id)
            .accessibilityAddTraits([.isButton, .isToggle])
            .accessibilityAction {
              // Double-toucher VoiceOver : il coche, et referme la ligne ouverte s'il y en a une.
              closeLane()
              model.toggle(row)
            }
            .accessibilityActions {
              if row.isChecked { Button("Décocher") { model.toggle(row) } }
              Button("Modifier la quantité") { edit(row) }
              Button("Choisir le rayon") { choosing = model.aisleTarget(for: row) }
              Button("Supprimer") { self.delete(row) }
            }
        }
      }
    }
    // Toute la ligne est touchable, gouttière comprise.
    .contentShape(Rectangle())
    .onTapGesture {
      // Une ligne ouverte se referme d'abord.
      if openLane != nil {
        closeLane()
      } else {
        model.toggle(row)
      }
    }
    .threadLineRow()
    .sensoryFeedback(.success, trigger: row.isChecked) { _, checked in checked }
  }

  /// Teinte du glisser « Supprimer », celle du `.swipeActions` natif de Mes listes : l'accent de l'app sur iOS 26 (le
  /// pictogramme prend `onAccent`, le blanc ne tient que 2,3:1 sur l'accent sombre) ; le rouge sur iOS 18.
  private var deleteTint: (fill: Color, icon: Color) {
    if #available(iOS 26, *) {
      (theme.accent, theme.onAccent)
    } else {
      (theme.deleteSwipe, .white)
    }
  }

  /// Suppression sans animation de la liste (option A′, #115) : la ligne part d'un coup, le trait reste exact.
  private func delete(_ row: ItemRow) {
    openLane = nil
    model.delete(row)
  }

  /// Lignes qui peuvent être ouvertes par le glisser : les articles, tant que la liste se modifie ici.
  private func openableLanes(_ lines: [ListLine]) -> Set<String> {
    guard !model.access.isReadOnly else { return [] }
    return Set(
      lines.compactMap { line in
        if case .item = line { return line.id }
        return nil
      })
  }

  private func closeLane() {
    guard openLane != nil else { return }
    withAnimation(LaneMotion.settle(reduced: reduceMotion)) { openLane = nil }
  }

  /// Articles que le panneau peut modifier.
  private var editableIds: Set<UUID> {
    guard model.access.capabilities.canEditItems, !model.isMissing, !model.wasRemoved else { return [] }
    return Set(model.sections.flatMap(\.items).map(\.id))
  }

  /// Ouvre le panneau de l'article ; l'astuce a servi, elle ne revient plus.
  private func edit(_ row: ItemRow) {
    guard let target = model.editTarget(for: row) else { return }
    quantityTip.invalidate(reason: .actionPerformed)
    editHaptic.play()
    editing = target
  }

  /// Lecteur : ni case ni coche ; toucher un article le rappelle une fois (maquette, écran 7).
  private func readOnlyRow(_ row: ItemRow, threadId: String) -> some View {
    ThreadRow(id: threadId) {
      Bead(state: .idle)
    } lane: {
      itemLine(row, readOnly: true) { text in
        text
          .accessibilityElement(children: .ignore)
          .accessibilityLabel(row.accessibilityLabel)
          .accessibilityValue(row.isChecked ? "dans le panier" : "")
      }
    }
    .contentShape(Rectangle())
    .onTapGesture {
      guard !readOnlyNoticeShown else { return }
      readOnlyNoticeShown = true
      show("Lecture seule\u{00A0}: cette liste ne se modifie pas ici.")
    }
    .threadLineRow()
  }

  // MARK: - Partage (#87, lot 87.4)

  /// Pastilles des autres membres (liste partagée), « Partager la liste » (propriétaire d'une liste à soi seul).
  @ViewBuilder private var membersButton: some View {
    if let sharing, sharing.isAvailable {
      if model.access.isShared {
        Button(action: shareTapped) {
          BarAvatarStack(labels: model.access.pillLabels)
            .padding(.horizontal, 10)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(model.access.membersButtonLabel)
        // Visionneuse de grand contenu (appui long), comme les boutons système de la barre.
        .accessibilityShowsLargeContentViewer {
          Label(model.access.membersButtonLabel, systemImage: "person.2")
        }
        .accessibilityIdentifier("listMembers")
      } else if model.access.capabilities.canShare {
        Button("Partager la liste", systemImage: "person.badge.plus", action: shareTapped)
          .accessibilityIdentifier("shareList")
      }
    }
  }

  private func shareTapped() {
    guard let sharing else { return }
    // Compte anonyme : lier une adresse d'abord (§1.1), puis la feuille s'ouvre.
    if !sharing.isEmailAccount, model.access.capabilities.canShare, let account {
      signIn = account.makeLink()
      return
    }
    openShare()
  }

  private func openShare() {
    guard let sharing else { return }
    shareModel = sharing.makeShareModel(listId: model.listId, listName: model.name)
  }

  private var accessChange: SharingAccessChange? {
    guard let change = sharing?.accessChanges[model.listId], change.kind != .removed else { return nil }
    return change
  }

  private func accessMessage(_ change: SharingAccessChange) -> String {
    switch change.kind {
    case .downgraded(let dropped): SharingFormat.downgraded(ownerName: change.ownerName, dropped: dropped)
    case .upgraded: SharingFormat.upgraded(ownerName: change.ownerName)
    case .removed: SharingFormat.removedTitle(change.listName)
    }
  }

  private func accessBanner(_ change: SharingAccessChange) -> some View {
    CautionCard {
      Label {
        Text(accessMessage(change)).fixedSize(horizontal: false, vertical: true)
      } icon: {
        Image(systemName: "exclamationmark.triangle").foregroundStyle(theme.caution)
      }
      HStack {
        Spacer()
        Button("Compris") { sharing?.acknowledgeChange(listId: model.listId) }
          .font(.body.weight(.semibold))
          .frame(minHeight: 44)
          .accessibilityIdentifier("acknowledgeAccess")
      }
    }
    .padding(.top, Space.xs)
    .accessibilityIdentifier("accessBanner")
  }

  private var isOffline: Bool {
    model.access.isShared && sharing?.isOnline == false
  }

  private var offlineBanner: some View {
    Label("Hors ligne. Vos modifications partiront au retour du réseau.", systemImage: "wifi.slash")
      .font(.callout)
      .foregroundStyle(theme.ink)
      .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
      .padding(.horizontal, Space.s)
      .background(theme.paperEdge, in: RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous))
      .padding(.top, Space.xs)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("Hors ligne. Vos modifications partiront au retour du réseau.")
      .accessibilityIdentifier("offlineBanner")
  }

  /// Note du bas d'un lecteur : un texte, pas un bouton désactivé.
  private var readOnlyNote: some View {
    Label(SharingFormat.askOwner(model.access.ownerName), systemImage: "lock")
      .font(.callout)
      .foregroundStyle(theme.ink)
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
      .padding(.horizontal, Space.m)
      .floatingDock()
      // Un seul élément, le texte seul : sinon l'icône et le texte portent chacun l'identifiant.
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(SharingFormat.askOwner(model.access.ownerName))
      .accessibilityIdentifier("readOnlyNote")
  }

  /// Liste retirée pendant qu'elle était ouverte (maquette, écran 1, état « retirée »).
  private var removedState: some View {
    VStack(spacing: Space.m) {
      Image(systemName: "rectangle.portrait.and.arrow.right")
        .font(.largeTitle)
        .foregroundStyle(.tint)
        .accessibilityHidden(true)
      Text(SharingFormat.removedTitle(model.name))
        .font(.title2.weight(.bold))
        .foregroundStyle(theme.ink)
        .multilineTextAlignment(.center)
        .accessibilityAddTraits(.isHeader)
      Text("Elle a été retirée de cet appareil.")
        .foregroundStyle(theme.inkMuted)
        .multilineTextAlignment(.center)
      Button {
        // Déjà annoncée ici : Mes listes ne la répète pas.
        if let removal = sharing?.removedLists.first(where: { $0.listId == model.listId }) {
          sharing?.acknowledgeRemoval(removal)
        }
        dismiss()
      } label: {
        Text("Retour à mes listes").frame(maxWidth: .infinity)
      }
      .prominentButton()
      .accessibilityIdentifier("backToLists")
    }
    .padding(Space.l)
    .frame(maxWidth: .infinity, maxHeight: .infinity)
    .background(theme.paper)
  }

  private func show(_ message: String) {
    toast = message
    toastRevision += 1
  }

  private var dock: some View {
    VStack(spacing: 8) {
      let suggestions = model.suggestions
      if let offer = model.aisleOffer { aisleOfferButton(offer) }
      if !suggestions.isEmpty {
        ScrollView(.horizontal, showsIndicators: false) {
          HStack {
            ForEach(suggestions) { suggestion in
              Button {
                donate(model.add(suggestion))
              } label: {
                Text(suggestion.label)
                  .font(.system(.body, design: theme.fontDesign).weight(.medium))
                  .foregroundStyle(theme.ink)
                  .padding(.horizontal, Space.m)
                  .touchTarget()
                  .background(theme.paper, in: Capsule())
                  .overlay { Capsule().strokeBorder(theme.outline) }
              }
              .buttonStyle(.plain)
              .accessibilityLabel("Ajouter \(suggestion.label)")
              .accessibilityIdentifier("suggestion")
            }
          }
        }
      }
      HStack {
        TextField(EntryPrompt.placeholder, text: $model.input, prompt: EntryPrompt.text(theme: theme))
          .entryField(focus: $inputIsFocused)
          .submitLabel(.done)
          .accessibilityIdentifier("quickEntry")
          .onSubmit(submit)
        // Champ vide : le micro, à la place du « + », qui ne servirait à rien (#166, §7.1). Même place, même taille.
        if showsMicrophone {
          Button(action: startDictation) {
            // La boîte du « + », micro ajusté dedans : le pictogramme du micro est plus haut et, en AX5, le dock
            // grandissait de 15 pt, puis rétrécissait dès la première lettre tapée (ligne cachée sous le dock).
            Label("Ajouter", systemImage: "plus")
              .labelStyle(.iconOnly)
              .font(.title3.weight(.bold))
              .hidden()
              .overlay {
                Image(systemName: "mic")
                  .resizable()
                  .scaledToFit()
                  .fontWeight(.bold)
              }
              .frame(minWidth: 44)
              .touchTarget()
          }
          .prominentButton(size: .dock, compact: true)
          .accessibilityLabel(DictationButton.label)
          .accessibilityHint(DictationButton.hint)
          .accessibilityIdentifier("dictate")
        } else {
          Button(action: submit) {
            Label("Ajouter", systemImage: "plus")
              .labelStyle(.iconOnly)
              .font(.title3.weight(.bold))
              .frame(minWidth: 44)
              .touchTarget()
          }
          .prominentButton(size: .dock, compact: true)
          .disabled(model.input.allSatisfy(\.isWhitespace))
          .accessibilityIdentifier("addItem")
        }
      }
    }
    .floatingDock()
    .closesOpenLane(closeLane)
  }

  /// Article non reconnu (#186), à la place des suggestions : « Ranger « attrape-mouches » ». Il est déjà dans la
  /// liste, on peut l'ignorer. Trois lignes au plus ; VoiceOver lit le nom entier.
  private func aisleOfferButton(_ offer: AisleTarget) -> some View {
    Button {
      refocusesInput = inputIsFocused
      choosing = offer
    } label: {
      HStack(spacing: 8) {
        if !dynamicTypeSize.isAccessibilitySize {
          Image(AisleStyle.iconName(offer.categoryId))
            .resizable()
            .renderingMode(.template)
            .scaledToFit()
            .frame(width: 20, height: 20)
            .foregroundStyle(theme.accent)
            .accessibilityHidden(true)
        }
        Text("Ranger « \(offer.label) »")
          .font(.system(.body, design: theme.fontDesign).weight(.medium))
          .foregroundStyle(theme.ink)
          .lineLimit(3)
          .multilineTextAlignment(.leading)
      }
      .padding(.horizontal, Space.m)
      .padding(.vertical, 8)
      .touchTarget()
      .background(theme.paper, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
      .overlay { RoundedRectangle(cornerRadius: 24, style: .continuous).strokeBorder(theme.outline) }
    }
    .buttonStyle(.plain)
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityLabel("Choisir le rayon : \(offer.label)")
    .accessibilityIdentifier("aisleOffer")
  }

  /// Rayon touché : écrit aussitôt, puis annoncé une fois la feuille partie.
  private func file(_ target: AisleTarget, in categoryId: String) {
    guard model.chooseAisle(categoryId, for: target.id) else { return }
    filedItem = target.id
  }

  private func aisleSheetDismissed() {
    if let filedItem, let row = model.sections.flatMap(\.items).first(where: { $0.id == filedItem }) {
      AccessibilityNotification.Announcement("\(row.label), rayon \(AisleOption.label(row.categoryId))").post()
      focusedItem = row.id
    }
    filedItem = nil
    if refocusesInput, !voiceOverEnabled { inputIsFocused = true }
    refocusesInput = false
  }

  private var showsMicrophone: Bool {
    dictationCenter?.isAvailable == true && model.input.allSatisfy(\.isWhitespace)
      && model.access.capabilities.canEditItems
  }

  /// Ouvre l'écoute ; touché à nouveau pendant l'écoute, il l'arrête (§7.2). Le clavier se ferme.
  private func startDictation() {
    if let dictation {
      dictation.finishListening()
      return
    }
    // Panneau précédent encore en train de partir : son `onDismiss` libérerait les présentations sous le nouveau.
    guard !dictationIsOnScreen else { return }
    guard
      let next = dictationCenter?.makeModel(
        analyzer: model.entryAnalyzer, knownLabels: model.knownLabels, resolving: { model.resolving($0) })
    else { return }
    inputIsFocused = false
    closeLane()
    dictationIsOnScreen = true
    dictation = next
    next.start()
  }

  /// « Ouvrir le clavier » : le champ reprend le focus une fois le panneau fermé, pour la dictée du clavier.
  private func focusAfterDictation() {
    Task {
      try? await Task.sleep(for: .milliseconds(400))
      inputIsFocused = true
    }
  }

  /// « Ajouter N articles » : une seule annonce à la fin (§6.2).
  private func addDictated(_ entries: [AnalyzedEntry]) {
    let outcomes = model.submit(entries: entries)
    guard !outcomes.isEmpty else { return }
    if outcomes.contains(where: { if case .added = $0 { true } else { false } }) {
      Task { await QuantityTip.itemAdded.donate() }
    }
    AccessibilityNotification.Announcement(DictationButton.added(outcomes.count)).post()
  }

  /// Le clavier reste ouvert : on enchaîne les articles.
  private func submit() {
    donate(model.submit())
    inputIsFocused = true
  }

  /// Un article ajouté rend l'astuce de l'appui long éligible (TipKit).
  private func donate(_ outcome: EntryOutcome?) {
    guard case .added = outcome else { return }
    Task { await QuantityTip.itemAdded.donate() }
  }

  private var errorIsPresented: Binding<Bool> {
    Binding(get: { model.errorMessage != nil }, set: { if !$0 { model.errorMessage = nil } })
  }

  /// Une feuille ou une alerte autre que la dictée est demandée.
  private var wantsAnotherPresentation: Bool {
    editing != nil || choosing != nil || shareModel != nil || signIn != nil || model.errorMessage != nil
  }
}
