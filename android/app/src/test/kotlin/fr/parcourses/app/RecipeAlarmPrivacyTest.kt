package fr.parcourses.app

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Alarme en plein écran et contenus sensibles de l'écran verrouillé (#308) : même règle que le système. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RecipeAlarmPrivacyTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val context = RuntimeEnvironment.getApplication()
    private val timer =
        RingingTimer(
            UUID.randomUUID(),
            "Gâteau",
            "Étape 1",
            Instant.now(),
            RecipeDestination("a", null, "m", null, 1, RecipeDestination.STEP_TIMER, 0),
        )

    @Before
    fun showEverythingLocked() {
        lock(true)
        set(RecipeAlarmPrivacy.ALLOW_PRIVATE, 1)
    }

    @After
    fun silence() = RecipeAlarmRinging.remove(timer.id)

    private fun set(
        name: String,
        value: Int,
    ) = Settings.Secure.putInt(context.contentResolver, name, value)

    private fun lock(
        locked: Boolean,
        secure: Boolean = true,
    ) = shadowOf(context.getSystemService(KeyguardManager::class.java)).run {
        setKeyguardLocked(locked)
        setIsKeyguardSecure(secure)
        setIsDeviceLocked(locked && secure)
    }

    private fun hides() = RecipeAlarmPrivacy.hidesDetails(context)

    @Test
    fun nothingChangesWithoutTheSetting() = assertEquals(false, hides())

    @Test
    fun theSettingHidesOnlyWhileSecurelyLocked() {
        set(RecipeAlarmPrivacy.ALLOW_PRIVATE, 0)
        assertEquals(true, hides())
        lock(false)
        assertEquals(false, hides())
        // Verrou par simple balayage : le système ne masque rien non plus.
        lock(true, secure = false)
        assertEquals(false, hides())
    }

    @Test
    fun hidingAllNotificationsHidesTheAlarmToo() {
        set(RecipeAlarmPrivacy.SHOW, 0)
        assertEquals(true, hides())
    }

    @Test
    fun theChannelSettingCounts() {
        val channel =
            NotificationChannel(RecipeStepNotifications.ALARM_CHANNEL_ID, "Alarme", NotificationManager.IMPORTANCE_HIGH)
        channel.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        assertEquals(true, hides())
    }

    /** De bout en bout : masqué au verrouillage, le détail revient au déverrouillage. */
    @Test
    fun theFullScreenAlarmShowsTheRecipeOnceUnlocked() {
        set(RecipeAlarmPrivacy.ALLOW_PRIVATE, 0)
        RecipeAlarmRinging.add(timer)
        Robolectric.buildActivity(RecipeAlarmActivity::class.java).setup().use {
            rule.onNodeWithText("Minuteur terminé").assertExists()
            rule.onNodeWithText("Gâteau").assertDoesNotExist()
            // Toujours verrouillé : rien n'apparaît avec le temps.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            rule.onNodeWithText("Gâteau").assertDoesNotExist()
            // Déverrouillé sans annonce ni nouvel `onResume`, comme sous un écran posé sur le verrouillage.
            lock(false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            rule.onNodeWithText("Gâteau").assertExists()
            // Reverrouillé écran allumé, sans pause ni arrêt : le détail repart.
            lock(true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            rule.onNodeWithText("Gâteau").assertDoesNotExist()
            lock(false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            rule.onNodeWithText("Gâteau").assertExists()
            // Écran éteint, puis rallumé sur le verrouillage.
            it.pause().stop()
            lock(true)
            it.restart().start().resume()
            rule.onNodeWithText("Gâteau").assertDoesNotExist()
            rule.onNodeWithText("Minuteur terminé").assertExists()
            // Le second déverrouillage compte aussi.
            lock(false)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            rule.onNodeWithText("Gâteau").assertExists()
        }
    }
}
