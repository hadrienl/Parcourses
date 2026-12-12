import SwiftUI

/// En-tête de la feuille de recette ouverte depuis le mode courses (#181, maquette `design/181-recette-depuis-liste.html`) :
/// jour au menu et parts, carte « Pour cette recette » (part de la recette dans la ligne, puis la ligne entière), et
/// les autres recettes de la même ligne (« Aussi dans »), qui remplacent la recette affichée.
struct RecipeUseCard: View {
  @Environment(\.listSurfaceTheme) private var theme

  let date: String
  let servings: Double?
  let sheet: RecipeSheet
  let itemLabel: String
  /// Quantité actuelle de l'article dans la liste.
  let itemQuantity: String?
  let onSelect: (UUID) -> Void

  @Environment(\.dynamicTypeSize) private var typeSize
  @AccessibilityFocusState private var titleFocused: Bool

  /// « sur 6 dans la liste · le reste : Salade niçoise »
  static func lineText(itemQuantity: String?, others: [RecipeMenuEntry]) -> String? {
    let parts = [
      itemQuantity.map { "sur \($0) dans la liste" },
      others.isEmpty ? nil : "le reste : \(others.map(\.name).joined(separator: ", "))",
    ]
    let text = parts.compactMap(\.self).joined(separator: " · ")
    return text.isEmpty ? nil : text
  }

  /// « Pour cette recette : 500 g de tomates, sur 800 g dans la liste, le reste : Salade niçoise »
  static func accessibilityText(quantity: String, itemLabel: String, itemQuantity: String?, others: [RecipeMenuEntry])
    -> String
  {
    let line = lineText(itemQuantity: itemQuantity, others: others).map {
      ", " + $0.replacingOccurrences(of: " · ", with: ", ")
    }
    return "Pour cette recette : \(quantity) \(RecipeFormat.ofLabel(itemLabel))\(line ?? "")"
  }

  var body: some View {
    Section {
      // Libellé VoiceOver = texte affiché : un libellé plus long (nom de la recette, déjà titre de la barre) passe pour
      // du texte rogné à l'audit d'accessibilité.
      // Gris de l'app plutôt que `.secondary`, comme le reste du mode courses.
      Text(RecipeFormat.sheetMeta(date: date, servings: servings))
        .foregroundStyle(theme.inkMuted)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityAddTraits(.isHeader)
        .accessibilityFocused($titleFocused)
        .accessibilityIdentifier("recipeMeta")
      card
    }
    if !sheet.others.isEmpty {
      Section("Aussi dans") {
        ForEach(Array(sheet.others.enumerated()), id: \.element.entryId) { index, other in
          Button {
            onSelect(other.entryId)
          } label: {
            // Texte agrandi : la quantité passe sous le nom de la recette.
            let layout =
              typeSize.isAccessibilitySize
              ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
              : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
            layout {
              Text(other.name).foregroundStyle(theme.accent).fixedSize(horizontal: false, vertical: true)
              if !typeSize.isAccessibilitySize { Spacer(minLength: 8) }
              Text(other.quantity).foregroundStyle(theme.inkMuted).monospacedDigit()
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(.rect)
          }
          .buttonStyle(.plain)
          .accessibilityLabel("\(other.name), \(other.quantity)")
          .accessibilityHint("Affiche cette recette")
          .accessibilityIdentifier("recipeOther.\(index)")
        }
      }
    }
  }

  private var card: some View {
    VStack(alignment: .leading, spacing: 4) {
      Text("Pour cette recette")
        .font(.subheadline.weight(.semibold))
        .foregroundStyle(theme.inkMuted)
      // Texte agrandi : la quantité et l'article passent sur deux lignes.
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2))
        : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 6))
      layout {
        Text(sheet.entry.quantity).font(.title2.weight(.bold)).monospacedDigit()
        Text(RecipeFormat.ofLabel(itemLabel)).font(.body)
      }
      .fixedSize(horizontal: false, vertical: true)
      if let line = Self.lineText(itemQuantity: itemQuantity, others: sheet.others) {
        // Encre pleine : en gris (`.secondary` puis `inkMuted`), ce petit corps échouait au contraste dans la feuille à
        // mi-hauteur mise à l'échelle par le système, en clair et en sombre (audit, iOS 27.2, iPhone 11).
        Text(line).font(.footnote).foregroundStyle(theme.ink).fixedSize(horizontal: false, vertical: true)
      }
    }
    .padding(.vertical, 4)
    .frame(maxWidth: .infinity, alignment: .leading)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(
      Self.accessibilityText(
        quantity: sheet.entry.quantity, itemLabel: itemLabel, itemQuantity: itemQuantity, others: sheet.others)
    )
    .accessibilityIdentifier("recipeUse")
    .onAppear { titleFocused = true }
  }
}
