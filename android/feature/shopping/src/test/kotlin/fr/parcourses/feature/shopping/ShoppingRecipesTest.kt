package fr.parcourses.feature.shopping

import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sync.IdentifierRemap
import fr.parcourses.feature.shopping.recipes.InMemoryRecipeTipMemory
import fr.parcourses.feature.shopping.recipes.ListRecipesStore
import fr.parcourses.feature.shopping.recipes.RecipeSheetTarget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

// Mode courses (#181) : recettes d'un article par-dessus la liste, sans toucher à la visite.
@RunWith(AndroidJUnit4::class)
class ShoppingRecipesTest : ShoppingTest() {
    @get:Rule
    val tmp = TemporaryFolder()

    private var online = true
    private var fromBatch = true
    private var fetches = 0

    /** Réponse de `list_recipes` pour les articles de la liste du test. */
    private var response: JsonObject = JsonObject(emptyMap())

    private fun useStore() {
        recipesStore =
            ListRecipesStore(
                root = tmp.root,
                account = { "11111111-1111-4111-8111-111111111111" },
                fetch = {
                    fetches++
                    if (!online) throw IOException("hors ligne")
                    response
                },
                listFromBatch = { _, _ -> fromBatch },
                io = main,
            )
    }

    private suspend fun tomatoesList(): Triple<String, String, String> {
        val (listId, items) =
            newList(
                Triple("tomates", "produce", null),
                Triple("café", "dairy", null),
                Triple("pain", "bakery", null),
            )
        val tomatoes = items.first { it.label == "tomates" }.id
        val coffee = items.first { it.label == "café" }.id
        response =
            Json
                .parseToJsonElement(
                    """
                    {"list_id":"$listId",
                     "recipes":[
                       {"entry_id":"$NICE","date":"2026-12-11","position":0,"servings":2,"revision":1,"recipe":{"name":"Salade niçoise"}},
                       {"entry_id":"$RATA","date":"2026-12-09","position":0,"servings":4,"revision":1,"recipe":{"name":"Ratatouille"}}],
                     "uses":[
                       {"item_id":"$tomatoes","entry_id":"$RATA","ingredient_indexes":[0],"amount":500,"unit":"g","quantity":"500 g"},
                       {"item_id":"$tomatoes","entry_id":"$NICE","ingredient_indexes":[1],"amount":300,"unit":"g","quantity":"300 g"}]}
                    """.trimIndent(),
                ).jsonObject
        return Triple(listId, tomatoes, coffee)
    }

    private suspend fun TestScope.open(listId: String): ShoppingViewModel {
        val model = model(listId)
        started(model)
        runCurrent()
        return model
    }

