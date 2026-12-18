import Foundation

// Temps d'une recette et rappel « à lancer la veille » (#225). Fonctions pures, mêmes noms qu'Android ; règles et
// vecteurs : shared/reference/recipe_times.ts, shared/test-vectors/recipe-times/.

/// Durées ISO 8601 `PT…H…M…S` des recettes (`prepTime`, `cookTime`, `totalTime`).
nonisolated enum RecipeDuration {
  /// Plafond de lecture : 100 h, comme `menus.recipe_minutes` en base.
  static let maxMinutes = 6000

  /// Minutes d'une durée, arrondies à la minute supérieure. Lecture tolérante (secondes et décimales des recettes
  /// antérieures à #225) ; `nil` si la valeur manque, est illisible ou dépasse 100 h. `PT0M` vaut 0.
  static func minutes(_ iso: String?) -> Int? {
    seconds(iso).map { Int(($0 / 60).rounded(.up)) }
  }

  /// Secondes d'une durée, lues comme `minutes` : base des minuteurs d'étape (#229). `PT0M` vaut 0.
  static func seconds(_ iso: String?) -> Double? {
    guard let iso, iso.hasPrefix("PT") else { return nil }
    var seconds = 0.0
    var number = ""
    var units = 0
    for character in iso.dropFirst(2) {
      if ("0"..."9").contains(character) || character == "." {
        number.append(character)
        continue
      }
      guard let value = Double(number) else { return nil }
      switch character {
      case "H": seconds += value * 3600
      case "M": seconds += value * 60
      case "S": seconds += value
      default: return nil
      }
      number = ""
      units += 1
    }
    guard units > 0, number.isEmpty, seconds <= Double(maxMinutes * 60) else { return nil }
    // Arrondies au millième, pour la minute ou la seconde supérieure : 1.1 × 3600 vaut 3960,0000000000005.
    return (seconds * 1000).rounded() / 1000
  }

  /// « 35 min », « 1 h », « 1 h 05 ».
  static func text(_ minutes: Int) -> String {
    guard minutes >= 60 else { return "\(minutes) min" }
    let rest = minutes % 60
    return rest == 0 ? "\(minutes / 60) h" : "\(minutes / 60) h \(String(format: "%02d", rest))"
  }

  /// Pour le lecteur d'écran : « 35 minutes », « 1 heure 5 minutes ».
  static func spoken(_ minutes: Int) -> String {
    let hours = minutes / 60
    let rest = minutes % 60
    var parts: [String] = []
    if hours > 0 { parts.append("\(hours) heure\(hours > 1 ? "s" : "")") }
    if rest > 0 || hours == 0 { parts.append("\(rest) minute\(rest > 1 ? "s" : "")") }
    return parts.joined(separator: " ")
  }
}

/// Temps calculés d'une recette.
nonisolated struct RecipeTimes: Equatable, Sendable {
  /// Préparation ; `nil` si absente ou nulle.
  let prepMinutes: Int?
  /// Cuisson ; 0 = sans cuisson ; `nil` si absente.
  let cookMinutes: Int?
  /// Avant de passer à table : `totalTime`, sinon préparation + cuisson ; `nil` sans aucun temps.
  let totalMinutes: Int?
  /// Attente (repos, marinade…), seulement si les trois temps sont connus.
  let waitMinutes: Int?
  /// Temps passé à cuisiner = préparation + cuisson ; `nil` s'il est nul.
  let activeMinutes: Int?
  /// Jours d'avance pour lancer la recette ; `nil` sous 8 h.
  let startDaysBefore: Int?

  /// Temps lus dans le JSON de la recette ; un `totalTime` plus court que préparation + cuisson est ignoré.
  init(prepTime: String?, cookTime: String?, totalTime: String?) {
    let prep = RecipeDuration.minutes(prepTime).flatMap { $0 > 0 ? $0 : nil }
    let cook = RecipeDuration.minutes(cookTime)
    let sum: Int? = prep == nil && cook == nil ? nil : (prep ?? 0) + (cook ?? 0)
    let given = RecipeDuration.minutes(totalTime)
    let total: Int? =
      if let given, given > 0, given >= (sum ?? 0) { given } else if let sum, sum > 0 { sum } else { nil }
    let wait = if let total, let prep, let cook { total - prep - cook } else { 0 }
    prepMinutes = prep
    cookMinutes = cook
    totalMinutes = total
    waitMinutes = wait > 0 ? wait : nil
    activeMinutes = sum.flatMap { $0 > 0 ? $0 : nil }
    startDaysBefore = RecipeStart.startDaysBefore(total)
  }
}

extension MenuRecipe {
  nonisolated var times: RecipeTimes { RecipeTimes(prepTime: prepTime, cookTime: cookTime, totalTime: totalTime) }
  nonisolated var prepMinutes: Int? { times.prepMinutes }
  nonisolated var cookMinutes: Int? { times.cookMinutes }
  /// Avant de passer à table (#225) : `totalTime`, sinon préparation + cuisson.
  nonisolated var totalMinutes: Int? { times.totalMinutes }
}

