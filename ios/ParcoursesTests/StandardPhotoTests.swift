import Domain
import Foundation
import ImageIO
import Testing
import UIKit

@testable import Parcourses

/// Photos standard embarquées (#182) : chaque clé du catalogue a son fichier dans le bundle de l'app, le WebP se
/// décode sur ce runtime (iOS 18 en CI comme le plus récent) et le poids ajouté reste borné.
nonisolated struct StandardPhotoTests {
  private let catalog = try! StandardPhotoCatalog()

  private var directory: URL? {
    Bundle.main.url(forResource: StandardPhotos.bundleDirectory, withExtension: nil)
  }

  @Test("chaque clé du catalogue a son fichier, et aucun fichier n'est orphelin")
  func everyKeyBundled() throws {
    let directory = try #require(directory, "dossier 256 absent du bundle de l'app")
    let files = try FileManager.default.contentsOfDirectory(atPath: directory.path)
    let keys = Set(catalog.photos.map(\.key))
    #expect(Set(files.map { ($0 as NSString).deletingPathExtension }) == keys)
    #expect(files.allSatisfy { $0.hasSuffix(".webp") })
    for key in keys { #expect(StandardPhotos.url(for: key) != nil, "\(key)") }
  }

  @Test("chaque photo est un WebP de 256 px qui se décode sur ce runtime")
  func everyPhotoDecodes() throws {
    var failures: [String] = []
    for photo in catalog.photos {
      guard let url = StandardPhotos.url(for: photo.key),
        let source = CGImageSourceCreateWithURL(url as CFURL, nil),
        CGImageSourceGetType(source) as String? == "org.webmproject.webp",
        let full = CGImageSourceCreateImageAtIndex(source, 0, nil),
        full.width == StandardPhotos.pixelSide, full.height == StandardPhotos.pixelSide,
        let thumbnail = StandardPhotoLoader.decode(url, pixels: 96),
        thumbnail.size == CGSize(width: 96, height: 96)
      else {
        failures.append(photo.key)
        continue
      }
    }
    #expect(failures.isEmpty, "photos illisibles : \(failures)")
  }

  @Test("le décodage ne dépasse jamais la taille du fichier")
  func decodeIsCapped() throws {
    let url = try #require(StandardPhotos.url(for: "apple"))
    #expect(StandardPhotoLoader.decode(url, pixels: 1000)?.size == CGSize(width: 256, height: 256))
  }

  @Test("poids embarqué borné à 2,2 Mo")
  func bundleWeight() throws {
    let directory = try #require(directory)
    let total = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.fileSizeKey])
      .reduce(0) { $0 + (try $1.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0) }
    #expect(total > 0 && total <= 2_200_000, "\(total) octets")
  }

  @Test("chargeur : image mise en cache, clé inconnue sans image")
  func loaderCaches() async {
    let loader = StandardPhotoLoader()
    #expect(loader.cachedImage(key: "banana", pixels: 64) == nil)
    let image = await loader.image(key: "banana", pixels: 64)
    #expect(image?.size == CGSize(width: 64, height: 64))
    #expect(loader.cachedImage(key: "banana", pixels: 64) === image)
    #expect(await loader.image(key: "does-not-exist", pixels: 64) == nil)
  }

  @Test("libellés d'articles et d'ingrédients")
  func labels() {
    #expect(StandardPhotos.key(for: "Tomates concassées en boîte") == "canned-crushed-tomato")
    #expect(StandardPhotos.key(for: "tomates surgelées") == nil)
    #expect(StandardPhotos.key(for: "Lait demi-écrémé") != nil)
    #expect(StandardPhotos.aisle(for: "Tomates") == "produce")
  }
}
