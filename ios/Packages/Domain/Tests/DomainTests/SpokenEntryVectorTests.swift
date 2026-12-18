import Foundation
import Testing

@testable import Domain

/// Vecteurs partagés de `shared/test-vectors/spoken-entry/` (#166), lus sans copie.
struct SpokenEntryVector: Decodable, Sendable, CustomTestStringConvertible {
  struct Input: Decodable, Sendable {
    let text: String
    let knownLabels: [String]
  }

  struct Case: Decodable, Sendable {
    let name: String
    let input: Input
    let expected: [String]
  }

  let id: String
  let function: String
  let cases: [Case]

  var testDescription: String { id }
}

func loadSpokenEntryVectors() throws -> [SpokenEntryVector] {
  let directory = repositoryRoot.appendingPathComponent("shared/test-vectors/spoken-entry")
  return try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    .filter { $0.pathExtension == "json" }
    .sorted { $0.lastPathComponent < $1.lastPathComponent }
    .map { try JSONDecoder().decode(SpokenEntryVector.self, from: Data(contentsOf: $0)) }
}

@Test func spokenEntryVectorsAreFound() throws {
  #expect(try !loadSpokenEntryVectors().isEmpty)
}

@Test(arguments: try loadSpokenEntryVectors())
func spokenEntryMatchesReference(_ vector: SpokenEntryVector) throws {
  #expect(vector.function == "splitSpokenEntry", "\(vector.id) : fonction inconnue \(vector.function)")
  #expect(!vector.cases.isEmpty)
  let splitter = try SpokenEntrySplitter(classifier: classifier)
  for testCase in vector.cases {
    let got = splitter.split(testCase.input.text, knownLabels: testCase.input.knownLabels)
    // `==` de String compare par équivalence canonique : on compare les scalaires, comme la référence.
    #expect(
      got.map { Array($0.unicodeScalars) } == testCase.expected.map { Array($0.unicodeScalars) },
      "\(vector.id) « \(testCase.name) » : obtenu \(got)")
  }
}

/// Les saisies découpées sont lues par la saisie rapide, qui ne change pas.
@Test func spokenEntriesAreReadByQuickEntryParser() throws {
  let splitter = try SpokenEntrySplitter(classifier: classifier)
  let parser = try QuickEntryParser()
  let entries = splitter.split("du lait, un kilo et demi de tomates, deux paquets de pâtes et deux ou trois pommes")
    .map(parser.parse)
  #expect(entries.map(\.quantity) == [nil, "1,5 kg", "2 paquets", nil])
  #expect(entries.map(\.label) == ["lait", "tomates", "pâtes", "pommes 2 ou 3"])
}
