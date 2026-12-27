package fr.parcourses.app

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Alarme des minuteurs (#308) : service, notifications à deux boutons, arrêt et redémarrage. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeAlarmServiceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val notifications = RecipeStepNotifications(context)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("menus", Context.MODE_PRIVATE)
    private val account = UUID.randomUUID().toString()
    private val meal = UUID.randomUUID().toString()
    private val player = FakePlayer()
    private val start = Instant.now().minusSeconds(10)
    private var service: ServiceController<RecipeAlarmService>? = null
    private var startId = 0

    private class FakePlayer : RecipeAlarmPlaying {
        var playing = false
        var sound: RecipeAlarmSound? = null

        override fun start(sound: RecipeAlarmSound) {
            this.sound = sound
            playing = true
        }

        override fun stop() {
            playing = false
        }
    }

    @Before
    fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        RecipeAlarmService.playerFactory = { player }
    }

    @After
    fun tearDown() {
        RecipeAlarmRinging.timers.value.forEach { RecipeAlarmRinging.remove(it.id) }
        // Resté vivant, il suivrait aussi la sonnerie du test suivant.
        service?.destroy()
        RecipeAlarmService.playerFactory = { RecipeAlarmPlayer(it) }
        RecipeAlarmSettings.fullScreenCheck = RecipeAlarmSettings::canUseFullScreen
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
    }

    private fun store(at: Instant = start) =
        RecipeProgressStore(prefs, { account }, Clock.fixed(at, ZoneOffset.UTC), notifications)

    private fun startTimer(
        index: Int,
        seconds: Int = 1,
    ) = store().toggleStep(meal, 1, index, seconds, "Gâteau $index", "Étape ${index + 1}").stepTimers.getValue(index)

    /** Livre l'alarme du minuteur, puis démarre le service comme le fait le système. */
    private fun fire(
        timer: RecipeStepTimer,
        rings: Boolean = true,
    ) {
        val alarm =
            alarms.scheduledAlarms
                .map { shadowOf(it.operation).savedIntent }
                .single { it.data?.schemeSpecificPart == timer.id.toString() }
        RecipeStepAlarmReceiver().onReceive(context, alarm)
        val started = shadowOf(context).nextStartedService
        assertEquals(rings, started != null)
        val intent = started ?: return
        assertEquals(RecipeAlarmService::class.java.name, intent.component?.className)
        val running = service ?: Robolectric.buildService(RecipeAlarmService::class.java, intent).create()
        service = running
        running.startCommand(0, ++startId)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun shownTitles() =
        manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TITLE) }.toSet()

    private fun send(intent: PendingIntent) {
        RecipeStepAlarmReceiver().onReceive(context, shadowOf(intent).savedIntent)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun isStopped() = shadowOf(service?.get()).isStoppedBySelf

    @Test
    fun aTimerIsARealAlarmThatOpensItsRecipe() {
        val timer = startTimer(0, 600)
        val clock = requireNotNull(alarms.scheduledAlarms.single().alarmClockInfo)
        assertEquals(timer.endsAt.toEpochMilli(), clock.triggerTime, 1)
        val destination = RecipeDestination.of(shadowOf(clock.showIntent).savedIntent)
        // Plat ou copie favorite (#235) : cherché des deux côtés.
        assertEquals(RecipeDestination(account, null, meal, meal, 1, "step_timer", 0), destination)
    }

    private fun assertEquals(
        expected: Long,
        actual: Long,
        delta: Long,
    ) = assertTrue("$expected ≠ $actual", actual - expected in 0..delta)

    @Test
    fun twoTimersShareOneSoundUntilBothAreStopped() {
        val first = startTimer(0)
        val second = startTimer(1)
        fire(first)
        fire(second)
        assertTrue(player.playing)
        assertEquals(setOf("Gâteau 0", "Gâteau 1"), shownTitles())
        val shown = manager.activeNotifications.map { it.notification }
        shown.forEach { notification ->
            assertEquals(listOf("Arrêter", "Ouvrir la recette"), notification.actions.map { it.title.toString() })
            assertEquals(RecipeStepNotifications.ALARM_CHANNEL_ID, notification.channelId)
            assertNull(manager.getNotificationChannel(notification.channelId).sound)
        }

        send(shown.single { it.extras.getString(Notification.EXTRA_TITLE) == "Gâteau 0" }.actions[0].actionIntent)
        assertTrue(player.playing)
        assertEquals(setOf("Gâteau 1"), shownTitles())
        assertFalse(isStopped())

        // Écarter la notification arrête aussi.
        send(
            manager.activeNotifications
                .single()
                .notification.deleteIntent,
        )
        assertFalse(player.playing)
        assertTrue(isStopped())
        assertEquals(listOf(0, 1), store().progressFor(meal, 1).checkedSteps)
        assertEquals(2, store().progressFor(meal, 1).stepTimers.size)
    }

    /** App arrêtée pendant deux sonneries : la notification laissée par `notify` obéit encore à « Arrêter ». */
    @Test
    fun aNotificationLeftByAKilledAppCanStillBeStopped() {
        val timers = listOf(startTimer(0), startTimer(1))
        val target = RecipeDestination(account, null, meal, null, 1, RecipeDestination.STEP_TIMER, 0)
        val alerts = timers.map { RingingTimer(it.id, it.title, it.body, it.endsAt, target) }
        alerts.forEach { manager.notify(it.notificationId, notifications.ringingNotification(it)) }
        notifications.acknowledge(timers[0].id)
        assertEquals(setOf("Gâteau 1"), shownTitles())
        store().toggleStep(meal, 1, 1)
        assertTrue(shownTitles().isEmpty())
    }

    @Test
    fun uncheckingTheStepSilencesItsAlarm() {
        val timer = startTimer(0)
        fire(timer)
        assertTrue(player.playing)
        store().toggleStep(meal, 1, 0)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(player.playing)
        assertTrue(isStopped())
        assertTrue(shownTitles().isEmpty())
    }

    /** Décochée entre l'alarme et le démarrage : le service passe au premier plan, comme il le doit, puis se retire. */
    @Test
    fun uncheckingBeforeTheServiceStartsNeverRings() {
        val timer = startTimer(0)
        val alarm = shadowOf(alarms.scheduledAlarms.single().operation).savedIntent
        RecipeStepAlarmReceiver().onReceive(context, alarm)
        store().toggleStep(meal, 1, 0)
        val controller = Robolectric.buildService(RecipeAlarmService::class.java).create().startCommand(0, 1)
        service = controller
        shadowOf(Looper.getMainLooper()).idle()
        // Robolectric oublie la notification au retrait, pas son identifiant.
        assertNotEquals(0, shadowOf(controller.get()).lastForegroundNotificationId)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertFalse(player.playing)
        assertTrue(RecipeAlarmRinging.timers.value.none { it.id == timer.id })
    }

    @Test
    fun theAlarmStopsByItselfAndLeavesASilentNotification() {
        fire(startTimer(0))
        shadowOf(Looper.getMainLooper()).idleFor(RecipeAlarmDefaults.autoStop.toMillis(), TimeUnit.MILLISECONDS)
        assertFalse(player.playing)
        assertTrue(isStopped())
        val ended = manager.activeNotifications.single().notification
        assertEquals(RecipeStepNotifications.ENDED_CHANNEL_ID, ended.channelId)
        assertTrue(
            ended.extras
                .getString(Notification.EXTRA_TEXT)
                .orEmpty()
                .startsWith("Terminé à "),
        )
        assertEquals(
            NotificationManager.IMPORTANCE_LOW,
            manager.getNotificationChannel(ended.channelId).importance,
        )
    }

    /** Fin passée téléphone éteint : signalée une fois, en silence ; celle qui a déjà sonné ne revient pas. */
    @Test
    fun restartReportsOnlyTheTimersThatEndedWhileOff() {
        val rang = startTimer(0)
        fire(rang)
        RecipeAlarmRinging.remove(rang.id)
        shadowOf(Looper.getMainLooper()).idle()
        val old = Instant.now().minus(RecipeAlarmDefaults.missedWithin).minusSeconds(60)
        store(old).toggleStep(meal, 1, 1, 1, "Trop ancien")
        store(Instant.now().minusSeconds(120)).toggleStep(meal, 1, 2, 60, "Pendant l'arrêt")

        RecipeStepAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(setOf("Pendant l'arrêt"), shownTitles())
        assertFalse(player.playing)

        manager.cancelAll()
        RecipeStepAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(shownTitles().isEmpty())
    }

    @Test
    fun withoutExactAlarmsTheSimpleNotificationIsKept() {
        val timer = startTimer(0)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        fire(timer, rings = false)
        assertNull(service)
        assertEquals(
            RecipeStepNotifications.CHANNEL_ID,
            manager.activeNotifications
                .single()
                .notification.channelId,
        )
    }

    /** Alerte retenue par le téléphone, accès accordé depuis : l'heure de fin en silence, pas de sonnerie tardive. */
    @Test
    fun anAlertHeldTooLongDoesNotRing() {
        val late = Instant.now().minus(RecipeAlarmDefaults.autoStop).minusSeconds(60)
        val timer = store(late).toggleStep(meal, 1, 0, 1, "Gâteau", "Étape 1").stepTimers.getValue(0)
        fire(timer, rings = false)
        assertFalse(player.playing)
        val ended = manager.activeNotifications.single().notification
        assertEquals(RecipeStepNotifications.ENDED_CHANNEL_ID, ended.channelId)
    }

    /** Notifications refusées : l'alarme sonne quand même, et le bandeau de l'app permet de l'arrêter. */
    @Test
    fun theAlarmRingsWithoutTheNotificationPermission() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val timer = startTimer(0)
        fire(timer)
        assertTrue(player.playing)
        assertEquals(listOf(timer.id), RecipeAlarmRinging.timers.value.map { it.id })
    }

    /** Le choix fait pendant que le minuteur court vaut pour lui. */
    @Test
    fun theChosenSoundIsReadWhenTheAlarmRings() {
        val settings = RecipeAlarmSettings(context)
        assertEquals(RecipeAlarmSound.Minuterie, settings.sound)
        val timer = startTimer(0)
        settings.sound = RecipeAlarmSound.Verres
        fire(timer)
        assertEquals(RecipeAlarmSound.Verres, player.sound)
    }

    /** Plein écran : seulement choisi dans les réglages, et permis par le système. */
    @Test
    fun fullScreenIsAnOption() {
        fire(startTimer(0))
        val shown = manager.activeNotifications.single().notification
        assertNull(shown.fullScreenIntent)
        RecipeAlarmSettings(context).fullScreen = true
        RecipeAlarmSettings.fullScreenCheck = { false }
        val timer = RecipeAlarmRinging.timers.value.single()
        assertNull(notifications.ringingNotification(timer).fullScreenIntent)
        RecipeAlarmSettings.fullScreenCheck = { true }
        val target = shadowOf(notifications.ringingNotification(timer).fullScreenIntent).savedIntent
        assertEquals(RecipeAlarmActivity::class.java.name, target.component?.className)
    }

    /** Contenus sensibles masqués : le système montre la version publique, sans plat ni étape. */
    @Test
    fun theLockedScreenVersionTellsNothingOfTheRecipe() {
        val timer = startTimer(0)
        fire(timer)
        val ringing = manager.activeNotifications.single().notification
        assertHidesTheRecipe(ringing)
        assertEquals(listOf("Arrêter", "Ouvrir la recette"), ringing.publicVersion.actions.map { it.title.toString() })
        // Sonnerie allée à son terme, puis notification simple.
        val shown = RecipeAlarmRinging.timers.value.single()
        notifications.expire(shown)
        shadowOf(Looper.getMainLooper()).idle()
        assertHidesTheRecipe(manager.activeNotifications.single().notification)
        manager.cancelAll()
        notifications.post(shown)
        assertHidesTheRecipe(manager.activeNotifications.single().notification)
    }

    /** Sonnerie à son terme pendant une déconnexion : aucune notification ne nomme le plat après coup. */
    @Test
    fun anAlarmExpiringAfterSigningOutPostsNothing() {
        fire(startTimer(0))
        val shown = RecipeAlarmRinging.timers.value.single()
        notifications.clearMenus()
        notifications.expire(shown)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shownTitles().isEmpty())
    }

    private fun assertHidesTheRecipe(notification: Notification) {
        assertEquals("Gâteau 0", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        val hidden = notification.publicVersion
        assertEquals("Minuteur terminé", hidden.extras.getString(Notification.EXTRA_TITLE))
        assertNull(hidden.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(hidden.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertNull(hidden.tickerText)
        assertNull(notification.tickerText)
    }

    @Test
    fun signingOutSilencesTheAlarm() {
        fire(startTimer(0))
        notifications.clearMenus()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(player.playing)
        assertTrue(isStopped())
    }
}
