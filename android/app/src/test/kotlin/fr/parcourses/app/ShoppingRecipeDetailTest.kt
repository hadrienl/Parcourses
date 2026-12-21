package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sync.SharedPreferencesSyncCursors
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.network.RemoteError
import fr.parcourses.feature.shopping.recipes.ListRecipe
import fr.parcourses.feature.shopping.recipes.ListRecipesRefresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.uuid.Uuid

/** Feuille de recette du mode courses (#181) : composant commun, lecture seule, ingrédient consulté marqué. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ShoppingRecipeDetailTest {
    @get:Rule
    val rule = createComposeRule()

    private val recipe =
        ListRecipe(
            entryId = "e1",
            date = "2026-12-09",
            position = 0,
            servings = 4.0,
            revision = 3,
            recipe =
                Json.parseToJsonElement(
                    """
                    {"name":"Ratatouille","recipeIngredient":[
                      {"name":"Tomates","value":125,"unitCode":"GRM"},
                      {"name":"Courgettes","value":0.5,"unitCode":"C62"}],
                     "recipeInstructions":[{"text":"Couper les tomates."}]}
                    """.trimIndent(),
                ) as JsonObject,
        )

    @Test
    fun theConsultedIngredientIsMarkedWithoutColourAlone() {
        var keepsScreenOn = true
        rule.setContent {
            val view = LocalView.current
            ParcoursesTheme {
                shoppingRecipeContent(
                    recipe,
                    listOf(0),
                    MaterialTheme.colorScheme.surfaceContainerLow,
                    { Text("Carte de la ligne") },
                    {},
                )
            }
            keepsScreenOn = view.keepScreenOn
        }
        rule.onNodeWithText("Ratatouille").assertExists()
        rule.onNodeWithText("Carte de la ligne").assertExists()
        // Graisse, repère « ▸ » et lecture TalkBack : pas la seule couleur.
        rule
            .onNodeWithTag(recipeIngredientTag(0))
            .assert(hasContentDescription("Tomates, 500 grammes, ingrédient consulté"))
        rule.onNodeWithText("▸ Tomates", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag(recipeIngredientTag(1)).assert(hasContentDescription("Courgettes, 2 pièce(s)"))
        // Lecture seule : pas de case à cocher, pas d'écran gardé allumé par la recette.
        val toggle = rule.onNodeWithTag(recipeIngredientTag(0)).fetchSemanticsNode().config
        assertFalse(SemanticsProperties.ToggleableState in toggle)
        assertFalse(keepsScreenOn)
    }

    @Test
    fun theMenusCacheTellsWhetherAListComesFromABatch() {
        val prefs =
            RuntimeEnvironment.getApplication().getSharedPreferences("menus-test", Context.MODE_PRIVATE).also {
                it
                    .edit()
                    .clear()
                    .putString("acc", """{"calendars":[],"batches":[{"id":"b","list_id":"l1"}]}""")
                    .putString("other", """{"batches":[{"id":"c","list_id":"l2"}]}""")
                    .putString("pending.acc", "pas du json")
                    .commit()
            }
        assertTrue(menusCacheHasBatch(prefs, "acc", "l1"))
        // Le lot d'un autre compte ne compte pas.
        assertFalse(menusCacheHasBatch(prefs, "acc", "l2"))
        assertFalse(menusCacheHasBatch(prefs, "nobody", "l1"))
    }

    /**
     * Relecture de #199 : hors connexion, la session du serveur ne se rafraîchit pas ; le cache est quand même lu, sous
     * le compte enregistré sur l'appareil, et l'entrée « Recettes indisponibles » reste possible.
     */
    @Test
    fun theCacheIsReadOfflineUnderTheAccountKeptOnTheDevice() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val cursors = SharedPreferencesSyncCursors(app).also { it.accountId = Uuid.parse(ACCOUNT) }
            val menus =
                app.getSharedPreferences("menus-offline", Context.MODE_PRIVATE).also {
                    it
                        .edit()
                        .clear()
                        .putString(ACCOUNT, """{"batches":[{"id":"b","list_id":"$LIST"}]}""")
                        .commit()
                }
            val dir = File(app.filesDir, "recipes-offline").also { it.deleteRecursively() }
            val online = listRecipesStore(dir, cursors, menus, fetch = { RESPONSE }, io = Dispatchers.Unconfined)
            assertTrue(online.refresh(LIST) is ListRecipesRefresh.Loaded)

            // En magasin : réseau coupé, toute requête échoue.
            val offline =
                listRecipesStore(
                    dir,
                    cursors,
                    menus,
                    fetch = { throw RemoteError.Network(IOException("hors ligne")) },
                    io = Dispatchers.Unconfined,
                )
            assertEquals(ListRecipesRefresh.Failed, offline.refresh(LIST))
            assertEquals(
                "Ratatouille",
                offline
                    .load(LIST)
                    ?.recipes
                    ?.single()
                    ?.name,
            )
            assertTrue(offline.listFromBatch(LIST))
            // Une liste qui ne vient d'aucun lot de ce compte : pas d'entrée inactive.
            assertFalse(offline.listFromBatch("autre"))
        }

    @Test
    fun theEntryKeepsWhatRecipeViewReads() {
        val view = RecipeView(recipe.asEntry())
        assertEquals("e1", view.entryId)
        assertEquals(3L, view.revision)
        assertEquals(4.0, view.servings)
        assertEquals(2, view.ingredients.size)
    }

    private companion object {
        const val ACCOUNT = "11111111-1111-4111-8111-111111111111"
        const val LIST = "00000000-0181-4000-8000-0000000000aa"
        val RESPONSE =
            Json.parseToJsonElement(
                """
                {"list_id":"$LIST","recipes":[{"entry_id":"e1","date":"2026-12-09","position":0,"servings":4,
                 "revision":1,"recipe":{"name":"Ratatouille"}}],"uses":[]}
                """.trimIndent(),
            ) as JsonObject
    }
}
