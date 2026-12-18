package fr.parcourses.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RecipeStepTimerTest {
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
