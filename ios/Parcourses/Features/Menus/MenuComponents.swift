import SwiftUI
import UIKit

// Composants « Marché » des menus (#202, lot 3) : vignette d'un plat, cartes de plat, soirée libre. Noms repris de
// `kitchen.components`, communs à iOS et Android.

/// Photo standard d'un produit (#182) à une taille quelconque, décodée hors du fil principal (`StandardPhotoLoader`).
/// Décorative. En sombre, tamisée comme `ProductPhoto` (luminosité −0,1).
struct StandardPhotoImage: View {
  let key: String
  let side: CGFloat
  @Environment(\.displayScale) private var displayScale
  @Environment(\.colorScheme) private var colorScheme
  @State private var loaded: (key: String, image: UIImage)?

  var body: some View {
    let pixels = Int((side * displayScale).rounded(.up))
    Group {
      if let image = current(pixels) {
        Image(uiImage: image)
          .resizable()
          .interpolation(.high)
          .scaledToFit()
          .brightness(colorScheme == .dark ? -0.1 : 0)
      } else {
        // Le temps du décodage : place réservée, rien ne saute.
        Color.clear
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
    .task(id: "\(key)@\(pixels)") {
      guard let image = await StandardPhotoLoader.shared.image(key: key, pixels: pixels) else { return }
      loaded = (key, image)
    }
  }

  private func current(_ pixels: Int) -> UIImage? {
    if let loaded, loaded.key == key { return loaded.image }
    return StandardPhotoLoader.shared.cachedImage(key: key, pixels: pixels)
  }
}

/// Vignette d'un plat (`DishThumbnail`). Il n'existe pas encore de photo de plat : la vignette est composée des
/// ingrédients principaux qui ont une photo (au plus trois, `kitchen.photo.dishComposite`), avec une marque
/// « ingrédients » dès 44 pt ; une seule photo est montrée seule ; sans photo, l'illustration `noPhoto` (cloche) sur
/// `band`. Fond `photoBackdrop` : les photos s'y fondent en clair, et il est déjà tamisé en sombre.
struct DishThumbnail: View {
  enum Shape {
    case rounded
    /// Pastille ronde de la bande de la semaine : sans marque.
    case circle
  }

  let recipe: MenuRecipe
  let size: CGFloat
  var shape: Shape = .rounded
  /// Annonce « Ingrédients principaux : … » au lecteur d'écran ; sinon décorative (la carte porte le nom du plat).
  var announces = false

  /// Positions et tailles relatives au côté, de la photo de devant à celle du fond.
  private static let layouts: [Int: [(x: CGFloat, y: CGFloat, size: CGFloat)]] = [
    1: [(0.1, 0.1, 0.8)],
    2: [(-0.06, 0.04, 0.72), (0.46, 0.44, 0.62)],
    3: [(-0.08, 0.16, 0.7), (0.5, -0.06, 0.56), (0.46, 0.52, 0.56)],
  ]

  var body: some View {
    let photos = DishPhotos.photos(for: recipe)
    let places = Self.layouts[photos.count] ?? []
    ZStack(alignment: .topLeading) {
      Rectangle().fill(photos.isEmpty ? Kitchen.band : Kitchen.photoBackdrop)
      if photos.isEmpty {
        Image("kitchen.noPhoto")
          .resizable()
          .scaledToFit()
          .frame(width: size * 0.7, height: size * 0.7)
          .frame(width: size, height: size)
      } else {
        // Du fond vers l'avant : la première photo de la recette est dessinée en dernier, devant les autres.
        ForEach(Array(zip(photos, places).enumerated().reversed()), id: \.offset) { _, pair in
          StandardPhotoImage(key: pair.0.key, side: size * pair.1.size)
            .offset(x: size * pair.1.x, y: size * pair.1.y)
        }
        if photos.count > 1, shape == .rounded, size >= Kitchen.Metrics.markMinSize { mark }
      }
    }
    .frame(width: size, height: size)
    .clipShape(clip)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(DishPhotos.spoken(photos) ?? "Pas de photo")
    .accessibilityAddTraits(.isImage)
    .accessibilityHidden(!announces)
  }

  private var clip: AnyShape {
    switch shape {
    case .rounded:
      AnyShape(
        RoundedRectangle(cornerRadius: min(Kitchen.Radius.photo, size * 0.25), style: .continuous))
    case .circle: AnyShape(Circle())
    }
  }

  /// Trois ronds dans le coin bas gauche : la vignette est une composition d'ingrédients, pas une photo du plat.
  private var mark: some View {
    let side = Kitchen.Metrics.mark
    return Circle()
      .fill(Kitchen.card)
      .frame(width: side, height: side)
      .overlay {
        ZStack {
          Circle().frame(width: 5, height: 5).offset(x: -2.5, y: -1.5)
          Circle().frame(width: 5, height: 5).offset(x: 2.5, y: -1.5)
          Circle().frame(width: 5, height: 5).offset(x: 0, y: 2.5)
        }
        .foregroundStyle(Kitchen.inkMuted)
      }
      .padding(4)
      .frame(width: size, height: size, alignment: .bottomLeading)
  }
}

extension KitchenChip.Kind {
  /// Pastilles d'un plat, dans l'ordre d'affichage : prêt, modifié depuis les courses, cuisiné.
  static func of(_ entry: MenuEntry, cooked: Bool) -> [KitchenChip.Kind] {
    var kinds: [KitchenChip.Kind] = []
    if entry.ready { kinds.append(.ready) }
    if entry.shoppingOutdated { kinds.append(.outdated) }
    if cooked { kinds.append(.cooked) }
    return kinds
  }
}

/// Pastilles d'un plat, l'une sous l'autre : elles ne tiennent pas toujours côte à côte.
struct DishChips: View {
  let kinds: [KitchenChip.Kind]

  var body: some View {
    if !kinds.isEmpty {
      VStack(alignment: .leading, spacing: 4) {
        ForEach(kinds, id: \.self) { KitchenChip(kind: $0) }
      }
    }
  }
}

/// Libellé d'un plat pour le lecteur d'écran : « Curry, 35 minutes, 4 parts, prêt à cuisiner, cuisiné ».
enum DishSpeech {
  static func label(_ entry: MenuEntry, cooked: Bool, detailed: Bool = false) -> String {
    ([entry.recipe.name, DishMeta.spoken(entry, detailed: detailed)]
      + KitchenChip.Kind.of(entry, cooked: cooked).map { $0.title.lowercased(with: HomeSummary.locale) })
      .joined(separator: ", ")
  }
}

/// Carte d'un plat de l'écran Menus (`DishCard`) : vignette, nom, durée et parts, pastilles. Texte agrandi : la
/// vignette passe au-dessus du nom, qui garde toute la largeur.
struct DishCard: View {
  let entry: MenuEntry
  let cooked: Bool
  @ScaledMetric(relativeTo: .body) private var thumbnail = Kitchen.Metrics.dishCard
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
      : AnyLayout(HStackLayout(alignment: .center, spacing: Space.s))
    layout {
      DishThumbnail(recipe: entry.recipe, size: min(thumbnail, Kitchen.Metrics.dishCardMax))
      VStack(alignment: .leading, spacing: 4) {
        Text(entry.recipe.name)
          .font(Kitchen.Font.dishName)
          .foregroundStyle(Kitchen.ink)
        Text(DishMeta.compact(entry))
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
        DishChips(kinds: KitchenChip.Kind.of(entry, cooked: cooked))
          .padding(.top, 2)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(Space.s)
    .frame(maxWidth: .infinity, minHeight: TicketMetrics.touchMin, alignment: .leading)
    .background(Kitchen.card, in: RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
    .contentShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(DishSpeech.label(entry, cooked: cooked))
  }
}

/// Jour sans plat (`FreeEvening`) : « Soirée libre », carte en pointillé avec l'illustration de la lune.
struct FreeEveningCard: View {
  var detail = "Rien de prévu ce soir-là."
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    HStack(alignment: .center, spacing: Space.s) {
      if !typeSize.isAccessibilitySize {
        Image("kitchen.freeEvening")
          .resizable()
          .scaledToFit()
          .frame(width: Kitchen.Metrics.freeEvening)
          .accessibilityHidden(true)
      }
      VStack(alignment: .leading, spacing: 2) {
        Text("Soirée libre")
          .font(Kitchen.Font.dishName)
          .foregroundStyle(Kitchen.ink)
        Text(detail)
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
    }
    .padding(Space.s)
    .frame(maxWidth: .infinity, minHeight: TicketMetrics.rowMin, alignment: .leading)
    .overlay(
      RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous)
        .strokeBorder(Kitchen.outline, style: StrokeStyle(lineWidth: 1.5, dash: [5, 4]))
    )
    .accessibilityElement(children: .combine)
  }
}

/// Surtitre en capitales à l'accent (« CE SOIR »).
struct KitchenKicker: View {
  let text: String

  var body: some View {
    Text(text)
      .font(Kitchen.Font.kicker)
      .textCase(.uppercase)
      .tracking(0.3)
      .foregroundStyle(Kitchen.accent)
  }
}
