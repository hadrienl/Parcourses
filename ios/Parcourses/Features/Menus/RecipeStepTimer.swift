import Foundation

nonisolated enum RecipeStepDuration {
  private static let structured = #"\APT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?\z"#
  private static let token = try! NSRegularExpression(
    pattern: #"(?<![\p{L}\p{N}.,+−-])([0-9]+)\h*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\p{L}\p{N}])"#)
  private static let rangePrefix = #"[0-9]\h*(?:à|a|et|ou|[-–—/])\h*$"#
  private static let units = ["H", "M", "S"]

  static func seconds(timeRequired: String?, text: String) -> Int? {
    if let timeRequired, timeRequired.range(of: structured, options: .regularExpression) != nil,
      let seconds = RecipeDuration.seconds(timeRequired), seconds > 0
    {
      return Int(seconds.rounded(.up))
    }

    let text = text.lowercased()
    let matches = token.matches(in: text, range: NSRange(text.startIndex..., in: text))
    guard let first = matches.first, let firstRange = Range(first.range, in: text),
      text[..<firstRange.lowerBound].range(of: rangePrefix, options: .regularExpression) == nil
    else { return nil }
    var iso = "PT"
    var previousUnit = -1
    var end = firstRange.lowerBound
    for match in matches {
      guard let range = Range(match.range, in: text),
        let number = Range(match.range(at: 1), in: text),
        let unitName = Range(match.range(at: 2), in: text)
      else { return nil }
      let unit = unitIndex(text[unitName])
      guard unit > previousUnit, text[end..<range.lowerBound].allSatisfy(\.isWhitespace)
      else { return nil }
      iso += text[number] + units[unit]
      previousUnit = unit
      end = range.upperBound
    }
    return RecipeDuration.seconds(iso).flatMap { $0 > 0 ? Int($0) : nil }
  }

  private static func unitIndex(_ unit: Substring) -> Int {
    if unit.hasPrefix("h") { return 0 }
    if unit.hasPrefix("m") { return 1 }
    return 2
  }
}

/// Échéance locale sérialisable. Une instance identifie une seule mise en route.
nonisolated struct RecipeStepTimer: Codable, Equatable, Sendable {
  let id: UUID
  let durationSeconds: Int
  let endsAt: Date

  init(durationSeconds: Int, now: Date, id: UUID = UUID()) {
    self.id = id
    self.durationSeconds = durationSeconds
    self.endsAt = now.addingTimeInterval(Double(durationSeconds))
  }

  func remainingSeconds(at now: Date) -> Int {
    Int(min(Double(durationSeconds), max(0, endsAt.timeIntervalSince(now))).rounded(.up))
  }

  func elapsedFraction(at now: Date) -> Double {
    1 - min(1, max(0, endsAt.timeIntervalSince(now) / Double(durationSeconds)))
  }

  static func isDue(_ id: UUID, current: Self?, at now: Date) -> Bool {
    guard let current, current.id == id else { return false }
    return current.endsAt <= now
  }
}
