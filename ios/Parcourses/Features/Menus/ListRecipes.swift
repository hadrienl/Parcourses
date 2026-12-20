import Foundation

// Recettes d'un article depuis la liste (#181). Réponse de `menus_execute('list_recipes', {list_id})`, contrat
// `shared/contracts/list-recipes-v1.schema.json` ; règles communes avec Android dans `shared/reference/list_recipes.ts`,
// vérifiées par les vecteurs `shared/test-vectors/list-recipes/`.

/// Recette actuelle d'un repas lié à la liste.
nonisolated struct ListRecipe: Decodable, Sendable {
  let entryId: UUID
  let date: String
  let position: Int
  let servings: Double?
  let revision: Int
  let recipe: MenuRecipe

  enum CodingKeys: String, CodingKey {
    case date, position, servings, revision, recipe
    case entryId = "entry_id"
  }

  init(entryId: UUID, date: String, position: Int, servings: Double?, revision: Int, recipe: MenuRecipe) {
    self.entryId = entryId
    self.date = date
    self.position = position
    self.servings = servings
    self.revision = revision
    self.recipe = recipe
  }

  init(from decoder: any Decoder) throws {
    let container = try decoder.container(keyedBy: CodingKeys.self)
    entryId = try container.decode(UUID.self, forKey: .entryId)
    date = try container.decode(String.self, forKey: .date)
    position = try container.decode(Int.self, forKey: .position)
    servings = try container.decodeIfPresent(Double.self, forKey: .servings)
    revision = try container.decode(Int.self, forKey: .revision)
    // Recette lue avec indulgence : seul le nom sert au menu ; ingrédients et étapes absents donnent une feuille vide
    // plutôt qu'un cache illisible. Les clés inconnues (#180, #182) sont ignorées.
    let fields = try container.nestedContainer(keyedBy: RecipeKey.self, forKey: .recipe)
    recipe = MenuRecipe(
      name: try fields.decode(String.self, forKey: .name),
      recipeIngredient: try fields.decodeIfPresent([MenuIngredient].self, forKey: .recipeIngredient) ?? [],
      recipeInstructions: try fields.decodeIfPresent([MenuStep].self, forKey: .recipeInstructions) ?? [],
      prepTime: try? fields.decodeIfPresent(String.self, forKey: .prepTime),
      cookTime: try? fields.decodeIfPresent(String.self, forKey: .cookTime),
      totalTime: try? fields.decodeIfPresent(String.self, forKey: .totalTime),
      image: try? fields.decodeIfPresent(MenuImage.self, forKey: .image))
  }

  private enum RecipeKey: String, CodingKey {
    case name, recipeIngredient, recipeInstructions, prepTime, cookTime, totalTime, image
  }
}

/// Part d'une recette dans un article : quantité calculée à la génération, index dans la recette actuelle.
nonisolated struct RecipeUse: Decodable, Equatable, Sendable {
  let itemId: UUID
  let entryId: UUID
  let ingredientIndexes: [Int]
  let amount: Double
  let unit: String
  /// Texte du serveur (« 500 g »), jamais reformaté.
  let quantity: String

  enum CodingKeys: String, CodingKey {
    case amount, unit, quantity
    case itemId = "item_id"
    case entryId = "entry_id"
    case ingredientIndexes = "ingredient_indexes"
  }
}

nonisolated struct ListRecipes: Decodable, Sendable {
  let listId: UUID
  let recipes: [ListRecipe]
  let uses: [RecipeUse]

  enum CodingKeys: String, CodingKey {
    case recipes, uses
    case listId = "list_id"
  }

  /// Au-delà de ce nombre de recettes, le menu n'a qu'une entrée « Recettes (n) ».
  static let maxMenuRecipes = 3

  /// Usages d'un article, triés par date du repas, puis position, puis `entry_id` ; usages sans recette ignorés.
  func uses(forItem itemId: UUID) -> [RecipeMenuEntry] {
    let byEntry = Dictionary(recipes.map { ($0.entryId, $0) }, uniquingKeysWith: { first, _ in first })
    return uses.filter { $0.itemId == itemId }
      .compactMap { use in byEntry[use.entryId].map { (use, $0) } }
      .sorted { a, b in
        if a.1.date != b.1.date { return a.1.date < b.1.date }
        if a.1.position != b.1.position { return a.1.position < b.1.position }
        // Ordre des unités de code de l'identifiant tel que le serveur l'écrit (minuscules), comme la référence.
        return a.1.entryId.uuidString.lowercased() < b.1.entryId.uuidString.lowercased()
      }
      .map { use, recipe in
        RecipeMenuEntry(
          entryId: recipe.entryId, name: recipe.recipe.name, quantity: use.quantity, date: recipe.date,
          servings: recipe.servings, ingredientIndexes: use.ingredientIndexes)
      }
  }

  func recipe(entryId: UUID) -> ListRecipe? { recipes.first { $0.entryId == entryId } }
}