/// Puce de temps : texte affiché, texte lu, symbole, mise en avant.
nonisolated struct TimeChip: Equatable, Sendable {
  let text: String
  let spoken: String
  let systemImage: String
  var emphasized = false
}

extension RecipeTimes {
  /// Puces de la fiche : « À table en 1 h 05 » en tête, puis « Prép. 20 min », « Cuisson 30 min » ou « Sans
  /// cuisson », « Attente 15 min » s'il y en a une, et « À lancer la veille » à partir de 8 h.
  nonisolated var chips: [TimeChip] {
    var chips: [TimeChip] = []
    if let totalMinutes {
      chips.append(
        TimeChip(
          text: "À table en \(RecipeDuration.text(totalMinutes))",
          spoken: "À table en \(RecipeDuration.spoken(totalMinutes))", systemImage: "fork.knife", emphasized: true))
    }
    if let prepMinutes {
      chips.append(
        TimeChip(
          text: "Prép. \(RecipeDuration.text(prepMinutes))",
          spoken: "Préparation \(RecipeDuration.spoken(prepMinutes))", systemImage: "clock"))
    }
    if let cookMinutes {
      chips.append(
        cookMinutes == 0
          ? TimeChip(text: "Sans cuisson", spoken: "Sans cuisson", systemImage: "flame")
          : TimeChip(
            text: "Cuisson \(RecipeDuration.text(cookMinutes))",
            spoken: "Cuisson \(RecipeDuration.spoken(cookMinutes))", systemImage: "flame"))
    }
    if let waitMinutes {
      chips.append(
        TimeChip(
          text: "Attente \(RecipeDuration.text(waitMinutes))",
          spoken: "Attente \(RecipeDuration.spoken(waitMinutes))", systemImage: "hourglass"))
    }
    if let startDaysBefore {
      let label = RecipeStart.startLabel(startDaysBefore)
      chips.append(TimeChip(text: label, spoken: label, systemImage: "moon.stars", emphasized: true))
    }
    return chips
  }
}

