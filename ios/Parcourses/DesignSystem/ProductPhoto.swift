import Domain
import ImageIO
import SwiftUI
import Synchronization
import UIKit

/// Photos standard des produits (#182), embarquées dans l'app : `shared/catalog/photos/256/<clé>.webp`, référence de
/// dossier de la cible (`project.yml`), donc dossier `256` du bundle. Aucun appel réseau.
nonisolated enum StandardPhotos {
  /// Dossier des photos de 256 px dans le bundle.
  static let bundleDirectory = "256"
  /// Côté des fichiers embarqués, en pixels.
  static let pixelSide = 256

  /// Libellé → (clé de photo, rayon de repli), mémorisés : les lignes sont redessinées souvent, le libellé change peu.
  private static let memo = Mutex<[String: String?]>([:])
  private static let aisleMemo = Mutex<[String: String]>([:])
  private static let classifier = try? CategoryClassifier()

  /// Clé de la photo standard d'un libellé, ou `nil` (`matchStandardPhoto`, même règle qu'Android et Deno).
  static func key(for label: String) -> String? {
    if let known = memo.withLock({ $0[label] }) { return known }
    let key = matchStandardPhoto(label)
    memo.withLock { $0[label] = .some(key) }
    return key
  }

  /// Rayon d'un libellé hors liste (ingrédient de recette), pour l'icône de repli.
  static func aisle(for label: String) -> String {
    if let known = aisleMemo.withLock({ $0[label] }) { return known }
    let aisle = classifier?.classify(label).categoryId ?? CategoryClassifier.otherCategoryId
    aisleMemo.withLock { $0[label] = aisle }
    return aisle
  }

  /// Fichier embarqué d'une clé.
  static func url(for key: String, in bundle: Bundle = .main) -> URL? {
    bundle.url(forResource: key, withExtension: "webp", subdirectory: bundleDirectory)
  }
}

/// Décodage des photos hors du fil principal, sous-échantillonné à la taille affichée (ImageIO), avec un cache en
/// mémoire indexé par clé et taille en pixels. Une vignette de 32 pt en @3x pèse 36 Ko décodée, au lieu de 256 Ko.
nonisolated final class StandardPhotoLoader: Sendable {
  static let shared = StandardPhotoLoader()

  /// `NSCache` est sûr entre fils ; il se vide seul sous pression mémoire.
  private nonisolated(unsafe) let cache: NSCache<NSString, UIImage> = {
    let cache = NSCache<NSString, UIImage>()
    // Une liste de courses tient largement : ~400 vignettes de 96 px.
    cache.countLimit = 400
    return cache
  }()
  private let bundle: Bundle

  init(bundle: Bundle = .main) {
    self.bundle = bundle
  }

  /// Image déjà décodée, sans attendre.
  func cachedImage(key: String, pixels: Int) -> UIImage? {
    cache.object(forKey: Self.cacheKey(key, pixels))
  }

  /// Image décodée à `pixels` de côté au plus (jamais plus que le fichier), ou `nil` si le fichier manque.
  func image(key: String, pixels: Int) async -> UIImage? {
    if let cached = cachedImage(key: key, pixels: pixels) { return cached }
    guard let url = StandardPhotos.url(for: key, in: bundle) else { return nil }
    let task = Task.detached(priority: .userInitiated) { Self.decode(url, pixels: pixels) }
    guard let image = await task.value else { return nil }
    cache.setObject(image, forKey: Self.cacheKey(key, pixels))
    return image
  }

  /// Décodage immédiat (`ShouldCacheImmediately`) : le rendu n'a plus rien à décompresser au défilement.
  static func decode(_ url: URL, pixels: Int) -> UIImage? {
    guard let source = CGImageSourceCreateWithURL(url as CFURL, [kCGImageSourceShouldCache: false] as CFDictionary)
    else { return nil }
    let options: [CFString: Any] = [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceThumbnailMaxPixelSize: max(1, min(pixels, StandardPhotos.pixelSide)),
      kCGImageSourceShouldCacheImmediately: true,
      kCGImageSourceCreateThumbnailWithTransform: true,
    ]
    guard let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
    return UIImage(cgImage: image)
  }

  private static func cacheKey(_ key: String, _ pixels: Int) -> NSString {
    "\(key)@\(pixels)" as NSString
  }
}

/// Tailles des photos (jetons `kitchen.photo` de #202).
enum PhotoMetrics {
  /// Vignette d'une ligne d'article ou d'ingrédient.
  static let thumbnail: CGFloat = 32
  /// Plafond en grand texte (`ingredientLargeText`).
  static let thumbnailMax: CGFloat = 44
  /// Icône de rayon d'un produit sans photo : 70 % de la vignette.
  static let missingIconShare: CGFloat = 0.7
}

/// Photo standard d'un produit, sinon l'icône de son rayon, à la même taille pour garder l'alignement. Décorative :
/// le nom du produit est lu à côté. En sombre, la photo est tamisée (luminosité −0,1).
struct ProductPhoto: View {
  @Environment(\.listSurfaceTheme) private var theme

  let photoKey: String?
  let aisleId: String
  /// Article coché : photo atténuée, comme le libellé.
  var dimmed = false
  @ScaledMetric(relativeTo: .body) private var size = PhotoMetrics.thumbnail
  @Environment(\.displayScale) private var displayScale
  @Environment(\.colorScheme) private var colorScheme
  @State private var loaded: (key: String, image: UIImage)?

  var body: some View {
    let side = min(size, PhotoMetrics.thumbnailMax)
    let pixels = Int((side * displayScale).rounded(.up))
    content(side: side, pixels: pixels)
      .frame(width: side, height: side)
      .opacity(dimmed ? 0.5 : 1)
      .accessibilityHidden(true)
      // Rendu immédiat si l'image est en cache (le chargeur la rend sans décoder), sinon décodage en arrière-plan.
      .task(id: photoKey.map { "\($0)@\(pixels)" }) {
        guard let photoKey, let image = await StandardPhotoLoader.shared.image(key: photoKey, pixels: pixels) else {
          return
        }
        loaded = (photoKey, image)
      }
  }

  @ViewBuilder private func content(side: CGFloat, pixels: Int) -> some View {
    if let photoKey {
      // Cache relu au dessin : une ligne réutilisée au défilement montre sa photo tout de suite.
      if let image = current(photoKey, pixels: pixels) {
        Image(uiImage: image)
          .resizable()
          .interpolation(.high)
          // Photos détourées à fond transparent : ni fond, ni cadre, ni rognage ; le sujet entier
          // tient dans le carré et se pose sur la couleur de la ligne, en clair comme en sombre.
          .scaledToFit()
          .brightness(colorScheme == .dark ? -0.1 : 0)
      } else {
        // Le temps du décodage (quelques millisecondes) : place réservée, rien ne saute.
        Color.clear
      }
    } else {
      Image(AisleStyle.iconName(aisleId))
        .resizable()
        .renderingMode(.template)
        .scaledToFit()
        .frame(width: side * PhotoMetrics.missingIconShare, height: side * PhotoMetrics.missingIconShare)
        .foregroundStyle(theme.inkMuted)
    }
  }

  private func current(_ key: String, pixels: Int) -> UIImage? {
    if let loaded, loaded.key == key { return loaded.image }
    return StandardPhotoLoader.shared.cachedImage(key: key, pixels: pixels)
  }
}
