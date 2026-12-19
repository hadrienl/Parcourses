import SwiftUI
import UIKit

/// Photo privée d'une recette (#182). Vignette (`thumb`) : remplit le cadre du parent, repli affiché pendant le
/// téléchargement. Grande photo (`full`) : pleine largeur au ratio de la photo (borné de 4:3 à 16:9), emplacement
/// réservé pendant le téléchargement. Échec, hors connexion ou accès perdu : le repli existant.
struct MenuImageView<Fallback: View>: View {
  let photo: MenuImage?
  let variant: MenuImageCache.Variant
  var label: String
  var decorative = false
  @ViewBuilder var fallback: () -> Fallback
  @State private var loaded: UIImage?
  @State private var loadedKey: String?
  @State private var failedKey: String?
  @State private var enlarged = false
  @Environment(\.colorScheme) private var colorScheme

  private var key: String {
    MenuImageCache.shared.generation.uuidString + (photo?.identifier ?? "") + variant.rawValue
  }

  /// Ratio largeur sur hauteur de la grande photo, borné pour garder la fiche lisible.
  private var ratio: CGFloat {
    guard let photo, photo.width > 0, photo.height > 0 else { return 3 / 2 }
    return min(max(CGFloat(photo.width) / CGFloat(photo.height), 4 / 3), 16 / 9)
  }

  var body: some View {
    // Conteneur jamais vide : `.task` part même quand le repli est `EmptyView` (ligne de `List`).
    ZStack {
      if let loaded, loadedKey == key, let photo {
        if decorative {
          picture(loaded).accessibilityHidden(true)
        } else {
          Button {
            enlarged = true
          } label: {
            picture(loaded)
              .overlay(alignment: .bottomTrailing) {
                Image(systemName: "arrow.up.left.and.arrow.down.right")
                  .font(.footnote.weight(.bold))
                  .foregroundStyle(.white)
                  .frame(width: 32, height: 32)
                  .background(.black.opacity(0.6), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                  .padding(10)
                  .accessibilityHidden(true)
              }
          }
          .buttonStyle(.plain)
          .accessibilityLabel("Photo : " + (photo.caption ?? label))
          .accessibilityHint("Agrandir")
          .sheet(isPresented: $enlarged) {
            MenuImageEnlargement(photo: photo, label: label, initial: loaded)
          }
        }
      } else if photo != nil, variant == .full, failedKey != key {
        // Téléchargement en cours : place réservée, sans saut de mise en page à l'arrivée de la photo.
        RoundedRectangle(cornerRadius: Kitchen.Radius.photo, style: .continuous)
          .fill(Kitchen.band)
          .aspectRatio(ratio, contentMode: .fit)
          .frame(maxWidth: .infinity)
          .accessibilityHidden(true)
      } else {
        fallback()
      }
    }
    .task(id: key) {
      let requested = key
      guard let photo else { return }
      let result = await MenuImageCache.shared.image(photo, variant: variant)
      guard !Task.isCancelled, requested == key else { return }
      loaded = result
      loadedKey = result == nil ? nil : requested
      failedKey = result == nil ? requested : nil
    }
  }

  @ViewBuilder private func picture(_ image: UIImage) -> some View {
    let fill = Color.clear.overlay {
      Image(uiImage: image)
        .resizable()
        .scaledToFill()
        .brightness(colorScheme == .dark ? -0.08 : 0)
    }
    if variant == .full {
      fill
        .aspectRatio(ratio, contentMode: .fit)
        .frame(maxWidth: .infinity)
        .clipShape(RoundedRectangle(cornerRadius: Kitchen.Radius.photo, style: .continuous))
    } else {
      fill.clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
    }
  }
}

struct MenuImageEnlargement: View {
  let photo: MenuImage
  let label: String
  let initial: UIImage
  @State private var full: UIImage?
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment: .leading, spacing: Space.s) {
          Image(uiImage: full ?? initial)
            .resizable()
            .scaledToFit()
            .accessibilityLabel("Photo : " + (photo.caption ?? label))
          Text(photo.caption ?? label).font(.body)
          Text(photo.creditText).font(.caption).foregroundStyle(Kitchen.inkMuted)
        }
        .padding()
      }
      .background(Kitchen.canvas)
      .navigationTitle("Photo")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Fermer") { dismiss() } }
      }
      .task { full = await MenuImageCache.shared.image(photo, variant: .full) }
      .onChange(of: MenuImageCache.shared.generation) { _, _ in dismiss() }
    }
    .tint(Kitchen.accent)
  }
}

/// Action de la ligne d'ingrédient, accessible aussi sans toucher la petite vignette.
struct IngredientPhotoViewer: View {
  let ingredient: MenuIngredient
  @State private var image: UIImage?
  @State private var credit = ""
  @State private var caption = ""
  @State private var finished = false
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment: .leading, spacing: Space.s) {
          if let image {
            Image(uiImage: image)
              .resizable()
              .scaledToFit()
              .accessibilityLabel("Photo : " + caption)
            Text(caption)
            Text(credit).font(.caption).foregroundStyle(Kitchen.inkMuted)
          } else if finished {
            Text("Photo indisponible")
          } else {
            ProgressView()
          }
        }
        .padding()
      }
      .background(Kitchen.canvas)
      .navigationTitle(ingredient.name)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Fermer") { dismiss() } }
      }
      .task {
        if let photo = ingredient.image {
          let full = await MenuImageCache.shared.image(photo, variant: .full)
          if let full {
            image = full
            caption = photo.caption ?? ingredient.name
            credit = photo.creditText
          } else if let thumb = await MenuImageCache.shared.image(photo, variant: .thumb) {
            image = thumb
            caption = photo.caption ?? ingredient.name
            credit = photo.creditText
          }
        }
        if image == nil, let key = StandardPhotos.key(for: ingredient.name) {
          image = await StandardPhotoLoader.shared.image(key: key, pixels: StandardPhotos.pixelSide)
          caption = ingredient.name
          credit = "Illustration Parcourses"
        }
        finished = true
      }
      .onChange(of: MenuImageCache.shared.generation) { _, _ in dismiss() }
    }
    .tint(Kitchen.accent)
  }
}
