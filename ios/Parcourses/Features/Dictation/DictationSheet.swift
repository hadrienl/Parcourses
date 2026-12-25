import SwiftUI

/// Panneau d'écoute puis de relecture (#166, maquette #262). Non modal : la liste reste utilisable derrière lui, on
/// peut défiler et cocher pendant l'écoute (§3.3). Rien n'est ajouté sans « Ajouter N articles ».
struct DictationSheet: View {
  @Environment(\.listSurfaceTheme) private var theme
  @Environment(\.dismiss) private var dismiss
  @Environment(\.openURL) private var openURL
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  let model: DictationModel
  /// Taille de texte d'accessibilité à l'ouverture : le panneau s'ouvre en grand (figé, comme `ItemEditSheet`).
  let largeText: Bool
  let onAdd: ([AnalyzedEntry]) -> Void
  /// « Ouvrir le clavier » : la dictée du clavier reste, dans le champ de saisie.
  let onKeyboard: () -> Void
  @State private var detent: PresentationDetent
  @State private var editing: ItemEditTarget?
  @AccessibilityFocusState private var actionFocused: Bool

  init(
    model: DictationModel, largeText: Bool, onAdd: @escaping ([AnalyzedEntry]) -> Void,
    onKeyboard: @escaping () -> Void
  ) {
    self.model = model
    self.largeText = largeText
    self.onAdd = onAdd
    self.onKeyboard = onKeyboard
    _detent = State(initialValue: largeText ? .large : .medium)
  }

