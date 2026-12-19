import Foundation
import Testing

@testable import Parcourses

struct MenusContractTests {
  @Test func snapshotWithUnknownPartsAndReadiness() throws {
    let data = Data(
      """
      {"calendars":[],"batches":[],"invitations":[],"entries":[{
      "id":"00000000-0158-4000-8000-000000000001",
      "calendar_id":"00000000-0158-4000-8000-000000000002",
      "date":"2027-01-04","position":0,"servings":null,"ready":false,"shopping_outdated":true,
      "recipe":{"name":"Raclette","recipeIngredient":[{"name":"Pommes de terre","value":250,"unitCode":"GRM"}],
      "recipeInstructions":[{"text":"Cuire les pommes de terre."}]}}]}
      """.utf8)
    let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: data)
    #expect(snapshot.entries.first?.servings == nil)
    #expect(snapshot.entries.first?.ready == false)
    #expect(snapshot.entries.first?.shoppingOutdated == true)
    #expect(snapshot.entries.first?.recipe.recipeIngredient.first?.unit == "g")
  }

  /// Durées du contrat (`prepTime`, `cookTime`), facultatives : lues telles quelles (#202, lot 3).
  @Test func snapshotCarriesRecipeDurations() throws {
    let data = Data(
      """
      {"calendars":[],"batches":[],"invitations":[],"entries":[{
      "id":"00000000-0158-4000-8000-000000000001",
      "calendar_id":"00000000-0158-4000-8000-000000000002",
      "date":"2027-01-04","position":0,"servings":2,"ready":true,"shopping_outdated":false,"revision":3,
      "recipe":{"@context":"https://schema.org","@type":"Recipe","name":"Gratin","prepTime":"PT20M",
      "cookTime":"PT1H","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},
      "recipeIngredient":[{"@type":"PropertyValue","name":"Courgettes","value":250,"unitCode":"GRM"}],
      "recipeInstructions":[{"@type":"HowToStep","text":"Enfourner."}]}}]}
      """.utf8)
    let recipe = try #require(try JSONDecoder().decode(MenuSnapshot.self, from: data).entries.first?.recipe)
    #expect(recipe.prepTime == "PT20M")
    #expect(recipe.cookTime == "PT1H")
    #expect(recipe.totalMinutes == 80)
  }

  /// Durée qui n'est pas du texte (nombre, objet) : ignorée, sans rendre l'instantané illisible.
  @Test func durationsOfAnotherTypeAreIgnored() throws {
    let data = Data(
      """
      {"calendars":[],"batches":[],"invitations":[],"entries":[{
      "id":"00000000-0158-4000-8000-000000000001",
      "calendar_id":"00000000-0158-4000-8000-000000000002",
      "date":"2027-01-04","position":0,"servings":2,"ready":true,"shopping_outdated":false,"revision":3,
      "recipe":{"name":"Gratin","prepTime":20,"cookTime":{},
      "recipeIngredient":[{"name":"Courgettes","value":250,"unitCode":"GRM"}],
      "recipeInstructions":[{"text":"Enfourner."}]}}]}
      """.utf8)
    let recipe = try #require(try JSONDecoder().decode(MenuSnapshot.self, from: data).entries.first?.recipe)
    #expect(recipe.name == "Gratin")
    #expect(recipe.prepTime == nil)
    #expect(recipe.cookTime == nil)
    #expect(recipe.totalMinutes == nil)
  }

  @Test func illustratedRecipeRoundTrip() throws {
    let image = MenuImage(
      identifier: "sha256:" + String(repeating: "a", count: 64), width: 960, height: 640,
      creditText: "Exemple", caption: "Tomates")
    let recipe = MenuRecipe(
      name: "Spaghetti",
      recipeIngredient: [MenuIngredient(name: "Tomates", value: 100, unitCode: "GRM", image: image)],
      recipeInstructions: [MenuStep(text: "Cuire.", timeRequired: "PT10M", ingredientRefs: [0], image: image)],
      image: image)
    let decoded = try JSONDecoder().decode(MenuRecipe.self, from: JSONEncoder().encode(recipe))
    #expect(decoded == recipe)
    #expect(decoded.image?.hash == String(repeating: "a", count: 64))
    #expect(decoded.recipeInstructions.first?.ingredientRefs == [0])
    #expect(MenuImage(identifier: "sha256:../x", width: 1, height: 1, creditText: "").hash == nil)
  }

  @MainActor @Test func civilDateRoundTrip() {
    #expect(MenusModel.day(MenusModel.date("2027-01-04")) == "2027-01-04")
  }
}
