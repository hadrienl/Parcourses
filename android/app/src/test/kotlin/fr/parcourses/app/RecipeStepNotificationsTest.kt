package fr.parcourses.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [32])
class RecipeStepNotificationsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val notifications = RecipeStepNotifications(context)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val start = Instant.now().minusSeconds(10)

    @After
    fun tearDown() = ShadowAlarmManager.setCanScheduleExactAlarms(false)

    private fun store() = RecipeProgressStore(prefs, { "a" }, Clock.fixed(start, ZoneOffset.UTC), notifications)

    @Test
    fun cancellationRemovesPendingAndDeliveredAlarmsAndRejectsLateDelivery() {
        // Sans accès aux alarmes exactes : la notification simple. Avec : `RecipeAlarmServiceTest`.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val store = store()
        val baking = store.toggleStep("meal", 1, 0, 2, "Gâteau", "Étape 1 terminée").stepTimers.getValue(0)
        val resting = store.toggleStep("meal", 1, 1, 1, "Gâteau", "Étape 2 terminée").stepTimers.getValue(1)
        assertEquals(
            setOf(baking.id, resting.id),
            store()
                .progressFor("meal", 1)
                .stepTimers.values
                .map { it.id }
                .toSet(),
        )
        val pending =
            alarms.scheduledAlarms.associateBy {
                shadowOf(it.operation).savedIntent.data?.schemeSpecificPart
            }
        val bakingDelivery = shadowOf(pending.getValue(baking.id.toString()).operation).savedIntent
        val oldRestDelivery = shadowOf(pending.getValue(resting.id.toString()).operation).savedIntent
        val receiver = RecipeStepAlarmReceiver()

        store.toggleStep("meal", 1, 1)
        assertEquals(1, alarms.scheduledAlarms.size)
        val replacement = store.toggleStep("meal", 1, 1, 1, "Gâteau", "Nouveau repos").stepTimers.getValue(1)
        receiver.onReceive(context, oldRestDelivery)
        assertTrue(manager.activeNotifications.isEmpty())

        receiver.onReceive(context, bakingDelivery)
        val delivered = manager.activeNotifications.single()
        assertEquals(baking.id.toString(), delivered.tag)
        assertEquals("Gâteau", delivered.notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Étape 1 terminée", delivered.notification.extras.getString(Notification.EXTRA_TEXT))

        val replacementDelivery =
            alarms.scheduledAlarms
                .map { shadowOf(it.operation).savedIntent }
                .single { it.data?.schemeSpecificPart == replacement.id.toString() }
        receiver.onReceive(context, replacementDelivery)
        assertEquals(
            setOf(baking.id.toString(), replacement.id.toString()),
            manager.activeNotifications.map { it.tag }.toSet(),
        )
        val previous = requireNotNull(store.reset("meal"))
        store.restore(previous)
        receiver.onReceive(context, replacementDelivery)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(listOf(0, 1), store.progressFor("meal", 1).checkedSteps)
        assertTrue(store.progressFor("meal", 1).stepTimers.isEmpty())
    }

    @Test
    @Config(sdk = [33])
    fun refusedNotificationPermissionLeavesCompletedTimerAvailableOffline() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val state = store().toggleStep("meal", 1, 0, 1, "Gâteau", "Étape 1 terminée")
        val delivery = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        RecipeStepAlarmReceiver().onReceive(context, delivery)
        assertTrue(manager.activeNotifications.isEmpty())
        val reopened = store().progressFor("meal", 1).stepTimers.getValue(0)
        assertEquals(state.stepTimers.getValue(0), reopened)
        assertEquals(0, reopened.remainingSeconds(Instant.now()))
    }

    @Test
    fun missingExactAccessSchedulesAnInexactAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        store().toggleStep("meal", 1, 0, 45, "Gâteau", "Étape 1 terminée")
        val alarm = alarms.scheduledAlarms.single()
        assertTrue(alarm.isAllowWhileIdle)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
    }

    private fun grantExactAlarms() = ShadowAlarmManager.setCanScheduleExactAlarms(true)

    /** Minuteur en cours : une seule alarme, vraie désormais, à la même heure ; celui qui est fini ne revient pas. */
    private fun assertRunningTimerBecomesARealAlarm(signal: () -> Unit) {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val timer = store().toggleStep("meal", 1, 0, 2700, "Gâteau", "Étape 1 terminée").stepTimers.getValue(0)
        val inexact = alarms.scheduledAlarms.single()
        assertNull(inexact.alarmClockInfo)
        grantExactAlarms()
        signal()
        val exact = alarms.scheduledAlarms.single()
        assertEquals(inexact.triggerAtMs, requireNotNull(exact.alarmClockInfo).triggerTime)
        assertEquals(setOf(timer.id.toString()), pendingIds())
    }

    @Test
    fun theSystemSignalTurnsARunningTimerIntoARealAlarm() =
        assertRunningTimerBecomesARealAlarm {
            RecipeStepAlarmReceiver().onReceive(
                context,
                Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED),
            )
        }

    /** Signal du système retenu ou perdu : le retour dans l'app suffit. */
    @Test
    fun comingBackTurnsARunningTimerIntoARealAlarm() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val access = RecipeAlarmAccess(notifications)
        assertRunningTimerBecomesARealAlarm(access::onForeground)
    }

    /** Sans changement d'accès, le retour dans l'app ne touche pas aux alarmes. */
    @Test
    fun comingBackWithoutAChangeLeavesTheAlarms() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val access = RecipeAlarmAccess(notifications)
        store().toggleStep("meal", 1, 0, 2700)
        val before = alarms.scheduledAlarms.single()
        access.onForeground()
        assertSame(before, alarms.scheduledAlarms.single())
    }

    private fun pendingIds() =
        alarms.scheduledAlarms.map { shadowOf(it.operation).savedIntent.data?.schemeSpecificPart }.toSet()

    @Test
    fun purgeCancelsTheTimersOfEveryAccountAndLeavesTheEveReminder() {
        RecipeStartReminders.post(context, "recipe-start-meal", "Bœuf mariné", "À lancer ce soir")
        val due = store().toggleStep("meal", 1, 0, 1, "Gâteau", "Étape 1 terminée").stepTimers.getValue(0)
        RecipeStepAlarmReceiver().onReceive(
            context,
            shadowOf(alarms.scheduledAlarms.single().operation).savedIntent,
        )
        RecipeProgressStore(prefs, { "b" }, notifications = notifications).toggleStep("other", 1, 0, 600)
        assertEquals(
            setOf("recipe-start-meal", due.id.toString()),
            manager.activeNotifications.map { it.tag }.toSet(),
        )

        notifications.clearMenus()

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertTrue(prefs.all.isEmpty())
        assertEquals(listOf("recipe-start-meal"), manager.activeNotifications.map { it.tag })
    }

    @Test
    fun cancellingTheEveRemindersLeavesTheTimers() {
        val due = store().toggleStep("meal", 1, 0, 1, "Gâteau", "Étape 1 terminée").stepTimers.getValue(0)
        RecipeStepAlarmReceiver().onReceive(
            context,
            shadowOf(alarms.scheduledAlarms.single().operation).savedIntent,
        )
        RecipeStartReminders.post(context, "recipe-start-meal", "Bœuf mariné", "À lancer ce soir")
        val running = store().toggleStep("meal", 1, 1, 600).stepTimers.getValue(1)

        RecipeStartReminders.cancelAll(context)

        assertEquals(listOf(due.id.toString()), manager.activeNotifications.map { it.tag })
        assertTrue(running.id.toString() in pendingIds())
    }

    @Test
    fun rearmingRestoresOnlyFutureTimersOfEveryAccount() {
        store().toggleStep("meal", 1, 0, 1)
        val baking = store().toggleStep("meal", 1, 1, 2700).stepTimers.getValue(1)
        val other =
            RecipeProgressStore(prefs, { "b" }, notifications = notifications)
                .toggleStep("other", 1, 0, 600)
                .stepTimers
                .getValue(0)
        // Redémarrage du téléphone : le système a perdu les alarmes.
        alarms.scheduledAlarms.toList().forEach {
            context
                .getSystemService(
                    AlarmManager::class.java,
                ).cancel(it.operation!!)
        }
        assertTrue(alarms.scheduledAlarms.isEmpty())

        RecipeStepAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(setOf(baking.id.toString(), other.id.toString()), pendingIds())
    }

    /** L'alerte porte sa recette et son étape (#243) ; deux alertes affichées ensemble gardent chacune la leur. */
    @Test
    fun eachAlertOpensItsOwnRecipeAndStep() {
        val account = UUID.randomUUID().toString()
        val meals = List(2) { UUID.randomUUID().toString() }
        val store = RecipeProgressStore(prefs, { account }, Clock.fixed(start, ZoneOffset.UTC), notifications)
        meals.forEachIndexed { index, meal -> store.toggleStep(meal, 4L + index, index, 1, "Gâteau") }
        alarms.scheduledAlarms.map { shadowOf(it.operation).savedIntent }.forEach {
            RecipeStepAlarmReceiver().onReceive(context, it)
        }
        val opened =
            manager.activeNotifications
                .map { shadowOf(it.notification.contentIntent).savedIntent }
                .onEach { assertEquals(MainActivity::class.java.name, it.component?.className) }
                .map(RecipeDestination::of)
        assertEquals(
            meals
                .mapIndexed { index, meal ->
                    RecipeDestination(
                        accountId = account,
                        entryId = meal,
                        // Plat ou copie favorite (#235) : cherché des deux côtés.
                        favoriteId = meal,
                        revision = 4L + index,
                        source = "step_timer",
                        stepIndex = index,
                    )
                }.toSet(),
            opened.toSet(),
        )
    }

    /** Parts changées pendant la cuisson, étape inchangée : l'alerte la vise dans la révision actuelle. */
    @Test
    fun aChangedMealStillPointsToItsUnchangedStep() {
        val account = UUID.randomUUID().toString()
        val meal = UUID.randomUUID().toString()
        val store = RecipeProgressStore(prefs, { account }, Clock.fixed(start, ZoneOffset.UTC), notifications)
        store.toggleStep(meal, 1, 0, 1, step = "Cuire")
        val delivery = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        store.prune(setOf(meal), mapOf(meal to 2L), mapOf(meal to listOf("Cuire")))
        RecipeStepAlarmReceiver().onReceive(context, delivery)
        val intent =
            shadowOf(
                manager.activeNotifications
                    .single()
                    .notification.contentIntent,
            ).savedIntent
        assertEquals(2L, RecipeDestination.of(intent)?.revision)
        assertEquals(0, RecipeDestination.of(intent)?.stepIndex)
    }

    @Test
    fun pruningCancelsTheAlarmOfAChangedStepAndKeepsTheOther() {
        val store = store()
        val baking = store.toggleStep("meal", 1, 0, 2700, step = "Enfourner 45 min").stepTimers.getValue(0)
        store.toggleStep("meal", 1, 1, 600, step = "Reposer 10 min")
        store.prune(setOf("meal"), mapOf("meal" to 2L), mapOf("meal" to listOf("Enfourner 45 min", "Servir")))
        assertEquals(setOf(baking.id.toString()), pendingIds())
        store.prune(emptySet())
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }
}
