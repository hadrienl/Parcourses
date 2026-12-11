import SwiftUI
import UIKit

/// Usage de la vue de recette : en cuisine, depuis l'écran Menus (cases à cocher, #184) ; en magasin, depuis la liste
/// (#181), en lecture seule, sans case ni maintien de l'écran.
enum RecipeDetailMode: Sendable {
  case cooking
  case shopping
}

/// Recette d'un repas du calendrier. En mode `cooking` : une case par ingrédient et par étape, étape en cours mise en
/// avant, carte de fin, « Recommencer » avec « Annuler », écran maintenu allumé (maquette `design/184-recette-cases.html`).
struct RecipeDetail: View {
  let entry: MenuEntry
  let mode: RecipeDetailMode
  /// `nil` : coches gardées en mémoire le temps de la feuille seulement.
  let store: RecipeProgressStore?
  /// Depuis la liste (#181) : ingrédients consultés, en gras avec « ▸ ».
  var highlighted: Set<Int> = []
  /// Depuis la liste (#181) : carte « Pour cette recette », à la place de la ligne des parts.
  var header: AnyView?

  @Environment(\.dismiss) private var dismiss
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  @State private var progress: RecipeProgress
  /// État d'avant « Recommencer », tant que le bandeau « Annuler » est affiché.
  @State private var undo: RecipeProgress?
  @State private var detent = PresentationDetent.large

  /// Durée du bandeau « Coches effacées · Annuler ».
  static let undoDelay: Duration = .seconds(5)

