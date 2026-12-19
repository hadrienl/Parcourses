import Foundation
import Testing

@testable import Parcourses

private final class AgentConnectionBundleToken {}

/// Fichier de `shared/test-vectors/agent-connection/`, copié dans le bundle de test.
nonisolated struct AgentConnectionVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data
  var testDescription: String { name }

  static let all: [AgentConnectionVectorFile] = {
    guard
      let directory = Bundle(for: AgentConnectionBundleToken.self).url(
        forResource: "agent-connection", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { AgentConnectionVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// Lien Claude et commande Codex de « Connecter un agent » (#158, lot 1) : vecteurs communs avec Android.
struct AgentConnectionTests {
  /// Toutes les fonctions des vecteurs sont prises en charge : un fichier ajouté doit l'être des deux côtés.
  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try AgentConnectionVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(
      Set(functions) == [
        "claudeURL", "codexCommand", "codexTokenCommand", "codexTokenConfig", "pairingCode", "pairingLink",
      ])
  }

  @Test(arguments: AgentConnectionVectorFile.all)
  func vectorFileMatches(_ file: AgentConnectionVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      if object["function"] as? String == "pairingCode" {
        let text = try #require(input["text"] as? String)
        #expect(AgentConnection.pairingCode(text: text) == testCase["expected"] as? String, "\(name)")
        continue
      }
      if object["function"] as? String == "pairingLink" {
        let url = try #require(input["url"] as? String)
        let expected = testCase["expected"] as? [String: String]
        let secret = AgentConnection.pairingLink(url: url)
        #expect(secret?.claimSecret == expected?["claimSecret"], "\(name)")
        #expect(secret?.code == expected?["code"], "\(name)")
        continue
      }
      let endpoint = try #require(input["endpoint"] as? String)
      let expected = try #require(testCase["expected"] as? String)
      switch object["function"] as? String {
      case "claudeURL": #expect(AgentConnection.claudeURL(endpoint: endpoint)?.absoluteString == expected, "\(name)")
      case "codexCommand": #expect(AgentConnection.codexCommand(endpoint: endpoint) == expected, "\(name)")
      case "codexTokenCommand":
        let token = try #require(input["token"] as? String)
        #expect(AgentConnection.codexTokenCommand(endpoint: endpoint, token: token) == expected, "\(name)")
      case "codexTokenConfig":
        let token = try #require(input["token"] as? String)
        #expect(AgentConnection.codexTokenConfig(endpoint: endpoint, token: token) == expected, "\(name)")
      default: Issue.record("fonction inconnue dans \(file.name)")
      }
    }
  }

  /// Les quatre agents, dans l'ordre de la liste, avec les identifiants de test d'Android.
  @Test func clientsKeepTheirOrderAndTags() {
    #expect(AgentClient.allCases.map(\.title) == ["Claude", "Codex", "ChatGPT", "Autre agent"])
    #expect(
      AgentClient.allCases.map(\.testTag) == [
        "agentsConnectClaude", "agentsConnectCodex", "agentsConnectChatGPT", "agentsConnectOther",
      ])
  }
}
