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

/// Approbation d'une connexion (#158, lot 2), sans réseau : mêmes cas que `PairingDialogTest` sur Android.
@MainActor struct PairingModelTests {
  private static let claimed = Data(
    #"{"attempt_id":"a","client_name":"Claude","redirect_host":"claude.ai","scope":"email","already_consented":false,"grants":[]}"#
      .utf8)

  /// Prise en charge acceptée, puis les réponses données, dans l'ordre.
  private func ready(_ answers: [Result<String, RemoteError>]) async -> PairingModel {
    var answers = answers
    var isClaimed = false
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { _ in
      guard isClaimed else {
        isClaimed = true
        return Self.claimed
      }
      return Data(try answers.removeFirst().get().utf8)
    }
    await model.claim(calendars: [])
    #expect(model.phase == .ready)
    return model
  }

  /// Accord accepté dont la réponse s'est perdue : un refus envoyé ensuite montre l'accord, seul enregistré.
  @Test func theServerDecisionIsShownAfterALostResponse() async {
    let model = await ready([.failure(.network), .success(#"{"state":"approved"}"#)])
    await model.decide(approve: true)
    #expect(model.phase == .ready)
    await model.decide(approve: false)
    #expect(model.phase == .approved)
  }

  /// Approbation avec la case des favoris (#235), `answer` étant la réponse à la décision.
  private func decided(
    _ answer: String, approve: Bool = true, reads: Bool, saves: Bool = true, isShown: Bool = true
  ) async -> (model: PairingModel, granted: [String], reported: Bool) {
    var granted: [String] = []
    var reported = false
    var answers = [Self.claimed, Data(answer.utf8)]
    let model = PairingModel(
      secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ"), send: { _ in answers.removeFirst() },
      grantFavorites: {
        granted.append($0)
        return saves
      }, reportMissedFailure: { reported = true })
    model.isShown = isShown
    await model.claim(calendars: [])
    #expect(!model.readFavorites, "jamais accordée d'office")
    model.readFavorites = reads
    await model.decide(approve: approve)
    return (model, granted, reported)
  }

  @Test func favoritesAreOpenedOnlyToTheApprovedAgentAndOnlyWhenAsked() async {
    let approved = #"{"state":"approved","client_id":"agent-1"}"#
    let asked = await decided(approved, reads: true)
    #expect(asked.granted == ["agent-1"])
    #expect(asked.model.favorites == .saved)
    #expect(!asked.model.needsAttention)
    let unasked = await decided(approved, reads: false)
    #expect(unasked.granted.isEmpty)
    #expect(unasked.model.favorites == .unchanged)
    let denied = await decided(#"{"state":"denied","client_id":"agent-1"}"#, approve: false, reads: true)
    #expect(denied.granted.isEmpty)
    #expect(denied.model.phase == .denied)
  }

  /// Accès non enregistré, ou agent non identifié : la connexion reste approuvée et la personne est prévenue.
  @Test func aFavoritesFailureKeepsTheConnection() async {
    let failed = await decided(#"{"state":"approved","client_id":"agent-1"}"#, reads: true, saves: false)
    #expect(failed.model.phase == .approved)
    #expect(failed.model.favorites == .failed)
    #expect(failed.model.needsAttention)
    #expect(!failed.reported, "l'écran le montre déjà")
    let closed = await decided(
      #"{"state":"approved","client_id":"agent-1"}"#, reads: true, saves: false, isShown: false)
    #expect(closed.reported, "écran fermé : prévenue ailleurs")
    let unknown = await decided(#"{"state":"approved"}"#, reads: true)
    #expect(unknown.model.phase == .approved)
    #expect(unknown.model.favorites == .failed)
    #expect(unknown.granted.isEmpty, "aucun agent deviné")
  }

  @Test func anUnknownDecisionIsNeverShownAsDone() async {
    let model = await ready([.success(#"{"state":"autre"}"#)])
    await model.decide(approve: true)
    #expect(model.phase == .ready)
    #expect(model.message == PairingModel.text(""))
  }

  @Test func withoutASessionTheSheetOffersToSignIn() async {
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { _ in
      throw RemoteError.unauthorized
    }
    await model.claim(calendars: [])
    #expect(model.phase == .needsAccount)
  }

  @Test func aLostEditorRoleDropsTheOldWriteRight() {
    let id = UUID()
    let grants = [PairingGrant(calendarId: id, writable: true)]
    func rights(_ role: String) -> [UUID: Bool] {
      PairingModel.initialRights(
        grants: grants, calendars: [MenuCalendar(id: id, name: "Maison", role: role, suggestedStart: nil)])
    }
    #expect(rights("viewer") == [id: false])
    #expect(rights("editor") == [id: true])
  }
}
