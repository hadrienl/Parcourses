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

/// Lien Claude et connexions à approuver de « Connecter un agent » (#158) : vecteurs communs avec Android.
struct AgentConnectionTests {
  /// Toutes les fonctions des vecteurs sont prises en charge : un fichier ajouté doit l'être des deux côtés.
  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try AgentConnectionVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(Set(functions) == ["claudeURL", "pairingCode", "pairingLink", "includesClaude"])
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
      if object["function"] as? String == "includesClaude" {
        let names = try #require(input["names"] as? [String])
        #expect(AgentConnection.includesClaude(names: names) == testCase["expected"] as? Bool, "\(name)")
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
      default: Issue.record("fonction inconnue dans \(file.name)")
      }
    }
  }

  /// Les quatre agents, dans l'ordre de la liste, avec les identifiants de test d'Android.
  @Test func clientsKeepTheirOrderAndTags() {
    #expect(AgentClient.allCases.map(\.title) == ["Claude", "Grok", "ChatGPT", "Autre agent"])
    #expect(
      AgentClient.allCases.map(\.testTag) == [
        "agentsConnectClaude", "agentsConnectGrok", "agentsConnectChatGPT", "agentsConnectOther",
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

  /// Seuls les calendriers se choisissent : la lecture des favoris va avec la connexion (#320).
  @Test func theDecisionSendsNoFavoritesChoice() async throws {
    var sent: [Data] = []
    var answers = [Self.claimed, Data(#"{"state":"approved","client_id":"agent-1"}"#.utf8)]
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) {
      sent.append($0)
      return answers.removeFirst()
    }
    await model.claim(calendars: [])
    #expect(model.needsAttention)
    await model.decide(approve: true)
    #expect(model.phase == .approved)
    #expect(!model.needsAttention)
    let last = try #require(sent.last)
    let decision = try #require(try JSONSerialization.jsonObject(with: last) as? [String: Any])
    #expect(Set(decision.keys) == ["action", "attempt_id", "decision", "calendars"])
    #expect(sent.count == 2)
  }

  @Test func anUnknownDecisionIsNeverShownAsDone() async {
    let model = await ready([.success(#"{"state":"autre"}"#)])
    await model.decide(approve: true)
    #expect(model.phase == .ready)
    #expect(model.message == PairingModel.text(""))
  }

  /// « Connecté » seulement quand le serveur confirme que l'agent a ouvert sa session (#335).
  @Test func theAgentIsConnectedOnlyOnceTheReturnIsDelivered() async {
    let model = await ready([
      .success(#"{"state":"approved"}"#), .success(#"{"state":"approved"}"#), .failure(.network),
      .success(#"{"error":"rate_limited"}"#), .success(#"{"state":"delivered"}"#),
    ])
    await model.decide(approve: true)
    #expect(model.delivery == .waiting)
    #expect(!model.approvedText.contains("Claude est connecté"))
    await model.followDelivery(every: .zero)
    #expect(model.delivery == .delivered)
    #expect(model.approvedText == "Claude est connecté.")
  }

  @Test(arguments: [
    (#"{"error":"not_found"}"#, PairingModel.Delivery.unconfirmed),
    // Serveur d'avant cette lecture : l'accord est enregistré, rien de plus.
    (#"{"error":"invalid_request"}"#, .waiting),
  ])
  func aReturnNotSeenIsNeitherConnectedNorFailed(answer: String, delivery: PairingModel.Delivery) async {
    let model = await ready([.success(#"{"state":"approved"}"#), .success(answer)])
    await model.decide(approve: true)
    await model.followDelivery(every: .zero)
    #expect(model.delivery == delivery)
    #expect(!model.approvedText.contains("Claude est connecté"))
    #expect(model.approvedText.hasPrefix("Accord enregistré"))
  }

  /// Échéance de la demande passée, toujours sans « remis » : lecture arrêtée, rien n'est affirmé.
  @Test func theDeadlineEndsTheWait() async {
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { body in
      String(decoding: body, as: UTF8.self).contains(#""claim""#)
        ? Data(
          #"{"attempt_id":"a","client_name":"Claude","redirect_host":"claude.ai","scope":"","already_consented":false,"grants":[],"expires_in":0}"#
            .utf8) : Data(#"{"state":"approved"}"#.utf8)
    }
    await model.claim(calendars: [])
    await model.decide(approve: true)
    await model.followDelivery(every: .zero)
    #expect(model.delivery == .unconfirmed)
  }

  /// Changement de compte sur place : la demande est rendue, la confirmation se redonne, et rien ne se décide entre-temps.
  @Test func changingAccountReturnsTheRequest() async {
    let model = await ready([.success(#"{"ok":true}"#)])
    model.confirmed = true
    #expect(await model.leaveAccount())
    // Boutons désactivés jusqu'au changement ; l'écran qui disparaît ne rend pas la demande une seconde fois.
    #expect(model.busy)
    await model.release()
    model.reset()
    #expect(model.phase == .loading)
    #expect(!model.confirmed)
    #expect(!model.busy)
    #expect(await !model.leaveAccount())
  }

  // MARK: - « Changer de compte » (#340), mêmes cas que `PairingAccountSwitchTest` sur Android

  /// Serveur qui note les actions reçues ; `hold` retient la réponse à une action jusqu'à `open`.
  @MainActor private final class Server {
    var actions: [String] = []
    var answers: [Result<String, RemoteError>]
    var held: String?
    private var waiting: CheckedContinuation<Void, Never>?

    init(_ answers: [Result<String, RemoteError>]) { self.answers = answers }

    var isHolding: Bool { waiting != nil }

    func open() {
      waiting?.resume()
      waiting = nil
    }

    func answer(_ body: Data) async throws -> Data {
      let request = try JSONSerialization.jsonObject(with: body) as? [String: Any]
      let action = request?["action"] as? String ?? ""
      actions.append(action)
      if action == held { await withCheckedContinuation { waiting = $0 } }
      if action == "claim" { return PairingModelTests.claimed }
      if action == "release" { return Data(#"{"ok":true}"#.utf8) }
      return Data(try answers.removeFirst().get().utf8)
    }
  }

  private func claimed(_ server: Server) async -> PairingModel {
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { try await server.answer($0) }
    await model.claim(calendars: [])
    return model
  }

  nonisolated private static let approvalMayBeRecorded =
    "Cette demande n’est plus valable, mais votre accord a peut-être été enregistré avec ce compte. Vérifiez dans Claude que Parcourses est connecté ; sinon, recommencez."

  /// Décision partie, réponse perdue : l'état relu s'affiche, le compte reste et rien n'est rendu.
  @Test(arguments: [
    (true, #"{"state":"approved"}"#, PairingModel.Phase.approved),
    (true, #"{"state":"delivered"}"#, .approved),
    (false, #"{"state":"denied"}"#, .denied),
    (true, #"{"state":"failed"}"#, .failed("La connexion n’a pas abouti. Relancez-la depuis votre agent.")),
    (true, #"{"state":"cancelled"}"#, .failed(PairingModel.gone)),
    (true, #"{"error":"not_found"}"#, .failed(approvalMayBeRecorded)),
    (false, #"{"error":"not_found"}"#, .failed(PairingModel.gone)),
  ])
  func aRecordedDecisionIsShownInsteadOfSwitching(approve: Bool, status: String, phase: PairingModel.Phase) async {
    let server = Server([.failure(.network), .success(status)])
    let model = await claimed(server)
    await model.decide(approve: approve)
    #expect(await !model.leaveAccount())
    #expect(model.phase == phase)
    #expect(!model.busy)
    #expect(server.actions == ["claim", "decide", "status"])
  }

  /// Le doute ne se lève pas : l'app le dit et reste ; la décision jamais arrivée, le compte change enfin.
  @Test func anUnknownDecisionKeepsTheAccountAndSaysSo() async {
    let server = Server([
      .failure(.network), .failure(.network), .success(#"{"state":"deciding"}"#), .success(#"{"state":"claimed"}"#),
    ])
    let model = await claimed(server)
    await model.decide(approve: true)
    #expect(await !model.leaveAccount())
    #expect(
      model.switchMessage
        == "Votre réponse a peut-être déjà été enregistrée avec ce compte. Vérifiez la connexion, puis réessayez.")
    #expect(model.phase == .ready && !model.busy)
    #expect(await !model.leaveAccount())
    #expect(model.switchMessage == PairingModel.text("in_progress"))
    #expect(await model.leaveAccount())
    #expect(model.switchMessage == nil)
    #expect(server.actions.suffix(2) == ["status", "release"])
  }

  /// Une réponse claire du serveur ne laisse aucun doute : pas de relecture.
  @Test func aRefusedDecisionLeavesNoDoubt() async {
    let server = Server([.success(#"{"error":"rate_limited"}"#)])
    let model = await claimed(server)
    await model.decide(approve: true)
    #expect(await model.leaveAccount())
    #expect(server.actions == ["claim", "decide", "release"])
  }

  /// Pendant que la demande est rendue, aucune décision ne part ; pendant l'envoi d'une décision, le compte ne change pas.
  @Test func decidingAndSwitchingExcludeEachOther() async {
    let server = Server([.success(#"{"state":"approved"}"#)])
    let model = await claimed(server)
    server.held = "release"
    let leaving = Task { await model.leaveAccount() }
    while !server.isHolding { await Task.yield() }
    #expect(model.busy)
    await model.decide(approve: true)
    #expect(server.actions == ["claim", "release"])
    server.open()
    #expect(await leaving.value)

    let other = Server([.success(#"{"state":"approved"}"#)])
    let second = await claimed(other)
    other.held = "decide"
    let deciding = Task { await second.decide(approve: true) }
    while !other.isHolding { await Task.yield() }
    #expect(await !second.leaveAccount())
    other.open()
    await deciding.value
    #expect(second.phase == .approved)
    #expect(other.actions == ["claim", "decide"])
  }

  /// Fermé pendant la relecture : la demande est quand même rendue, une fois, et le compte ne change pas.
  @Test func closingWhileSwitchingStillReleasesTheRequest() async {
    let server = Server([.failure(.network), .success(#"{"state":"claimed"}"#)])
    let model = await claimed(server)
    await model.decide(approve: true)
    server.held = "status"
    let leaving = Task { await model.leaveAccount() }
    while !server.isHolding { await Task.yield() }
    await model.release()
    server.open()
    #expect(await !leaving.value)
    #expect(server.actions == ["claim", "decide", "status", "release"])
  }

  @Test func aDeniedRequestHasNothingToFollow() async {
    let model = await ready([.success(#"{"state":"denied"}"#)])
    await model.decide(approve: false)
    await model.followDelivery(every: .zero)
    #expect(model.delivery == .waiting)
  }

  /// L'approbation se ferme avec le navigateur qui la porte ; un lien pas encore affiché revient à la racine (#335).
  @Test func theRequestFollowsTheBrowserThatShowsIt() {
    let center = PairingCenter()
    let secret = PairingSecret(claimSecret: nil, code: "7K3M9QXZ")
    center.browserOpened()
    center.present(secret)
    center.shownOverBrowser()
    center.browserClosed()
    #expect(center.secret == nil)
    #expect(!center.isPresented)

    center.browserOpened()
    center.present(secret)
    center.browserClosed()
    #expect(center.secret == secret)
    #expect(center.isPresented && !center.isBrowserOpen)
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
