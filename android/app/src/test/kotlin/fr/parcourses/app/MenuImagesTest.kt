package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.MenuImageCache
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import fr.parcourses.feature.shopping.recipes.ListRecipe
import fr.parcourses.feature.shopping.recipes.ListRecipes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.uuid.Uuid

/** Photos lues dans les recettes v1 et v2 (#182), puis suivies par les menus et les recettes des listes. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class MenuImagesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val fixture = IllustratedRecipeFixture
    private val dish = fixture.dish
    private val pan = fixture.pan
    private val tomatoes = fixture.tomatoes
    private val menus by lazy {
        ApplicationProvider
            .getApplicationContext<Application>()
            .getSharedPreferences("menus", Context.MODE_PRIVATE)
            .also { it.edit().clear().commit() }
    }
    private val root get() = File(tmp.root, "menu-images")
    private val lists get() = File(tmp.root, "list-recipes")
    private val access by lazy {
        val cache =
            MenuImageCache(root, CoroutineScope(Dispatchers.Unconfined), io = Dispatchers.Unconfined) { path, _ ->
                fixture.bytes(path.split("/")[1])
            }
        MenuImageAccess(cache, menus, lists, Dispatchers.Unconfined)
    }

    private fun stored(account: String) =
        File(root, account)
            .list()
            .orEmpty()
            .map { it.take(64) }
            .toSet()

    private fun snapshot(
        date: LocalDate = LocalDate.now(),
        recipe: String = fixture.recipe,
    ): JsonObject =
        fixture.json(
            """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],
            "entries":[{"id":"e1","calendar_id":"cal","date":"$date","recipe":$recipe}]}""",
        )

    @Test
    fun aRecipeGivesItsPhotos() {
        val recipe = snapshot().menuEntries().single().recipe
        assertEquals(dish, recipe.image?.hash)
        assertEquals("Spaghetti nappés de tomates cerises", recipe.image?.caption)
        assertEquals("Exemple généré pour Parcourses", recipe.image?.creditText)
        assertEquals(listOf(dish, tomatoes, pan), recipe.images.map { it.hash })
        val view = RecipeView(fixture.entry)
        assertEquals(listOf(pan, null, null), view.stepImages.map { it?.hash })
    }

    @Test
    fun aRecipeWithoutPhotoOrWithAnUnreadableOneStaysReadable() {
        val v1 = """{"name":"Soupe","recipeIngredient":[{"name":"Poireaux"}],"recipeInstructions":[{"text":"Cuire"}]}"""
        val entry = snapshot(recipe = v1).menuEntries().single()
        assertNull(entry.recipe.image)
        assertTrue(entry.recipe.images.isEmpty())
        for (image in listOf(
            "null",
            """"https://exemple.fr/a.jpg"""",
            """["x"]""",
            "{}",
            """{"identifier":"sha256:../../x","width":1,"height":1}""",
            """{"identifier":"sha256:${"A".repeat(64)}"}""",
        )) {
            val recipe = snapshot(recipe = """{"name":"Soupe","image":$image}""").menuEntries().single().recipe
            assertEquals("Soupe", recipe.name)
            assertNull(image, recipe.image)
        }
    }

    @Test
    fun menusPrefetchTheComingDaysAndForgetARemovedRecipe() =
        runBlocking<Unit> {
            val gateway = MenusStateTest.MenusGateway(snapshot())
            val state = MenusState(gateway, menus, {}, io = Dispatchers.Unconfined, images = access)
            state.reload()
            val account = gateway.account.toString()
            assertEquals(setOf(dish, tomatoes, pan), stored(account))

            // Recette retirée du calendrier, ou calendrier qui n'est plus partagé.
            gateway.snapshot = fixture.json("""{"calendars":[],"entries":[]}""")
            state.reload()
            assertEquals(emptySet<String>(), stored(account))

            // Copie favorite (#235) : ses photos restent, même sans son plat.
            gateway.snapshot = snapshot()
            state.reload()
            gateway.snapshot =
                fixture.json(
                    """{"calendars":[],"entries":[],"favorites":[{"id":"f1","servings":2,
                    "created_at":"2026-12-01T10:00:00Z","recipe":${fixture.recipe}}]}""",
                )
            state.reload()
            assertEquals(setOf(dish, tomatoes, pan), stored(account))
            gateway.snapshot = fixture.json("""{"calendars":[],"entries":[]}""")
            state.reload()
            assertEquals(emptySet<String>(), stored(account))

            // Trop loin : téléchargées à l'ouverture seulement.
            gateway.snapshot = snapshot(LocalDate.now().plusDays(14))
            state.reload()
            assertEquals(emptySet<String>(), stored(account))
            assertNotNull(
                access.cache.image(
                    state.entries
                        .single()
                        .recipe.image!!,
                    MenuImageCache.Variant.Thumb,
                    100,
                ),
            )
            assertEquals(setOf(dish), stored(account))
        }

    @Test
    fun offlineTheStoredAccountFindsItsPhotos() =
        runBlocking<Unit> {
            val gateway = MenusStateTest.MenusGateway(snapshot())
            MenusState(gateway, menus, {}, io = Dispatchers.Unconfined, images = access).reload()
            gateway.isOffline = true
            gateway.stored = StoredSessionAccount(gateway.account, "a@exemple.fr")
            val offline = fixture.cache(offline = { true }, account = null, root = root)
            val relaunched = MenuImageAccess(offline, menus, lists, Dispatchers.Unconfined)
            val state = MenusState(gateway, menus, {}, io = Dispatchers.Unconfined, images = relaunched)
            state.reload()
            assertTrue(state.offline)
            assertNotNull(
                offline.image(
                    state.entries
                        .single()
                        .recipe.image!!,
                    MenuImageCache.Variant.Full,
                    400,
                ),
            )
        }

    @Test
    fun aListKeepsThePhotosOfItsRecipesUntilItLeaves() =
        runBlocking<Unit> {
            val account = fixture.ACCOUNT
            val recipes =
                ListRecipes("l1", listOf(ListRecipe("e1", "2026-12-19", 0, recipe = fixture.json(fixture.recipe))))
            val folder = File(lists, account).also { it.mkdirs() }
            File(
                folder,
                "l1.json",
            ).writeText("""{"list_id":"l1","recipes":[{"entry_id":"e1","recipe":${fixture.recipe}}]}""")
            // Reprise directe du mode courses : la liste ouvre le compte elle-même.
            access.listRecipesChanged(account, recipes)
            assertEquals(setOf(dish, tomatoes, pan), stored(account))
            File(folder, "l1.json").delete()
            access.listRecipesChanged(account, null)
            assertEquals(emptySet<String>(), stored(account))
        }

    /** Une liste relit d'anciens menus pendant que les nouveaux arrivent : son résultat ne gagne pas. */
    @Test
    fun crossedReconciliationsKeepTheNewestRecipes() =
        runBlocking<Unit> {
            val account = fixture.ACCOUNT
            val waiting = ArrayDeque<Runnable>()
            val held =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) = waiting.addLast(block)
                }

            // La dernière tâche posée passe la première : le pire ordre.
            fun drain() {
                while (waiting.isNotEmpty()) waiting.removeLast().run()
            }
            val cache =
                MenuImageCache(root, CoroutineScope(Dispatchers.Unconfined), io = held) { path, _ ->
                    fixture.bytes(path.split("/")[1])
                }
            val crossed = MenuImageAccess(cache, menus, lists, Dispatchers.Unconfined)

            fun reconcile() = launch(Dispatchers.Unconfined) { crossed.reconcile(account) }
            launch(Dispatchers.Unconfined) { cache.activate(account) }
            drain()
            menus.edit().putString(account, """{"entries":[]}""").commit()
            val old = reconcile()
            menus.edit().putString(account, snapshot().toString()).commit()
            val new = reconcile()
            drain()
            joinAll(old, new)
            cache.prefetch("menus", snapshot().menuEntries().flatMap { it.recipe.images })
            drain()
            assertEquals(setOf(dish, tomatoes, pan), stored(account))
        }

    /** Écran quitté pendant la réconciliation : les photos retirées partent quand même. */
    @Test
    fun aCancelledReconciliationStillErasesThePhotos() =
        runBlocking<Unit> {
            val account = fixture.ACCOUNT
            File(root, account).mkdirs()
            File(root, "$account/$dish-thumb.webp").writeBytes(fixture.bytes(dish))
            menus.edit().putString(account, """{"entries":[]}""").commit()
            val waiting = ArrayDeque<Runnable>()
            val held =
                object : CoroutineDispatcher() {
                    override fun dispatch(
                        context: CoroutineContext,
                        block: Runnable,
                    ) = waiting.addLast(block)
                }
            val cache = MenuImageCache(root, CoroutineScope(Dispatchers.Unconfined), io = held) { _, _ -> null }
            val left = launch(Dispatchers.Unconfined) { MenuImageAccess(cache, menus, lists, held).activate(account) }
            waiting.removeFirst().run()
            assertEquals(setOf(dish), stored(account))
            left.cancel()
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
            left.join()
            assertEquals(emptySet<String>(), stored(account))
        }

    @Test
    fun aRefusedPhotoIsNotAnOutage() =
        runBlocking<Unit> {
            val gateway =
                object : RemoteGateway by MenusStateTest.MenusGateway(snapshot()) {
                    override suspend fun menuImageData(
                        path: String,
                        account: Uuid,
                    ): ByteArray = throw if (path == "refus") RemoteError.Forbidden() else RemoteError.Network()
                }
            assertNull(gateway.menuImageOrNull("refus", fixture.ACCOUNT))
            val outage = runCatching { gateway.menuImageOrNull("panne", fixture.ACCOUNT) }.exceptionOrNull()
            assertTrue(outage is RemoteError.Network)
        }
}