/// Une recette dans le menu d'appui long d'un article.
nonisolated struct RecipeMenuEntry: Equatable, Sendable, Identifiable {
  let entryId: UUID
  let name: String
  let quantity: String
  let date: String
  let servings: Double?
  let ingredientIndexes: [Int]
  var id: UUID { entryId }
}

nonisolated struct RecipeMenu: Equatable, Sendable {
  enum Kind: String, Sendable {
    /// Rien à proposer : le menu reste celui d'aujourd'hui.
    case none
    /// Hors connexion, jamais chargées ici, alors que la liste vient des menus : entrée inactive.
    case unavailable
    /// Une entrée par recette (une à trois).
    case recipes
    /// Une seule entrée « Recettes (n) », qui ouvre la feuille sur la première.
    case grouped
  }
  let kind: Kind
  let count: Int
  /// Toutes les recettes, dans l'ordre.
  let entries: [RecipeMenuEntry]

  static let none = RecipeMenu(kind: .none, count: 0, entries: [])
}

/// État d'une ligne du mode courses, pour son menu d'appui long.
nonisolated enum RowStatus: String, Sendable {
  case toBuy = "to_buy"
  case checked
  case notFound = "not_found"
}

/// Entrée du menu d'appui long d'une ligne.
nonisolated enum RowMenuItem: Equatable, Sendable {
  case notFound
  case quantity
  case recipe(entryId: UUID)
  case recipes(count: Int, entryId: UUID)
  case unavailable
}

nonisolated struct RowMenu: Equatable, Sendable {
  /// Faux : l'appui long ne fait rien (ligne cochée ou introuvable sans recette).
  let hasMenu: Bool
  let items: [RowMenuItem]
  /// Actions d'accessibilité ajoutées après celles de la ligne ; l'entrée inactive n'en donne pas.
  let accessibilityActions: [RowMenuItem]
}

/// Feuille ouverte sur une recette d'un article.
nonisolated struct RecipeSheet: Equatable, Sendable {
  let entry: RecipeMenuEntry
  /// Autres recettes de la même ligne, dans l'ordre du menu : puces « Aussi dans » et « le reste : … ».
  let others: [RecipeMenuEntry]
}

/// Cible de la feuille de recette du mode courses : l'article et la recette ouverte. Identité : l'article seul, pour
/// qu'une puce « Aussi dans » change de recette sans refermer la feuille.
nonisolated struct RecipeSheetTarget: Identifiable, Equatable, Sendable {
  let itemId: UUID
  var entryId: UUID
  var id: UUID { itemId }
}

/// Règles communes avec Android (`shared/reference/list_recipes.ts`).
nonisolated enum ListRecipesDecisions {
  /// `listRecipes` à `nil` : pas de cache pour cette liste. `listFromBatch` : le cache des menus la rattache à un lot.
  static func recipeMenu(listRecipes: ListRecipes?, itemId: UUID, listFromBatch: Bool) -> RecipeMenu {
    guard let listRecipes else {
      return listFromBatch ? RecipeMenu(kind: .unavailable, count: 0, entries: []) : .none
    }
    let entries = listRecipes.uses(forItem: itemId)
    guard !entries.isEmpty else { return .none }
    return RecipeMenu(
      kind: entries.count > ListRecipes.maxMenuRecipes ? .grouped : .recipes, count: entries.count, entries: entries)
  }

  static func rowMenu(status: RowStatus, listRecipes: ListRecipes?, itemId: UUID, listFromBatch: Bool) -> RowMenu {
    let menu = recipeMenu(listRecipes: listRecipes, itemId: itemId, listFromBatch: listFromBatch)
    let recipes: [RowMenuItem] =
      switch menu.kind {
      case .recipes: menu.entries.map { .recipe(entryId: $0.entryId) }
      case .grouped: menu.entries.first.map { [.recipes(count: menu.count, entryId: $0.entryId)] } ?? []
      case .none, .unavailable: []
      }
    let tail: [RowMenuItem] = menu.kind == .unavailable ? [.unavailable] : recipes
    let base: [RowMenuItem] = status == .toBuy ? [.notFound, .quantity] : []
    let items = base + tail
    return RowMenu(hasMenu: !items.isEmpty, items: items, accessibilityActions: recipes)
  }

  /// `nil` si l'article n'a plus cette recette dans le cache : la feuille se ferme.
  static func recipeSheet(listRecipes: ListRecipes?, itemId: UUID, entryId: UUID) -> RecipeSheet? {
    guard let listRecipes else { return nil }
    let entries = listRecipes.uses(forItem: itemId)
    guard let entry = entries.first(where: { $0.entryId == entryId }) else { return nil }
    return RecipeSheet(entry: entry, others: entries.filter { $0.entryId != entryId })
  }
}

