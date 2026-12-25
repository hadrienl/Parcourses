package fr.parcourses.feature.lists

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// Pastille « Ranger « X » » (#186) : une rotation la garde, quitter l'écran l'oublie.
@RunWith(AndroidJUnit4::class)
class AisleOfferLifecycleTest : ListsTest() {
    @Test
    fun theOfferSurvivesARotationAndLeavesWithTheScreen() {
        val id = runBlocking { lists.createList("Courses", clock).id }
        val model = detailModel(id)
        model.uiState.await { it.isLoaded }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val show = { activity: ComponentActivity ->
                activity.setContent { ParcoursesTheme { ListDetailRoute(model, onBack = {}) } }
            }
            scenario.onActivity(show)
            model.type("goupillon")
            model.submit()
            model.uiState.await { it.aisleOffer != null }

            scenario.recreate()
            scenario.onActivity(show)
            assertEquals(
                "goupillon",
                model.uiState
                    .await { it.rows() == 1 }
                    .aisleOffer
                    ?.label,
            )

            scenario.moveToState(Lifecycle.State.DESTROYED)
            model.uiState.await { it.aisleOffer == null }
        }
    }

    private fun ListDetailUiState.rows() = sections.sumOf { it.items.size }
}
