import Domain
import SwiftUI

/// Rayon proposé au choix (#186) : ceux de `shared/categories/`, dans leur ordre, « Autres » à la fin. Sans « Bio »,
/// qui dépend du magasin (#28).
struct AisleOption: Identifiable, Equatable {
  let id: String
  let label: String

  static let all: [AisleOption] = ((try? CategoryResources.categories()) ?? [])
    .filter { $0.id != organicCategoryId }
    .map { AisleOption(id: $0.id, label: $0.labelFr) }

  /// Nom affiché d'un rayon ; un rayon inconnu de cette version se lit « Autres », comme il s'affiche dans la liste.
  static func label(_ categoryId: String) -> String {
    let known = all.first { $0.id == categoryId } ?? all.first { $0.id == CategoryClassifier.otherCategoryId }
    return known?.label ?? "Autres"
  }
}

/// Article à ranger, choisi depuis la pastille « Ranger « X » » ou l'action VoiceOver de sa ligne.
struct AisleTarget: Identifiable, Equatable {
  let id: UUID
  let label: String
  let categoryId: String
}

/// Liste des rayons (#186) : toucher un rayon le choisit, sans autre validation.
struct AislePicker: View {
  @Environment(\.listSurfaceTheme) private var theme
  @Environment(\.dynamicTypeSize) private var typeSize

  let label: String
  let selected: String
  let onPick: (String) -> Void

  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 0) {
        Text("Pour « \(label) ». Parcourses s'en souviendra la prochaine fois.")
          .font(.callout)
          .foregroundStyle(theme.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
          .padding(.bottom, Space.s)
          .accessibilityIdentifier("aisleNote")
        ForEach(AisleOption.all) { option in
          row(option)
        }
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      .padding(Space.m)
    }
    .ticketBackground()
    .navigationTitle("Choisir un rayon")
    .navigationBarTitleDisplayMode(.inline)
  }

  private func row(_ option: AisleOption) -> some View {
    let isSelected = option.id == selected
    return Button {
      onPick(option.id)
    } label: {
      HStack(spacing: Space.s) {
        if !typeSize.isAccessibilitySize {
          AisleNode(aisleId: option.id).accessibilityHidden(true)
        }
        Text(option.label)
          .font(.system(.body, design: theme.fontDesign).weight(isSelected ? .semibold : .regular))
          .foregroundStyle(theme.ink)
          .fixedSize(horizontal: false, vertical: true)
          .multilineTextAlignment(.leading)
        Spacer(minLength: Space.s)
        if isSelected {
          Image(systemName: "checkmark")
            .font(.body.weight(.semibold))
            .foregroundStyle(theme.accent)
            .accessibilityHidden(true)
        }
      }
      .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
      .contentShape(Rectangle())
    }
    .buttonStyle(.plain)
    .accessibilityLabel(option.label)
    .accessibilityAddTraits(isSelected ? .isSelected : [])
    .accessibilityIdentifier("aisleOption-\(option.id)")
  }
}

/// Feuille « Choisir un rayon », ouverte depuis l'écran Liste : toucher un rayon l'applique et ferme la feuille.
struct AisleSheet: View {
  @Environment(\.listSurfaceTheme) private var theme
  @Environment(\.dismiss) private var dismiss

  let target: AisleTarget
  let onPick: (String) -> Void
  /// Mi-hauteur, sauf aux tailles de texte d'accessibilité : la feuille s'ouvre alors en grand.
  @State private var detent: PresentationDetent

  init(target: AisleTarget, largeText: Bool = false, onPick: @escaping (String) -> Void) {
    self.target = target
    self.onPick = onPick
    _detent = State(initialValue: largeText ? .large : .medium)
  }

  var body: some View {
    NavigationStack {
      AislePicker(label: target.label, selected: target.categoryId) { categoryId in
        onPick(categoryId)
        dismiss()
      }
      .toolbar {
        ToolbarItem(placement: .cancellationAction) {
          Button("Annuler", systemImage: "xmark") { dismiss() }
            .accessibilityIdentifier("cancelAisle")
        }
      }
    }
    .presentationDetents([.medium, .large], selection: $detent)
    // Fond opaque, comme le panneau de l'article.
    .presentationBackground(theme.paper)
    .accessibilityIdentifier("aisleSheet")
  }
}
