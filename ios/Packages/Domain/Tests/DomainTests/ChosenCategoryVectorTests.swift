import Foundation
import Testing

@testable import Domain

/// Vecteurs partagés de `shared/test-vectors/chosen-category/` (#186), lus sans copie.
struct ChosenCategoryVector: Decodable, Sendable, CustomTestStringConvertible {
  let id: String
  let function: String
  let cases: [[String: JSONValue]]

  var testDescription: String { id }
}

func loadChosenCategoryVectors() throws -> [ChosenCategoryVector] {
  let directory = repositoryRoot.appendingPathComponent("shared/test-vectors/chosen-category")
  return try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    .filter { $0.pathExtension == "json" }
    .sorted { $0.lastPathComponent < $1.lastPathComponent }
    .map { try JSONDecoder().decode(ChosenCategoryVector.self, from: Data(contentsOf: $0)) }
}

private func date(_ value: JSONValue) throws -> Date? {
  try value.string.map { try Date($0, strategy: .iso8601) }
}

private func choice(_ value: JSONValue) throws -> CategoryChoice? {
  guard let categoryId = value["category_id"].string else { return nil }
  return CategoryChoice(categoryId: categoryId, chosenAt: try date(value["chosen_at"]))
}

private func known(_ input: JSONValue) -> Set<String> {
  guard case .array(let ids) = input["known"] else { return [] }
  return Set(ids.compactMap(\.string))
}

@Test func chosenCategoryVectorsCoverEveryFunction() throws {
  #expect(
    Set(try loadChosenCategoryVectors().map(\.function)) == [
      "rememberedChoice", "resolvedCategory", "offersCategoryChoice", "choiceAfterEdit",
    ])
}

@Test(arguments: try loadChosenCategoryVectors())
func chosenCategoryMatchesReference(_ vector: ChosenCategoryVector) throws {
  #expect(!vector.cases.isEmpty)
  for testCase in vector.cases {
    let input = testCase["input"] ?? .null
    let expected = testCase["expected"] ?? .null
    let comment = Comment(rawValue: "\(vector.id) « \(testCase["name"]?.string ?? "?") »")
    switch vector.function {
    case "rememberedChoice":
      guard case .array(let rows) = input["history"] else {
        Issue.record(comment)
        continue
      }
      let history = try rows.map {
        ChoiceHistoryItem(
          id: $0["id"].string ?? "", normalizedName: $0["normalized_name"].string ?? "",
          chosenCategoryId: $0["chosen_category_id"].string, chosenCategoryAt: try date($0["chosen_category_at"]))
      }
      let got = ChosenCategory.rememberedChoice(
        normalizedName: input["normalized_name"].string ?? "", history: history, known: known(input))
      #expect(got == (try choice(expected)), comment)
    case "resolvedCategory":
      let got = ChosenCategory.resolvedCategory(
        chosen: input["chosen"].string, remembered: input["remembered"].string, product: input["product"].string,
        classified: input["classified"].string ?? "", known: known(input))
      #expect(got == expected.string, comment)
    case "offersCategoryChoice":
      let match = try #require(input["match"].string.flatMap(MatchKind.init(rawValue:)), comment)
      let got = ChosenCategory.offersCategoryChoice(
        match: match, remembered: input["remembered"].string, product: input["product"].string, known: known(input))
      #expect(JSONValue.bool(got) == expected, comment)
    case "choiceAfterEdit":
      let got = ChosenCategory.choiceAfterEdit(
        current: try choice(input["current"]), picked: try choice(input["picked"]),
        sameForm: input["same_form"] == .bool(true), remembered: try choice(input["remembered"]))
      #expect(got == (try choice(expected)), comment)
    default:
      Issue.record("\(vector.id) : fonction inconnue \(vector.function)")
    }
  }
}
