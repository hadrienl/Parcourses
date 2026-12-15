import Foundation
import Testing

@testable import Parcourses

/// Carnet de recettes (#202, lot 3, PR C) : regroupement par nom, jour ouvert, filtres, recherche, pastilles.
@MainActor
struct RecipeBookIndexTests {
  private static let calendar = UUID()

  private static func entry(
    _ name: String, _ date: String, position: Int = 0, ready: Bool = false, ingredients: [String] = [],
    prep: String? = "PT15M", cook: String? = "PT20M"
  ) -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: calendar, date: date, position: position, servings: 4,
      recipe: MenuRecipe(
        name: name, recipeIngredient: ingredients.map { MenuIngredient(name: $0, value: 100, unitCode: "GRM") },
        recipeInstructions: [], prepTime: prep, cookTime: cook),
      ready: ready, shoppingOutdated: false, revision: 1)
  }

  private static var paris: Calendar {
    var calendar = Calendar(identifier: .gregorian)
    calendar.timeZone = TimeZone(identifier: "Europe/Paris") ?? .current
    return calendar
  }

  @Test func recipesAreGroupedByNameAndOpenOnTheLastPlannedDay() {
    let past = Self.entry("Curry de pois chiches", "2026-12-01")
    let tonight = Self.entry("curry de  POIS chiches", "2026-12-10", ready: true)
    let later = Self.entry("Curry de pois chiches", "2026-12-20")
    let gone = Self.entry("Gratin", "2026-12-02")
    let goneAgain = Self.entry("Gratin", "2026-12-05")
    let items = RecipeBookIndex.items(
      [later, gone, tonight, past, goneAgain], cooked: [goneAgain.id], today: "2026-12-10")
    #expect(items.map(\.entries.count) == [3, 2])
    // L’appui ouvre le dernier jour prévu, y compris si un jour plus proche existe.
    #expect(items[0].entry.id == later.id)
    #expect(items[0].next?.id == tonight.id)
    #expect(items[1].entry.id == goneAgain.id)
    #expect(items[1].next == nil)
    #expect(items[1].cooked)
    #expect(!items[0].cooked)
  }

  @Test func upcomingRecipesComeFirstThenTheMostRecentPastOnes() {
    let items = RecipeBookIndex.items(
      [
        Self.entry("Ancienne", "2026-11-01"), Self.entry("Récente", "2026-12-08"), Self.entry("Demain", "2026-12-11"),
        Self.entry("Curry", "2026-12-10"),
      ], cooked: [], today: "2026-12-10")
    #expect(items.map(\.entry.recipe.name) == ["Curry", "Demain", "Récente", "Ancienne"])
  }

  @Test func filtersKeepTheMatchingRecipes() {
    let entries = [
      Self.entry("Lundi", "2026-12-07"), Self.entry("Prête", "2026-12-12", ready: true),
      Self.entry("À acheter", "2026-12-12", position: 1), Self.entry("Semaine prochaine", "2026-12-15", ready: true),
      Self.entry("Cuisinée", "2026-11-30"),
    ]
    let cooked: Set<UUID> = [entries[4].id]
    let items = RecipeBookIndex.items(entries, cooked: cooked, today: "2026-12-10")
    let names = { (filter: RecipeBookFilter) in
      Set(
        RecipeBookIndex.filter(items, filter, weekStart: "2026-12-07", weekEnd: "2026-12-13").map(
          \.entry.recipe.name))
    }
    #expect(names(.thisWeek) == ["Lundi", "Prête", "À acheter"])
    #expect(names(.ready) == ["Prête", "Semaine prochaine"])
    #expect(names(.cooked) == ["Cuisinée"])
    #expect(names(.all).count == 5)
  }

  @Test func searchLooksAtNamesAndIngredientsWithoutAccents() {
    let items = RecipeBookIndex.items(
      [
        Self.entry("Gratin de courgettes", "2026-12-11", ingredients: ["Courgettes", "Emmental râpé"]),
        Self.entry("Velouté de potiron", "2026-12-12", ingredients: ["Potiron", "Lait de coco"]),
      ], cooked: [], today: "2026-12-10")
    #expect(RecipeBookIndex.search(items, "veloute").map(\.entry.recipe.name) == ["Velouté de potiron"])
    #expect(RecipeBookIndex.search(items, "  RAPE ").map(\.entry.recipe.name) == ["Gratin de courgettes"])
    #expect(RecipeBookIndex.search(items, "coco").map(\.entry.recipe.name) == ["Velouté de potiron"])
    #expect(RecipeBookIndex.search(items, "").count == 2)
    #expect(RecipeBookIndex.search(items, "chou").isEmpty)
    // Ingrédient d'un autre jour de la même recette.
    let twoDays = RecipeBookIndex.items(
      [
        Self.entry("Soupe", "2026-12-11", ingredients: ["Poireaux"]),
        Self.entry("Soupe", "2026-12-18", ingredients: ["Navets"]),
      ], cooked: [], today: "2026-12-10")
    #expect(RecipeBookIndex.search(twoDays, "navet").count == 1)
  }

  @Test func tagsSayWhenTheRecipeIsPlanned() {
    let tag = { (entries: [MenuEntry], cooked: Set<UUID>) in
      RecipeBookIndex.items(entries, cooked: cooked, today: "2026-12-10").first.flatMap {
        RecipeBookIndex.tag($0, today: "2026-12-10", calendar: Self.paris)
      }
    }
    #expect(
      tag([Self.entry("A", "2026-12-10", ready: true)], [])
        == RecipeBookTag(text: "Aujourd'hui", spoken: "prévue aujourd'hui", kind: .ready))
    #expect(
      tag([Self.entry("A", "2026-12-11")], [])
        == RecipeBookTag(text: "Ven.", spoken: "prévue vendredi", kind: .toBuy))
    #expect(
      tag([Self.entry("A", "2026-12-24", ready: true)], [])
        == RecipeBookTag(text: "24 déc.", spoken: "prévue le 24 décembre", kind: .ready))
    #expect(
      tag([Self.entry("A", "2026-12-03")], [])
        == RecipeBookTag(text: "Le 3 déc.", spoken: "dernière fois le 3 décembre", kind: .past))
    let cooked = Self.entry("A", "2026-12-03")
    #expect(tag([cooked], [cooked.id]) == nil)
  }

  @Test func cardsAreReadInFull() {
    let entry = Self.entry("Curry", "2026-12-10", ready: true)
    let item = RecipeBookIndex.items([entry], cooked: [entry.id], today: "2026-12-10")[0]
    let tag = RecipeBookIndex.tag(item, today: "2026-12-10", calendar: Self.paris)
    #expect(
      RecipeBookIndex.spoken(item, tag: tag)
        == "Curry, 35 minutes, 4 parts, prévue aujourd'hui, prête à cuisiner, déjà cuisinée")
  }
}
