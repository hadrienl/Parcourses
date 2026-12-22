package fr.parcourses.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Rappel une heure après une recette (#235) : programmé, annulé, affiché seulement s'il vaut encore. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeFavoriteRemindersTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler = TestCoroutineScheduler()
    private val reminders = RecipeFavoriteReminders(context, CoroutineScope(StandardTestDispatcher(scheduler)))
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val account = UUID.randomUUID().toString()
    private val entry = UUID.randomUUID().toString()
    private val destination =
        RecipeDestination(
            accountId = account,
            calendarId = UUID.randomUUID().toString(),
            entryId = entry,
            revision = 2,
            source = "favorite_reminder",
        )

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        cache()
        reminders.setEnabled(true)
    }

    @After
    fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    private fun cache(favorite: String = "") {
        context
            .getSharedPreferences("menus", 0)
            .edit()
            .clear()
            .putString(account, """{"entries":[{"id":"$entry","calendar_id":"c"$favorite}]}""")
            .commit()
    }

    private fun works() =
        WorkManager
            .getInstance(context)
            .getWorkInfosForUniqueWork(RecipeFavoriteReminders.id(entry))
            .get()
            .filter { it.state == WorkInfo.State.ENQUEUED }

    private fun schedule() {
        reminders.schedule(destination, "Raclette")
        scheduler.advanceUntilIdle()
    }

    @Test
    fun oneReminderPerDishAnHourLater() {
        schedule()
        schedule()
        val work = works().single()
        assertEquals(TimeUnit.HOURS.toMillis(1), work.initialDelayMillis)
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setInitialDelayMet(work.id)
        val shown = manager.activeNotifications.single()
        assertEquals("recipe-favorite.$entry", shown.tag)
        val extras = shown.notification.extras
        assertEquals("C’était bon ?", extras.getCharSequence("android.title").toString())
        assertEquals(
            "Ajoutez « Raclette » à vos favoris si elle vous a plu.",
            extras.getCharSequence("android.text").toString(),
        )
        assertEquals(
            destination,
            RecipeDestination.of(shadowOf(shown.notification.contentIntent).savedIntent),
        )
        assertEquals(
            "silencieux",
            NotificationManager.IMPORTANCE_LOW,
            manager.getNotificationChannel(RecipeFavoriteReminders.CHANNEL_ID).importance,
        )
        // Affiché, puis plat ajouté aux favoris : il disparaît.
        reminders.cancel(setOf(entry))
        scheduler.advanceUntilIdle()
        assertEquals(0, manager.activeNotifications.size)
    }

    /** Rien n'est demandé au système sur le fil appelant ; une annulation demandée après l'emporte. */
    @Test
    fun requestsAreQueuedInOrder() {
        reminders.schedule(destination, "Raclette")
        assertEquals("pas encore demandé", 0, works().size)
        reminders.cancel(setOf(entry))
        scheduler.advanceUntilIdle()
        assertEquals(0, works().size)
    }

    @Test
    fun turningTheSettingOffRemovesThemAll() {
        schedule()
        reminders.setEnabled(false)
        scheduler.advanceUntilIdle()
        assertEquals(0, works().size)
        assertFalse(reminders.enabled)
        schedule()
        assertEquals(0, works().size)
        assertFalse(RecipeFavoriteReminders.isDue(context, destination))
    }

    @Test
    fun signingOutRemovesThemAll() {
        schedule()
        RecipeFavoriteReminders.deliver(context, destination, "Raclette")
        RecipeFavoriteReminders.cancelAll(context)
        assertEquals(0, works().size)
        assertEquals(0, manager.activeNotifications.size)
    }

    /** Dernier contrôle à l'heure dite : favori, retiré du menu ou compte quitté, rien ne s'affiche. */
    @Test
    fun aReminderThatNoLongerHoldsStaysSilent() {
        assertTrue(RecipeFavoriteReminders.isDue(context, destination))
        cache(""","favorite_id":"f1"""")
        assertFalse(RecipeFavoriteReminders.isDue(context, destination))
        cache()
        assertFalse(
            RecipeFavoriteReminders.isDue(context, destination.copy(entryId = UUID.randomUUID().toString())),
        )
        context
            .getSharedPreferences("menus", 0)
            .edit()
            .clear()
            .commit()
        RecipeFavoriteReminders.deliver(context, destination, "Raclette")
        assertEquals(0, manager.activeNotifications.size)
    }
}
