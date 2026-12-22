package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Deux appuis sur le cœur (#235) dans le même instant. Règle v2 : comme sur l'appareil, une coroutine lancée attend son
 * tour, alors que la règle d'origine la démarre aussitôt et cacherait le défaut.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeFavoriteDoubleTapTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aDoubleTapSendsOneRequestAndNoFailure() {
        val gateway =
            MenusStateTest.MenusGateway(
                Json
                    .parseToJsonElement(
                        """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[{"id":"e1",
                        "calendar_id":"cal","date":"2026-12-22","servings":2,"revision":1,"recipe":{"name":"Soupe",
                        "recipeInstructions":[{"text":"Cuire"}]}}]}""",
                    ).jsonObject,
            )
        val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("menus", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val menus = MenusState(gateway, preferences, {})
        runBlocking { menus.reload() }
        val answer = CompletableDeferred<Unit>()
        gateway.gates["favorite_add"] = answer
        lateinit var navigation: AppNavigation
        rule.setContent {
            navigation = rememberAppNavigation()
            CookingRecipe(navigation, menus)
        }
        rule.runOnIdle { navigation.recipe = "e1" }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(TAG_RECIPE_FAVORITE).fetchSemanticsNodes().isNotEmpty() }
        val tap =
            rule
                .onNodeWithTag(TAG_RECIPE_FAVORITE)
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .action!!
        rule.runOnIdle {
            tap()
            tap()
        }
        // Avant la réponse : la réussite de la première demande effacerait l'échec d'une seconde.
        rule.runOnIdle {
            assertTrue(menus.favoriteBusy)
            assertNull(menus.favoriteFailure)
        }
        answer.complete(Unit)
        rule.waitUntil(5_000) { !menus.favoriteBusy }
        assertEquals(1, gateway.done.count { it == "favorite_add" })
        assertNull(menus.favoriteFailure)
    }
}