  init(
    entry: MenuEntry, mode: RecipeDetailMode, store: RecipeProgressStore?, highlighted: Set<Int> = [],
    header: AnyView? = nil
  ) {
    self.entry = entry
    self.mode = mode
    self.store = store
    self.highlighted = highlighted
    self.header = header
    _detent = State(initialValue: mode == .cooking ? .large : .medium)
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
          if let header {
            header
          } else {
            Section {
              Text(entry.servings.map { "\($0.formatted()) parts" } ?? "Quantités pour une personne · parts à préciser")
              if cooking { summary }
            }
          }
          Section {
            ForEach(Array(ingredients.enumerated()), id: \.offset) { index, ingredient in
              ingredientRow(index, ingredient)
            }
          } header: {
            sectionHeader(
              "Ingrédients", count: "\(progress.checkedIngredients.count) sur \(ingredients.count) sortis",
              label: "Ingrédients, \(progress.checkedIngredients.count) sur \(ingredients.count) cochés")
          }
          Section {
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
              stepRow(index, step).id(Self.stepId(index))
            }
          } header: {
            sectionHeader(
              cooking ? "Étapes" : "Préparation", count: "\(progress.checkedSteps.count) sur \(steps.count) faites",
              label: "Étapes, \(progress.checkedSteps.count) sur \(steps.count) faites")
          }
          if cooking && finished { finishedCard.id(Self.finishedId) }
        }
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
      .safeAreaInset(edge: .bottom) { if undo != nil { undoBanner } }
      .task(id: undo) {
        guard undo != nil else { return }
        try? await Task.sleep(for: Self.undoDelay)
        if !Task.isCancelled { undo = nil }
      }
    }
    // En magasin (#181) : mi-hauteur, le ticket reste visible au-dessus ; grand d'emblée en texte agrandi.
    .presentationDetents(cooking ? [.large] : [.medium, .large], selection: $detent)
    .onAppear {
      if !cooking && typeSize.isAccessibilitySize { detent = .large }
      applyScreenAlwaysOn()
    }
    .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    .onChange(of: scenePhase) { _, _ in applyScreenAlwaysOn() }
    .onChange(of: finished) { _, done in
      applyScreenAlwaysOn()
      if done && cooking { AccessibilityNotification.Announcement("Recette terminée").post() }
    }
  }

  // MARK: - En-tête

  /// « Ingrédients 3/6 · barre · Étapes 2/6 ».
  private var summary: some View {
    // Texte agrandi : les deux compteurs et la barre passent en colonne. En ligne, chaque compteur n'avait plus que
    // 85 à 113 pt de large et se coupait au milieu des mots (« Étapes 1/3 » sur trois lignes ; audit AX5 « Text
    // clipped », iOS 18, écran de 414 pt, run 48475188295).
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: 6)) : AnyLayout(HStackLayout(spacing: 10))
    return layout {
      Text("Ingrédients \(progress.checkedIngredients.count)/\(ingredients.count)")
      ProgressView(value: Double(progress.checkedSteps.count), total: Double(max(steps.count, 1)))
        .accessibilityHidden(true)
      Text("Étapes \(progress.checkedSteps.count)/\(steps.count)")
    }
    .font(.footnote)
    .foregroundStyle(.secondary)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(
      "Ingrédients, \(progress.checkedIngredients.count) sur \(ingredients.count) cochés. Étapes, \(progress.checkedSteps.count) sur \(steps.count) faites"
    )
  }

  @ViewBuilder
  private func sectionHeader(_ title: String, count: String, label: String) -> some View {
    if cooking {
      // Texte agrandi : le compte passe sous le titre, pour ne pas couper « INGRÉDIENTS » ou le compte.
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
        : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
      layout {
        Text(title)
        if !typeSize.isAccessibilitySize { Spacer() }
        Text(count).textCase(nil)
      }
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
            CheckMark(checked: checked)
            ingredientPhoto(ingredient, dimmed: checked)
          }
          layout {
            Text(ingredient.name)
              .strikethrough(checked)
              .foregroundStyle(checked ? .secondary : .primary)
            if !typeSize.isAccessibilitySize { Spacer(minLength: 8) }
            Text(quantity).foregroundStyle(.secondary).monospacedDigit()
          }
        }
        .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
        .contentShape(.rect)
      }
      .buttonStyle(.plain)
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
    ProductPhoto(
      photoKey: StandardPhotos.key(for: ingredient.name), aisleId: StandardPhotos.aisle(for: ingredient.name),
      dimmed: dimmed)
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
      Button {
        progress = store?.toggleStep(index, in: entry) ?? toggledLocally { $0.toggleStep(index) }
      } label: {
        checkRow {
          CheckMark(checked: checked)
          // Étapes faites atténuées en gris secondaire, pas barrées : on relit parfois l'étape d'avant. Pas d'opacité à
          // 50 % comme dans la maquette : le gris secondaire à demi-opacité échoue à l'audit de contraste.
          VStack(alignment: .leading, spacing: 4) {
            // Texte agrandi : le repère « En cours » passe sous « Étape n », sans couper les mots ni écraser la pastille
            // (constaté en AX5 sur iOS 18, écran de 414 pt).
            let header =
              typeSize.isAccessibilitySize
              ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
            header {
              Text("Étape \(index + 1)").font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
              if isCurrent {
                Text("En cours")
                  .font(.caption.weight(.bold))
                  .fixedSize()
                  .padding(.horizontal, 8).padding(.vertical, 2)
                  .foregroundStyle(Color.accentColor)
                  .overlay(Capsule().stroke(Color.accentColor, lineWidth: 1))
              }
            }
            Text(step.text)
              .font(isCurrent ? .body.weight(.medium) : .callout)
              .foregroundStyle(checked ? .secondary : .primary)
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
    } else {
      Text("\(index + 1). \(step.text)")
    }
  }

  /// Surlignage de l'étape en cours : carte à part, en retrait des bords de la carte des étapes, à coins continus
  /// (maquette #185 : `.step.cur`, rayon 16, marge 8 × −6). Dessiné derrière le contenu et non en `listRowBackground` :
  /// celui-ci remplit la cellule bord à bord, et ses coins carrés dépassaient des coins arrondis de la carte sur la
  /// première et la dernière étape (retour sur iPhone, thème sombre, build 754fe7d).
  private static let currentRadius: CGFloat = 16

  private var currentBackground: some View {
    RoundedRectangle(cornerRadius: Self.currentRadius, style: .continuous)
      .fill(Color.accentColor.opacity(0.10))
      .overlay(
        RoundedRectangle(cornerRadius: Self.currentRadius, style: .continuous)
          .strokeBorder(Color.accentColor, lineWidth: 1.5)
      )
      .padding(.horizontal, -10)
      .accessibilityHidden(true)
  }

  private var finishedCard: some View {
    Section {
      VStack(alignment: .leading, spacing: 6) {
        Label("Recette terminée", systemImage: "checkmark.seal.fill")
          .font(.headline)
          .foregroundStyle(.green)
        Text("Bon appétit !")
        Text("Les coches restent jusqu’à ce que vous recommenciez.")
          .font(.footnote)
          .foregroundStyle(.secondary)
      }
      .accessibilityElement(children: .combine)
      .accessibilityIdentifier("recipe.finished")
      Button("Recommencer", systemImage: "arrow.counterclockwise", action: reset)
        .accessibilityIdentifier("recipe.finished.reset")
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
    .background(.regularMaterial, in: .rect(cornerRadius: 14))
    .padding(.horizontal)
    .padding(.bottom, 8)
  }

  // MARK: - Actions

  private func reset() {
    let previous = store?.reset(entry) ?? progress
    progress = RecipeProgress(entryId: entry.id, revision: entry.currentRevision)
    guard !previous.isEmpty else { return }
    undo = previous
    AccessibilityNotification.Announcement("Coches effacées").post()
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

/// Case ronde, comme dans Rappels.
private struct CheckMark: View {
  let checked: Bool
  @ScaledMetric(relativeTo: .body) private var size = 24

  var body: some View {
    Image(systemName: checked ? "checkmark.circle.fill" : "circle")
      .resizable()
      .frame(width: size, height: size)
      .foregroundStyle(checked ? Color.accentColor : Color.secondary)
      .accessibilityHidden(true)
  }
}
