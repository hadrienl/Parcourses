import Foundation
import Testing

@testable import Parcourses

private final class RecipeTimesBundleToken {}

/// Fichier de `shared/test-vectors/recipe-times/`, copié dans le bundle de test.
nonisolated struct RecipeTimesVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data
  var testDescription: String { name }

  static let all: [RecipeTimesVectorFile] = {
    guard
      let directory = Bundle(for: RecipeTimesBundleToken.self).url(forResource: "recipe-times", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { RecipeTimesVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// Temps de recette et rappel « à lancer la veille » (#225) : vecteurs communs avec Android, puis affichage.
struct RecipeTimesTests {
  // MARK: - Vecteurs

  @Test func everyFunctionOfTheVectorsIsKnown() throws {
    let functions = try RecipeTimesVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(Set(functions) == ["durationText", "recipeTimes", "startsToday", "startReminders", "stepDuration"])
  }

  @Test(arguments: RecipeTimesVectorFile.all)
  func vectorFileMatches(_ file: RecipeTimesVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let function = try #require(object["function"] as? String)
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      let actual = try Self.canonical(Self.run(function, input))
      let expected = try Self.canonical(try #require(testCase["expected"]))
      #expect(actual == expected, "\(file.name) « \(name) »")
    }
  }

  private static func run(_ function: String, _ input: [String: Any]) -> Any {
    func optional(_ value: Any?) -> Any { value ?? NSNull() }
    switch function {
    case "durationText":
      let minutes = RecipeDuration.minutes(input["iso"] as? String)
      return [
        "minutes": optional(minutes), "text": optional(minutes.map(RecipeDuration.text)),
        "spoken": optional(minutes.map(RecipeDuration.spoken)),
      ]
    case "recipeTimes":
      let t = times(input)
      return [
        "prepMinutes": optional(t.prepMinutes), "cookMinutes": optional(t.cookMinutes),
        "totalMinutes": optional(t.totalMinutes), "waitMinutes": optional(t.waitMinutes),
        "activeMinutes": optional(t.activeMinutes), "startDaysBefore": optional(t.startDaysBefore),
        "startLabel": optional(t.startDaysBefore.map(RecipeStart.startLabel)),
      ]
    case "stepDuration":
      return optional(
        RecipeStepDuration.seconds(
          timeRequired: input["timeRequired"] as? String, text: input["text"] as? String ?? ""))
    case "startsToday":
      return RecipeStart.startsToday(today: input["today"] as? String ?? "", entries: entries(input)).map(notice)
    default:
      return RecipeStart.startReminders(now: input["now"] as? String ?? "", entries: entries(input)).map {
        notice($0.notice).merging(["id": $0.id, "fireAt": $0.fireAt, "title": $0.title]) { $1 }
      }
    }
  }

  private static func times(_ input: [String: Any]) -> RecipeTimes {
    RecipeTimes(
      prepTime: input["prepTime"] as? String, cookTime: input["cookTime"] as? String,
      totalTime: input["totalTime"] as? String)
  }

  private static func entries(_ input: [String: Any]) -> [RecipeStart.Entry] {
    (input["entries"] as? [[String: Any]] ?? []).map {
      RecipeStart.Entry(
        entryId: $0["entryId"] as? String ?? "", date: $0["date"] as? String ?? "", name: $0["name"] as? String ?? "",
        times: times($0))
    }
  }

  private static func notice(_ n: RecipeStart.Notice) -> [String: Any] {
    ["entryId": n.entryId, "startDate": n.startDate, "banner": n.banner, "body": n.body]
  }

  /// JSON aux clés triées : compare un résultat calculé et une valeur attendue sans dépendre de l'ordre des clés.
  private static func canonical(_ value: Any) throws -> String {
    let data = try JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed])
    return String(decoding: data, as: UTF8.self)
  }

  // MARK: - Affichage

  @Test func chipsOfAMarinatedDish() {
    let chips = RecipeTimes(prepTime: "PT20M", cookTime: "PT15M", totalTime: "PT12H35M").chips
    #expect(
      chips.map(\.text) == [
        "À table en 12 h 35", "Prép. 20 min", "Cuisson 15 min", "Attente 12 h", "À lancer la veille",
      ])
    #expect(chips.first?.spoken == "À table en 12 heures 35 minutes")
    #expect(chips.filter(\.emphasized).count == 2)
  }

  @Test func chipsWithoutCookingOrTimes() {
    #expect(
      RecipeTimes(prepTime: "PT10M", cookTime: "PT0M", totalTime: "PT10M").chips.map(\.text) == [
        "À table en 10 min", "Prép. 10 min", "Sans cuisson",
      ])
    #expect(RecipeTimes(prepTime: nil, cookTime: nil, totalTime: nil).chips.isEmpty)
  }

  @Test func reminderDateComponentsAreLocal() throws {
    let components = try #require(RecipeStartReminders.components("2026-12-14T18:00"))
    #expect(components.year == 2026 && components.month == 12 && components.day == 14)
    #expect(components.hour == 18 && components.minute == 0)
    #expect(RecipeStartReminders.components("demain") == nil)
  }

  @Test func localStampFollowsTheCalendarTimeZone() throws {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = try #require(TimeZone(identifier: "Europe/Paris"))
    let instant = try #require(ISO8601DateFormatter().date(from: "2026-12-14T17:30:00Z"))
    #expect(RecipeStart.localStamp(instant, calendar: calendar) == "2026-12-14T18:30")
    #expect(RecipeStart.localDay(instant, calendar: calendar) == "2026-12-14")
  }

  /// iPhone réglé sur le calendrier bouddhiste : l'année reste grégorienne, sinon tous les rappels semblent passés.
  @Test func localStampStaysGregorian() throws {
    var calendar = Calendar(identifier: .buddhist)
    calendar.timeZone = try #require(TimeZone(identifier: "Europe/Paris"))
    let instant = try #require(ISO8601DateFormatter().date(from: "2026-12-14T17:30:00Z"))
    #expect(RecipeStart.localStamp(instant, calendar: calendar) == "2026-12-14T18:30")
    #expect(RecipeStartReminders.components("2026-12-14T18:00")?.calendar?.identifier == .gregorian)
  }

  /// Vue jour : « aujourd'hui », « demain » et « ce soir » seulement pour le jour en cours.
  @Test func bannerNamesTheDayShown() {
    let entries = [
      RecipeStart.Entry(
        entryId: "a", date: "2026-12-18", name: "Bœuf mariné",
        times: RecipeTimes(prepTime: nil, cookTime: nil, totalTime: "PT12H"))
    ]
    let today = RecipeStart.banner(day: "2026-12-17", today: "2026-12-17", entries: entries)
    #expect(today?.title == "À lancer aujourd’hui")
    #expect(today?.lines.map(\.text) == ["Pour demain : Bœuf mariné, à lancer ce soir"])
    let ahead = RecipeStart.banner(day: "2026-12-17", today: "2026-12-14", entries: entries)
    #expect(ahead?.title == "À lancer ce jour-là")
    #expect(ahead?.lines == [.init(entryId: "a", text: "Pour vendredi : Bœuf mariné")])
    #expect(RecipeStart.banner(day: "2026-12-17", today: "2026-12-18", entries: entries) == nil)
    #expect(RecipeStart.banner(day: "2026-12-16", today: "2026-12-14", entries: entries) == nil)
  }
}
