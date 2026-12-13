package fr.parcourses.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RecipeStepTimerTest {
    @Test
    fun resolvesStepDuration() {
        assertEquals(90, RecipeStepDuration.seconds("PT90S", "Cuire 5 min puis laisser reposer 10 min"))
        assertEquals(2700, RecipeStepDuration.seconds("PT0M", "Enfourner 45 min"))
        assertEquals(600, RecipeStepDuration.seconds("PT1M2M", "Repos 10 min"))
        assertEquals(4800, RecipeStepDuration.seconds(null, "Attendre 1 h 20 min"))
        assertEquals(null, RecipeStepDuration.seconds(null, "Cuire 5 min puis laisser reposer 10 min"))
        assertEquals(null, RecipeStepDuration.seconds(null, "Cuire 5 à 10 min"))
        assertEquals(null, RecipeStepDuration.seconds(null, "Cuire à 180 °C"))
    }

    @Test
    fun independentStepDeadlinesAndStaleDelivery() {
        val now = Instant.ofEpochSecond(1000)
        val baking = RecipeStepTimer.start(2700, now)
        val resting = RecipeStepTimer.start(600, now.plusSeconds(60))
        val restDeadline = now.plusSeconds(660)
        assertEquals(2040, baking.remainingSeconds(restDeadline))
        assertFalse(RecipeStepTimer.isDue(baking.id, baking, restDeadline))
        assertEquals(1.0, resting.elapsedFraction(restDeadline), 0.0)
        assertTrue(RecipeStepTimer.isDue(resting.id, resting, restDeadline))
        assertFalse(RecipeStepTimer.isDue(resting.id, null, restDeadline))
        val restarted = RecipeStepTimer.start(600, restDeadline)
        assertFalse(RecipeStepTimer.isDue(resting.id, restarted, restarted.endsAt))
        assertTrue(RecipeStepTimer.isDue(baking.id, baking, baking.endsAt))
    }
}
