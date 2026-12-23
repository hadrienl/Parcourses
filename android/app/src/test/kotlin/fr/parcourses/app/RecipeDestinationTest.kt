package fr.parcourses.app

import android.app.Application
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID

/** Destination d'une notification de recette (#243). Mêmes cas qu'iOS (`RecipeFavoritesTests`). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeDestinationTest {
    private val account = UUID.randomUUID().toString()
    private val entry = UUID.randomUUID().toString()
    private val timer =
        RecipeDestination(
            accountId = account,
            calendarId = UUID.randomUUID().toString(),
            entryId = entry,
            revision = 3,
            source = RecipeDestination.STEP_TIMER,
            stepIndex = 1,
        )

    private fun intent(json: String?) = Intent().putExtra(RecipeDestination.KEY, json)

    private fun resolve(
        destination: RecipeDestination = timer,
        accountId: String = account,
        entries: Set<String> = setOf(entry),
        favorites: Set<String> = emptySet(),
        isFresh: Boolean = true,
        sessionLost: Boolean = false,
    ) = RecipeDestinationOutcome.resolve(destination, accountId, entries, favorites, isFresh, sessionLost)

    @Test
    fun aDestinationSurvivesItsIntent() {
        assertEquals(timer, RecipeDestination.of(intent(timer.toJson())))
        val favorite = RecipeDestination(account, favoriteId = entry, source = "favorite_reminder")
        assertEquals(favorite, RecipeDestination.of(intent(favorite.toJson())))
    }

    /** Notification d'une version antérieure, ou données illisibles : aucune recette au hasard. */
    @Test
    fun anAlertWithoutContextOpensNothing() {
        assertNull(RecipeDestination.of(null))
        assertNull(RecipeDestination.of(Intent()))
        assertNull(RecipeDestination.of(intent("pas du JSON")))
        assertNull(RecipeDestination.of(intent("[]")))
        assertNull(RecipeDestination.of(intent(timer.copy(entryId = null).toJson())))
        assertNull(RecipeDestination.of(intent(timer.copy(accountId = "moi").toJson())))
        assertNull(RecipeDestination.of(intent(timer.toJson().replace("\"recipe\"", "\"list\""))))
    }

    @Test
    fun anIntentReplayedFromRecentsOpensNothing() {
        val replayed = intent(timer.toJson()).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertNull(RecipeDestination.of(replayed))
    }

    @Test
    fun aRecipeOpensOnlyForItsAccountAndWhileItExists() {
        val open = RecipeDestinationOutcome.OpenEntry(entry)
        assertEquals(open, resolve())
        assertEquals("identifiant en capitales", open, resolve(accountId = account.uppercase()))
        assertEquals("gardée sur l'appareil", open, resolve(isFresh = false))
        assertEquals(RecipeDestinationOutcome.Unavailable, resolve(accountId = UUID.randomUUID().toString()))
        assertEquals(RecipeDestinationOutcome.Unavailable, resolve(entries = emptySet()))
        assertEquals(RecipeDestinationOutcome.NotLoaded, resolve(entries = emptySet(), isFresh = false))
        assertEquals(RecipeDestinationOutcome.NotLoaded, resolve(accountId = "", isFresh = false))
        assertEquals(RecipeDestinationOutcome.Unavailable, resolve(isFresh = false, sessionLost = true))
    }

    /** Copie favorite (#235) ; un minuteur, qui ne sait pas la distinguer d'un plat, porte les deux identifiants. */
    @Test
    fun aFavoriteOpensItsCopy() {
        val copy = timer.copy(entryId = null, favoriteId = entry)
        val open = RecipeDestinationOutcome.OpenFavorite(entry)
        assertEquals(open, resolve(copy, favorites = setOf(entry)))
        assertEquals(open, resolve(timer.copy(favoriteId = entry), entries = emptySet(), favorites = setOf(entry)))
        assertEquals(RecipeDestinationOutcome.OpenEntry(entry), resolve(timer.copy(favoriteId = entry)))
        assertEquals("retirée", RecipeDestinationOutcome.Unavailable, resolve(copy))
        assertEquals(RecipeDestinationOutcome.NotLoaded, resolve(copy, isFresh = false))
    }

    @Test
    fun aStepIsShownOnlyForTheSameRevision() {
        val recipe =
            RecipeView(
                Json
                    .parseToJsonElement(
                        """{"id":"$entry","revision":3,"recipe":{"name":"Soupe",
                        "recipeInstructions":[{"text":"Couper"},{"text":"Cuire"}]}}""",
                    ).jsonObject,
            )

        fun step(destination: RecipeDestination) = RecipeStepTarget.of(destination, entry)?.step(recipe)
        assertEquals(1, step(timer))
        assertNull("recette modifiée", step(timer.copy(revision = 2)))
        assertNull("étape disparue", step(timer.copy(stepIndex = 2)))
        assertNull(step(timer.copy(revision = null)))
        assertNull("rappel sans étape", step(timer.copy(stepIndex = null)))
        assertNull("autre recette", RecipeStepTarget.of(timer, "e2")?.step(recipe))
    }

    /** Une notification touchée pendant qu'une autre s'ouvre n'est pas perdue. */
    @Test
    fun theRouterForgetsOnlyTheTreatedDestination() {
        val router = RecipeNotificationRouter()
        val next = timer.copy(stepIndex = 0)
        router.receive(timer)
        router.receive(next)
        router.consume(timer)
        assertEquals(next, router.pending.value)
        router.consume(next)
        assertNull(router.pending.value)
    }
}