/// Textes du menu et de la feuille.
nonisolated enum RecipeFormat {
  private static let dayParser: Date.ISO8601FormatStyle = .init(timeZone: TimeZone(identifier: "UTC") ?? .gmt)
    .year().month().day()

  private static func day(_ iso: String) -> Date? { try? dayParser.parse(iso) }

  private static var frenchUTC: Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "UTC") ?? .gmt
    calendar.locale = Locale(identifier: "fr_FR")
    return calendar
  }

  /// « mardi 9 déc. »
  static func shortDay(_ iso: String) -> String {
    guard let date = day(iso) else { return iso }
    var style = Date.FormatStyle(
      date: .omitted, time: .omitted, locale: Locale(identifier: "fr_FR"), calendar: frenchUTC
    )
    .weekday(.wide).day().month(.abbreviated)
    style.timeZone = frenchUTC.timeZone
    return date.formatted(style)
  }

  /// « mardi 9 décembre », pour VoiceOver.
  static func longDay(_ iso: String) -> String {
    guard let date = day(iso) else { return iso }
    var style = Date.FormatStyle(
      date: .omitted, time: .omitted, locale: Locale(identifier: "fr_FR"), calendar: frenchUTC
    )
    .weekday(.wide).day().month(.wide)
    style.timeZone = frenchUTC.timeZone
    return date.formatted(style)
  }

  /// « 4 parts », « 1 part », `nil` si inconnu.
  static func servings(_ value: Double?) -> String? {
    guard let value else { return nil }
    let number = value.formatted(.number.locale(Locale(identifier: "fr_FR")))
    return value <= 1 ? "\(number) part" : "\(number) parts"
  }

  /// Sous-titre d'une entrée du menu : « 500 g · mardi 9 déc. · 4 parts ».
  static func menuSubtitle(_ entry: RecipeMenuEntry) -> String {
    [entry.quantity, shortDay(entry.date), servings(entry.servings)].compactMap(\.self).joined(separator: " · ")
  }

  /// « Mardi 9 déc. · 4 parts »
  static func sheetMeta(date: String, servings value: Double?) -> String {
    let day = shortDay(date)
    return [day.prefix(1).uppercased() + day.dropFirst(), servings(value)].compactMap(\.self).joined(separator: " · ")
  }

  /// « de tomates », « d’huile d’olive » : le libellé de l'article après la quantité de la recette.
  static func ofLabel(_ label: String) -> String {
    let lowered = label.prefix(1).lowercased() + label.dropFirst()
    let first = lowered.folding(options: .diacriticInsensitive, locale: Locale(identifier: "fr_FR")).first
    let elides = first.map { "aeiouyh".contains($0) } ?? false
    return elides ? "d’\(lowered)" : "de \(lowered)"
  }
}

extension ListRecipe {
  /// Repas tel que la vue de recette le prend. Le serveur ne donne pas le calendrier au membre de la liste, et la vue
  /// ne le lit pas : identifiant de calendrier nul.
  var menuEntry: MenuEntry {
    MenuEntry(
      id: entryId, calendarId: UUID(uuid: (0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)), date: date,
      position: position, servings: servings,
      recipe: recipe, ready: false, shoppingOutdated: false, revision: revision)
  }
}
