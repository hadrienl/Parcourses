import SwiftUI
import UIKit

/// Usage de la vue de recette : en cuisine, depuis l'écran Menus (cases à cocher, #184) ; en magasin, depuis la liste
/// (#181), en lecture seule, sans case ni maintien de l'écran.
enum RecipeDetailMode: Sendable {
  case cooking
  case shopping
}

/// Recette d'un repas du calendrier. En mode `cooking`, direction « Marché » (#202, lot 3) : en-tête photo, durées et
/// parts, une case par ingrédient et par étape, étape en cours mise en avant, barre « Précédente » / « Étape faite »,
/// fin de recette qui récompense, « Recommencer » avec « Annuler », écran maintenu allumé (#184). En mode `shopping`,
/// la liste système d'avant, sans case.
struct RecipeDetail: View {
  let entry: MenuEntry
  let mode: RecipeDetailMode
  /// `nil` : coches gardées en mémoire le temps de la feuille seulement.
  let store: RecipeProgressStore?
  /// Recette lue sur une photo (#423), pas encore enregistrée : « Valider » et « Refuser » à la place de « Fermer ».
  var importPreview: RecipeImportPreview?
  /// Depuis la liste (#181) : ingrédients consultés, en gras avec « ▸ ».
  var highlighted: Set<Int> = []
  /// Depuis la liste (#181) : carte « Pour cette recette », à la place de la ligne des parts.
  var header: AnyView?
  /// Plat suivant du calendrier, proposé à la fin de la recette ; `onOpen` l'ouvre à la place de celle-ci.
  var upNext: MenuEntry? = nil
  /// Bouton principal de la fin de recette : « Retour au menu » depuis l'écran Menus, « Retour à l'accueil » sinon.
  var backTitle = "Retour au menu"
  /// Cœur de la recette (#235), en cuisine seulement ; `nil` : pas de favori possible (sans compte e-mail).
  var favorite: RecipeFavoriteControl? = nil
  /// Étape visée par l'alerte d'un minuteur (#243), effacée une fois montrée.
  @Binding var stepTarget: RecipeStepTarget?
  /// Mise en veille à la fermeture : rendue, sauf si l'écran du dessous (les courses, #235) garde l'écran allumé.
  var keepsScreenOnAfter: () -> Bool = { false }
  var onOpen: ((MenuEntry) -> Void)? = nil

  @Environment(\.dismiss) private var dismiss
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  @ScaledMetric(relativeTo: .body) private var ingredientPhotoSize = PhotoMetrics.thumbnail
  @State private var progress: RecipeProgress
  /// État d'avant « Recommencer », tant que le bandeau « Annuler » est affiché.
  @State private var undo: RecipeProgress?
  @State private var detent = PresentationDetent.large
  /// Notifications refusées : dit sous chaque minuteur en cours (#229).
  @State private var alerts = RecipeAlertState.alarm
  @State private var enlargedIngredient: Int?
  /// Réglage de la sonnerie, ouvert depuis un minuteur en cours (#308).
  @State private var showsAlarmSettings = false
  /// VoiceOver va à l'étape d'une notification.
  @AccessibilityFocusState private var focusedStep: Int?
  /// Favori en cours d'ajout ou de retrait (#235).
  @State private var favoriteBusy = false
  @State private var favoriteFailed = false
  @State private var favoriteOutcome = RecipeFavoriteOutcome.done
  /// Copie ouverte depuis « Favoris » : son retrait la supprime, après confirmation.
  @State private var confirmsCopyRemoval = false

  /// Durée du bandeau « Coches effacées · Annuler ».
  static let undoDelay: Duration = .seconds(5)

