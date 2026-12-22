package fr.parcourses.feature.shopping.recipes

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** Cache des recettes d'une liste (#181) : par compte et par liste, gardé hors ligne, effacé à la purge. */
class ListRecipesStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var account: String? = "11111111-1111-4111-8111-111111111111"
    private var response: () -> JsonObject = { RESPONSE }
    private val fetched = mutableListOf<String>()

    /** Changements annoncés (#182) : compte, et nombre de recettes lues ou reçues. */
    private val changes = mutableListOf<Pair<String, Int?>>()

    private fun store() =
        ListRecipesStore(
            root = tmp.root.resolve("list-recipes"),
            account = { account },
            fetch = { listId ->
                fetched += listId
                response()
            },
            isAccessDenied = { it is SecurityException },
            listFromBatch = { _, listId -> listId == LIST },
            onChange = { owner, loaded -> changes += owner to loaded?.recipes?.size },
        )

    @Test
    fun neverLoadedHasNoCache() =
        runTest {
            assertNull(store().load(LIST))
        }

    @Test
    fun refreshWritesTheCacheReadOffline() =
        runTest {
            val store = store()
            val outcome = store.refresh(LIST)
            assertTrue(outcome is ListRecipesRefresh.Loaded)
            assertEquals(listOf(LIST), fetched)
            // Hors ligne ensuite : le cache reste, même après un échec du réseau.
            response = { throw IOException("hors ligne") }
            assertEquals(ListRecipesRefresh.Failed, store.refresh(LIST))
            val cached = store().load(LIST)!!
            assertEquals(2, cached.recipes.size)
            assertEquals("Ratatouille", cached.recipe(RATA)!!.name)
            assertEquals(listOf("500 g", "300 g"), cached.usesForItem(TOMATOES).map { it.quantity })
            // Clé inconnue (#182) ignorée, recette gardée telle quelle pour le composant de recette.
            assertTrue("image" in cached.recipe(NICE)!!.recipe)
        }

    @Test
    fun accessDeniedForgetsTheList() =
        runTest {
            val store = store()
            store.refresh(LIST)
            response = { throw SecurityException("42501 list_access_denied") }
            assertEquals(ListRecipesRefresh.AccessDenied, store.refresh(LIST))
            assertNull(store.load(LIST))
        }

    /** Les photos des recettes (#182) suivent leur cache : lu, remplacé, refusé ou élagué. */
    @Test
    fun everyCacheChangeIsAnnouncedForThePhotos() =
        runTest {
            val store = store()
            val owner = checkNotNull(account)
            store.load(LIST)
            assertEquals("rien en cache", emptyList<Any>(), changes)
            store.refresh(LIST)
            store.load(LIST)
            assertEquals(listOf(owner to 2, owner to 2), changes)
            response = { throw IOException("hors ligne") }
            store.refresh(LIST)
            store.prune(setOf(LIST))
            assertEquals("rien n’a changé", 2, changes.size)
            store.prune(emptySet())
            response = { throw SecurityException("42501 list_access_denied") }
            store.refresh(LIST)
            assertEquals(listOf(owner to null, owner to null), changes.drop(2))
        }

    @Test
    fun cacheIsPerAccount() =
        runTest {
            store().refresh(LIST)
            account = "22222222-2222-4222-8222-222222222222"
            assertNull(store().load(LIST))
            // Sans session : ni lecture ni écriture.
            account = null
            assertNull(store().load(LIST))
        }

    @Test
    fun purgeErasesEverything() =
        runTest {
            val store = store()
            store.refresh(LIST)
            assertTrue(store.purge())
            assertNull(store.load(LIST))
            assertFalse(tmp.root.resolve("list-recipes").exists())
        }

    @Test
    fun unsafeIdentifiersAreRefused() =
        runTest {
            val store = store()
            store.refresh("../evil")
            assertNull(store.load("../evil"))
            assertFalse(tmp.root.resolve("evil.json").exists())
        }

    @Test
    fun manualListHasEmptyArrays() =
        runTest {
            response = { Json.parseToJsonElement("""{"list_id":"$LIST","recipes":[],"uses":[]}""").jsonObject }
            val store = store()
            store.refresh(LIST)
            val cached = store.load(LIST)!!
            assertEquals(RecipeMenu.None, recipeMenu(cached, TOMATOES, store.listFromBatch(LIST)))
        }

    @Test
    fun listFromBatchComesFromTheMenusCache() =
        runTest {
            assertTrue(store().listFromBatch(LIST))
            assertFalse(store().listFromBatch("autre"))
            account = null
            assertFalse(store().listFromBatch(LIST))
        }

    @Test
    fun aResponseArrivingAfterAnAccountChangeIsNotWritten() =
        runTest {
            val first = account
            response = {
                // Déconnexion pendant la requête : le compte suivant ne doit pas hériter de ces recettes.
                account = "22222222-2222-4222-8222-222222222222"
                RESPONSE
            }
            assertEquals(ListRecipesRefresh.Failed, store().refresh(LIST))
            assertNull(store().load(LIST))
            account = first
            assertNull(store().load(LIST))
        }

    @Test
    fun pruneKeepsOnlyTheListsStillOnTheDevice() =
        runTest {
            val other = "00000000-0181-4000-8000-0000000000bb"
            val store = store()
            store.refresh(LIST)
            store.refresh(other)
            store.prune(setOf(other))
            assertNull(store.load(LIST))
            assertTrue(store.load(other) != null)
        }

    @Test
    fun forgetEverywhereCleansEveryAccount() =
        runTest {
            store().refresh(LIST)
            account = "22222222-2222-4222-8222-222222222222"
            store().forgetEverywhere(LIST)
            account = "11111111-1111-4111-8111-111111111111"
            assertNull(store().load(LIST))
        }

    companion object {
        const val LIST = "00000000-0181-4000-8000-0000000000aa"
        const val TOMATOES = "00000000-0181-4000-8000-000000000001"
        const val RATA = "00000000-0181-4000-8000-000000000101"
        const val NICE = "00000000-0181-4000-8000-000000000102"

        val RESPONSE =
            Json
                .parseToJsonElement(
                    """
                    {"list_id":"$LIST",
                     "recipes":[
                       {"entry_id":"$NICE","date":"2026-12-11","position":0,"servings":2,"revision":1,
                        "recipe":{"name":"Salade niçoise","image":"https://example.invalid/s.jpg"}},
                       {"entry_id":"$RATA","date":"2026-12-09","position":0,"servings":4,"revision":3,
                        "recipe":{"name":"Ratatouille","recipeIngredient":[{"name":"Tomates","value":125,"unitCode":"GRM"}]}}],
                     "uses":[
                       {"item_id":"$TOMATOES","entry_id":"$NICE","ingredient_indexes":[1],"amount":300,"unit":"g","quantity":"300 g"},
                       {"item_id":"$TOMATOES","entry_id":"$RATA","ingredient_indexes":[0],"amount":500,"unit":"g","quantity":"500 g","extra":true}],
                     "future_key":1}
                    """.trimIndent(),
                ).jsonObject
    }
}
