import Foundation

/// Filtre du carnet de recettes (#202, lot 3, PR C) : « Favoris · n » (#235, choisi d'office), « Cette semaine · n »,
/// « Prêtes », « Déjà cuisinées », « Toutes ».
nonisolated enum RecipeBookFilter: Hashable, CaseIterable, Sendable {
  /// Copies privées enregistrées par le compte, tous calendriers confondus (#235).
  case favorites
  case thisWeek
  case ready
  case cooked
  case all

  var title: String {
    switch self {
    case .favorites: "Favoris"
    case .thisWeek: "Cette semaine"
    case .ready: "Prêtes"
    case .cooked: "Déjà cuisinées"
    case .all: "Toutes"
    }
  }
}

/// Une recette du carnet : tous ses jours prévus dans le calendrier, réunis par nom.
nonisolated struct RecipeBookItem: Identifiable, Equatable, Sendable {
  /// Nom normalisé (sans casse ni accents), clé de regroupement.
  let id: String
  /// Jours prévus, dans l'ordre du calendrier.
  let entries: [MenuEntry]
  /// Prochain jour prévu, aujourd'hui compris ; `nil` si tous sont passés.
  let next: MenuEntry?
  /// Toutes les étapes cochées sur ce téléphone pour l'un des jours (`RecipeProgressStore.cookedEntryIds`).
  let cooked: Bool

  /// Jour ouvert par un appui : le dernier prévu, conformément à la conception du carnet.
  var entry: MenuEntry { entries[entries.count - 1] }

  /// Mêmes jours, même prochain jour (et son état « prêt »), même nom affiché, même « cuisinée ».
  static func == (a: RecipeBookItem, b: RecipeBookItem) -> Bool {
    a.id == b.id && a.entries.map(\.id) == b.entries.map(\.id) && a.next?.id == b.next?.id
      && a.next?.ready == b.next?.ready && a.entry.recipe.name == b.entry.recipe.name && a.cooked == b.cooked
  }
}

/// Pastille de jour d'une carte du carnet : « Aujourd'hui », « Jeu. », « 12 déc. ».
nonisolated struct RecipeBookTag: Equatable, Sendable {
  enum Kind: Equatable, Sendable {
    /// Prévue, courses faites (`herbContainer`).
    case ready
    /// Prévue, courses à faire (`saffronContainer`).
    case toBuy
    /// Plus prévue : dernier jour passé (`inkMuted`, sans fond).
    case past
  }

  let text: String
  let spoken: String
  let kind: Kind
}

