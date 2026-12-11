import Foundation
import Testing

@testable import Domain

/// Vecteur partagé de `shared/test-vectors/photos/` (#182).
private struct PhotoVector: Decodable {
  struct Case: Decodable {
    struct Input: Decodable { let label: String }
    let name: String
    let input: Input
    let expected: String?
  }

  let id: String
  let function: String
  let cases: [Case]
}

@Suite("Photos standard (#182)")
struct StandardPhotoVectorTests {
  private let catalog = try! StandardPhotoCatalog()

  @Test("vecteurs partagés rejoués")
  func vectors() throws {
    let directory = repositoryRoot.appendingPathComponent("shared/test-vectors/photos")
    let files = try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
      .filter { $0.pathExtension == "json" }
    #expect(!files.isEmpty)
    for file in files {
      let vector = try JSONDecoder().decode(PhotoVector.self, from: Data(contentsOf: file))
      #expect(vector.function == "matchStandardPhoto")
      #expect(!vector.cases.isEmpty)
      for c in vector.cases {
        #expect(catalog.match(c.input.label) == c.expected, "\(vector.id) : \(c.name) « \(c.input.label) »")
      }
    }
  }

  @Test("chaque photo du catalogue est atteinte par une de ses expressions")
  func everyKeyReachable() {
    let unreachable = catalog.photos.filter { photo in
      !([photo.name] + photo.match).contains { catalog.match($0) == photo.key }
    }.map(\.key)
    #expect(unreachable.isEmpty, "photos inaccessibles : \(unreachable)")
    #expect(catalog.photos.count == Set(catalog.photos.map(\.key)).count)
  }

  @Test("fonction libre sur le catalogue embarqué")
  func sharedCatalog() {
    #expect(matchStandardPhoto("Pommes") == "apple")
    #expect(matchStandardPhoto("tomates surgelées") == nil)
  }
}
