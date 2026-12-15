import Foundation

// Textes et calculs des écrans Menus, vue jour et carte « Aujourd'hui » (#202, lot 3). Fonctions pures, à reprendre
// telles quelles sur Android (mêmes noms).

/// Durées des recettes : `prepTime` et `cookTime` du contrat `menu-recipe-v1`, en ISO 8601 limité aux heures,
/// minutes et secondes (`^PT[0-9HMS.]+$` : `PT20M`, `PT1H5M`, `PT90S`).
nonisolated enum RecipeDuration {
  /// Minutes d'une durée, arrondies à la minute supérieure. `nil` si la valeur manque, est illisible ou nulle.
  static func minutes(_ iso: String?) -> Int? {
    seconds(iso).map { Int(($0 / 60).rounded(.up)) }
  }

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
    // Plafond de 100 h : au-delà, valeur aberrante (et conversion en `Int` impossible pour les plus grandes).
    guard units > 0, number.isEmpty, seconds > 0, seconds <= RecipeDuration.maxSeconds else { return nil }
    return seconds
  }

  /// Durée la plus longue retenue : 100 heures.
  static let maxSeconds: Double = 100 * 3600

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

extension MenuRecipe {
  nonisolated var prepMinutes: Int? { RecipeDuration.minutes(prepTime) }
  nonisolated var cookMinutes: Int? { RecipeDuration.minutes(cookTime) }
  /// Préparation plus cuisson ; l'une seule si l'autre manque ; `nil` sans aucune.
  nonisolated var totalMinutes: Int? {
    switch (prepMinutes, cookMinutes) {
    case (nil, nil): nil
    case (let prep, let cook): (prep ?? 0) + (cook ?? 0)
    }
  }
}

/// Ligne d'informations d'un plat : durée et parts.
nonisolated enum DishMeta {
  /// « 2 parts », « 1 part », « Parts à préciser ».
  static func servings(_ servings: Double?) -> String {
    guard let servings else { return "Parts à préciser" }
    return "\(servings.formatted(.number.locale(HomeSummary.locale))) part\(servings > 1 ? "s" : "")"
  }

  /// Carte de plat : « 35 min · 4 parts ».
  static func compact(_ entry: MenuEntry) -> String {
    ([entry.recipe.totalMinutes.map(RecipeDuration.text)] + [servings(entry.servings)])
      .compactMap { $0 }.joined(separator: " · ")
  }

  /// Vue jour : « Prép. 20 min · cuisson 30 min · 4 parts » ; une seule durée : « Cuisson 30 min · 4 parts ».
  static func detailed(_ entry: MenuEntry) -> String {
    var parts: [String] = []
    if let prep = entry.recipe.prepMinutes { parts.append("Prép. \(RecipeDuration.text(prep))") }
    if let cook = entry.recipe.cookMinutes {
      parts.append(parts.isEmpty ? "Cuisson \(RecipeDuration.text(cook))" : "cuisson \(RecipeDuration.text(cook))")
    }
    parts.append(servings(entry.servings))
    return parts.joined(separator: " · ")
  }

  /// Lecteur d'écran : « préparation 20 minutes, cuisson 30 minutes, 4 parts ».
  static func spoken(_ entry: MenuEntry, detailed: Bool = false) -> String {
    var parts: [String] = []
    if detailed {
      if let prep = entry.recipe.prepMinutes { parts.append("préparation \(RecipeDuration.spoken(prep))") }
      if let cook = entry.recipe.cookMinutes { parts.append("cuisson \(RecipeDuration.spoken(cook))") }
    } else if let total = entry.recipe.totalMinutes {
      parts.append(RecipeDuration.spoken(total))
    }
    parts.append(servings(entry.servings))
    return parts.joined(separator: ", ")
  }
}

/// Ingrédients d'une recette qui ont une photo standard (#182) : ceux qui composent la vignette du plat
/// (`kitchen.photo.dishComposite`), dans l'ordre de la recette, sans doublon de photo, au plus trois.
nonisolated enum DishPhotos {
  struct Photo: Equatable {
    let key: String
    let name: String
  }

  static let limit = 3

  static func photos(for recipe: MenuRecipe, key: (String) -> String? = StandardPhotos.key(for:)) -> [Photo] {
    var seen = Set<String>()
    var photos: [Photo] = []
    for ingredient in recipe.recipeIngredient {
      guard photos.count < limit, let photo = key(ingredient.name), seen.insert(photo).inserted else { continue }
      photos.append(Photo(key: photo, name: ingredient.name))
    }
    return photos
  }

  /// « Ingrédients principaux : courgettes, emmental râpé, œufs » ; `nil` sans photo.
  static func spoken(_ photos: [Photo]) -> String? {
    guard !photos.isEmpty else { return nil }
    return "Ingrédients principaux : "
      + photos.map { $0.name.lowercased(with: HomeSummary.locale) }
      .joined(separator: ", ")
  }
}

