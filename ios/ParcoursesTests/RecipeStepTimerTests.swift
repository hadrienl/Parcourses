import Foundation
import Testing

@testable import Parcourses

@Test(
  arguments: [
    ("PT90S", "Cuire 5 min puis laisser reposer 10 min", 90),
    ("PT0M", "Enfourner 45 min", 2700),
    ("PT1M2M", "Repos 10 min", 600),
    ("PT1.1H", "Mijoter", 3960),
    (nil, "Repos 0 min", nil),
    (nil, "Attendre 1 h 20 min", 4800),
    (nil, "Cuire 5 min puis laisser reposer 10 min", nil),
    (nil, "Cuire 5 à 10 min", nil),
    (nil, "Cuire à 180 °C", nil),
  ] as [(String?, String, Int?)])
func resolvesStepDuration(structured: String?, text: String, expected: Int?) {
  #expect(RecipeStepDuration.seconds(timeRequired: structured, text: text) == expected)
}

@Test func independentStepDeadlinesAndStaleDelivery() throws {
  let now = Date(timeIntervalSince1970: 1000)
  let baking = RecipeStepTimer(durationSeconds: 2700, now: now)
  let resting = RecipeStepTimer(durationSeconds: 600, now: now.addingTimeInterval(60))
  let restDeadline = now.addingTimeInterval(660)
  let restored = try JSONDecoder().decode(RecipeStepTimer.self, from: JSONEncoder().encode(baking))
  #expect(restored.remainingSeconds(at: restDeadline) == 2040)
  #expect(!RecipeStepTimer.isDue(baking.id, current: restored, at: restDeadline))
  #expect(resting.elapsedFraction(at: restDeadline) == 1)
  #expect(RecipeStepTimer.isDue(resting.id, current: resting, at: restDeadline))
  #expect(!RecipeStepTimer.isDue(resting.id, current: nil, at: restDeadline))
  let restarted = RecipeStepTimer(durationSeconds: 600, now: restDeadline)
  #expect(!RecipeStepTimer.isDue(resting.id, current: restarted, at: restarted.endsAt))
  #expect(RecipeStepTimer.isDue(baking.id, current: restored, at: restored.endsAt))
}
