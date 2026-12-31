import Foundation
import Testing

@testable import Parcourses

/// Écran Menus, vue jour et carte « Aujourd'hui » (#202, lot 3) : durées, informations d'un plat, vignette composée,
/// semaines et jours, « Cuisiné ».
@MainActor
struct MenuPresentationTests {
  /// Paris, pour des jours indépendants du fuseau de la machine de test.
  private static let calendar: Calendar = {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Europe/Paris") ?? .current
    return calendar
  }()

  /// Jeudi 10 décembre 2026, 19 h, heure de Paris.
  private static let thursday: Date = {
    calendar.date(from: DateComponents(year: 2026, month: 12, day: 10, hour: 19)) ?? .now
  }()

  private static let calendarId = UUID()

  private static func entry(
    _ name: String, day: String = "2026-12-10", servings: Double? = 4, ready: Bool = false,
    prep: String? = nil, cook: String? = nil, total: String? = nil, ingredients: [String] = [], steps: Int = 0
  ) -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: calendarId, date: day, position: 0, servings: servings,
      recipe: MenuRecipe(
        name: name, recipeIngredient: ingredients.map { MenuIngredient(name: $0, value: 1, unitCode: "C62") },
        recipeInstructions: (0..<steps).map { MenuStep(text: "Étape \($0)") }, prepTime: prep, cookTime: cook,
        totalTime: total),
      ready: ready, shoppingOutdated: false, revision: 1)
  }

  // MARK: - Durées

  @Test func isoDurationsAreReadInMinutes() {
    #expect(RecipeDuration.minutes("PT20M") == 20)
    #expect(RecipeDuration.minutes("PT1H5M") == 65)
    #expect(RecipeDuration.minutes("PT2H") == 120)
    #expect(RecipeDuration.minutes("PT90S") == 2)
    #expect(RecipeDuration.minutes("PT0.5H") == 30)
    #expect(RecipeDuration.minutes("PT1H30M30S") == 91)
    // Plat sans cuisson (#225) : « PT0M » vaut zéro, affiché « Sans cuisson ».
    #expect(RecipeDuration.minutes("PT0M") == 0)
  }

  @Test func unreadableOrEmptyDurationsAreIgnored() {
    for value in [
      nil, "", "PT", "P1D", "PT5", "PTM", "20 min", "PT1X", "PT1..5M", "PT101H", "PT99999999999999999999H",
    ] {
      #expect(RecipeDuration.minutes(value) == nil, "\(value ?? "nil")")
    }
  }

  @Test func durationsAreWrittenAndSpoken() {
    #expect(RecipeDuration.text(35) == "35 min")
    #expect(RecipeDuration.text(60) == "1 h")
    #expect(RecipeDuration.text(65) == "1 h 05")
    #expect(RecipeDuration.text(130) == "2 h 10")
    #expect(RecipeDuration.spoken(1) == "1 minute")
    #expect(RecipeDuration.spoken(35) == "35 minutes")
    #expect(RecipeDuration.spoken(60) == "1 heure")
    #expect(RecipeDuration.spoken(125) == "2 heures 5 minutes")
  }

  @Test func totalAddsPreparationAndCooking() {
    #expect(Self.entry("A", prep: "PT20M", cook: "PT30M").recipe.totalMinutes == 50)
    #expect(Self.entry("B", cook: "PT30M").recipe.totalMinutes == 30)
    #expect(Self.entry("C").recipe.totalMinutes == nil)
  }

  // MARK: - Informations d'un plat

  @Test func dishMetaShowsDurationAndServings() {
    let gratin = Self.entry("Gratin", prep: "PT20M", cook: "PT30M")
    #expect(DishMeta.compact(gratin) == "50 min · 4 parts")
    #expect(DishMeta.detailed(gratin) == "Prép. 20 min · cuisson 30 min · 4 parts")
    #expect(DishMeta.spoken(gratin) == "50 minutes, 4 parts")
    #expect(DishMeta.spoken(gratin, detailed: true) == "préparation 20 minutes, cuisson 30 minutes, 4 parts")
    let soup = Self.entry("Soupe", servings: 1, cook: "PT1H5M")
    #expect(DishMeta.compact(soup) == "1 h 05 · 1 part")
    #expect(DishMeta.detailed(soup) == "Cuisson 1 h 05 · 1 part")
    let plain = Self.entry("Salade", servings: nil)
    #expect(DishMeta.compact(plain) == "Parts à préciser")
    #expect(DishMeta.servings(2.5) == "2,5 parts")
  }

  @Test func dishMetaShowsTotalAndWaitingWithoutCooking() {
    let salad = Self.entry("Salade", prep: "PT15M", cook: "PT0M", total: "PT8H15M")
    #expect(DishMeta.compact(salad) == "8 h 15 · 4 parts")
    #expect(DishMeta.detailed(salad) == "À table en 8 h 15 · Prép. 15 min · Sans cuisson · Attente 8 h · 4 parts")
    #expect(KitchenChip.Kind.of(salad, cooked: false) == [.startAhead(1)])
  }

  /// Le libellé lu d'une carte de plat reprend le nom, la durée, les parts et les pastilles.
  @Test func dishSpeechListsChips() {
    let gratin = Self.entry("Gratin", ready: true, prep: "PT20M", cook: "PT30M")
    #expect(DishSpeech.label(gratin, cooked: true) == "Gratin, 50 minutes, 4 parts, prêt à cuisiner, cuisiné")
    #expect(KitchenChip.Kind.of(gratin, cooked: false) == [.ready])
  }

  // MARK: - Vignette composée

  /// Ingrédients photographiés, dans l'ordre de la recette, sans doublon de photo, au plus trois.
  @Test func dishPhotosKeepRecipeOrderWithoutDuplicates() {
    let keys = [
      "Poireaux": "leek", "Pommes de terre": "potato", "Oignon": "yellow-onion", "Oignons": "yellow-onion",
      "Crème": "cream",
    ]
    let recipe = Self.entry(
      "Velouté", ingredients: ["Poireaux", "Sel", "Oignon", "Oignons", "Pommes de terre", "Crème"]
    ).recipe
    let photos = DishPhotos.photos(for: recipe) { keys[$0] }
    #expect(photos.map(\.key) == ["leek", "yellow-onion", "potato"])
    #expect(DishPhotos.spoken(photos) == "Ingrédients principaux : poireaux, oignon, pommes de terre")
    #expect(DishPhotos.photos(for: Self.entry("Eau", ingredients: ["Eau"]).recipe) { _ in nil }.isEmpty)
    #expect(DishPhotos.spoken([]) == nil)
  }

  /// Avec le vrai catalogue (#182) : des ingrédients courants ont une photo.
  @Test func dishPhotosUseTheStandardCatalog() {
    let recipe = Self.entry("Gratin", ingredients: ["Courgettes", "Emmental râpé", "Œufs"]).recipe
    #expect(DishPhotos.photos(for: recipe).map(\.key) == ["zucchini", "grated-emmental", "egg"])
  }

  // MARK: - Semaines et jours

  @Test func weekStartsOnMondayAndIsTitled() {
    let start = MenuWeek.start(of: Self.thursday, calendar: Self.calendar)
    #expect(HomeSummary.dayString(start, calendar: Self.calendar) == "2026-12-07")
    #expect(MenuWeek.title(start: start, today: Self.thursday, calendar: Self.calendar) == "Cette semaine")
    let next = Self.calendar.date(byAdding: .day, value: 7, to: start) ?? start
    #expect(MenuWeek.title(start: next, today: Self.thursday, calendar: Self.calendar) == "Semaine prochaine")
    let previous = Self.calendar.date(byAdding: .day, value: -7, to: start) ?? start
    #expect(MenuWeek.title(start: previous, today: Self.thursday, calendar: Self.calendar) == "Semaine dernière")
    let later = Self.calendar.date(byAdding: .day, value: 14, to: start) ?? start
    #expect(MenuWeek.title(start: later, today: Self.thursday, calendar: Self.calendar) == "Semaine du 21 décembre")
    #expect(MenuWeek.range(start: start, calendar: Self.calendar) == "7 – 13 décembre")
    #expect(MenuWeek.spokenRange(start: start, calendar: Self.calendar) == "du 7 décembre au 13 décembre")
    let newYear = Self.calendar.date(byAdding: .day, value: 21, to: start) ?? start
    #expect(MenuWeek.range(start: newYear, calendar: Self.calendar) == "28 décembre – 3 janvier")
  }

  @Test func daysCarryTheirDishesAndPastFlags() {
    let snapshot = MenuSnapshot(entries: [Self.entry("Curry", day: "2026-12-08"), Self.entry("Gratin")])
    let start = MenuWeek.start(of: Self.thursday, calendar: Self.calendar)
    let days = MenuWeek.days(
      from: start, snapshot: snapshot, calendarId: Self.calendarId, today: Self.thursday, calendar: Self.calendar)
    #expect(days.map(\.id) == (7...13).map { "2026-12-\(String(format: "%02d", $0))" })
    #expect(days.map(\.isPast) == [true, true, true, false, false, false, false])
    #expect(days.map(\.isToday) == [false, false, false, true, false, false, false])
    #expect(days.map { $0.entries.map(\.recipe.name) } == [[], ["Curry"], [], ["Gratin"], [], [], []])
    #expect(MenuWeek.pastSummary(Array(days.prefix(3)), calendar: Self.calendar) == "Lun. au mer. · 1 plat")
    #expect(MenuWeek.pastSummary(Array(days.prefix(2)), calendar: Self.calendar) == "Lun. et mar. · 1 plat")
    #expect(MenuWeek.pastSummary(Array(days.prefix(1)), calendar: Self.calendar) == "Lundi · 0 plat")
  }

  @Test func dayTextsAreFrench() {
    let date = MenuWeek.date("2026-12-10", calendar: Self.calendar) ?? .now
    #expect(MenuWeek.dayTitle(date, calendar: Self.calendar) == "Jeudi 10")
    #expect(MenuWeek.fullName(date, calendar: Self.calendar) == "jeudi 10 décembre")
    #expect(MenuWeek.daySubtitle(date, calendar: Self.calendar) == "Jeudi · décembre")
    #expect(MenuWeek.day("2026-12-31", offset: 1, calendar: Self.calendar) == "2027-01-01")
    #expect(MenuWeek.day("2026-12-01", offset: -1, calendar: Self.calendar) == "2026-11-30")
    #expect(HomeSummary.tomorrow(after: Self.thursday, calendar: Self.calendar) == "2026-12-11")
    #expect(MenuWeek.period(start: "2026-12-07", end: "2026-12-13", calendar: Self.calendar) == "Du 7 au 13 décembre")
    #expect(
      MenuWeek.period(start: "2026-12-28", end: "2027-01-03", calendar: Self.calendar)
        == "Du 28 décembre au 3 janvier")
  }

  @Test func dayMetaSaysWhenShoppingIsDone() {
    #expect(MenuWeek.dayMeta([]) == "Soirée libre")
    #expect(MenuWeek.dayMeta([Self.entry("A", ready: true)]) == "1 plat · courses faites")
    #expect(MenuWeek.dayMeta([Self.entry("A", ready: true), Self.entry("B")]) == "2 plats")
  }

  // MARK: - « Cuisiné »

  /// Cuisiné : toutes les étapes cochées sur ce téléphone, pour la revision en cours ; pas les ingrédients seuls.
  @Test func cookedNeedsEveryStepOfTheCurrentRevision() throws {
    let defaults = try #require(UserDefaults(suiteName: "MenuPresentationTests.\(UUID())"))
    let store = RecipeProgressStore(accountId: UUID(), defaults: defaults)
    let done = Self.entry("Fini", ingredients: ["Sel"], steps: 2)
    let half = Self.entry("Commencé", steps: 2)
    let ingredientsOnly = Self.entry("Sorti", ingredients: ["Sel"], steps: 1)
    store.toggleStep(0, in: done)
    store.toggleStep(1, in: done)
    store.toggleStep(0, in: half)
    store.toggleIngredient(0, in: ingredientsOnly)
    #expect(store.cookedEntryIds([done, half, ingredientsOnly]) == [done.id])
    var changed = done
    changed.revision = 2
    #expect(store.cookedEntryIds([changed]).isEmpty)
  }

  /// Plat suivant de la fin de recette : même calendrier, ordre du calendrier ; surtitre selon le jour.
  @Test func nextDishFollowsTheCalendar() throws {
    let calendar = UUID()
    func entry(_ name: String, _ date: String, _ position: Int, calendarId: UUID = calendar) -> MenuEntry {
      MenuEntry(
        id: UUID(), calendarId: calendarId, date: date, position: position, servings: 2,
        recipe: MenuRecipe(name: name, recipeIngredient: [], recipeInstructions: []), ready: false,
        shoppingOutdated: false, revision: 1)
    }
    let tonight = entry("Soupe", "2026-12-10", 0)
    let dessert = entry("Crème", "2026-12-10", 1)
    let tomorrow = entry("Gratin", "2026-12-11", 0)
    let later = entry("Tarte", "2026-12-14", 0)
    let other = entry("Ailleurs", "2026-12-10", 2, calendarId: UUID())
    let snapshot = MenuSnapshot(
      calendars: [], entries: [later, tomorrow, other, dessert, tonight], batches: [], invitations: [])
    #expect(MenuWeek.next(after: tonight, in: snapshot, today: "2026-12-10", cooked: [])?.recipe.name == "Crème")
    #expect(MenuWeek.next(after: dessert, in: snapshot, today: "2026-12-10", cooked: [])?.recipe.name == "Gratin")
    #expect(MenuWeek.next(after: later, in: snapshot, today: "2026-12-10", cooked: []) == nil)
    // Recette d'hier cuisinée en retard : pas de plat déjà passé.
    #expect(MenuWeek.next(after: tonight, in: snapshot, today: "2026-12-11", cooked: [])?.recipe.name == "Gratin")
    var paris = Calendar(identifier: .gregorian)
    paris.timeZone = try #require(TimeZone(identifier: "Europe/Paris"))
    #expect(MenuWeek.upNextTitle(dessert, today: "2026-12-10", calendar: paris) == "Aujourd'hui")
    #expect(MenuWeek.upNextTitle(tomorrow, today: "2026-12-10", calendar: paris) == "Demain soir")
    #expect(MenuWeek.upNextTitle(later, today: "2026-12-10", calendar: paris) == "Lundi 14")
    #expect(MenuWeek.upNextTitle(tomorrow, today: "2026-12-11", calendar: paris) == "Aujourd'hui")
  }
}
