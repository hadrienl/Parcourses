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
      let text = try #require(fixture["text"] as? String)
      let expected: Any = fixture["expected"] ?? NSNull()
      let actual: Any = RecipePhotoResult.parse(text)?.payload as Any? ?? NSNull()
      #expect(
        try JSONSerialization.data(withJSONObject: actual, options: [.sortedKeys, .fragmentsAllowed])
          == JSONSerialization.data(withJSONObject: expected, options: [.sortedKeys, .fragmentsAllowed]))
    }
  }
}
