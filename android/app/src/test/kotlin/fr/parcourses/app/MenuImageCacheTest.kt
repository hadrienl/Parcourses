package fr.parcourses.app

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.MenuImageCache
import fr.parcourses.core.designsystem.MenuImageCache.Variant
import fr.parcourses.core.model.MenuImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.io.IOException

/** Cache des photos privées (#182) : compte, accès, hors connexion, purge et place occupée. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class MenuImageCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val dish = photo(IllustratedRecipeFixture.dish)
    private val pan = photo(IllustratedRecipeFixture.pan)
    private val requests = mutableListOf<String>()
    private var answer: suspend (String) -> ByteArray? = { IllustratedRecipeFixture.bytes(it) }
    private var closed = false
    private var time = 1_000_000_000_000L
    private val root get() = File(tmp.root, "menu-images")

    private fun photo(hash: String) = MenuImage("sha256:$hash", 960, 640, "Exemple")

    private fun cache(maxBytes: Long = 100_000_000) =
        MenuImageCache(
            root,
            CoroutineScope(Dispatchers.Unconfined),
            isClosed = { closed },
            io = Dispatchers.Unconfined,
            now = { time },
            maxBytes = maxBytes,
        ) { path, account ->
            requests += "$account:$path"
            answer(path.split("/")[1])
        }

    private fun stored(account: String = A) =
        File(root, account)
            .list()
            .orEmpty()
            .toList()
            .sorted()

    private val dishHash get() = dish.hash!!
    private val panHash get() = pan.hash!!

    @Test
    fun aPhotoIsDownloadedOnceThenReadOffline() =
        runBlocking<Unit> {
            val cache = cache()
            assertNull("aucun compte ouvert", cache.image(dish, Variant.Thumb, 100))
            cache.activate(A)
            assertNotNull(cache.image(dish, Variant.Thumb, 100))
            assertNotNull(cache.image(dish, Variant.Thumb, 100))
            assertEquals(listOf("$A:aa/$dishHash/thumb.webp"), requests)
            assertNotNull(cache.remembered(dish, Variant.Thumb, 100))

            // Lancement suivant, en mode avion.
            answer = { throw IOException("hors ligne") }
            val next = cache().also { it.activate(A) }
            assertNull(next.remembered(dish, Variant.Thumb, 100))
            assertNotNull(next.image(dish, Variant.Thumb, 100))
            assertNull(next.image(dish, Variant.Full, 100))
        }

    @Test
    fun aLargePhotoIsDecodedNoLargerThanNeeded() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            assertEquals(960, cache.image(dish, Variant.Full, 900)!!.width)
            assertEquals(480, cache.image(dish, Variant.Full, 400)!!.width)
        }

    @Test
    fun theScreenWaitsForARunningDownloadInsteadOfDoublingIt() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            val gate = CompletableDeferred<Unit>()
            answer = {
                gate.await()
                IllustratedRecipeFixture.bytes(it)
            }
            cache.prefetch("menus", listOf(dish))
            val shown = async(Dispatchers.Unconfined) { cache.image(dish, Variant.Thumb, 100) }
            gate.complete(Unit)
            assertNotNull(shown.await())
            assertEquals(1, requests.count { it.endsWith("thumb.webp") })
        }

    @Test
    fun refusedOrUnreadablePhotosAreNeitherShownNorKept() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            answer = { null }
            assertNull(cache.image(dish, Variant.Thumb, 100))
            answer = { "<html>".toByteArray() }
            assertNull(cache.image(dish, Variant.Thumb, 100))
            assertNull(cache.image(MenuImage("sha256:../x", 1, 1), Variant.Thumb, 100))
            assertEquals(2, requests.size)
            assertEquals(emptyList<String>(), stored())
        }

    @Test
    fun purgingErasesEverythingAndALateAnswerIsDropped() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            cache.image(pan, Variant.Thumb, 100)
            val gate = CompletableDeferred<Unit>()
            answer = {
                gate.await()
                IllustratedRecipeFixture.bytes(it)
            }
            val late = async(Dispatchers.Unconfined) { cache.image(dish, Variant.Thumb, 100) }
            val generation = cache.generation
            closed = true
            cache.purge()
            gate.complete(Unit)
            assertNull(late.await())
            assertFalse(root.exists())
            assertNull(cache.remembered(pan, Variant.Thumb, 100))
            assertTrue(cache.generation > generation)
            // Déconnexion pas finie : une relecture des menus ne rouvre pas le compte.
            assertFalse(cache.activate(A))
            assertNull(cache.image(dish, Variant.Thumb, 100))
            closed = false
            assertTrue(cache.activate(A))
        }

    @Test
    fun anotherAccountErasesThePhotosOfTheFirst() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            cache.image(dish, Variant.Thumb, 100)
            // Une liste ne remplace pas le compte des menus.
            assertFalse(cache.activate(B, replaces = false))
            assertEquals(1, stored().size)
            assertTrue(cache.activate(B))
            assertFalse(File(root, A).exists())
            assertNull(cache.remembered(dish, Variant.Thumb, 100))
            assertFalse(cache.activate("../autre"))
        }

    @Test
    fun losingAccessErasesThePhotosOfTheRecipe() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            cache.image(dish, Variant.Thumb, 100)
            cache.image(pan, Variant.Thumb, 100)
            val generation = cache.generation
            cache.reconcile(A, setOf(dishHash, panHash))
            assertEquals("rien n’a changé", generation, cache.generation)
            cache.reconcile(B, emptySet())
            assertEquals(2, stored().size)

            cache.reconcile(A, setOf(dishHash))
            assertEquals(listOf("$dishHash-thumb.webp"), stored())
            assertNull(cache.remembered(pan, Variant.Thumb, 100))
            assertTrue(cache.generation > generation)

            // Recette plus accessible : la photo n'est plus demandée. Annoncée par un nouvel instantané, elle l'est.
            val asked = requests.size
            assertNull(cache.image(pan, Variant.Thumb, 100))
            assertEquals("aucune requête sans accès", asked, requests.size)
            assertEquals(1, stored().size)
            cache.expect(A, setOf(panHash))
            cache.image(pan, Variant.Full, 100)
            assertEquals(2, stored().size)
        }

    @Test
    fun prefetchingStartsAgainWhenAccessComesBack() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            cache.prefetch("list:1", listOf(dish))
            assertEquals(2, stored().size)
            cache.reconcile(A, emptySet())
            assertEquals(0, stored().size)
            cache.reconcile(A, setOf(dishHash))
            cache.prefetch("list:1", listOf(dish))
            assertEquals(2, stored().size)
        }

    /** Accès perdu pendant que la photo arrive : ni montrée, ni gardée. */
    @Test
    fun aPhotoWhoseAccessIsLostOnTheWayIsDropped() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            val gate = CompletableDeferred<Unit>()
            answer = {
                gate.await()
                IllustratedRecipeFixture.bytes(it)
            }
            val late = async(Dispatchers.Unconfined) { cache.image(dish, Variant.Thumb, 100) }
            cache.reconcile(A, emptySet())
            gate.complete(Unit)
            assertNull(late.await())
            assertNull(cache.remembered(dish, Variant.Thumb, 100))
            assertEquals(0, stored().size)
        }

    @Test
    fun prefetchingStopsOfflineAndResumesAfterAMinute() =
        runBlocking<Unit> {
            val cache = cache().also { it.activate(A) }
            answer = { throw IOException("hors ligne") }
            cache.prefetch("menus", listOf(dish, pan))
            val tried = requests.size
            assertEquals(3, tried)
            // Les menus se relisent toutes les 3 s : rien ne repart avant une minute.
            cache.prefetch("menus", listOf(dish, pan))
            assertEquals(tried, requests.size)

            answer = { IllustratedRecipeFixture.bytes(it) }
            time += 60_000
            val arrivals = cache.arrivals
            cache.prefetch("menus", listOf(dish, pan))
            assertEquals(4, stored().size)
            assertEquals(arrivals + 4, cache.arrivals)

            // Tout est là : plus aucune requête, même plus tard.
            val done = requests.size
            time += 3_600_000
            cache.prefetch("menus", listOf(dish, pan))
            cache.prefetch("list:1", listOf(dish))
            assertEquals(done, requests.size)
        }

    @Test
    fun theLeastRecentlySeenPhotosLeaveFirst() =
        runBlocking<Unit> {
            val room = IllustratedRecipeFixture.bytes(dishHash).size + IllustratedRecipeFixture.bytes(panHash).size
            val cache = cache(maxBytes = room.toLong()).also { it.activate(A) }
            cache.image(dish, Variant.Thumb, 100)
            time += 10_000
            cache.image(pan, Variant.Thumb, 100)
            time += 10_000
            // Relue sur l'appareil : elle redevient la plus récente.
            cache.stored(dish, Variant.Thumb, 256)
            time += 10_000
            cache.image(photo(IllustratedRecipeFixture.tomatoes), Variant.Thumb, 100)
            assertFalse("$panHash-thumb.webp" in stored())
            assertTrue("$dishHash-thumb.webp" in stored())
        }

    private companion object {
        const val A = "aaaaaaaa-0000-4000-8000-000000000001"
        const val B = "bbbbbbbb-0000-4000-8000-000000000002"
    }
}
