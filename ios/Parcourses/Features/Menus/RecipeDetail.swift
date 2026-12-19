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
  /// Depuis la liste (#181) : ingrédients consultés, en gras avec « ▸ ».
  var highlighted: Set<Int> = []
  /// Depuis la liste (#181) : carte « Pour cette recette », à la place de la ligne des parts.
  var header: AnyView?
  /// Plat suivant du calendrier, proposé à la fin de la recette ; `onOpen` l'ouvre à la place de celle-ci.
  var upNext: MenuEntry? = nil
  /// Bouton principal de la fin de recette : « Retour au menu » depuis l'écran Menus, « Retour à l'accueil » sinon.
  var backTitle = "Retour au menu"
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
  @State private var alertsOff = false
  @State private var enlargedIngredient: Int?

  /// Durée du bandeau « Coches effacées · Annuler ».
  static let undoDelay: Duration = .seconds(5)

  init(
    entry: MenuEntry, mode: RecipeDetailMode, store: RecipeProgressStore?, highlighted: Set<Int> = [],
    header: AnyView? = nil, upNext: MenuEntry? = nil, backTitle: String = "Retour au menu",
    onOpen: ((MenuEntry) -> Void)? = nil
  ) {
    self.entry = entry
    self.mode = mode
    self.store = store
    self.highlighted = highlighted
    self.header = header
    _detent = State(initialValue: mode == .cooking ? .large : .medium)
    self.upNext = upNext
    self.backTitle = backTitle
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
                  if ingredient.image != nil || StandardPhotos.key(for: ingredient.name) != nil {
                    Button("Agrandir la photo", systemImage: "arrow.up.left.and.arrow.down.right") {
                      enlargedIngredient = index
                    }
                  }
                }
                .accessibilityActions {
                  if ingredient.image != nil || StandardPhotos.key(for: ingredient.name) != nil {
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
          if cooking && finished { finishedCard.id(Self.finishedId) }
        }
        .modifier(KitchenListStyle(enabled: cooking))
        .accessibilityIdentifier("recipeDetail")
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
      }
      .navigationTitle(entry.recipe.name)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) {
          Button("Fermer") { dismiss() }.accessibilityIdentifier("closeRecipe")
        }
        if cooking {
          ToolbarItem(placement: .primaryAction) {
            Menu {
              Section("Coches sur ce téléphone seulement") {
                Button("Recommencer", systemImage: "arrow.counterclockwise", action: reset)
                  .disabled(progress.isEmpty)
                  .accessibilityIdentifier("recipe.reset")
              }
            } label: {
              Image(systemName: "ellipsis.circle").accessibilityLabel("Actions de la recette")
            }
            .accessibilityIdentifier("recipe.actions")
          }
        }
      }
      .safeAreaInset(edge: .bottom) {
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
    .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    .onChange(of: scenePhase) { _, _ in applyScreenAlwaysOn() }
    // Relu au retour dans l'app : après la demande du système ou un passage par les réglages.
    .task(id: scenePhase) {
      guard cooking, scenePhase == .active, let store else { return }
      alertsOff = await store.refreshAlerts()
    }
    .onChange(of: entry.currentRevision) { _, _ in
      progress = store?.progress(for: entry) ?? RecipeProgress(entryId: entry.id, revision: entry.currentRevision)
      undo = nil
    }
    .onChange(of: finished) { _, done in
      applyScreenAlwaysOn()
      if done && cooking { AccessibilityNotification.Announcement("Recette terminée").post() }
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
  private func ingredientPhoto(_ ingredient: MenuIngredient, dimmed: Bool) -> some View {
    MenuImageView(photo: ingredient.image, variant: .thumb, label: ingredient.name, decorative: true) {
      ProductPhoto(
        photoKey: StandardPhotos.key(for: ingredient.name), aisleId: StandardPhotos.aisle(for: ingredient.name),
        dimmed: dimmed)
    }
    .frame(
      width: min(ingredientPhotoSize, PhotoMetrics.thumbnailMax),
      height: min(ingredientPhotoSize, PhotoMetrics.thumbnailMax)
    )
    .opacity(dimmed && ingredient.image != nil ? 0.5 : 1)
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
        stepDuration(step)
        MenuImageView(photo: step.image, variant: .full, label: "Étape " + String(index + 1)) { EmptyView() }
        stepIngredients(step)
        if let timer = progress.stepTimers?[index] {
          RecipeStepTimerBar(timer: timer, index: index, alertsOff: alertsOff)
        }
      }
      .kitchenListRow()
    } else {
      VStack(alignment: .leading, spacing: Space.s) {
        Text("\(index + 1). \(step.text)")
        stepDuration(step)
        MenuImageView(photo: step.image, variant: .full, label: "Étape " + String(index + 1)) { EmptyView() }
        stepIngredients(step)
      }
    }
  }

  /// Durée de l'étape (`timeRequired`, #182).
  @ViewBuilder private func stepDuration(_ step: MenuStep) -> some View {
    if let minutes = RecipeDuration.minutes(step.timeRequired) {
      Label(RecipeDuration.text(minutes), systemImage: "clock")
        .font(.subheadline.weight(.semibold))
        .foregroundStyle(Kitchen.onHerbContainer)
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(Kitchen.herbContainer, in: Capsule())
        .accessibilityLabel("Durée : " + RecipeDuration.spoken(minutes))
    }
  }

  /// Ingrédients de l'étape (`ingredientRefs`, #182). Quantité pour les parts du plat, sauf si l'ingrédient sert à
  /// plusieurs étapes : aucune répartition n'est déduite.
  @ViewBuilder private func stepIngredients(_ step: MenuStep) -> some View {
    let refs = (step.ingredientRefs ?? []).filter { ingredients.indices.contains($0) }
    if !refs.isEmpty {
      VStack(alignment: .leading, spacing: 4) {
        ForEach(refs, id: \.self) { index in
          let ingredient = ingredients[index]
          let repeated = steps.filter { $0.ingredientRefs?.contains(index) == true }.count > 1
          if repeated {
            Text(ingredient.name)
          } else {
            let amount = "\((ingredient.value * (entry.servings ?? 1)).formatted()) \(ingredient.unit)"
            Text("\(ingredient.name) · \(Text(amount).bold())")
              .accessibilityLabel("\(ingredient.name) · \(amount)")
          }
        }
      }
      .font(.subheadline)
      .foregroundStyle(Kitchen.onHerbContainer)
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, 12)
      .padding(.vertical, 10)
      .background(Kitchen.herbContainer, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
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
            UpNextCard(title: MenuWeek.upNextTitle(upNext, today: HomeSummary.dayString(.now)), entry: upNext)
          }
          .buttonStyle(.plain)
          .accessibilityLabel(
            "\(MenuWeek.upNextTitle(upNext, today: HomeSummary.dayString(.now))) : \(upNext.recipe.name)"
          )
          .accessibilityHint("Ouvre cette recette")
          .accessibilityIdentifier("recipe.upNext")
        }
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

  /// Barre basse en cuisine : « Précédente » décoche la dernière étape faite, « Étape faite » coche l'étape en cours.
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
      .kitchenButton(.tonal)
      .disabled(last == nil)
      .accessibilityLabel("Étape précédente")
      .accessibilityHint(last.map { "Décoche l'étape \($0 + 1)" } ?? "")
      .accessibilityIdentifier("recipe.previousStep")
      Button {
        if let current { stepFromBar(current) }
      } label: {
        Text("Étape faite").frame(maxWidth: .infinity)
      }
      .kitchenButton(.primary)
      .accessibilityHint(current.map { "Coche l'étape \($0 + 1)" } ?? "")
      .accessibilityIdentifier("recipe.stepDone")
    }
    .padding(.horizontal, Space.m)
    .padding(.vertical, Space.xs)
    // Fond qui reçoit les touches : un appui entre les boutons ou sous eux ne coche pas une ligne cachée dessous.
    .background(Kitchen.canvas.ignoresSafeArea(edges: .bottom))
    .contentShape(.rect)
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

  private func reset() {
    let previous = store?.reset(entry) ?? progress
    progress = RecipeProgress(entryId: entry.id, revision: entry.currentRevision)
    guard !previous.isEmpty else { return }
    var previousChecks = previous
    previousChecks.stepTimers = nil
    undo = previousChecks
    AccessibilityNotification.Announcement("Coches effacées").post()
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
      // Barre de navigation opaque, couleur du fond : la liste défilée ne se mélange pas au titre ni aux boutons.
      content
        .scrollContentBackground(.hidden)
        .background(Kitchen.canvas)
        .toolbarBackground(Kitchen.canvas, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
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