/// Un jour de l'écran Menus et de la vue jour.
struct MenuDay: Identifiable, Equatable {
  /// Jour au format des menus (`yyyy-MM-dd`).
  let id: String
  let date: Date
  let isToday: Bool
  let isPast: Bool
  /// Plats du calendrier choisi, dans l'ordre du calendrier.
  let entries: [MenuEntry]

  static func == (a: MenuDay, b: MenuDay) -> Bool {
    a.id == b.id && a.isToday == b.isToday && a.entries.map(\.id) == b.entries.map(\.id)
  }
}

/// Semaines de l'écran Menus, du lundi au dimanche (comme la bande de l'accueil), et textes des jours.
enum MenuWeek {
  /// Calendrier français, semaine du lundi, dans le fuseau donné.
  /// Toujours grégorien, quel que soit le calendrier de l'appareil : les jours des menus sont des dates ISO.
  static func calendar(_ base: Calendar = .current) -> Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = base.timeZone
    calendar.locale = HomeSummary.locale
    calendar.firstWeekday = 2
    return calendar
  }

  /// Lundi de la semaine qui contient `date`, à minuit.
  static func start(of date: Date, calendar base: Calendar = .current) -> Date {
    let calendar = calendar(base)
    let day = calendar.startOfDay(for: date)
    return calendar.dateInterval(of: .weekOfYear, for: day)?.start ?? day
  }

  /// Date d'un jour des menus (`yyyy-MM-dd`), à minuit dans le fuseau du calendrier.
  static func date(_ day: String, calendar: Calendar = .current) -> Date? {
    let parts = day.split(separator: "-").compactMap { Int($0) }
    guard parts.count == 3 else { return nil }
    return calendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
  }

  /// Jour d'après (`offset` = 1) ou d'avant (−1), au format des menus.
  static func day(_ day: String, offset: Int, calendar: Calendar = .current) -> String {
    guard let date = date(day, calendar: calendar),
      let moved = calendar.date(byAdding: .day, value: offset, to: date)
    else { return day }
    return HomeSummary.dayString(moved, calendar: calendar)
  }

  /// Un jour, avec ses plats du calendrier choisi.
  static func menuDay(
    _ date: Date, snapshot: MenuSnapshot, calendarId: UUID?, today: Date, calendar base: Calendar = .current
  ) -> MenuDay {
    let calendar = calendar(base)
    let day = calendar.startOfDay(for: date)
    let todayStart = calendar.startOfDay(for: today)
    let id = HomeSummary.dayString(day, calendar: calendar)
    return MenuDay(
      id: id, date: day, isToday: day == todayStart, isPast: day < todayStart,
      entries: HomeSummary.tonight(in: snapshot, calendarId: calendarId, day: id))
  }

  /// Les sept jours de la semaine qui commence à `start`.
  static func days(
    from start: Date, snapshot: MenuSnapshot, calendarId: UUID?, today: Date, calendar base: Calendar = .current
  ) -> [MenuDay] {
    let calendar = calendar(base)
    return (0..<7).compactMap { offset in
      calendar.date(byAdding: .day, value: offset, to: start).map {
        menuDay($0, snapshot: snapshot, calendarId: calendarId, today: today, calendar: calendar)
      }
    }
  }

  /// « Cette semaine », « Semaine prochaine », « Semaine dernière », sinon « Semaine du 15 décembre ».
  static func title(start: Date, today: Date, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    let current = self.start(of: today, calendar: calendar)
    let weeks = calendar.dateComponents([.day], from: current, to: start).day.map { Int(($0 as Int) / 7) }
    switch weeks {
    case 0: return "Cette semaine"
    case 1: return "Semaine prochaine"
    case -1: return "Semaine dernière"
    default: return "Semaine du \(start.formatted(style(calendar).day().month(.wide)))"
    }
  }

  /// « 8 – 14 décembre », « 29 décembre – 4 janvier ».
  static func range(start: Date, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    let end = calendar.date(byAdding: .day, value: 6, to: start) ?? start
    let endText = end.formatted(style(calendar).day().month(.wide))
    let sameMonth = calendar.component(.month, from: start) == calendar.component(.month, from: end)
    let startText =
      sameMonth
      ? "\(calendar.component(.day, from: start))"
      : start.formatted(
        style(calendar).day().month(.wide))
    return "\(startText) – \(endText)"
  }

  /// Pour le lecteur d'écran : « du 8 au 14 décembre ».
  static func spokenRange(start: Date, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    let end = calendar.date(byAdding: .day, value: 6, to: start) ?? start
    return
      "du \(start.formatted(style(calendar).day().month(.wide))) au \(end.formatted(style(calendar).day().month(.wide)))"
  }

  /// Titre d'un jour dans la semaine : « Mercredi 10 ».
  static func dayTitle(_ date: Date, calendar base: Calendar = .current) -> String {
    capitalized(date.formatted(style(calendar(base)).weekday(.wide).day()))
  }

  /// Nom complet : « mercredi 10 décembre ».
  static func fullName(_ date: Date, calendar base: Calendar = .current) -> String {
    date.formatted(style(calendar(base)).weekday(.wide).day().month(.wide))
  }

  /// Sous le grand numéro de la vue jour : « Jeudi · décembre ».
  static func daySubtitle(_ date: Date, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    let weekday = date.formatted(style(calendar).weekday(.wide))
    let month = date.formatted(style(calendar).month(.wide))
    return "\(capitalized(weekday)) · \(month)"
  }

  /// « 1 plat », « 2 plats ».
  static func dishCount(_ count: Int) -> String {
    "\(count) plat\(count > 1 ? "s" : "")"
  }

  /// Sous le titre de la vue jour : « 2 plats · courses faites » quand tous les plats sont prêts ; « Soirée libre »
  /// sans plat.
  static func dayMeta(_ entries: [MenuEntry]) -> String {
    guard !entries.isEmpty else { return "Soirée libre" }
    let count = dishCount(entries.count)
    return entries.allSatisfy(\.ready) ? "\(count) · courses faites" : count
  }

  /// Jours passés repliés : « Lundi · 1 plat », « Lun. et mar. · 2 plats », « Lun. au jeu. · 0 plat ».
  static func pastSummary(_ days: [MenuDay], calendar base: Calendar = .current) -> String {
    guard let first = days.first, let last = days.last else { return "" }
    let calendar = calendar(base)
    let short = { (date: Date) in date.formatted(style(calendar).weekday(.abbreviated)) }
    let names: String
    switch days.count {
    case 1: names = capitalized(first.date.formatted(style(calendar).weekday(.wide)))
    case 2: names = "\(capitalized(short(first.date))) et \(short(last.date))"
    default: names = "\(capitalized(short(first.date))) au \(short(last.date))"
    }
    return "\(names) · \(dishCount(days.reduce(0) { $0 + $1.entries.count }))"
  }

  /// Plat suivant du même calendrier pour la fin de recette : après celui-ci dans l'ordre du calendrier (jour, puis
  /// position), et pas avant aujourd'hui (une recette d'hier cuisinée en retard ne propose pas un plat passé).
  static func next(after entry: MenuEntry, in snapshot: MenuSnapshot, today: String) -> MenuEntry? {
    snapshot.entries
      .filter {
        $0.calendarId == entry.calendarId && ($0.date, $0.position) > (entry.date, entry.position) && $0.date >= today
      }
      .min { ($0.date, $0.position) < ($1.date, $1.position) }
  }

  /// Surtitre du plat suivant, par rapport à aujourd'hui, comme la carte « Aujourd'hui » de l'accueil : « Aujourd'hui »,
  /// « Demain soir », sinon « Jeudi 11 ».
  static func upNextTitle(_ next: MenuEntry, today: String, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    if next.date == today { return "Aujourd'hui" }
    if next.date == day(today, offset: 1, calendar: calendar) { return "Demain soir" }
    return date(next.date, calendar: calendar).map { dayTitle($0, calendar: calendar) } ?? next.date
  }

  /// Période d'une liste de courses préparée : « Du 8 au 14 décembre ».
  static func period(start: String, end: String, calendar base: Calendar = .current) -> String {
    let calendar = calendar(base)
    guard let from = date(start, calendar: calendar), let to = date(end, calendar: calendar) else {
      return "Du \(start) au \(end)"
    }
    let sameMonth = calendar.component(.month, from: from) == calendar.component(.month, from: to)
    let fromText =
      sameMonth
      ? "\(calendar.component(.day, from: from))"
      : from.formatted(
        style(calendar).day().month(.wide))
    return "Du \(fromText) au \(to.formatted(style(calendar).day().month(.wide)))"
  }

  private static func style(_ calendar: Calendar) -> Date.FormatStyle {
    var style = Date.FormatStyle(date: .omitted, time: .omitted, locale: HomeSummary.locale, calendar: calendar)
    style.timeZone = calendar.timeZone
    return style
  }

  private static func capitalized(_ text: String) -> String {
    text.prefix(1).uppercased() + text.dropFirst()
  }
}