  init(
    entry: MenuEntry, mode: RecipeDetailMode, store: RecipeProgressStore?, highlighted: Set<Int> = [],
    header: AnyView? = nil, upNext: MenuEntry? = nil, backTitle: String = "Retour au menu",
    favorite: RecipeFavoriteControl? = nil, stepTarget: Binding<RecipeStepTarget?> = .constant(nil),
    importPreview: RecipeImportPreview? = nil, onOpen: ((MenuEntry) -> Void)? = nil,
    keepsScreenOnAfter: @escaping () -> Bool = { false }
  ) {
    self.entry = entry
    self.mode = mode
    self.store = store
    self.highlighted = highlighted
    self.importPreview = importPreview
    self.header = header
    _detent = State(initialValue: mode == .cooking || importPreview != nil ? .large : .medium)
    self.upNext = upNext
    self.backTitle = backTitle
    self.favorite = favorite
    _stepTarget = stepTarget
    self.keepsScreenOnAfter = keepsScreenOnAfter
    self.onOpen = onOpen
    _progress = State(
      initialValue: store?.progress(for: entry) ?? RecipeProgress(entryId: entry.id, revision: entry.currentRevision))
  }

  private var ingredients: [MenuIngredient] { entry.recipe.recipeIngredient }
  private var steps: [MenuStep] { entry.recipe.recipeInstructions }
  private var cooking: Bool { mode == .cooking }
  private var current: Int? { progress.currentStepIndex(stepCount: steps.count) }
  private var finished: Bool { progress.isFinished(stepCount: steps.count) }

  /// Écran allumé : en cuisine, dès l'ouverture, tant que la recette est au premier plan et pas terminée (#184, Q5).
  static func keepsScreenOn(mode: RecipeDetailMode, isActive: Bool, isFinished: Bool) -> Bool {
    mode == .cooking && isActive && !isFinished
  }

