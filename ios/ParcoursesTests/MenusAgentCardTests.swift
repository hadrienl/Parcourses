import Foundation
import Testing
import os

@testable import Parcourses

private final class MenusAgentCardBundleToken {}

/// Carte « agent » des Menus vides et pas à pas (#385) : vecteurs communs avec Android.
@MainActor
struct MenusAgentCardTests {
  private static func files(_ folder: String) throws -> [[String: Any]] {
    let directory = try #require(
      Bundle(for: MenusAgentCardBundleToken.self).url(forResource: folder, withExtension: nil))
    return try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
      .filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .map { try #require(try JSONSerialization.jsonObject(with: Data(contentsOf: $0)) as? [String: Any]) }
  }

  private static func decode<T: Decodable>(_ value: Any?) throws -> T? {
    guard let value, !(value is NSNull) else { return nil }
    return try JSONDecoder().decode(T.self, from: JSONSerialization.data(withJSONObject: value))
  }

  @Test func everyVectorMatches() throws {
    var functions: Set<String> = []
    for file in try Self.files("menus-agent-card") {
      #expect(file["format_version"] as? Int == 1)
      let function = try #require(file["function"] as? String)
      functions.insert(function)
      let cases = try #require(file["cases"] as? [[String: Any]])
      #expect(!cases.isEmpty)
      for testCase in cases {
        let name = Comment(rawValue: "\(function) : \(testCase["name"] as? String ?? "?")")
        let input = try #require(testCase["input"] as? [String: Any])
        let expected = testCase["expected"]
        switch function {
        case "card": try checkCard(input, expected as? [String: Any], name)
        case "grantCalendars":
          let agent: MenuAgent = try #require(try Self.decode(input["agent"]))
          let id = try #require((input["calendarId"] as? String).flatMap(UUID.init))
          let rights: [MenuAgent.Rights] = try #require(try Self.decode(expected))
          #expect(MenusAgentCard.grantCalendars(agent: agent, calendarId: id) == rights, name)
        case "firstMealWeek":
          let week = MenusAgentCard.firstMealWeek(
            wasEmpty: try #require(input["wasEmpty"] as? Bool), dates: try #require(input["dates"] as? [String]),
            shownWeek: try #require(input["shownWeek"] as? String), today: try #require(input["today"] as? String))
          #expect(week == expected as? String, name)
        default: Issue.record("Fonction inconnue : \(function)")
        }
      }
    }
    #expect(functions == ["card", "grantCalendars", "firstMealWeek"])
  }

  private func checkCard(_ input: [String: Any], _ expected: [String: Any]?, _ name: Comment) throws {
    let agents: [MenuAgent]? = try Self.decode(input["agents"])
    let calendar = try (input["calendar"] as? [String: Any]).map { value in
      MenuCalendar(
        id: try #require((value["id"] as? String).flatMap(UUID.init)), name: "Foyer",
        role: try #require(value["role"] as? String), suggestedStart: nil)
    }
    let entries: [MenuEntry] = try #require(input["entries"] as? [String]).map { calendar in
      let entry: MenuEntry? = try Self.decode([
        "id": UUID().uuidString, "calendar_id": calendar, "date": "2026-12-20", "position": 0, "servings": 2,
        "ready": false, "shopping_outdated": false, "revision": 1,
        "recipe": ["name": "Soupe", "recipeIngredient": [], "recipeInstructions": []],
      ])
      return try #require(entry)
    }
    let card = MenusAgentCard.card(agents: agents, calendar: calendar, entries: entries)
    #expect(card?.state.rawValue == expected?["state"] as? String, name)
    #expect(card?.title == expected?["title"] as? String, name)
    #expect(card?.text == expected?["text"] as? String, name)
    #expect(card?.button == expected?["button"] as? String, name)
    #expect(card?.grantClientId == expected?["grantClientId"] as? String, name)
  }

  @Test func theGuidesMatchTheSharedFile() throws {
    let file = try #require(try Self.files("agent-guide").first)
    #expect(AgentGuide.request == file["request"] as? String)
    let guides = try #require(file["guides"] as? [String: [String: Any]])
    #expect(Set(guides.keys) == Set(AgentClient.allCases.map(\.rawValue)))
    for client in AgentClient.allCases {
      let guide = AgentGuide.guide(for: client)
      let expected = try #require(guides[client.rawValue])
      #expect(guide.intro == expected["intro"] as? String)
      let account = expected["account"] as? [String: String]
      #expect(guide.account?.title == account?["title"])
      #expect(guide.account?.text == account?["text"])
      let unconnected = expected["unconnected"] as? [String: String]
      #expect(guide.unconnected?.title == unconnected?["title"])
      #expect(guide.unconnected?.text == unconnected?["text"])
      let video = expected["video"] as? [String: Any]
      #expect(guide.video?.url == video?["url"] as? String)
      #expect(guide.video?.seconds == video?["seconds"] as? Int)
      let steps = try #require(expected["steps"] as? [[String: Any]])
      #expect(guide.steps.map(\.text) == steps.map { $0["text"] as? String })
      #expect(guide.steps.map(\.note) == steps.map { $0["note"] as? String })
    }
  }

  // MARK: - Instantané

  nonisolated private static let home = "99999999-9999-4999-8999-999999999999"
  nonisolated private static let other = "88888888-8888-4888-8888-888888888888"

  nonisolated private static func snapshot(agents: String?) -> Data {
    Data(
      """
      {"calendars":[{"id":"\(home)","name":"Foyer","role":"owner"},{"id":"\(other)","name":"Vacances","role":"owner"}],
       "entries":[],"batches":[],"invitations":[]\(agents.map { ",\"agents\":\($0)" } ?? "")}
      """.utf8)
  }

  nonisolated private static func agent(writable: Bool, kind: String = "oauth") -> String {
    """
    [{"client_id":"c","name":"Claude","kind":"\(kind)","calendars":[
      {"id":"\(other)","writable":true},{"id":"\(home)","writable":\(writable)}]}]
    """
  }

  /// Champ absent, ou illisible : inconnu, et le reste de l'instantané se lit. Liste vide : aucun agent.
  @Test func anUnknownStateIsNotAnEmptyList() throws {
    let decode = { (agents: String?) in
      try JSONDecoder().decode(MenuSnapshot.self, from: Self.snapshot(agents: agents))
    }
    for agents in [nil, "null", #"{"a":1}"#, #"[{"client_id":3}]"#, Self.agent(writable: true, kind: "other")] {
      let snapshot = try decode(agents)
      #expect(snapshot.agents == nil)
      #expect(snapshot.calendars.count == 2)
    }
    #expect(try decode("[]").agents == [])
    // Gardé par le cache réécrit par l'app.
    let known = try decode(Self.agent(writable: true))
    #expect(try JSONDecoder().decode(MenuSnapshot.self, from: JSONEncoder().encode(known)) == known)
  }

  // MARK: - « Autoriser l’écriture »

  private func model(_ gateway: ScriptedSyncGateway) throws -> MenusModel {
    let defaults = try #require(UserDefaults(suiteName: "MenusAgentCardTests.\(UUID().uuidString)"))
    return MenusModel(gateway: gateway, defaults: defaults)
  }

  private var calendarId: UUID { UUID(uuidString: Self.home) ?? UUID() }

  /// Les droits sont relus, puis renvoyés en entier : l'autre calendrier garde les siens.
  @Test func grantingKeepsTheOtherRights() async throws {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus { $0 == "snapshot" ? Self.snapshot(agents: Self.agent(writable: false)) : Data("{}".utf8) }
    let model = try model(gateway)
    await model.load()
    #expect(await model.grantWriting(to: "c", calendar: calendarId))
    #expect(model.error == nil)
    let sent = try #require(await gateway.menusArguments["agent_grant"])
    let args = try #require(try JSONSerialization.jsonObject(with: sent) as? [String: Any])
    #expect(args["client_id"] as? String == "c")
    #expect(args["request_id"] is String)
    let rights: [MenuAgent.Rights] = try #require(try Self.decode(args["calendars"]))
    #expect(rights.map(\.id.uuidString) == [Self.other, Self.home])
    #expect(rights.map(\.writable) == [true, true])
  }

  /// Relecture en échec, agent disparu ou jeton : rien n'est envoyé.
  @Test func nothingIsSentWithoutAFreshReading() async throws {
    for after in [nil, "[]", Self.agent(writable: false, kind: "token")] {
      let gateway = ScriptedSyncGateway()
      await gateway.setMenus { _ in Self.snapshot(agents: Self.agent(writable: false)) }
      let model = try model(gateway)
      await model.load()
      await gateway.setMenus { _ in
        guard let after else { throw RemoteError.network }
        return Self.snapshot(agents: after)
      }
      #expect(await model.grantWriting(to: "c", calendar: calendarId) == false)
      #expect(model.error == MenusModel.grantFailure)
      #expect(await gateway.menusArguments["agent_grant"] == nil)
    }
  }

  @Test func aRefusedGrantIsShown() async throws {
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus {
      guard $0 == "snapshot" else { throw RemoteError.forbidden }
      return Self.snapshot(agents: Self.agent(writable: false))
    }
    let model = try model(gateway)
    await model.load()
    #expect(await model.grantWriting(to: "c", calendar: calendarId) == false)
    #expect(model.error == MenusModel.grantFailure)
    #expect(!model.busy)
  }

  /// Réponse perdue : le droit relu fait foi, sans message d'échec.
  @Test func aLostAnswerIsReadAgain() async throws {
    let given = OSAllocatedUnfairLock(initialState: false)
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus {
      guard $0 == "snapshot" else {
        given.withLock { $0 = true }
        throw RemoteError.network
      }
      return Self.snapshot(agents: Self.agent(writable: given.withLock { $0 }))
    }
    let model = try model(gateway)
    await model.load()
    #expect(await model.grantWriting(to: "c", calendar: calendarId))
    #expect(model.error == nil)
    #expect(!model.isGranting)
  }

  /// Second appui pendant la relecture : un seul envoi, aucune fausse erreur.
  @Test func aSecondTapIsIgnored() async throws {
    let sent = OSAllocatedUnfairLock(initialState: 0)
    let gateway = ScriptedSyncGateway()
    await gateway.setMenus {
      if $0 == "agent_grant" { sent.withLock { $0 += 1 } }
      return $0 == "snapshot" ? Self.snapshot(agents: Self.agent(writable: false)) : Data("{}".utf8)
    }
    let model = try model(gateway)
    await model.load()
    async let first = model.grantWriting(to: "c", calendar: calendarId)
    async let second = model.grantWriting(to: "c", calendar: calendarId)
    let results = await [first, second]
    #expect(results.count { $0 } == 1)
    #expect(sent.withLock { $0 } == 1)
    #expect(model.error == nil)
  }

  // MARK: - Premiers plats

  /// Premier affichage ou changement de calendrier : la semaine ne bouge pas.
  @Test func onlyAKnownEmptyCalendarHasFirstMeals() throws {
    let empty = try JSONDecoder().decode(MenuSnapshot.self, from: Self.snapshot(agents: nil))
    let shown = CalendarMeals(empty, calendarId: calendarId)
    #expect(shown.areFirst(after: shown))
    #expect(!shown.areFirst(after: CalendarMeals(MenuSnapshot(), calendarId: calendarId)))
    #expect(!shown.areFirst(after: CalendarMeals(MenuSnapshot(), calendarId: nil)))
    #expect(!shown.areFirst(after: CalendarMeals(empty, calendarId: UUID(uuidString: Self.other))))
  }

  // MARK: - Connexion confirmée

  @Test(
    arguments: [
      (true, "delivered", nil), (false, "delivered", "Claude peut lire vos menus, sans les modifier."),
      (false, "approved", nil),
    ] as [(Bool, String, String?)])
  func aReadOnlyConnectionSaysSo(writable: Bool, state: String, text: String?) async {
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { body in
      let action = (try JSONSerialization.jsonObject(with: body) as? [String: Any])?["action"] as? String
      switch action {
      case "claim":
        return Data(
          #"{"attempt_id":"a","client_name":"Claude","redirect_host":"claude.ai","scope":"","already_consented":false,"grants":[],"expires_in":0}"#
            .utf8)
      case "decide": return Data(#"{"state":"approved"}"#.utf8)
      default: return Data(#"{"state":"\#(state)"}"#.utf8)
      }
    }
    await model.claim(calendars: [])
    model.rights = [calendarId: writable]
    await model.decide(approve: true)
    #expect(model.readOnlyText == nil)
    await model.followDelivery(every: .zero)
    #expect(model.readOnlyText == text)
  }

  /// Réponse perdue, puis droits changés : le serveur a gardé l'un des deux envois, rien n'est affirmé.
  @Test(arguments: [(true, true, true), (true, false, nil), (false, true, nil)] as [(Bool, Bool, Bool?)])
  func aDoubtfulWritingIsNotClaimed(first: Bool, second: Bool, expected: Bool?) async {
    let decisions = OSAllocatedUnfairLock(initialState: 0)
    let model = PairingModel(secret: PairingSecret(claimSecret: nil, code: "7K3M9QXZ")) { body in
      let action = (try JSONSerialization.jsonObject(with: body) as? [String: Any])?["action"] as? String
      switch action {
      case "claim":
        return Data(
          #"{"attempt_id":"a","client_name":"Claude","redirect_host":"claude.ai","scope":"","already_consented":false,"grants":[],"expires_in":60}"#
            .utf8)
      case "decide":
        let count = decisions.withLock { value -> Int in
          value += 1
          return value
        }
        guard count > 1 else { throw RemoteError.network }
        return Data(#"{"state":"approved"}"#.utf8)
      default: return Data(#"{"state":"delivered"}"#.utf8)
      }
    }
    await model.claim(calendars: [])
    model.rights = [calendarId: first]
    await model.decide(approve: true)
    model.rights = [calendarId: second]
    await model.decide(approve: true)
    await model.followDelivery(every: .zero)
    #expect(model.delivery == .delivered)
    #expect(model.grantsWriting == expected)
    #expect(model.readOnlyText == nil)
  }
}
