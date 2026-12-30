package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import fr.parcourses.feature.lists.RootChrome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

/** État des menus partagé par l'accueil et l'écran Menus (#226). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusStateTest {
    @get:Rule
    val rule = createComposeRule()

    private val tomorrow = LocalDate.now().plusDays(1)

    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    private val snapshot =
        json(
            """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[
            {"id":"e1","calendar_id":"cal","date":"$tomorrow","position":2,"servings":4,"revision":3,"ready":true,
            "recipe":{"name":"Bœuf mariné","prepTime":"PT20M","cookTime":"PT15M","totalTime":"PT12H35M",
            "recipeIngredient":[{"name":"Bœuf"},{"name":"Carottes"}],
            "recipeInstructions":[{"text":"Mariner"},{"text":"Cuire"}]}}]}""",
        )

    /** Passerelle réduite aux menus : tout autre appel échoue. */
    internal class MenusGateway(
        var snapshot: JsonObject,
    ) : RemoteGateway by unused {
        var account = Uuid.random()
        var isOffline = false

        /** Session absente ou refusée par le serveur. */
        var isSignedOut = false
        val failing = mutableSetOf<String>()

        /** Actions menées à bien ; [gates] retient leur réponse, [onDone] change la suite. */
        val done = mutableListOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val answers = mutableMapOf<String, JsonObject>()
        var onDone: (String) -> Unit = {}

        /** Compte gardé sur l'appareil (#229) : lu quand le serveur ne peut pas confirmer la session. */
        var stored: StoredSessionAccount? = null

        override suspend fun currentAccountId(): Uuid {
            if (isSignedOut) throw RemoteError.Unauthorized(noLocalSession = true)
            if (isOffline && stored != null) throw RemoteError.Network()
            return account
        }

        override suspend fun storedSessionAccount(): StoredSessionAccount? = stored

        override suspend fun menusRequest(
            action: String,
            arguments: JsonObject,
        ): JsonObject {
            if (isOffline) throw RemoteError.Network()
            gates[action]?.await()
            if (action in failing) throw RemoteError.Network()
            done += action
            onDone(action)
            return answers[action] ?: snapshot
        }
    }

    private val gateway = MenusGateway(snapshot)

    private fun preferences() =
        ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("menus", Context.MODE_PRIVATE)

    @Test
    fun aSnapshotEntryIsTypedForTheHome() {
        val entry = snapshot.menuEntries().single()
        assertEquals("e1", entry.id)
        assertEquals("cal", entry.calendarId)
        assertEquals(tomorrow.toString(), entry.date)
        assertEquals(2, entry.position)
        assertEquals(4.0, entry.servings!!, 0.0)
        assertEquals(3L, entry.revision)
        assertEquals(true, entry.ready)
        assertEquals(false, entry.shoppingOutdated)
        assertEquals("Bœuf mariné", entry.recipe.name)
        assertEquals(listOf("Bœuf", "Carottes"), entry.recipe.ingredients)
        assertEquals(1, entry.recipe.times.startDaysBefore)
    }

    @Test
    fun anEntryWithoutIdentifierOrCalendarIsSkippedAndMissingFieldsAreTolerated() {
        assertNull(json("""{"calendar_id":"cal"}""").toMenuEntry())
        assertNull(json("""{"id":"e"}""").toMenuEntry())
        val bare = json("""{"id":"e","calendar_id":"cal","servings":null}""").toMenuEntry()!!
        assertNull(bare.servings)
        assertEquals(1L, bare.revision)
        assertEquals(emptyList<String>(), bare.recipe.ingredients)
    }

    @Test
    fun leavingForgetsTheVisit() {
        val state = MenusState(null, preferences(), {})
        state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13")
        state.dialog = "period"
        state.error = "Erreur"
        state.left()
        assertNull(state.completing)
        assertNull(state.dialog)
        assertNull(state.error)
    }

    @Test
    fun photosAreReadyBeforeTheDishesAppearAndRemindersFollow() =
        runBlocking {
            var shownWhenPrepared: Int? = null
            val scheduled = mutableListOf<List<RecipeStart.Entry>>()
            lateinit var state: MenusState
            state =
                MenusState(
                    gateway,
                    preferences(),
                    {},
                    scheduleReminders = { scheduled += it },
                    preparePhotos = { if (it.isNotEmpty()) shownWhenPrepared = state.entries.size },
                )
            state.reload()
            assertEquals(0, shownWhenPrepared)
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals("cal", state.selectedId)
            assertEquals(listOf("e1"), scheduled.single().map { it.entryId })
            // Même calendrier : rien n'est reprogrammé.
            state.reload()
            assertEquals(1, scheduled.size)
        }

    /**
     * Démarrage à froid hors ligne : la première lecture est annulée pendant la préparation des photos (l'adresse du
     * compte arrive), la suivante échoue faute de réseau. Les plats du cache restent affichés, avec leurs photos.
     */
    @Test
    fun aReloadCancelledWhilePreparingPhotosKeepsTheCachedDishes() =
        runBlocking {
            MenusState(gateway, preferences(), {}).reload()
            gateway.isOffline = true
            val started = CompletableDeferred<Unit>()
            var hangs = true
            val state =
                MenusState(
                    gateway,
                    preferences(),
                    {},
                    preparePhotos = {
                        started.complete(Unit)
                        if (hangs) awaitCancellation()
                    },
                )
            val first = launch { state.reload() }
            started.await()
            // Déjà affiché, photos en attente.
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertFalse(state.photosReady)
            first.cancelAndJoin()

            hangs = false
            state.reload()
            assertTrue(state.offline)
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals("cal", state.selectedId)
            assertTrue(state.photosReady)
        }

    /** App rouverte sans réseau, session non confirmée : les menus du compte gardé et leur minuteur reviennent. */
    @Test
    fun reopeningOfflineShowsTheStoredAccountAndItsTimer() =
        runBlocking {
            gateway.snapshot = meal(revision = 1, servings = 2, step = "Enfourner 45 min.")
            val online = MenusState(gateway, preferences(), {})
            online.reload()
            RecipeCooking(RecipeView(online.entryJson("e1")!!), online.progress).toggleStep(0, "Étape 1 terminée")
            gateway.isOffline = true
            gateway.stored = StoredSessionAccount(gateway.account, email = null)
            val state = MenusState(gateway, preferences(), {})
            repeat(2) { state.reload() }
            assertTrue(state.offline)
            assertTrue(state.hasSnapshot)
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals("cal", state.selectedId)
            assertEquals(0, state.errorCount)
            assertEquals(
                setOf(0),
                state.progress
                    .progressFor("e1", 1)
                    .stepTimers.keys,
            )
        }

    /** Hors ligne, une photo en échec ne sort pas de la relecture : elle fermerait l'app. Une annulation, si. */
    @Test
    fun aFailureWhileShowingTheStoredAccountStaysOffline() =
        runBlocking {
            MenusState(gateway, preferences(), {}).reload()
            gateway.isOffline = true
            gateway.stored = StoredSessionAccount(gateway.account, email = null)
            val state = MenusState(gateway, preferences(), {}, preparePhotos = { error("photo illisible") })
            state.reload()
            assertTrue(state.offline)
            assertEquals(listOf("e1"), state.entries.map { it.id })

            val started = CompletableDeferred<Unit>()
            val cancelled =
                MenusState(
                    gateway,
                    preferences(),
                    {},
                    preparePhotos = {
                        started.complete(Unit)
                        awaitCancellation()
                    },
                )
            val reading = launch { cancelled.reload() }
            started.await()
            reading.cancelAndJoin()
            assertFalse(cancelled.offline)
        }

    /** Déconnexion pendant une lecture lente (#243) : sa réponse ne réécrit ni les menus, ni les rappels effacés. */
    @Test
    fun aResponseArrivingAfterThePurgeWritesNothing() =
        runBlocking {
            preferences().edit().clear().commit()
            val scheduled = mutableListOf<List<RecipeStart.Entry>>()
            val state = MenusState(gateway, preferences(), {}, scheduleReminders = { scheduled += it })
            val gate = CompletableDeferred<Unit>()
            gateway.gates["snapshot"] = gate
            assertFalse(state.reloadWithin(50.milliseconds, this))
            RecipeStepNotifications(ApplicationProvider.getApplicationContext()).clearMenus()
            gate.complete(Unit)
            coroutineContext.job.children.forEach { it.join() }
            assertEquals(listOf("snapshot"), gateway.done)
            assertEquals(emptyMap<String, Any?>(), preferences().all)
            assertEquals(emptyList<List<RecipeStart.Entry>>(), scheduled)
            assertEquals(emptyList<String>(), state.entries.map { it.id })
            // Le même état relit ensuite normalement.
            gateway.gates.clear()
            state.reload()
            assertEquals(listOf("e1"), state.entries.map { it.id })
            assertEquals(1, scheduled.size)
        }

    private fun meal(
        revision: Int,
        servings: Int,
        step: String,
    ) = json(
        """{"calendars":[{"id":"cal","name":"Menus","role":"owner"}],"entries":[{"id":"e1","calendar_id":"cal",
        "date":"$tomorrow","position":0,"servings":$servings,"revision":$revision,"recipe":{"name":"Gâteau",
        "recipeIngredient":[],"recipeInstructions":[{"text":"$step"}]}}]}""",
    )

    /** Un proche change les parts pendant la cuisson, puis l'étape elle-même (#229). */
    @Test
    fun changingServingsKeepsTheTimerAndChangingTheStepAnnouncesItsEnd() =
        runBlocking {
            preferences().edit().clear().commit()
            gateway.snapshot = meal(revision = 1, servings = 2, step = "Enfourner 45 min.")
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            RecipeCooking(RecipeView(state.entryJson("e1")!!), state.progress).toggleStep(0, "Étape 1 terminée")
            val timer =
                state.progress
                    .progressFor("e1", 1)
                    .stepTimers
                    .getValue(0)

            gateway.snapshot = meal(revision = 2, servings = 4, step = "Enfourner 45 min.")
            state.reload()
            assertEquals(emptyList<RecipeStoppedTimer>(), state.stoppedTimers)
            val reopened = RecipeCooking(RecipeView(state.entryJson("e1")!!), state.progress)
            assertEquals(mapOf(0 to timer), reopened.progress.stepTimers)

            gateway.snapshot = meal(revision = 3, servings = 4, step = "Enfourner 50 min.")
            state.reload()
            assertEquals(listOf(RecipeStoppedTimer(timer.id, "Gâteau", 1, removed = false)), state.stoppedTimers)
            rule.setContent { StoppedTimersBanner(state) }
            rule.onNodeWithText("Minuteur arrêté").assertIsDisplayed()
            // Écart 13 : un bandeau dans l'écran, annoncé poliment, et non une boîte qui bloque tout (comme iOS).
            rule.onAllNodes(isDialog()).assertCountEquals(0)
            assertEquals(
                LiveRegionMode.Polite,
                rule
                    .onNodeWithText("Minuteur arrêté", substring = true)
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.LiveRegion),
            )
            rule.onNodeWithText("Gâteau, étape 1 : cette étape a été modifiée.").assertIsDisplayed()
            rule.onNodeWithText("OK").performClick()
            assertEquals(emptyList<RecipeStoppedTimer>(), state.stoppedTimers)
        }

    /** Le cache est lu hors du fil principal : annulée pendant cette lecture, la relecture suivante le retrouve. */
    @Test
    fun aReloadCancelledWhileReadingTheCacheLosesNothing() =
        runBlocking {
            MenusState(gateway, preferences(), {}).reload()
            gateway.isOffline = true
            val io = StandardTestDispatcher()
            val state = MenusState(gateway, preferences(), {}, io = io)
            val first = launch { state.reload() }
            yield()
            assertEquals(emptyList<String>(), state.entries.map { it.id })
            assertFalse(state.hasSnapshot)
            first.cancel()
            io.scheduler.advanceUntilIdle()
            first.join()

            val second = launch { state.reload() }
            while (second.isActive) {
                io.scheduler.advanceUntilIdle()
                yield()
            }
            assertTrue(state.offline)
            assertTrue(state.hasSnapshot)
            assertEquals(listOf("e1"), state.entries.map { it.id })
        }

    /** Deux relectures en même temps : le cache lu par la plus lente ne remplace pas l'instantané du serveur. */
    @Test
    fun theCacheNeverReplacesANewerSnapshot() =
        runBlocking {
            val old = """{"calendars":[],"entries":[]}"""
            preferences().edit().putString(gateway.account.toString(), old).commit()
            val reads = HeldDispatcher()
            val state = MenusState(gateway, preferences(), {}, io = reads)
            val fast = launch { state.reload() }
            yield()
            val slow = launch { state.reload() }
            yield()
            // La première va au bout pendant que la lecture du cache de la seconde (en tête ensuite) est retenue.
            assertEquals(2, reads.held.size)
            val slowRead = reads.held.removeAt(1)
            while (fast.isActive) {
                reads.runAll()
                yield()
            }
            assertEquals(listOf("e1"), state.entries.map { it.id })

            // Cache lu, réponse du serveur retenue : c'est ici qu'un cache ancien s'afficherait.
            val answer = CompletableDeferred<Unit>()
            gateway.gates["snapshot"] = answer
            // Lu avant que la première n'écrive le sien : la seconde tient l'ancien cache.
            preferences().edit().putString(gateway.account.toString(), old).commit()
            slowRead.run()
            repeat(5) {
                yield()
                reads.runAll()
            }
            assertEquals(listOf("e1"), state.entries.map { it.id })
            answer.complete(Unit)
            while (slow.isActive) {
                reads.runAll()
                yield()
            }
            assertEquals(snapshot.toString(), preferences().getString(gateway.account.toString(), null))
        }

    @Test
    fun cookedDishesFollowTheirCheckedSteps() =
        runBlocking {
            val state = MenusState(gateway, preferences(), {})
            // Lu avant les menus : le carnet « Déjà cuisinées » doit encore attendre.
            state.refreshCooked()
            assertFalse(state.cookedReady)
            state.reload()
            assertTrue(state.cookedReady)
            assertEquals(emptySet<String>(), state.cooked)
            state.progress.toggleStep("e1", 3, 0)
            state.refreshCooked()
            assertEquals(emptySet<String>(), state.cooked)
            state.progress.toggleStep("e1", 3, 1)
            state.refreshCooked()
            assertEquals(setOf("e1"), state.cooked)
            // Recette modifiée : les coches ne valent plus.
            val changed = state.entries.map { it.copy(revision = 4) }
            assertEquals(emptySet<String>(), state.progress.cookedEntryIds(changed))
        }

    @Test
    fun theRecipeKnowsItsNextDishAndWhereItGoesBack() =
        runBlocking {
            fun dish(
                id: String,
                day: String,
            ) = """{"id":"$id","calendar_id":"cal","date":"$day","position":0,"revision":1,"recipe":{"name":"$id"}}"""
            gateway.snapshot =
                json("""{"calendars":[],"entries":[${dish("e1", "2026-12-10")},${dish("e2", "2026-12-12")}]}""")
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            var opened: String? = null

            fun kitchen(
                id: String,
                from: AppTab,
            ) = state.kitchen(id, from, LocalDate.of(2026, 12, 10)) { opened = it }
            val first = kitchen("e1", AppTab.Recipes)
            assertEquals("e2", first.upNext?.id)
            first.onOpen(first.upNext!!)
            assertEquals("e2", opened)
            assertNull(kitchen("e2", AppTab.Menus).upNext)
            assertEquals("Retour au carnet", first.backTitle)
            assertEquals("Retour au menu", kitchen("e1", AppTab.Menus).backTitle)
        }

    /** #408 : « Plat suivant » saute les plats cuisinés ; tous cuisinés, il n'y a plus rien à proposer. */
    @Test
    fun theNextDishSkipsTheCookedOnes() =
        runBlocking {
            fun dish(
                id: String,
                day: String,
                position: Int,
            ) = """{"id":"$id","calendar_id":"cal","date":"$day","position":$position,"revision":1,
                "recipe":{"name":"$id","recipeInstructions":[{"text":"Cuire."}]}}"""
            val dishes = listOf(dish("e1", "2026-12-10", 0), dish("e2", "2026-12-10", 1), dish("e3", "2026-12-11", 0))
            gateway.snapshot = json("""{"calendars":[],"entries":$dishes}""")
            val state = MenusState(gateway, preferences(), {})
            state.reload()

            suspend fun nextOnceCooked(id: String): String? {
                state.progress.toggleStep(id, 1, 0)
                state.refreshCooked()
                return state.kitchen("e1", AppTab.Menus, LocalDate.of(2026, 12, 10)) {}.upNext?.id
            }
            assertEquals("plat courant terminé", "e2", nextOnceCooked("e1"))
            assertEquals("e3", nextOnceCooked("e2"))
            assertNull(nextOnceCooked("e3"))
        }

    @Test
    fun theSnapshotIsTypedForTheMenus() {
        val menus =
            json(
                """{"calendars":[{"id":"c","name":"Foyer","role":"editor","suggested_start":"2026-12-14"}],
                "batches":[{"id":"b","calendar_id":"c","list_id":null,"start_date":"2026-12-07",
                "end_date":"2026-12-13","completed_at":"2026-12-08T10:00:00Z"}],
                "invitations":[{"id":"i","name":"Léa","role":"viewer"}]}""",
            ).toMenuSnapshot()
        assertEquals(listOf(MenuCalendar("c", "Foyer", "editor", "2026-12-14")), menus.calendars)
        assertEquals(true, menus.calendars.single().canWrite)
        assertEquals(false, menus.calendars.single().isOwner)
        assertEquals(
            listOf(MenuBatch("b", "c", null, "2026-12-07", "2026-12-13", "2026-12-08T10:00:00Z")),
            menus.batches,
        )
        assertEquals(listOf(MenuInvitation("i", "Léa")), menus.invitations)
        assertEquals(
            "PT12H35M",
            snapshot
                .toMenuSnapshot()
                .entries
                .single()
                .recipe.totalTime,
        )
    }

    /** Confirmer ferme le dialogue : l'envoi, plus lent, ne doit pas être annulé avec lui. */
    @Test
    fun confirmingTheShoppingOutlivesItsDialog() {
        val gate = CompletableDeferred<Unit>()
        gateway.gates["shopping_complete"] = gate
        val state = MenusState(gateway, preferences(), {})
        state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13")
        rule.setContent { MenuDialogs(state, tomorrow) {} }
        rule.onNodeWithText("Oui, les achats sont terminés").performClick()
        rule.waitForIdle()
        assertNull(state.completing)
        assertEquals(emptyList<String>(), gateway.done)
        gate.complete(Unit)
        rule.waitUntil { "shopping_complete" in gateway.done }
    }

    private fun route(
        state: MenusState,
        signedOut: Boolean = false,
    ) = @Composable { MenusRoute(state, "2026-12-07", signedOut, RootChrome(), MenusNavigation({}, {}, {})) }

    /** Onglet Menus sans compte e-mail (#212) : rien n'est demandé au serveur, qui répondrait par une erreur. */
    @Test
    fun withoutAnAccountTheServerIsNotAsked() {
        val state = MenusState(gateway, preferences(), {})
        var signedOut by mutableStateOf(true)
        rule.setContent { route(state, signedOut)() }
        rule.mainClock.advanceTimeBy(2 * MENU_POLL_MILLIS)
        rule.waitForIdle()
        assertFalse(state.hasSnapshot)
        assertNull(state.error)
        rule.runOnIdle { signedOut = false }
        rule.waitUntil(5_000) { state.hasSnapshot }
    }

    /** Réseau lent, Retour avant la réponse : l'envoi va au bout. */
    @Test
    fun leavingTheMenusKeepsTheShoppingBeingSent() {
        val gate = CompletableDeferred<Unit>()
        gateway.gates["shopping_complete"] = gate
        val state = MenusState(gateway, preferences(), {})
        var open by mutableStateOf(true)
        rule.setContent { if (open) route(state)() }
        rule.runOnIdle { state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13") }
        rule.onNodeWithText("Oui, les achats sont terminés").performClick()
        rule.runOnIdle { open = false }
        rule.waitForIdle()
        gate.complete(Unit)
        rule.waitUntil { "shopping_complete" in gateway.done }
        rule.waitUntil { !state.busy }
        assertNull(state.error)
    }

    /** Même départ, mais l'envoi échoue : le message attend la visite suivante. */
    @Test
    fun aFailureAfterLeavingIsReadOnTheNextVisit() {
        val gate = CompletableDeferred<Unit>()
        gateway.gates["shopping_complete"] = gate
        val state = MenusState(gateway, preferences(), {})
        var open by mutableStateOf(true)
        rule.setContent { if (open) route(state)() }
        rule.runOnIdle { state.completing = MenuBatch("b", "cal", "l", "2026-12-07", "2026-12-13") }
        rule.onNodeWithText("Oui, les achats sont terminés").performClick()
        rule.runOnIdle { open = false }
        rule.waitForIdle()
        gate.completeExceptionally(RemoteError.Network())
        rule.waitUntil { !state.busy }
        rule.runOnIdle { open = true }
        rule.onNodeWithText(FAILED).assertExists()
        // Lu : il ne revient pas.
        rule.runOnIdle { open = false }
        rule.runOnIdle { open = true }
        rule.onNodeWithText(FAILED).assertDoesNotExist()
    }

    /**
     * « Partager » puis Retour : la demande échoue ensuite, le dialogue ne s'ouvre pas à la visite suivante. La feuille
     * des agents, elle, s'ouvre sans attendre et lit ses agents elle-même (`MenusDialogsTest`).
     */
    @Test
    fun aDialogAskedBeforeLeavingNeverOpensByItself() {
        for (kind in listOf("sharing" to "share")) {
            val gate = CompletableDeferred<Unit>()
            gateway.gates[kind.first] = gate
            gateway.failing += kind.first
            val state = MenusState(gateway, preferences(), {})
            runBlocking {
                val asked = launch { state.show(kind.second) }
                yield()
                asked.cancel()
                state.left()
                gate.complete(Unit)
                asked.join()
            }
            assertNull(state.dialog)
            assertEquals(FAILED, state.error)
        }
    }

    /** Retrait refusé : le membre reste, et l'erreur aussi. */
    @Test
    fun aMemberWhoCouldNotBeRemovedStaysWithTheError() {
        val state = MenusState(gateway, preferences(), {})
        val member = json("""{"user_id":"u","name":"Léa","role":"editor"}""")
        gateway.answers["sharing"] = JsonObject(mapOf("members" to JsonArray(listOf(member))))
        gateway.failing += "member_remove"
        state.members = listOf(member)
        state.dialog = "share"
        rule.setContent { MenuDialogs(state, tomorrow) {} }
        rule.onNodeWithText("Retirer l’accès").performClick()
        rule.waitUntil { !state.busy }
        rule.waitForIdle()
        assertEquals(FAILED, state.error)
        assertEquals(listOf(member), state.members)
        gateway.failing.clear()
        rule.onNodeWithText("Retirer l’accès").performClick()
        rule.waitUntil { state.members.isEmpty() }
        assertNull(state.error)
    }

    /** Calendrier changé pendant l'envoi : la réponse, qui nomme l'ancien, n'y ramène pas. */
    @Test
    fun declaringShoppingDoneKeepsTheCalendarChosenSince() =
        runBlocking {
            gateway.snapshot = calendars("cal", "other")
            gateway.answers["shopping_complete"] = json("""{"calendar_id":"cal"}""")
            val gate = CompletableDeferred<Unit>()
            gateway.gates["shopping_complete"] = gate
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            val sent = launch { state.action("shopping_complete") }
            yield()
            state.choose("other")
            gate.complete(Unit)
            sent.join()
            assertEquals("other", state.selectedId)
        }

    /** Deux courses à la suite : la seconde n'est ni envoyée, ni fermée comme si elle l'était. */
    @Test
    fun aSecondShoppingWaitsForTheFirst() {
        val gate = CompletableDeferred<Unit>()
        gateway.gates["shopping_complete"] = gate
        val state = MenusState(gateway, preferences(), {})
        state.completing = MenuBatch("a", "cal", "l", "2026-12-07", "2026-12-13")
        rule.setContent { MenuDialogs(state, tomorrow) {} }
        rule.onNodeWithText("Oui, les achats sont terminés").performClick()
        val second = MenuBatch("b", "cal", "l", "2026-12-14", "2026-12-20")
        rule.runOnIdle { state.completing = second }
        rule.onNodeWithText("Oui, les achats sont terminés").assertIsNotEnabled().performClick()
        rule.runOnIdle { assertEquals(second, state.completing) }
        gate.complete(Unit)
        rule.waitUntil { !state.busy }
        rule.onNodeWithText("Oui, les achats sont terminés").assertIsEnabled().performClick()
        rule.waitUntil { gateway.done.count { it == "shopping_complete" } == 2 }
    }

    @Test
    fun anActionRefusedWhileAnotherRunsSaysSo() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            gateway.gates["shopping_complete"] = gate
            val state = MenusState(gateway, preferences(), {})
            val first = launch { state.action("shopping_complete") }
            yield()
            val refused = state.action("invitation_accept")
            val message = state.error
            gate.complete(Unit)
            first.join()
            assertNull(refused)
            assertEquals("Une autre action est en cours. Réessayez dans un instant.", message)
        }

    /** Deux échecs identiques se distinguent ; une réussite efface le dernier. */
    @Test
    fun everyFailureIsSignalledAndASuccessClearsIt() =
        runBlocking {
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            gateway.isOffline = true
            state.action("shopping_complete")
            val first = state.errorCount
            state.action("shopping_complete")
            assertEquals(FAILED, state.error)
            assertEquals(first + 1, state.errorCount)
            gateway.isOffline = false
            state.action("shopping_complete")
            assertNull(state.error)
        }

    /** Relu toutes les 3 s sans réseau : une seule erreur signalée, effacée au retour du réseau. */
    @Test
    fun unavailableMenusAreSignalledOnce() =
        runBlocking {
            gateway.isOffline = true
            val state = MenusState(gateway, preferences(), {})
            repeat(3) { state.reload() }
            assertEquals(1, state.errorCount)
            gateway.isOffline = false
            state.reload()
            assertNull(state.error)
        }

    private fun calendars(vararg ids: String) =
        json("""{"calendars":[${ids.joinToString { """{"id":"$it","name":"$it","role":"owner"}""" }}],"entries":[]}""")

    /** Deuxième calendrier créé, relecture ratée : l'ancien reste affiché, le nouveau est choisi dès qu'il arrive. */
    @Test
    fun aNewCalendarIsChosenWithTheSnapshotThatBringsIt() =
        runBlocking {
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            gateway.answers["calendar_create"] = json("""{"calendar_id":"new"}""")
            gateway.onDone = { if (it == "calendar_create") gateway.isOffline = true }
            state.action("calendar_create")
            assertTrue(state.offline)
            assertEquals("cal", state.selected?.text("id"))
            gateway.isOffline = false
            gateway.snapshot = calendars("cal", "new")
            state.reload()
            assertEquals("new", state.selectedId)
            // Choisi une fois : le choix suivant tient.
            state.choose("cal")
            state.reload()
            assertEquals("cal", state.selectedId)
        }

    /** Même cas pour le premier calendrier : rien n'invite à en créer un second. */
    @Test
    fun theFirstCalendarIsAwaitedAfterItsCreation() =
        runBlocking {
            gateway.snapshot = calendars()
            val state = MenusState(gateway, preferences(), {})
            state.reload()
            assertFalse(state.awaitsFirstCalendar)
            gateway.answers["calendar_create"] = json("""{"calendar_id":"new"}""")
            gateway.onDone = { if (it == "calendar_create") gateway.isOffline = true }
            state.action("calendar_create")
            assertTrue(state.awaitsFirstCalendar)
            gateway.isOffline = false
            // Supprimé entre-temps : on n'attend pas sans fin.
            state.reload()
            assertFalse(state.awaitsFirstCalendar)
        }

    /** Reconnexion : un état neuf, donc sans les plats d'avant, et des rappels à reprogrammer. */
    @Test
    fun signingOutAndInAgainStartsAFreshState() {
        var email by mutableStateOf(true)
        var recompositions by mutableStateOf(0)
        val seen = mutableListOf<MenusState>()
        rule.setContent {
            recompositions.let { seen += rememberMenusState(gateway, emailAccount = email) {} }
        }
        rule.runOnIdle { recompositions++ }
        rule.waitForIdle()
        assertSame(seen.first(), seen.last())
        val first = seen.last()
        rule.runOnIdle { email = false }
        rule.waitForIdle()
        rule.runOnIdle { email = true }
        rule.waitForIdle()
        assertNotSame(first, seen.last())
        assertEquals(0, seen.last().entries.size)
    }

    /** Retient les tâches jusqu'à [runAll]. */
    private class HeldDispatcher : CoroutineDispatcher() {
        val held = mutableListOf<Runnable>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            held += block
        }

        fun runAll() {
            while (held.isNotEmpty()) held.removeAt(0).run()
        }
    }

    internal companion object {
        private const val FAILED =
            "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion. Réactualisez avant de réessayer."
        private val unused: RemoteGateway =
            Proxy.newProxyInstance(
                RemoteGateway::class.java.classLoader,
                arrayOf(RemoteGateway::class.java),
            ) { _, method, _ ->
                error("Appel inattendu : ${method.name}")
            } as RemoteGateway
    }
}
