import Foundation

/// Un jour de la bande de la semaine (`WeekStrip`, #202).
struct WeekDay: Identifiable, Equatable {
  /// Jour au format des menus (`yyyy-MM-dd`).
  let id: String
  /// Initiale du jour (« L », « M »…), affichée.
  let letter: String
  /// Nom complet (« mercredi 10 décembre »), pour le lecteur d'écran.
  let fullName: String
  let number: Int
  let isToday: Bool
  let isPast: Bool
  /// Noms des plats du jour, dans l'ordre du calendrier.
  let dishes: [String]
  /// Recette du premier plat, pour la pastille du jour (vignette composée, #202 lot 3).
  var firstRecipe: MenuRecipe? = nil
}

/// Contenu de l'accueil (#202, lot 2), calculé à partir des données déjà présentes dans l'app : menus reçus du
/// serveur et listes locales. Fonctions pures, à reprendre telles quelles sur Android (`HomeSummary`).
enum HomeSummary {
  /// Français, quelle que soit la langue de l'appareil : l'app n'est pas localisée.
  nonisolated static let locale = Locale(identifier: "fr_FR")

  /// « Bonjour » de 5 h à 17 h 59, « Bonsoir » ensuite.
  static func greeting(hour: Int) -> String {
    (5..<18).contains(hour) ? "Bonjour" : "Bonsoir"
  }

  /// « Mercredi 10 décembre ».
  static func dateTitle(_ date: Date, calendar: Calendar = .current) -> String {
    var style = Date.FormatStyle(date: .omitted, time: .omitted, locale: locale, calendar: calendar).weekday(.wide)
      .day().month(.wide)
    style.timeZone = calendar.timeZone
    let text = date.formatted(style)
    return text.prefix(1).uppercased() + text.dropFirst()
  }

  /// Plats du soir : ceux du jour dans le calendrier choisi, dans l'ordre du calendrier.
  static func tonight(in snapshot: MenuSnapshot, calendarId: UUID?, day: String) -> [MenuEntry] {
    snapshot.entries
      .filter { $0.calendarId == calendarId && $0.date == day }
      .sorted { $0.position < $1.position }
  }

  /// Plats de la carte « Aujourd'hui » (#392) : les cuisinés passent à la fin, chaque groupe garde l'ordre du
  /// calendrier. Tous cuisinés, l'ordre ne change pas.
  static func cookedLast(_ dishes: [MenuEntry], cooked: Set<UUID>) -> [MenuEntry] {
    dishes.filter { !cooked.contains($0.id) } + dishes.filter { cooked.contains($0.id) }
  }

  /// Les sept jours de la semaine (lundi à dimanche) qui contient `date`, avec leurs plats.
  static func week(
    containing date: Date, snapshot: MenuSnapshot, calendarId: UUID?, calendar base: Calendar = .current
  ) -> [WeekDay] {
    var calendar = base
    calendar.locale = locale
    calendar.firstWeekday = 2
    let today = calendar.startOfDay(for: date)
    guard let start = calendar.dateInterval(of: .weekOfYear, for: today)?.start else { return [] }
    var letterStyle = Date.FormatStyle(locale: locale, calendar: calendar).weekday(.narrow)
    letterStyle.timeZone = calendar.timeZone
    var nameStyle = Date.FormatStyle(locale: locale, calendar: calendar).weekday(.wide).day().month(.wide)
    nameStyle.timeZone = calendar.timeZone
    return (0..<7).compactMap { offset in
      guard let day = calendar.date(byAdding: .day, value: offset, to: start) else { return nil }
      let id = dayString(day, calendar: calendar)
      let entries = tonight(in: snapshot, calendarId: calendarId, day: id)
      return WeekDay(
        id: id, letter: day.formatted(letterStyle).uppercased(), fullName: day.formatted(nameStyle),
        number: calendar.component(.day, from: day), isToday: day == today, isPast: day < today,
        dishes: entries.map(\.recipe.name), firstRecipe: entries.first?.recipe)
    }
  }

  /// Courses en cours : une liste qui a encore des articles à prendre. Une liste entamée (un article coché au moins)
  /// passe devant ; puis la plus récemment active ; puis l'ordre des noms, pour un résultat stable.
  static func currentShopping(_ lists: [ListSummary]) -> ListSummary? {
    lists.filter { $0.remaining > 0 }.min { a, b in
      let startedA = a.remaining < a.total
      let startedB = b.remaining < b.total
      if startedA != startedB { return startedA }
      if a.lastActivity != b.lastActivity { return a.lastActivity > b.lastActivity }
      return a.name < b.name
    }
  }

  /// Demain, au format des menus.
  static func tomorrow(after date: Date, calendar: Calendar = .current) -> String {
    dayString(calendar.date(byAdding: .day, value: 1, to: date) ?? date, calendar: calendar)
  }

  /// Jour au format des menus, dans le fuseau du calendrier donné.
  /// Date ISO, comptée en grégorien même si l'appareil utilise un autre calendrier (japonais, bouddhiste…).
  static func dayString(_ date: Date, calendar: Calendar = .current) -> String {
    var gregorian = Calendar(identifier: .gregorian)
    gregorian.timeZone = calendar.timeZone
    let parts = gregorian.dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
  }
}