  var body: some View {
    NavigationStack {
      ScrollViewReader { proxy in
        List {
          if let preview = importPreview, let photo = preview.photo {
            Button(action: preview.changePhoto) {
              Image(uiImage: photo).resizable().scaledToFit()
            }.buttonStyle(.plain).accessibilityLabel("Recadrer la photo").disabled(preview.saving)
          } else if !cooking, entry.calendarId == MenuFavorite.noCalendar, let photo = RecipePhotoStore.image(entry.id)
          {
            Image(uiImage: photo).resizable().scaledToFit().accessibilityLabel(entry.recipe.name)
          }
          // Photo du plat en tête de la fiche consultée (#182) ; en cuisine, `RecipeHeader` la porte.
          if !cooking, let photo = entry.recipe.image {
            MenuImageView(photo: photo, variant: .full, label: entry.recipe.name) { EmptyView() }
              .listRowInsets(EdgeInsets(top: Space.xs, leading: 0, bottom: Space.xs, trailing: 0))
              .listRowBackground(Color.clear)
          }
          if let header {
            header
          } else {
            Section {
              if cooking {
                RecipeHeader(entry: entry)
                  .listRowInsets(EdgeInsets(top: Space.xs, leading: 0, bottom: Space.xs, trailing: 0))
                  .listRowBackground(Color.clear)
              } else {
                Text(
                  entry.servings.map { "\($0.formatted()) parts" } ?? "Quantités pour une personne · parts à préciser")
              }
            }
          }
          if header != nil || !cooking {
            ForEach(entry.recipe.times.chips, id: \.systemImage) { time in
              Label(time.text, systemImage: time.systemImage)
                .accessibilityLabel(time.spoken)
            }
          }
          Section {
            ForEach(Array(ingredients.enumerated()), id: \.offset) { index, ingredient in
              ingredientRow(index, ingredient)
                .contextMenu {
                  if ingredient.image != nil {
                    Button("Agrandir la photo", systemImage: "arrow.up.left.and.arrow.down.right") {
                      enlargedIngredient = index
                    }
                  }
                }
                .accessibilityActions {
                  if ingredient.image != nil {
                    Button("Agrandir la photo") { enlargedIngredient = index }
                  }
                }
            }
          } header: {
            sectionHeader(
              "Ingrédients", count: "\(progress.checkedIngredients.count) sur \(ingredients.count)",
              label: "Ingrédients, \(progress.checkedIngredients.count) sur \(ingredients.count) cochés",
              done: progress.checkedIngredients.count, total: ingredients.count)
          }
          Section {
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
              stepRow(index, step).id(Self.stepId(index))
            }
          } header: {
            sectionHeader(
              cooking ? "Étapes" : "Préparation", count: "\(progress.checkedSteps.count) sur \(steps.count)",
              label: "Étapes, \(progress.checkedSteps.count) sur \(steps.count) faites",
              done: progress.checkedSteps.count, total: steps.count)
          }
          if cooking && finished {
            finishedCard.id(Self.finishedId)
          } else if cooking {
            resetSection
          }
        }
        // En cuisine seulement : les autres fiches n'ont pas de filet de couleur, et garderaient leur défilement.
        .id(cooking ? MonthlyTheme.shared.look.palette : .base)
        .modifier(KitchenListStyle(enabled: cooking))
        .accessibilityIdentifier("recipeDetail")
        // Refaite avec les couleurs du nouveau mois (#285), la liste repart du haut : l'étape en cours revient en vue.
        .onChange(of: MonthlyTheme.shared.look.palette) { _, _ in
          guard cooking, !progress.isEmpty else { return }
          guard let target = current.map(Self.stepId) ?? (finished ? Self.finishedId : nil) else { return }
          Task {
            // La liste neuve se pose d'abord : avant, le défilement serait perdu.
            try? await Task.sleep(for: .milliseconds(400))
            proxy.scrollTo(target, anchor: .center)
          }
        }
        .onChange(of: current) { old, new in
          // Après une coche, la nouvelle étape en cours (ou la carte de fin) remonte en vue ; saut direct en
          // mouvement réduit.
          guard cooking, old != new else { return }
          let target = new.map(Self.stepId) ?? (finished ? Self.finishedId : nil)
          guard let target else { return }
          if reduceMotion {
            proxy.scrollTo(target)
          } else {
            withAnimation(.easeInOut) { proxy.scrollTo(target) }
          }
        }
        .task(id: stepTarget) { await showStepTarget(proxy) }
      }
      .navigationTitle(entry.recipe.name)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) {
          if let preview = importPreview {
            Button("Refuser", action: preview.refuse).disabled(preview.saving)
          } else {
            Button("Fermer") { dismiss() }.accessibilityIdentifier("closeRecipe")
          }
        }
        // Texte agrandi (#329) : le titre du système finissait par « … » entre « Fermer » et le cœur. Réduit au
        // besoin, ou sur deux lignes, il tient.
        if typeSize > .large {
          ToolbarItem(placement: .principal) {
            Text(entry.recipe.name)
              .font(.headline)
              .lineLimit(2)
              .minimumScaleFactor(0.7)
              .multilineTextAlignment(.center)
              .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
              .accessibilityAddTraits(.isHeader)
              .accessibilityIdentifier("recipeBarTitle")
          }
        }
        if let preview = importPreview {
          ToolbarItem(placement: .confirmationAction) {
            Button("Valider", action: preview.validate).disabled(preview.saving)
          }
        }
        // Le cœur seul à droite (#235, maquette 182) : avec un second bouton, le nom du plat était rogné. « Recommencer »
        // a quitté le menu « … » pour la fin des étapes.
        if cooking, let favorite {
          ToolbarItem(placement: .primaryAction) {
            RecipeFavoriteButton(isFavorite: favorite.isFavorite, busy: favoriteBusy) { requestFavoriteToggle() }
          }
        }
      }
      .floatingActionBar {
        VStack(spacing: 0) {
          if undo != nil { undoBanner }
          if cooking, !finished, !steps.isEmpty { stepBar }
        }
      }
      .task(id: undo) {
        guard undo != nil else { return }
        try? await Task.sleep(for: Self.undoDelay)
        if !Task.isCancelled { undo = nil }
      }
      .sheet(isPresented: $showsAlarmSettings) {
        NavigationStack {
          RecipeAlarmSettingsView()
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("OK") { showsAlarmSettings = false } } }
        }
        // La feuille cache celui de la recette.
        .modifier(RingingTimersBanner())
      }
      .confirmationDialog("Retirer des favoris ?", isPresented: $confirmsCopyRemoval, titleVisibility: .visible) {
        Button("Retirer des favoris", role: .destructive) { toggleFavorite() }
        Button("Annuler", role: .cancel) {}
      } message: {
        Text("La recette enregistrée dans vos favoris sera supprimée.")
      }
      .alert(favoriteOutcome.alertTitle, isPresented: $favoriteFailed) {
        Button("OK", role: .cancel) {}
      } message: {
        Text(favoriteOutcome.alertMessage)
      }
    }
    .sheet(
      isPresented: Binding(
        get: { enlargedIngredient != nil },
        set: { if !$0 { enlargedIngredient = nil } }
      )
    ) {
      if let index = enlargedIngredient, ingredients.indices.contains(index) {
        IngredientPhotoViewer(ingredient: ingredients[index])
      }
    }
    .modifier(KitchenTint(enabled: cooking))
    // En magasin (#181) : mi-hauteur, le ticket reste visible au-dessus ; grand d'emblée en texte agrandi.
    .presentationDetents(cooking ? [.large] : [.medium, .large], selection: $detent)
    .onAppear {
      if !cooking && typeSize.isAccessibilitySize { detent = .large }
      applyScreenAlwaysOn()
    }
    .onDisappear { UIApplication.shared.isIdleTimerDisabled = keepsScreenOnAfter() }
    .onChange(of: scenePhase) { _, _ in applyScreenAlwaysOn() }
    // Relu au retour dans l'app : après la demande du système ou un passage par les réglages.
    .task(id: scenePhase) {
      guard cooking, scenePhase == .active, let store else { return }
      alerts = await store.refreshAlerts()
    }
    // Minuteur arrêté depuis son décompte, hors de l'app (#308).
    .onReceive(NotificationCenter.default.publisher(for: RecipeAlarmActions.timersChanged)) { _ in
      if let store { progress = store.progress(for: entry) }
    }
    .onChange(of: entry.currentRevision) { _, _ in
      progress = store?.progress(for: entry) ?? RecipeProgress(entryId: entry.id, revision: entry.currentRevision)
      undo = nil
    }
    .onChange(of: finished) { _, done in
      applyScreenAlwaysOn()
      if done && cooking { AccessibilityNotification.Announcement("Recette terminée").post() }
      updateFavoriteReminder(finished: done)
    }
  }

  // MARK: - En-tête

  @ViewBuilder
  private func sectionHeader(
    _ title: String, count: String, label: String, done: Int = 0, total: Int = 0
  ) -> some View {
    if cooking {
      // Texte agrandi : le compte passe sous le titre, pour ne pas couper le titre ou le compte.
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
        : AnyLayout(HStackLayout(alignment: .center, spacing: Space.xs))
      layout {
        Text(title)
          .font(Kitchen.Font.sectionTitle)
          .foregroundStyle(Kitchen.ink)
        if !typeSize.isAccessibilitySize { Spacer() }
        HStack(spacing: 6) {
          ProgressRing(done: done, total: total)
          Text(count)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Kitchen.inkMuted)
        }
      }
      .textCase(nil)
      .padding(.top, Space.xs)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(label)
      .accessibilityAddTraits(.isHeader)
    } else {
      Text(title)
    }
  }

  // MARK: - Lignes

  @ViewBuilder
  private func ingredientRow(_ index: Int, _ ingredient: MenuIngredient) -> some View {
    let quantity = "\((ingredient.value * (entry.servings ?? 1)).formatted()) \(ingredient.unit)"
    if cooking {
      let checked = progress.checkedIngredients.contains(index)
      // Texte agrandi : la quantité passe sous le nom.
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
        : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
      Button {
        progress =
          store?.toggleIngredient(index, in: entry)
          ?? toggledLocally { $0.toggleIngredient(index) }
      } label: {
        checkRow {
          // Texte agrandi : la vignette reste à côté de la case, au-dessus du nom, qui garde toute la largeur.
          HStack(spacing: 12) {
            KitchenCheck(checked: checked)
            ingredientPhoto(ingredient, dimmed: checked)
          }
          layout {
            Text(ingredient.name)
              .strikethrough(checked)
              .foregroundStyle(checked ? Kitchen.inkMuted : Kitchen.ink)
            if !typeSize.isAccessibilitySize { Spacer(minLength: 8) }
            Text(quantity)
              .font(.body.weight(.semibold))
              .foregroundStyle(checked ? Kitchen.inkMuted : Kitchen.ink)
              .monospacedDigit()
          }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(.rect)
      }
      .buttonStyle(.plain)
      .kitchenListRow()
      .accessibilityLabel("\(ingredient.name), \(quantity)")
      .accessibilityValue(checked ? "coché" : "non coché")
      .accessibilityAddTraits(.isToggle)
      .accessibilityIdentifier("recipe.ingredient.\(index)")
    } else if highlighted.contains(index) {
      LabeledContent {
        Text(quantity).fontWeight(.bold)
      } label: {
        Text("▸ \(ingredient.name)").fontWeight(.bold)
      }
      .accessibilityElement(children: .ignore)
      .accessibilityLabel("\(ingredient.name), \(quantity), ingrédient consulté")
      .accessibilityIdentifier("recipe.highlighted.\(index)")
    } else {
      LabeledContent {
        Text(quantity)
      } label: {
        // Texte agrandi : la vignette passe au-dessus du nom, qui garde toute la largeur.
        let layout =
          typeSize.isAccessibilitySize
          ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
        layout {
          ingredientPhoto(ingredient, dimmed: false)
          Text(ingredient.name)
        }
      }
    }
  }

  /// Vignette décorative d'un ingrédient (#182) : photo standard de son nom, sinon icône de son rayon.
  @ViewBuilder private func ingredientPhoto(_ ingredient: MenuIngredient, dimmed: Bool) -> some View {
    let standard = ProductPhoto(
      photoKey: StandardPhotos.key(for: ingredient.name), aisleId: StandardPhotos.aisle(for: ingredient.name),
      dimmed: dimmed)
    if let photo = ingredient.image {
      // Photo du contrat v2 (#182) ; la photo standard sert de repli.
      MenuImageView(photo: photo, variant: .thumb, label: ingredient.name, decorative: true) { standard }
        .frame(
          width: min(ingredientPhotoSize, PhotoMetrics.thumbnailMax),
          height: min(ingredientPhotoSize, PhotoMetrics.thumbnailMax)
        )
        .opacity(dimmed ? 0.5 : 1)
    } else {
      standard
    }
  }

  /// Case puis texte d'une ligne à cocher. Texte agrandi : la case passe au-dessus, le texte prend toute la largeur.
  /// À côté de la case (68 pt en AX5), « Tomates concassées » n'avait que 254 pt et « concassées » se coupait en plein
  /// mot (audit AX5 « Text clipped », iOS 18, écran de 414 pt, run 48489660057).
  private var checkRow: AnyLayout {
    typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
      : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
  }

  @ViewBuilder
  private func stepRow(_ index: Int, _ step: MenuStep) -> some View {
    if cooking {
      let checked = progress.checkedSteps.contains(index)
      let isCurrent = current == index
      VStack(alignment: .leading, spacing: 8) {
        Button {
          toggleStep(index)
        } label: {
          checkRow {
            StepNumber(number: index + 1, state: checked ? .done : isCurrent ? .current : .upcoming)
            // Étapes faites en texte secondaire, pas barrées : on relit parfois l'étape d'avant. L'étape en cours, sur
            // `accentContainer`, prend `onAccentContainer` (l'accent n'y fait que 4,4:1).
            VStack(alignment: .leading, spacing: 4) {
              if isCurrent {
                Text("En cours")
                  .font(Kitchen.Font.kicker)
                  .textCase(.uppercase)
                  .tracking(0.3)
                  .foregroundStyle(Kitchen.onAccentContainer)
              }
              Text(step.text)
                .font(isCurrent ? .body.weight(.medium) : .body)
                .foregroundStyle(checked ? Kitchen.inkMuted : isCurrent ? Kitchen.onAccentContainer : Kitchen.ink)
                .fixedSize(horizontal: false, vertical: true)
            }
          }
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .padding(.vertical, isCurrent ? 8 : 0)
          .background { if isCurrent { currentBackground } }
          .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(
          "Étape \(index + 1) sur \(steps.count)\(isCurrent ? ", en cours" : ""). \(step.text)"
        )
        .accessibilityValue(checked ? "cochée" : "non cochée")
        .accessibilityAddTraits(.isToggle)
        .accessibilityIdentifier("recipe.step.\(index)")
        .accessibilityFocused($focusedStep, equals: index)
        stepPhoto(index, step)
        if let timer = progress.stepTimers?[index] {
          RecipeStepTimerBar(timer: timer, index: index, alerts: alerts) { showsAlarmSettings = true }
        }
      }
      .kitchenListRow()
    } else {
      if step.image != nil {
        VStack(alignment: .leading, spacing: Space.s) {
          Text("\(index + 1). \(step.text)")
          stepPhoto(index, step)
        }
      } else {
        Text("\(index + 1). \(step.text)")
      }
    }
  }

  /// Photo de l'étape (#182), seulement quand le contrat en donne une.
  @ViewBuilder private func stepPhoto(_ index: Int, _ step: MenuStep) -> some View {
    if let photo = step.image {
      MenuImageView(photo: photo, variant: .full, label: "Étape " + String(index + 1)) { EmptyView() }
    }
  }

  /// Surlignage de l'étape en cours : carte à part, en retrait des bords de la carte des étapes, à coins continus
  /// (maquette #185 : `.step.cur`, rayon 16, marge 8 × −6). Dessiné derrière le contenu et non en `listRowBackground` :
  /// celui-ci remplit la cellule bord à bord, et ses coins carrés dépassaient des coins arrondis de la carte sur la
  /// première et la dernière étape (retour sur iPhone, thème sombre, build 754fe7d).
  private static let currentRadius: CGFloat = 16

  private var currentBackground: some View {
    RoundedRectangle(cornerRadius: Self.currentRadius, style: .continuous)
      .fill(Kitchen.accentContainer)
      .overlay(
        RoundedRectangle(cornerRadius: Self.currentRadius, style: .continuous)
          .strokeBorder(Kitchen.accent, lineWidth: 1.5)
      )
      .padding(.horizontal, -10)
      .accessibilityHidden(true)
  }

  /// Recommencer en cours de recette (#235, il était seul dans le menu « … ») ; terminée, la carte de fin a son
  /// propre bouton. Toujours présente en cuisine, désactivée sans coche : insérée à la première coche, la section était
  /// signalée « texte rogné » par l'audit.
  private var resetSection: some View {
    Section {
      Button(action: reset) {
        Text("Recommencer").frame(maxWidth: .infinity)
      }
      .kitchenButton(.tonal)
      .disabled(progress.isEmpty)
      .accessibilityHint("Efface les coches de cette recette sur ce téléphone")
      .accessibilityIdentifier("recipe.reset")
    } footer: {
      Text("Coches sur ce téléphone seulement.").fixedSize(horizontal: false, vertical: true)
        .accessibilityIdentifier("recipe.resetNote")
    }
    .kitchenListRow(background: .clear)
    .listRowSeparator(.hidden)
  }

  /// Fin de recette : bilan, plat suivant, « Retour au menu » (ou « Retour à l'accueil »), « Recommencer ».
  private var finishedCard: some View {
    Section {
      RecipeDoneView(
        ingredients: (progress.checkedIngredients.count, ingredients.count), steps: steps.count,
        minutes: entry.recipe.times.activeMinutes
      )
      .accessibilityElement(children: .contain)
      .accessibilityIdentifier("recipe.finished")
      .kitchenListRow(background: .clear)
      .listRowSeparator(.hidden)
      VStack(spacing: Space.xs) {
        if let upNext, let onOpen {
          Button {
            onOpen(upNext)
          } label: {
            UpNextCard(
              title: MenuWeek.upNextTitle(upNext, today: HomeSummary.dayString(CurrentDay.shared.date)), entry: upNext)
          }
          .buttonStyle(.plain)
          .accessibilityLabel(
            "\(MenuWeek.upNextTitle(upNext, today: HomeSummary.dayString(CurrentDay.shared.date))) : \(upNext.recipe.name)"
          )
          .accessibilityHint("Ouvre cette recette")
          .accessibilityIdentifier("recipe.upNext")
        }
        if let favorite { finishedFavorite(favorite) }
        Button {
          dismiss()
        } label: {
          Text(backTitle).frame(maxWidth: .infinity)
        }
        .kitchenButton(.primary)
        .accessibilityIdentifier("recipe.backToMenu")
        Button(action: reset) {
          Text("Recommencer").frame(maxWidth: .infinity)
        }
        .kitchenButton(.tonal)
        .accessibilityIdentifier("recipe.finished.reset")
      }
      .kitchenListRow(background: .clear)
      .listRowSeparator(.hidden)
    }
  }

  /// Fin de recette (#235) : « C'était bon ? » ajoute aux favoris ; une fois ajoutée, un simple état, pour qu'aucun
  /// appui ne retire la recette par mégarde (le cœur de la barre reste l'action).
  @ViewBuilder
  private func finishedFavorite(_ favorite: RecipeFavoriteControl) -> some View {
    if favorite.isFavorite {
      Label("Dans vos favoris", systemImage: "heart.fill")
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("recipe.finished.favorite")
    } else {
      Button(action: requestFavoriteToggle) {
        Label("C’était bon ? Ajouter aux favoris", systemImage: "heart")
          .fixedSize(horizontal: false, vertical: true)
          .frame(maxWidth: .infinity)
      }
      .kitchenButton(.tonal)
      .disabled(favoriteBusy)
      .accessibilityHint("Ajoute la recette aux favoris")
      .accessibilityIdentifier("recipe.finished.favorite")
    }
  }

  /// Barre basse en cuisine : « Précédente » décoche la dernière étape faite, « Étape faite » coche l'étape en cours.
  /// L'étape en cours, en orange, passe sous « Étape faite » : sans voile, le libellé tombait à 3,9:1 en sombre.
  private static let stepButtonVeil = 0.35

  private var stepBar: some View {
    let last = progress.checkedSteps.max()
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(spacing: Space.xs)) : AnyLayout(HStackLayout(spacing: Space.xs))
    return layout {
      Button {
        if let last { stepFromBar(last) }
      } label: {
        Text("Précédente").frame(maxWidth: .infinity)
      }
      .floatingActionButton(.tonal, veil: Self.stepButtonVeil)
      .disabled(last == nil)
      .accessibilityLabel("Étape précédente")
      .accessibilityHint(last.map { "Décoche l'étape \($0 + 1)" } ?? "")
      .accessibilityIdentifier("recipe.previousStep")
      Button {
        if let current { stepFromBar(current) }
      } label: {
        Text("Étape faite").frame(maxWidth: .infinity)
      }
      .floatingActionButton(veil: Self.stepButtonVeil)
      .accessibilityHint(current.map { "Coche l'étape \($0 + 1)" } ?? "")
      .accessibilityIdentifier("recipe.stepDone")
    }
    .padding(.horizontal, Space.m)
    .padding(.vertical, Space.xs)
    // La liste se voit sous les boutons (#318), mais ce fond transparent reçoit les touches : un appui entre les boutons
    // ou sous eux ne coche pas la ligne qui passe dessous.
    .background {
      Color.clear
        .contentShape(.rect)
        .onTapGesture {}
        .ignoresSafeArea(edges: .bottom)
        .accessibilityHidden(true)
    }
  }

  private var undoBanner: some View {
    HStack {
      Text("Coches effacées")
      Spacer()
      Button("Annuler") {
        if let undo {
          store?.restore(undo)
          progress = undo
        }
        undo = nil
      }
      .bold()
      .accessibilityIdentifier("recipe.undo")
    }
    .padding()
    .frame(minHeight: 44)
    .background(Kitchen.card, in: .rect(cornerRadius: 14))
    .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Kitchen.divider, lineWidth: 1))
    .padding(.horizontal)
    .padding(.bottom, 8)
  }

  // MARK: - Actions

  /// Alerte d'un minuteur touchée (#243) : son étape vient en vue, que la recette s'ouvre ou soit déjà ouverte ailleurs.
  private func showStepTarget(_ proxy: ScrollViewProxy) async {
    guard cooking, let target = stepTarget, target.recipeId == entry.id else { return }
    // Même recette fermée pendant l'attente : l'étape n'est pas gardée pour la prochaine ouverture.
    defer { if stepTarget == target { stepTarget = nil } }
    // Une photo agrandie cacherait l'étape.
    enlargedIngredient = nil
    if let step = target.step(in: entry) {
      // La feuille qui s'ouvre pose d'abord sa liste : avant, le défilement serait perdu.
      try? await Task.sleep(for: .milliseconds(400))
      guard !Task.isCancelled else { return }
      if reduceMotion {
        proxy.scrollTo(Self.stepId(step), anchor: .top)
      } else {
        withAnimation(.easeInOut) { proxy.scrollTo(Self.stepId(step), anchor: .top) }
      }
      focusedStep = step
    }
  }

  private func reset() {
    let previous = store?.reset(entry) ?? progress
    progress = RecipeProgress(entryId: entry.id, revision: entry.currentRevision)
    guard !previous.isEmpty else { return }
    var previousChecks = previous
    previousChecks.stepTimers = nil
    undo = previousChecks
    AccessibilityNotification.Announcement("Coches effacées").post()
  }

  /// Retirer la copie ouverte depuis « Favoris » la supprime : confirmation d'abord.
  private func requestFavoriteToggle() {
    guard let favorite, !favoriteBusy else { return }
    if favorite.isCopy && favorite.isFavorite {
      confirmsCopyRemoval = true
    } else {
      toggleFavorite()
    }
  }

  /// Rappel après la recette (#235) : programmé quand la dernière étape est cochée, retiré si la préparation reprend.
  private func updateFavoriteReminder(finished: Bool) {
    guard cooking, store != nil else { return }
    if finished {
      guard let favorite, !favorite.isFavorite, let accountId = favorite.accountId else { return }
      let entry = entry
      Task { await RecipeFavoriteReminders.schedule(entry: entry, accountId: accountId) }
    } else {
      RecipeFavoriteReminders.cancel(entryId: entry.id)
    }
  }

  private func toggleFavorite() {
    guard let favorite, !favoriteBusy else { return }
    favoriteBusy = true
    Task {
      let outcome = await favorite.toggle()
      favoriteBusy = false
      guard outcome != .done else { return }
      favoriteOutcome = outcome
      favoriteFailed = true
    }
  }

  private func toggleStep(_ index: Int) {
    progress = store?.toggleStep(index, in: entry) ?? toggledLocally { $0.toggleStep(index) }
  }

  /// Après « Étape faite » ou « Précédente » : VoiceOver annonce l'étape en cours (le focus reste sur le bouton), ou
  /// la fin de la recette.
  private func stepFromBar(_ index: Int) {
    toggleStep(index)
    let announcement =
      finished
      ? "Recette terminée. Bon appétit !"
      : current.map { "Étape \($0 + 1) sur \(steps.count) en cours. \(steps[$0].text)" }
    if let announcement { AccessibilityNotification.Announcement(announcement).post() }
  }

  private func toggledLocally(_ change: (inout RecipeProgress) -> Void) -> RecipeProgress {
    var copy = progress
    change(&copy)
    return copy
  }

  private func applyScreenAlwaysOn() {
    UIApplication.shared.isIdleTimerDisabled = Self.keepsScreenOn(
      mode: mode, isActive: scenePhase == .active, isFinished: finished)
  }

  private static func stepId(_ index: Int) -> String { "step-\(index)" }
  private static let finishedId = "finished"
}