/// Carnet de recettes : les recettes des menus d'un calendrier, réunies par nom, sans changement côté serveur.
enum RecipeBookIndex {
  /// Clé de regroupement et de recherche : sans casse, sans accents, espaces réduits.
  static func key(_ text: String) -> String {
    text.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: HomeSummary.locale)
      .split(whereSeparator: \.isWhitespace).joined(separator: " ")
  }

  /// Recettes de `entries`, réunies par nom. Ordre : d'abord celles encore prévues, par prochain jour ; puis les
  /// passées, de la plus récente à la plus ancienne.
  static func items(_ entries: [MenuEntry], cooked: Set<UUID>, today: String) -> [RecipeBookItem] {
    let groups = Dictionary(grouping: entries) { key($0.recipe.name) }
    let items = groups.map { id, group -> RecipeBookItem in
      let sorted = group.sorted { ($0.date, $0.position) < ($1.date, $1.position) }
      return RecipeBookItem(
        id: id, entries: sorted, next: sorted.first { $0.date >= today },
        cooked: sorted.contains { cooked.contains($0.id) })
    }
    return items.sorted { a, b in
      switch (a.next, b.next) {
      case (let x?, let y?): return (x.date, x.position, a.id) < (y.date, y.position, b.id)
      case (.some, nil): return true
      case (nil, .some): return false
      case (nil, nil):
        let (x, y) = (a.entry, b.entry)
        return (y.date, y.position, a.id) < (x.date, x.position, b.id)
      }
    }
  }

  /// Recettes retenues par le filtre. « Cette semaine » : un jour prévu entre `weekStart` et `weekEnd` compris ;
  /// « Prêtes » : prochain jour prévu, courses faites.
  static func filter(
    _ items: [RecipeBookItem], _ filter: RecipeBookFilter, weekStart: String, weekEnd: String
  ) -> [RecipeBookItem] {
    switch filter {
    // Les favoris eux-mêmes sont des copies (`MenuSnapshot.favorites`) ; ici, les plats du calendrier en favori.
    case .favorites: items.filter { $0.entries.contains { $0.favoriteId != nil } }
    case .thisWeek: items.filter { $0.entries.contains { $0.date >= weekStart && $0.date <= weekEnd } }
    case .ready: items.filter { $0.next?.ready == true }
    case .cooked: items.filter(\.cooked)
    case .all: items
    }
  }

  /// Recherche dans le nom de la recette et dans ses ingrédients, sans casse ni accents.
  static func search(_ items: [RecipeBookItem], _ query: String) -> [RecipeBookItem] {
    let needle = key(query)
    guard !needle.isEmpty else { return items }
    // Tous les jours de la recette : un autre jour peut porter d'autres ingrédients (autre agent, autre version).
    return items.filter { item in
      item.entries.contains { entry in
        key(entry.recipe.name).contains(needle)
          || entry.recipe.recipeIngredient.contains { key($0.name).contains(needle) }
      }
    }
  }

  /// Pastille de jour : « Aujourd'hui » ; jour abrégé (« Jeu. ») dans les six jours ; sinon « 12 déc. ». Une recette qui
  /// n'est plus prévue n'a de pastille de jour que si elle n'a pas été cuisinée (sinon « Cuisiné » suffit).
  static func tag(_ item: RecipeBookItem, today: String, calendar base: Calendar = .current) -> RecipeBookTag? {
    let calendar = MenuWeek.calendar(base)
    if let next = item.next {
      let kind: RecipeBookTag.Kind = next.ready ? .ready : .toBuy
      if next.date == today { return RecipeBookTag(text: "Aujourd'hui", spoken: "prévue aujourd'hui", kind: kind) }
      guard let date = MenuWeek.date(next.date, calendar: calendar) else { return nil }
      if next.date <= MenuWeek.day(today, offset: 6, calendar: calendar) {
        return RecipeBookTag(
          text: capitalized(date.formatted(style(calendar).weekday(.abbreviated))),
          spoken: "prévue \(date.formatted(style(calendar).weekday(.wide)))", kind: kind)
      }
      return RecipeBookTag(
        text: date.formatted(style(calendar).day().month(.abbreviated)),
        spoken: "prévue le \(date.formatted(style(calendar).day().month(.wide)))", kind: kind)
    }
    guard !item.cooked, let date = MenuWeek.date(item.entry.date, calendar: calendar) else { return nil }
    return RecipeBookTag(
      text: "Le \(date.formatted(style(calendar).day().month(.abbreviated)))",
      spoken: "dernière fois le \(date.formatted(style(calendar).day().month(.wide)))", kind: .past)
  }

  /// Libellé lu d'une carte : nom, durée et parts, jour prévu, prête, cuisinée.
  static func spoken(_ item: RecipeBookItem, tag: RecipeBookTag?) -> String {
    var parts = [item.entry.recipe.name, DishMeta.spoken(item.entry)]
    if let tag { parts.append(tag.spoken) }
    if item.next?.ready == true { parts.append("prête à cuisiner") }
    // Historique, comme le filtre « Déjà cuisinées » : l'un des jours, pas forcément celui qui s'ouvre.
    if item.cooked { parts.append("déjà cuisinée") }
    if let photos = DishPhotos.spoken(DishPhotos.photos(for: item.entry.recipe)) { parts.append(photos) }
    return parts.joined(separator: ", ")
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
