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

  @MainActor @Test func civilDateRoundTrip() {
    #expect(MenusModel.day(MenusModel.date("2027-01-04")) == "2027-01-04")
  }
}
