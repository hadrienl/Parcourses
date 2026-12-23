package fr.parcourses.app

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.parcourses.core.data.repository.CheckSubject
import fr.parcourses.core.data.sync.AccountKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.UUID
import kotlin.time.Clock

/** Alerte d'un minuteur reçue par [MainActivity] (#243) : à froid, app ouverte, puis recréation sans rejeu. */
@RunWith(AndroidJUnit4::class)
@Config(application = MenusJourneyApp::class, qualifiers = "w360dp-h740dp-xxhdpi")
class RecipeNotificationActivityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<MenusJourneyApp>()
    private val entry = UUID.randomUUID().toString()

    @Before
    fun setUp() {
        app.container.accountKind.write(AccountKind.Email)
        val steps = (1..40).joinToString { """{"text":"Étape numéro $it, remuer doucement."}""" }
        app.server.entries =
            Json
                .parseToJsonElement(
                    """[{"id":"$entry","calendar_id":"c1","date":"${LocalDate.now()}","servings":2,"revision":1,
                    "recipe":{"name":"Gratin","recipeIngredient":[],"recipeInstructions":[$steps]}}]""",
                ).jsonArray
    }

    private fun touched(step: Int) =
        Intent(app, MainActivity::class.java).putExtra(
            RecipeDestination.KEY,
            RecipeDestination(
                accountId = app.server.account.toString(),
                entryId = entry,
                revision = 1,
                source = RecipeDestination.STEP_TIMER,
                stepIndex = step,
            ).toJson(),
        )

    private fun sheets() = rule.onAllNodesWithTag(TAG_RECIPE_DETAIL).fetchSemanticsNodes().size

    private fun awaitStep(step: Int) {
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(recipeStepTag(step)).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithTag(recipeStepTag(step)).assertIsDisplayed()
        assertEquals(1, sheets())
    }

    /** Courses en cours au moment du lancement : reprises d'abord, la recette par-dessus ; la fermer y ramène. */
    @Test
    fun aTouchedAlertOpensOverTheShoppingResumedAtLaunch() {
        val now = Clock.System.now()
        val visit =
            runBlocking {
                val list = app.container.lists.createList("Courses", now)
                val milk = app.container.lists.addItem(list.id, "lait", "lait", null, null, "dairy", now)
                val visit = app.container.visits.startVisit(STORE, list.id, false, now)
                app.container.visits.checkItem(visit.id, milk.id, CheckSubject.Category("dairy"), now)
                visit.id
            }
        ActivityScenario.launch<MainActivity>(touched(30)).use {
            awaitStep(30)
            rule.onNodeWithContentDescription("Fermer").performClick()
            rule.waitUntil(10_000) { sheets() == 0 }
            rule.waitUntil(10_000) { rule.onAllNodesWithTag("shoppingHeader").fetchSemanticsNodes().isNotEmpty() }
            assertNull(
                runBlocking {
                    app.container.visits
                        .visit(visit)
                        ?.endedAt
                },
            )
        }
    }

    @Test
    fun aTouchedAlertOpensItsStepColdThenWarmAndIsNeverReplayed() {
        ActivityScenario.launch<MainActivity>(touched(30)).use { scenario ->
            awaitStep(30)
            assertNull(app.container.recipeNotifications.pending.value)
            scenario.onActivity { activity ->
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, touched(0))
            }
            awaitStep(0)

            rule.onNodeWithContentDescription("Fermer").performClick()
            rule.waitUntil(10_000) { sheets() == 0 }
            scenario.recreate()
            rule.waitForIdle()
            assertEquals(0, sheets())
            assertNull(app.container.recipeNotifications.pending.value)
        }
    }

    private companion object {
        const val STORE = "00000000-0000-4000-8000-000000000001"
    }
}
