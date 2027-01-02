import Foundation
import Testing

@testable import Parcourses

private final class RecipePhotoBundleToken {}

struct RecipePhotoTests {
  @Test func parsesTheSharedPhotoVectors() throws {
    let source = try #require(
      Bundle(for: RecipePhotoBundleToken.self).url(
        forResource: "cases", withExtension: "json", subdirectory: "recipe-photo"))
    let fixtures = try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: source)) as? [[String: Any]])
    #expect(!fixtures.isEmpty)
    for fixture in fixtures {
      let lines = try #require(Self.lines(fixture))
      let expected: Any = fixture["expected"] ?? NSNull()
      let actual: Any = RecipePhotoResult.parse(lines)?.payload as Any? ?? NSNull()
      #expect(
        try JSONSerialization.data(withJSONObject: actual, options: [.sortedKeys, .fragmentsAllowed])
          == JSONSerialization.data(withJSONObject: expected, options: [.sortedKeys, .fragmentsAllowed]),
        "\(fixture["name"] ?? fixture["text"] ?? "")")
    }
  }

  /// Lignes placées, `[texte, x, y, largeur, hauteur]`, ou texte simple, une ligne sous l'autre.
  private static func lines(_ fixture: [String: Any]) -> [RecipePhotoLine]? {
    if let text = fixture["text"] as? String {
      return text.split(separator: "\n").enumerated().map { index, line in
        RecipePhotoLine(text: String(line), x: 0, y: Double(index * 20), width: Double(line.count * 5), height: 10)
      }
    }
    return (fixture["lines"] as? [[Any]])?.compactMap { line in
      let numbers = line.dropFirst().compactMap { ($0 as? NSNumber)?.doubleValue }
      guard let text = line.first as? String, numbers.count == 4 else { return nil }
      return RecipePhotoLine(text: text, x: numbers[0], y: numbers[1], width: numbers[2], height: numbers[3])
    }
  }
}