/// Rappel « à lancer la veille » : puce, bandeau et notifications locales.
nonisolated enum RecipeStart {
  /// Seuil : un total d'au moins 8 h se lance un jour avant.
  static let thresholdMinutes = 8 * 60
  /// Heure du rappel, le jour du lancement (heure locale).
  static let reminderHour = 18
  /// Nombre de rappels programmés au plus (iOS en garde 64 en attente par app).
  static let maxReminders = 20

  /// 1 (la veille) de 8 h à 26 h, soit un lancement la veille à 18 h pour un repas vers 20 h le lendemain ; un jour
  /// de plus par tranche de 24 h au-delà. `nil` sous 8 h.
  static func startDaysBefore(_ totalMinutes: Int?) -> Int? {
    guard let totalMinutes, totalMinutes >= thresholdMinutes else { return nil }
    return 1 + max(0, Int((Double(totalMinutes - 26 * 60) / (24 * 60)).rounded(.up)))
  }

  /// « À lancer la veille », « À lancer l'avant-veille », « À lancer 3 jours avant ».
  static func startLabel(_ days: Int) -> String {
    switch days {
    case ...1: "À lancer la veille"
    case 2: "À lancer l'avant-veille"
    default: "À lancer \(days) jours avant"
    }
  }

  private static let calendar: Calendar = {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC")!
    return calendar
  }()
  private static let weekdays = ["dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"]

  private static func day(_ date: String) -> Date? {
    let parts = date.split(separator: "-").compactMap { Int($0) }
    guard parts.count == 3 else { return nil }
    return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
  }

  private static func text(_ date: Date) -> String {
    let c = calendar.dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0)
  }

  /// Jour civil `YYYY-MM-DD` décalé de `delta` jours, sans fuseau ; `nil` si la date est illisible.
  static func addDays(_ date: String, _ delta: Int) -> String? {
    day(date).flatMap { calendar.date(byAdding: .day, value: delta, to: $0) }.map(text)
  }

  /// « demain » si le repas est le lendemain de `from`, sinon le jour de la semaine (« jeudi »).
  static func mealDayText(from: String, meal: String) -> String {
    addDays(from, 1) == meal ? "demain" : weekday(meal)
  }

  /// Jour de la semaine (« jeudi ») ; la date telle quelle si elle est illisible.
  private static func weekday(_ date: String) -> String {
    day(date).map { weekdays[calendar.component(.weekday, from: $0) - 1] } ?? date
  }

  /// Plat du calendrier vu par le rappel.
  struct Entry: Equatable, Sendable {
    let entryId: String
    /// Jour du repas, `YYYY-MM-DD`.
    let date: String
    let name: String
    let times: RecipeTimes

    init(entryId: String, date: String, name: String, times: RecipeTimes) {
      self.entryId = entryId
      self.date = date
      self.name = name
      self.times = times
    }

    init(_ entry: MenuEntry) {
      self.init(entryId: entry.id.uuidString, date: entry.date, name: entry.recipe.name, times: entry.recipe.times)
    }
  }

  struct Notice: Equatable, Sendable {
    let entryId: String
    /// Jour où lancer la recette, `YYYY-MM-DD`.
    let startDate: String
    /// « Pour demain : Bœuf mariné, à lancer ce soir ».
    let banner: String
    /// « À lancer ce soir, pour demain : 12 h 35 avant de passer à table ».
    let body: String
  }

  struct Reminder: Equatable, Sendable {
    let notice: Notice
    /// Identifiant de la notification : `recipe-start-<entryId>`.
    let id: String
    /// Déclenchement, heure locale `YYYY-MM-DDTHH:MM`.
    let fireAt: String
    /// Titre : le nom du plat.
    let title: String
  }

  /// Préfixe des identifiants des notifications de rappel.
  static let idPrefix = "recipe-start-"

  private static func notice(_ entry: Entry) -> Notice? {
    guard let days = entry.times.startDaysBefore, let total = entry.times.totalMinutes,
      let startDate = addDays(entry.date, -days)
    else { return nil }
    let day = mealDayText(from: startDate, meal: entry.date)
    return Notice(
      entryId: entry.entryId, startDate: startDate, banner: "Pour \(day) : \(entry.name), à lancer ce soir",
      body: "À lancer ce soir, pour \(day) : \(RecipeDuration.text(total)) avant de passer à table")
  }

  /// Plats à lancer `today`, dans l'ordre reçu (jour puis position du plat).
  static func startsToday(today: String, entries: [Entry]) -> [Notice] {
    entries.compactMap(notice).filter { $0.startDate == today }
  }

  /// Bandeau d'un jour affiché : son titre, et le texte de chaque plat à lancer ce jour-là.
  struct Banner: Equatable, Sendable {
    let title: String
    /// Texte par plat, dans l'ordre reçu.
    let lines: [Line]

    struct Line: Equatable, Sendable {
      let entryId: String
      let text: String
    }
  }

  /// Bandeau de `day`, vu `today`. « Ce soir » et « demain » ne valent que pour aujourd'hui : un jour à venir (vue jour)
  /// nomme le jour du repas. `nil` pour un jour passé ou sans plat à lancer.
  static func banner(day: String, today: String, entries: [Entry]) -> Banner? {
    guard day >= today else { return nil }
    let notices = startsToday(today: day, entries: entries)
    guard !notices.isEmpty else { return nil }
    if day == today {
      return Banner(
        title: "À lancer aujourd’hui", lines: notices.map { Banner.Line(entryId: $0.entryId, text: $0.banner) })
    }
    let lines = entries.filter { entry in notices.contains { $0.entryId == entry.entryId } }
      .map { Banner.Line(entryId: $0.entryId, text: "Pour \(weekday($0.date)) : \($0.name)") }
    return Banner(title: "À lancer ce jour-là", lines: lines)
  }

  /// Rappels à programmer : à 18 h le jour du lancement, seulement s'il est encore à venir (`now`, heure locale
  /// `YYYY-MM-DDTHH:MM`). Triés par déclenchement puis ordre reçu ; au plus 20.
  static func startReminders(now: String, entries: [Entry]) -> [Reminder] {
    let hour = String(format: "T%02d:00", reminderHour)
    let reminders = entries.enumerated().compactMap { index, entry -> (Int, Reminder)? in
      guard let notice = notice(entry) else { return nil }
      return (
        index,
        Reminder(
          notice: notice, id: idPrefix + entry.entryId, fireAt: notice.startDate + hour, title: entry.name)
      )
    }
    return
      reminders
      .filter { $0.1.fireAt > now }
      .sorted { $0.1.fireAt == $1.1.fireAt ? $0.0 < $1.0 : $0.1.fireAt < $1.1.fireAt }
      .prefix(maxReminders)
      .map(\.1)
  }

  /// Heure locale `YYYY-MM-DDTHH:MM` d'un instant, pour `startReminders`. Comptée en grégorien dans le fuseau de
  /// `local`, même si l'appareil utilise un autre calendrier (bouddhiste, japonais…).
  static func localStamp(_ date: Date, calendar local: Calendar = .current) -> String {
    var gregorian = Calendar(identifier: .gregorian)
    gregorian.timeZone = local.timeZone
    let c = gregorian.dateComponents([.year, .month, .day, .hour, .minute], from: date)
    return String(format: "%04d-%02d-%02dT%02d:%02d", c.year ?? 0, c.month ?? 0, c.day ?? 0, c.hour ?? 0, c.minute ?? 0)
  }

  /// Jour local `YYYY-MM-DD` d'un instant, pour `startsToday`.
  static func localDay(_ date: Date, calendar local: Calendar = .current) -> String {
    String(localStamp(date, calendar: local).prefix(10))
  }
}