/// Teinte « Marché » en cuisine seulement : en mode courses (#181), la teinte héritée reste celle d'avant.
private struct KitchenTint: ViewModifier {
  let enabled: Bool

  func body(content: Content) -> some View {
    if enabled { content.tint(Kitchen.accent) } else { content }
  }
}

/// Liste de la recette en cuisine : fond `canvas`, cartes `card`, filets `divider`.
private struct KitchenListStyle: ViewModifier {
  let enabled: Bool

  func body(content: Content) -> some View {
    if enabled {
      let list =
        content
        .scrollContentBackground(.hidden)
        .background(Kitchen.canvas)
      if #available(iOS 26, *) {
        // Boutons en verre du système : la liste défile dessous (#318), et l'effet de bord garde le titre lisible.
        list
      } else {
        // iOS 18 : barre opaque, couleur du fond ; la liste défilée ne se mélange pas au titre ni aux boutons.
        list
          .toolbarBackground(Kitchen.canvas, for: .navigationBar)
          .toolbarBackground(.visible, for: .navigationBar)
      }
    } else {
      content
    }
  }
}

extension View {
  /// Ligne de la recette en cuisine, sur `card` (ou transparente) avec des filets `divider`.
  fileprivate func kitchenListRow(background: Color = Kitchen.card) -> some View {
    listRowBackground(background)
      .listRowSeparatorTint(Kitchen.divider)
  }
}