    @Test
    fun recipesAreLoadedInTheBackgroundAndCached() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, coffee) = tomatoesList()
            val model = open(listId)
            val state = model.uiState.value
            assertEquals(1, fetches)
            assertEquals(
                listOf("Ratatouille", "Salade niçoise"),
                state.listRecipes!!.usesForItem(tomatoes).map { it.name },
            )
            assertTrue(state.listRecipes!!.usesForItem(coffee).isEmpty())
            assertTrue(state.showsRecipeTip)

            // Hors ligne ensuite, en magasin : le cache suffit.
            online = false
            val offline = open(listId)
            assertEquals(
                2,
                offline.uiState.value.listRecipes!!
                    .recipes.size,
            )
        }

    @Test
    fun theFirstOnlineLoadDoesNotSayOffline() =
        runTest(main) {
            useStore()
            fromBatch = true
            val (listId, _, _) = tomatoesList()
            val state = open(listId).uiState.value
            assertNotNull(state.listRecipes)
            assertFalse(state.listFromBatch)
        }

    @Test
    fun offlineWithoutCacheKeepsNothingButTheBatchFlag() =
        runTest(main) {
            useStore()
            online = false
            val (listId, _, _) = tomatoesList()
            val state = open(listId).uiState.value
            assertNull(state.listRecipes)
            assertTrue(state.listFromBatch)
            assertFalse(state.showsRecipeTip)
        }

    @Test
    fun openingARecipeKeepsTheVisitAndTheChecks() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, _) = tomatoesList()
            val model = open(listId)
            model.toggle(model.uiState.value.row("pain"))
            runCurrent()
            val visit = visits.openVisit()!!.id
            val pending = db.outbox().pending().size
            val order = model.uiState.value.labels()

            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertEquals(RecipeSheetTarget(tomatoes, RATA), model.uiState.value.recipeSheet)
            // Rien n'est écrit : ni coche, ni visite, ni tri.
            assertEquals(pending, db.outbox().pending().size)
            assertEquals(visit, visits.openVisit()!!.id)
            assertEquals(order, model.uiState.value.labels())
            // L'astuce part pour toujours dès qu'une recette est ouverte.
            assertFalse(model.uiState.value.showsRecipeTip)

            // « Aussi dans » : une autre recette de la même ligne remplace la première.
            model.openRecipe(tomatoes, NICE)
            runCurrent()
            assertEquals(
                NICE,
                model.uiState.value.recipeSheet
                    ?.entryId,
            )

            // Cocher pendant la consultation reste possible ; la feuille reste ouverte.
            model.toggle(model.uiState.value.row("tomates"))
            runCurrent()
            assertTrue(
                model.uiState.value
                    .row("tomates")
                    .isChecked,
            )
            assertNotNull(model.uiState.value.recipeSheet)

            model.closeRecipe()
            runCurrent()
            assertNull(model.uiState.value.recipeSheet)
            assertEquals(visit, visits.openVisit()!!.id)
        }

    @Test
    fun aDeletedItemClosesTheSheet() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, _) = tomatoesList()
            val model = open(listId)
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            lists.deleteItem(tomatoes, clock())
            runCurrent()
            after(600)
            assertNull(model.uiState.value.recipeSheet)
        }

    @Test
    fun aRecipeTheItemDoesNotHaveIsNotOpened() =
        runTest(main) {
            useStore()
            val (listId, _, coffee) = tomatoesList()
            val model = open(listId)
            model.openRecipe(coffee, RATA)
            runCurrent()
            assertNull(model.uiState.value.recipeSheet)
        }

    @Test
    fun expiredShoppingClosesTheSheet() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, _) = tomatoesList()
            val model = open(listId)
            model.toggle(model.uiState.value.row("pain"))
            runCurrent()
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertNotNull(model.uiState.value.recipeSheet)

            offset += 46.minutes
            model.foregrounded()
            runCurrent()
            assertTrue(model.uiState.value.expired)
            assertNull(model.uiState.value.recipeSheet)
        }

    @Test
    fun lostAccessClosesTheSheet() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, _) = tomatoesList()
            val model = open(listId)
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertNotNull(model.uiState.value.recipeSheet)

            accessNotices.value = listOf(AccessChange.Removed(listId, "Courses"))
            runCurrent()
            assertTrue(model.uiState.value.accessLost)
            assertNull(model.uiState.value.recipeSheet)
            // Plus de courses : une recette ne se rouvre pas.
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertNull(model.uiState.value.recipeSheet)
        }

    @Test
    fun anIdentifierRemapWithTheSheetOpenClosesItAndForgetsTheCache() =
        runTest(main) {
            useStore()
            val (listId, tomatoes, _) = tomatoesList()
            val remaps = MutableSharedFlow<IdentifierRemap>(extraBufferCapacity = 1)
            val model = model(listId, remaps = remaps)
            started(model)
            runCurrent()
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertNotNull(model.uiState.value.recipeSheet)
            val calls = fetches

            remaps.tryEmit(IdentifierRemap(mapOf(listId to "liste-neuve", tomatoes to "tomates-neuves")))
            runCurrent()
            val state = model.uiState.value
            // Articles neufs côté serveur : plus de recette pour cette visite, sans nouvelle requête.
            assertNull(state.recipeSheet)
            assertTrue(state.listRecipes!!.uses.isEmpty())
            assertFalse(state.listFromBatch)
            assertEquals(calls, fetches)
            assertNull(recipesStore!!.load(listId))
            // La visite continue (la base de ce test n'est pas réécrite : seul l'état en mémoire suit la reprise).
            assertFalse(state.accessLost)
            assertFalse(state.expired)
        }

    @Test
    fun theTipIsHiddenOnceDismissed() =
        runTest(main) {
            useStore()
            val memory = InMemoryRecipeTipMemory()
            recipeTip = memory
            val (listId, _, _) = tomatoesList()
            val model = open(listId)
            assertTrue(model.uiState.value.showsRecipeTip)
            model.dismissRecipeTip()
            runCurrent()
            assertFalse(model.uiState.value.showsRecipeTip)
            assertTrue(memory.isDismissed)
            assertFalse(open(listId).uiState.value.showsRecipeTip)
        }

    @Test
    fun withoutAStoreThereIsNoRecipe() =
        runTest(main) {
            val (listId, tomatoes, _) = tomatoesList()
            val model = open(listId)
            assertNull(model.uiState.value.listRecipes)
            model.openRecipe(tomatoes, RATA)
            runCurrent()
            assertNull(model.uiState.value.recipeSheet)
        }

    private companion object {
        const val RATA = "00000000-0181-4000-8000-000000000101"
        const val NICE = "00000000-0181-4000-8000-000000000102"
    }
}