  var body: some View {
    NavigationStack {
      content
        .ticketBackground()
        .navigationTitle(model.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .cancellationAction) {
            Button("Annuler", systemImage: "xmark") { model.cancel() }
              .accessibilityIdentifier("cancelDictation")
          }
        }
        .safeAreaInset(edge: .bottom) { footer }
    }
    .presentationDetents([.medium, .large], selection: $detent)
    // Pas de voile : la liste derrière se fait défiler et cocher pendant l'écoute.
    .presentationBackgroundInteraction(.enabled(upThrough: .medium))
    .presentationBackground(theme.paper)
    .accessibilityIdentifier("dictationSheet")
    .sheet(item: $editing) { target in
      ItemEditSheet(target: target, largeText: largeText, reanalyze: model.reanalyze) { edit in
        model.apply(edit, to: target.id)
      }
    }
    .sensoryFeedback(.start, trigger: model.phase) { _, phase in phase == .listening }
    .sensoryFeedback(.error, trigger: model.phase) { _, phase in phase == .nothingHeard }
    .onChange(of: model.phase) { _, phase in announce(phase) }
    .onChange(of: model.isClosed) { _, closed in if closed { dismiss() } }
    // Rien n'est encore ajouté : une notification de recette (#235) attend.
    .holdsSheet(when: [.starting, .preparing, .listening, .review].contains(model.phase) && !model.isClosed)
    // Glissé vers le bas : le micro est rendu, rien n'est ajouté.
    .onDisappear { model.cancel() }
  }

  @ViewBuilder private var content: some View {
    switch model.phase {
    case .starting, .listening: listening
    case .review: review
    case .preparing:
      message(
        systemImage: "arrow.down.circle", title: "Préparation de la dictée…",
        text: "Le français se télécharge, une seule fois.", progress: true)
    case .nothingHeard:
      message(
        systemImage: "mic", title: "Je n'ai rien entendu.", text: "Rapprochez le téléphone et parlez normalement.")
    case .denied:
      message(
        systemImage: "mic.slash", title: "Le micro n'est pas autorisé.",
        text: "Autorisez-le dans les réglages pour dicter vos articles. Vous pouvez toujours les écrire.")
    case .offline:
      message(
        systemImage: "wifi.slash", title: "La dictée n'est pas prête hors connexion.",
        text: "Utilisez la dictée du clavier.")
    }
  }

  // MARK: - Écoute

  private var listening: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: Space.m) {
        transcript
          .frame(maxWidth: .infinity, minHeight: 90, alignment: .topLeading)
        LevelBars(level: model.level, still: reduceMotion || model.phase != .listening)
          .frame(maxWidth: .infinity)
      }
      .padding(Space.m)
    }
  }

  /// Le texte reconnu ; la fin encore incertaine est moins marquée. Avant le premier mot, un exemple montre qu'on peut
  /// tout dire d'un coup.
  @ViewBuilder private var transcript: some View {
    if SpeechEvent.joined(model.settled, model.volatile).isEmpty {
      Text("Dites vos articles à la suite, par exemple « du lait, trois yaourts et du pain ».")
        .font(.title3)
        .foregroundStyle(theme.inkMuted)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityIdentifier("dictationHint")
    } else {
      let settled = Text(model.settled.isEmpty ? "" : model.settled + " ").foregroundStyle(theme.ink)
      let volatile = Text(model.volatile).foregroundStyle(theme.inkMuted)
      Text("\(settled)\(volatile)")
        .font(.title2.weight(.medium))
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityLabel(SpeechEvent.joined(model.settled, model.volatile))
        .accessibilityIdentifier("dictationTranscript")
    }
  }

  // MARK: - Relecture

  private var review: some View {
    List {
      Text("« \(model.heard) »")
        .font(.subheadline)
        .foregroundStyle(theme.inkMuted)
        .fixedSize(horizontal: false, vertical: true)
        .listRowBackground(theme.paper)
        .listRowSeparator(.hidden)
        .accessibilityLabel("Entendu : \(model.heard)")
        .accessibilityIdentifier("dictationHeard")
      ForEach(model.entries) { entry in
        ReviewRow(entry: entry, compact: largeText) {
          editing = ItemEditTarget(
            id: entry.id, label: entry.entry.label, quantity: entry.entry.quantity, categoryId: entry.entry.categoryId,
            chosenCategoryId: entry.entry.chosenCategoryId)
        } remove: {
          model.remove(entry.id)
        }
        .listRowBackground(theme.paper)
        .listRowSeparator(.hidden)
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
          Button("Retirer", role: .destructive) { model.remove(entry.id) }
        }
      }
    }
    .listStyle(.plain)
    .scrollContentBackground(.hidden)
    .accessibilityIdentifier("dictationEntries")
  }

  // MARK: - Messages

  private func message(systemImage: String, title: String, text: String, progress: Bool = false) -> some View {
    ScrollView {
      VStack(alignment: .leading, spacing: Space.xs) {
        Image(systemName: systemImage)
          .font(.system(size: 36))
          .foregroundStyle(theme.accent)
          .padding(.bottom, Space.xs)
          .accessibilityHidden(true)
        Text(title)
          .font(.title2.weight(.bold))
          .foregroundStyle(theme.ink)
          .fixedSize(horizontal: false, vertical: true)
          .accessibilityAddTraits(.isHeader)
          .accessibilityIdentifier("dictationMessage")
        Text(text)
          .foregroundStyle(theme.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
        if progress {
          ProgressView()
            .padding(.top, Space.s)
            .accessibilityLabel("Téléchargement en cours")
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(Space.m)
    }
  }

  // MARK: - Action

  @ViewBuilder private var footer: some View {
    if let action = primaryAction {
      Button(action: action.perform) {
        Text(action.title)
          .frame(maxWidth: .infinity)
          .fixedSize(horizontal: false, vertical: true)
          .multilineTextAlignment(.center)
      }
      .prominentButton()
      .accessibilityIdentifier(action.identifier)
      .accessibilityFocused($actionFocused)
      .padding(.horizontal, Space.m)
      .padding(.vertical, Space.xs)
      .background(theme.paper)
    }
  }

  private struct Action {
    let title: String
    let identifier: String
    let perform: () -> Void
  }

  private var primaryAction: Action? {
    switch model.phase {
    case .starting, .listening:
      Action(title: "Terminé", identifier: "dictationDone") { model.finishListening() }
    case .review:
      Action(title: model.addTitle, identifier: "dictationAdd") {
        let entries = model.confirm()
        if !entries.isEmpty { onAdd(entries) }
      }
    case .nothingHeard:
      Action(title: "Réessayer", identifier: "dictationRetry") { model.start() }
    case .denied:
      Action(title: "Ouvrir les réglages", identifier: "dictationSettings") {
        if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
      }
    case .offline:
      Action(title: "Ouvrir le clavier", identifier: "dictationKeyboard") {
        model.cancel()
        onKeyboard()
      }
    case .preparing:
      nil
    }
  }

  /// VoiceOver : « À l'écoute », puis le focus sur « Terminé » ; « 3 articles proposés » à la relecture.
  private func announce(_ phase: DictationModel.Phase) {
    switch phase {
    case .listening:
      AccessibilityNotification.Announcement("À l'écoute").post()
      actionFocused = true
    case .review:
      AccessibilityNotification.Announcement(model.title).post()
    default:
      break
    }
  }
}

/// Ligne de la relecture : icône du rayon, libellé, points de conduite et quantité, croix « Retirer ». Toucher la ligne
/// ouvre le panneau « Article » existant.
private struct ReviewRow: View {
  @Environment(\.listSurfaceTheme) private var theme
  @Environment(\.dynamicTypeSize) private var typeSize

  let entry: DictatedEntry
  /// Très grand texte : sans l'icône du rayon.
  let compact: Bool
  let edit: () -> Void
  let remove: () -> Void

  var body: some View {
    HStack(alignment: .center, spacing: Space.s) {
      Button(action: edit) {
        HStack(alignment: .firstTextBaseline, spacing: Space.s) {
          if !compact, !typeSize.isAccessibilitySize {
            AisleNode(aisleId: entry.entry.categoryId)
              .alignmentGuide(.firstTextBaseline) { $0[VerticalAlignment.center] + 6 }
          }
          ItemLineText(label: entry.entry.label, quantity: entry.entry.quantity, isChecked: false, isNext: false)
        }
        .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
        .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel(entry.accessibilityLabel)
      .accessibilityHint("Corrige l'article")
      .accessibilityActions {
        Button("Modifier", action: edit)
        Button("Retirer", action: remove)
      }
      .accessibilityIdentifier("dictatedEntry")
      Button(action: remove) {
        Image(systemName: "xmark")
          .font(.body.weight(.semibold))
          .foregroundStyle(theme.inkMuted)
          .frame(width: 44, height: 44)
          .contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .accessibilityLabel("Retirer \(entry.entry.label)")
      .accessibilityIdentifier("removeDictatedEntry")
    }
  }
}

/// Niveau sonore : des barres qui suivent la voix. Avec Réduire les animations, une barre fixe.
private struct LevelBars: View {
  @Environment(\.listSurfaceTheme) private var theme

  let level: Double
  let still: Bool
  private static let shape: [CGFloat] = [
    8, 14, 22, 12, 30, 40, 26, 16, 34, 44, 30, 18, 38, 28, 14, 22, 36, 24, 12, 18, 10,
  ]

  var body: some View {
    HStack(spacing: 4) {
      ForEach(Self.shape.indices, id: \.self) { index in
        Capsule()
          .fill(theme.accent)
          .frame(width: 4, height: height(Self.shape[index]))
      }
    }
    .frame(height: 44)
    .animation(still ? nil : .easeOut(duration: 0.12), value: level)
    .accessibilityHidden(true)
  }

  private func height(_ peak: CGFloat) -> CGFloat {
    still ? 4 : max(4, peak * CGFloat(min(max(level, 0.08), 1)))
  }
}
