import Foundation

/// Durée du minuteur d'une étape ; règles et vecteurs : `shared/test-vectors/recipe-times/005-step-duration.json`.
nonisolated enum RecipeStepDuration {
  private static let structured = #"\APT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?\z"#
  /// Nombre collé à l'unité d'avant : « 1h30min » se lit « 1h 30min ».
  private static let glued = #"([0-9]\h*(?:h|min))(?=[0-9])"#
  private static let token = try! NSRegularExpression(
    pattern: #"(?<![\p{L}\p{N}.,+−-])([0-9]+)\h*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\p{L}\p{N}])"#)
  /// Avant la durée : fourchette (« 5 à »), heure d'horloge (« à », « vers »), durée en lettres (« une heure et »).
  private static let misleadingPrefix =
    #"(?:[0-9]\h*(?:à|a|et|ou|[-–—−/])|(?:^|[^\p{L}])(?:à|vers)|\p{L}\h*(?:heures?|minutes?)(?:\h*et)?)\h*$"#
  /// Ce qui fait d'un nombre une température ou une quantité, pas une durée.
  private static let quantity = #"(?:[°º%×]|(?:x|fois|kg|g|mg|grammes?|ml|cl|dl|l|cm|mm|degr[ée]s?|c|f)(?!\p{L}))"#
  private static let notQuantity =
    #"(?![0-9]+(?:[.,][0-9]+)?(?:\h*(?:à|a|ou|[-–—−/])\h*[0-9]+)?\h*"# + quantity + ")"
  /// Minutes en lettres : « 1 heure trente ».
  private static let minuteWords = "cinq|dix|quinze|vingt|trente|quarante|cinquante"
  private static let numberWords =
    "deux|trois|quatre|six|sept|huit|neuf|onze|douze|treize|quatorze|seize|soixante|" + minuteWords
  /// « 30 » de « 1 h 30 » : deux chiffres, au plus 59, sans unité étrangère derrière.
  private static let trailingPart = try! NSRegularExpression(
    pattern: #"^\h*([0-5][0-9])(?![\p{L}\p{N}])(?![.,][0-9])(?!\h*(?:[/½¼¾]|"# + quantity + "))")
  /// Après la durée, ce qui la prolonge ou en fait une fourchette.
  private static let unreadSuffix =
    "^(?:"
    + [
      // « 1 h 5 », « 10 min - 15 », « 1 h et 30 »
      #"\h*(?:[0-9½¼¾⅓⅔⅛]|[-–—−/+]\h*[0-9]|et\h*[0-9½¼¾])"#,
      // « 1 h. 30 », mais pas « 10 min. 30 g de beurre »
      #"\h*\.\h*"# + notQuantity + #"(?:[0-5][0-9](?![0-9])|[0-9]/[0-9]|[½¼¾⅓⅔⅛])"#,
      // « 10 min (15 au four) »
      #"(?:\h*\.)?\h*\(\h*(?:[-–—−/+]\h*)?"# + notQuantity + "[0-9]",
      // « 10 min à 12 », « 10 min (ou 15) », mais pas « 45 min à 180 °C »
      #"(?:\h*[.,(])*\h*(?:(?:jusqu['’])?à|a|ou|voire|puis)\h*(?:"# + notQuantity + "[0-9½¼¾]|(?:" + numberWords
        + #")(?!\p{L}))"#,
      // « 1 heure trente », « 1 h et demie »
      #"(?:\h*\.)?\h*(?:et\h*)?(?:"# + minuteWords + #"|moins|demie?|(?:un\h+)?quart|trois(?:\h|-)+quarts)(?!\p{L})"#,
    ].joined(separator: "|") + ")"
  private static let units = ["H", "M", "S"]

  /// `timeRequired` positif prime ; sinon une seule durée explicite de `text`, ou `nil` dès qu'un doute subsiste.
  static func seconds(timeRequired: String?, text: String) -> Int? {
    if let timeRequired, timeRequired.range(of: structured, options: .regularExpression) != nil,
      let seconds = RecipeDuration.seconds(timeRequired), seconds > 0
    {
      return Int(seconds.rounded(.up))
    }

    let text = text.lowercased().replacingOccurrences(of: glued, with: "$1 ", options: .regularExpression)
    let matches = token.matches(in: text, range: NSRange(text.startIndex..., in: text))
    guard let first = matches.first, let firstRange = Range(first.range, in: text),
      text[..<firstRange.lowerBound].range(of: misleadingPrefix, options: .regularExpression) == nil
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
    var rest = String(text[end...])
    if previousUnit < units.count - 1,
      let part = trailingPart.firstMatch(in: rest, range: NSRange(rest.startIndex..., in: rest)),
      let range = Range(part.range, in: rest), let number = Range(part.range(at: 1), in: rest)
    {
      iso += rest[number] + units[previousUnit + 1]
      rest = String(rest[range.upperBound...])
    }
    guard rest.range(of: unreadSuffix, options: .regularExpression) == nil else { return nil }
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
  /// Titre et texte de l'alerte : le nom de la recette, l'étape terminée.
  let title: String
  let body: String
  /// Texte de l'étape au lancement : le minuteur survit à une recette modifiée s'il n'a pas changé.
  let step: String
  /// Calendrier du plat, pour ouvrir la recette depuis l'alerte (#243) ; `MenuFavorite.noCalendar` pour une copie
  /// favorite. Absent d'un minuteur lancé par une version antérieure.
  let calendarId: UUID?

  init(
    durationSeconds: Int, now: Date, id: UUID = UUID(), title: String = "", body: String = "", step: String = "",
    calendarId: UUID? = nil
  ) {
    self.id = id
    self.durationSeconds = durationSeconds
    self.endsAt = now.addingTimeInterval(Double(durationSeconds))
    self.title = title
    self.body = body
    self.step = step
    self.calendarId = calendarId
  }

  /// Textes absents d'un minuteur enregistré par une version d'essai : vides, sans perdre les coches.
  init(from decoder: any Decoder) throws {
    let container = try decoder.container(keyedBy: CodingKeys.self)
    id = try container.decode(UUID.self, forKey: .id)
    durationSeconds = try container.decode(Int.self, forKey: .durationSeconds)
    endsAt = try container.decode(Date.self, forKey: .endsAt)
    title = try container.decodeIfPresent(String.self, forKey: .title) ?? ""
    body = try container.decodeIfPresent(String.self, forKey: .body) ?? ""
    step = try container.decodeIfPresent(String.self, forKey: .step) ?? ""
    calendarId = try container.decodeIfPresent(UUID.self, forKey: .calendarId)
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

/// Minuteur arrêté parce que l'étape a changé, ou que la recette est partie (`removed`) : du menu, ou des favoris si le
/// minuteur venait d'une copie (`favorite`, #325). Annoncé à l'écran.
nonisolated struct RecipeStoppedTimer: Equatable, Identifiable, Sendable {
  let id: UUID
  let recipe: String
  let stepNumber: Int
  let removed: Bool
  var favorite = false

  var message: String {
    let reason =
      if !removed {
        "cette étape a été modifiée."
      } else if favorite {
        "cette recette n’est plus dans vos favoris."
      } else {
        "ce plat n’est plus au menu."
      }
    return "\(recipe), étape \(stepNumber) : \(reason)"
  }
}
