package fr.parcourses.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.UUID
import kotlin.uuid.Uuid

/** Rappels « à lancer la veille » tenus à jour sans écran, et recette ouverte au toucher (#230). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeStartRemindersTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val preferences = context.getSharedPreferences("menus", 0)
    private val beef = UUID.randomUUID().toString()
    private val dough = UUID.randomUUID().toString()

    /** Veille du repas, comptée depuis aujourd'hui : le système de test programme à partir de la vraie heure. */
    private val eve = LocalDate.now().plusDays(2)
    private val morning = eve.atTime(9, 0)
    private val gateway = MenusStateTest.MenusGateway(menus(beef to eve.plusDays(1)))
    private val account get() = gateway.account.toString()
    private var isAccountOpen = true
    private val menus = RecipeStartMenus(gateway, preferences) { isAccountOpen }

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        preferences.edit().clear().commit()
        // Le plan gardé en mémoire est commun au processus : celui du test précédent ne compte pas.
        RecipeStartReminders.cancelAll(context)
    }

    @After
    fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    private fun menus(vararg dishes: Pair<String, LocalDate>) =
        Json
            .parseToJsonElement(
                """{"calendars":[],"entries":[${
                    dishes.joinToString { (id, date) ->
                        """{"id":"$id","calendar_id":"cal","date":"$date","recipe":{"name":"Bœuf mariné",
                            "prepTime":"PT20M","cookTime":"PT15M","totalTime":"PT12H35M"}}"""
                    }
                }]}""",
            ).jsonObject

    private fun dish(
        id: String,
        date: LocalDate = eve.plusDays(1),
        name: String = "Bœuf mariné",
    ) = RecipeStart.Entry(id, date, name, RecipeTimes.of("PT20M", "PT15M", "PT12H35M"))

    private fun update(
        vararg entries: RecipeStart.Entry,
        now: LocalDateTime = morning,
        // Sans changement d'heure : les délais attendus valent toute l'année.
        zone: ZoneId = ZoneOffset.UTC,
    ) = runBlocking { RecipeStartReminders.update(context, account, entries.toList(), now, zone) }

    private fun waiting(tag: String = RecipeStartReminders.TAG) =
        WorkManager
            .getInstance(context)
            .getWorkInfosByTag(tag)
            .get()
            .filter { it.state == WorkInfo.State.ENQUEUED }

    private fun reminder(id: String) = waiting("recipe-start-$id").singleOrNull()

    private fun deliver(
        today: LocalDate = eve,
        owner: String = account,
    ) = runBlocking {
        val reminder = RecipeStart.startReminders(morning, listOf(dish(beef, name = "Ancien nom"))).single()
        RecipeStartReminders.deliver(context, RecipeStartReminders.inputData(reminder, owner), menus, today)
    }

    private fun shownTitle() =
        manager.activeNotifications
            .singleOrNull()
            ?.notification
            ?.extras
            ?.getCharSequence("android.title")
            ?.toString()

    @Test
    fun aReminderIsSetForSixInTheEveningAndOpensItsRecipe() {
        update(dish(beef))
        val work = checkNotNull(reminder(beef))
        assertEquals(Duration.ofHours(9).toMillis(), work.initialDelayMillis)
        deliver()
        val shown = manager.activeNotifications.single()
        assertEquals("recipe-start-$beef", shown.tag)
        assertEquals(
            RecipeDestination(account, entryId = beef, source = "start_reminder"),
            RecipeDestination.of(shadowOf(shown.notification.contentIntent).savedIntent),
        )
    }

    @Test
    fun onlyTheRemindersThatNoLongerHoldAreCancelled() {
        update(dish(beef), dish(dough))
        update(dish(dough))
        assertEquals(null, reminder(beef))
        assertTrue(reminder(dough) != null)
        update()
        assertEquals(0, waiting().size)
    }

    @Test
    fun aMovedDishMovesItsReminder() {
        update(dish(beef))
        update(dish(beef, eve.plusDays(2)))
        assertEquals(Duration.ofHours(33).toMillis(), reminder(beef)?.initialDelayMillis)
    }

    /** 18 h passées : le rappel de ce soir, en retard, n'est plus à programmer mais ne doit pas disparaître. */
    @Test
    fun aLateReminderSurvivesAnUpdate() {
        update(dish(beef))
        val late = reminder(beef)?.id
        update(dish(beef), dish(dough, eve.plusDays(3)), now = eve.atTime(18, 5))
        assertEquals(late, reminder(beef)?.id)
        // Plat retiré entre-temps : l'écran voit que les rappels ont changé, et celui de ce soir part.
        assertFalse(
            RecipeStartReminders.areScheduled(
                account,
                listOf(dish(dough, eve.plusDays(3))),
                eve.atTime(18, 6),
                ZoneOffset.UTC,
            ),
        )
        update(dish(dough, eve.plusDays(3)), now = eve.atTime(18, 6))
        assertEquals(null, reminder(beef))
    }

    @Test
    fun theSameMenusChangeNothingButAnotherTimeZoneDoes() {
        update(dish(beef), zone = ZoneId.of("Europe/Paris"))
        val first = reminder(beef)?.id
        update(dish(beef), zone = ZoneId.of("Europe/Paris"))
        assertEquals(first, reminder(beef)?.id)
        update(dish(beef), zone = ZoneId.of("America/Montreal"))
        assertNotEquals(first, reminder(beef)?.id)
    }

    @Test
    fun theScreenKnowsWhichRemindersAreInPlace() {
        update(dish(beef))

        fun inPlace(owner: String = account) =
            RecipeStartReminders.areScheduled(owner, listOf(dish(beef)), morning, ZoneOffset.UTC)
        assertTrue(inPlace())
        assertFalse(inPlace(UUID.randomUUID().toString()))
        update(dish(dough))
        assertFalse(inPlace())
    }

    /** Rappels remplacés par la relecture en arrière-plan (#230) : reposés, même si le calendrier n'a pas changé ici. */
    @Test
    fun remindersReplacedInTheBackgroundAreScheduledAgain() =
        runBlocking {
            var inPlace = true
            val scheduled = mutableListOf<List<RecipeStart.Entry>>()
            val state =
                MenusState(
                    gateway,
                    preferences,
                    {},
                    scheduleReminders = { scheduled += it },
                    remindersInPlace = { inPlace },
                )
            state.reload()
            state.reload()
            assertEquals(1, scheduled.size)
            inPlace = false
            state.reload()
            assertEquals(2, scheduled.size)
        }

    @Test
    fun signingOutRemovesThemAll() {
        update(dish(beef))
        deliver()
        RecipeStartReminders.cancelAll(context)
        assertEquals(0, waiting().size)
        assertEquals(0, manager.activeNotifications.size)
        // Même calendrier après une reconnexion : tout est reposé.
        update(dish(beef))
        assertTrue(reminder(beef) != null)
    }

    /** À l'heure dite, les menus relus l'emportent sur le texte programmé. */
    @Test
    fun aDeliveredReminderFollowsTheMenus() {
        deliver()
        assertEquals("Bœuf mariné", shownTitle())
    }

    @Test
    fun aRemovedOrMovedDishStaysSilent() {
        gateway.snapshot = menus()
        deliver()
        gateway.snapshot = menus(beef to eve.plusDays(4))
        deliver()
        assertEquals(null, shownTitle())
    }

    @Test
    fun withoutAnAnswerTheReminderIsShownAsScheduled() {
        gateway.isOffline = true
        deliver()
        assertEquals("Ancien nom", shownTitle())
    }

    @Test
    fun anotherAccountOrAClosingOneStaysSilent() {
        deliver(owner = UUID.randomUUID().toString())
        gateway.isOffline = true
        gateway.stored = StoredSessionAccount(Uuid.random(), "autre@example.org")
        deliver()
        gateway.isOffline = false
        isAccountOpen = false
        deliver()
        assertEquals(null, shownTitle())
    }

    @Test
    fun theDayAfterNothingIsShown() {
        deliver(today = eve.plusDays(1))
        assertEquals(null, shownTitle())
    }

    private fun refresh() = runBlocking { RecipeStartRefresh.run(context, menus) }

    @Test
    fun theMenusAreReadWithoutAnyScreen() {
        assertEquals(RecipeStartRefresh.Outcome.Updated, refresh())
        assertTrue(reminder(beef) != null)
        gateway.snapshot = menus(dough to eve.plusDays(1))
        refresh()
        assertEquals(null, reminder(beef))
        assertTrue(reminder(dough) != null)
    }

    /** Ni panne ni réponse illisible ne retire un rappel. */
    @Test
    fun aFailedReadKeepsTheRemindersAndTriesAgain() {
        refresh()
        gateway.isOffline = true
        assertEquals(RecipeStartRefresh.Outcome.NoAnswer, refresh())
        gateway.isOffline = false
        gateway.snapshot = Json.parseToJsonElement("{}").jsonObject
        assertEquals(RecipeStartRefresh.Outcome.NoAnswer, refresh())
        assertTrue(reminder(beef) != null)
        assertTrue(RecipeStartRefresh.shouldRetry(RecipeStartRefresh.Outcome.NoAnswer, 0))
        assertFalse(RecipeStartRefresh.shouldRetry(RecipeStartRefresh.Outcome.NoAnswer, 3))
        assertFalse(RecipeStartRefresh.shouldRetry(RecipeStartRefresh.Outcome.Closed, 0))
    }

    /** Déconnexion pendant la lecture : la réponse ne repose aucun rappel. */
    @Test
    fun anAnswerReceivedAfterSigningOutIsIgnored() =
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            val asked = CompletableDeferred<Unit>()
            val slow =
                object : RemoteGateway by gateway {
                    override suspend fun menusRequest(
                        action: String,
                        arguments: JsonObject,
                    ): JsonObject {
                        asked.complete(Unit)
                        gate.await()
                        return gateway.menusRequest(action, arguments)
                    }
                }
            val reading =
                async { RecipeStartRefresh.run(context, RecipeStartMenus(slow, preferences) { isAccountOpen }) }
            asked.await()
            preferences.edit().clear().commit()
            gate.complete(Unit)
            assertEquals(RecipeStartRefresh.Outcome.Closed, reading.await())
            assertEquals(0, waiting().size)
        }

    @Test
    fun startingTwiceKeepsOneWorkOfEachKind() {
        val now = ZonedDateTime.now(ZoneOffset.UTC).with(LocalTime.of(9, 0))
        // Processus réveillé en arrière-plan : pas de relecture en plus.
        RecipeStartRefresh.start(context, readNow = false, now)
        assertEquals(2, waiting(RecipeStartRefresh.TAG).size)
        RecipeStartRefresh.start(context, readNow = true, now)
        RecipeStartRefresh.start(context, readNow = true, now)
        assertEquals(3, waiting(RecipeStartRefresh.TAG).size)
        val evening = evening(now)
        assertEquals(Duration.ofMinutes(510).toMillis(), evening.single().initialDelayMillis)
        RecipeStartRefresh.cancelAll(context)
        assertEquals(0, waiting(RecipeStartRefresh.TAG).size)
    }

    /** L'activité arrive au premier plan avant le processus : les menus sont relus quand même, même sur une liste. */
    @Test
    fun comingBackToTheAppReadsTheMenus() =
        runBlocking {
            val container =
                AppContainer(context, config = null, remote = gateway) { app ->
                    ParcoursesDatabaseFactory.createInMemory(app, Dispatchers.IO, AndroidSQLiteDriver())
                }
            try {
                container.storage.open()
                container.onForeground()
                assertEquals("sans compte e-mail", 0, waiting(RecipeStartRefresh.TAG).size)
                container.accountKind.write(AccountKind.Email)
                container.onForeground()
                val now = WorkManager.getInstance(context).getWorkInfosForUniqueWork(RecipeStartRefresh.NOW).get()
                assertEquals(1, now.size)
            } finally {
                container.accountKind.clear()
                container.database.close()
            }
        }

    /** À 17 h 30, le travail en cours programme celui du lendemain, sous un autre nom. */
    @Test
    fun eachEveningPreparesTheNextOne() {
        val now = ZonedDateTime.now(ZoneOffset.UTC).with(RecipeStartRefresh.EVENING)
        RecipeStartRefresh.scheduleEvening(context, now)
        assertEquals(0, evening(now).size)
        assertEquals(1, evening(now.plusDays(1)).size)
    }

    private fun evening(day: ZonedDateTime) =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(RecipeStartRefresh.eveningName(day)).get()
}
