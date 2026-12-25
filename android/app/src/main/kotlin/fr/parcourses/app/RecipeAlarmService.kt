package fr.parcourses.app

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Fait sonner les minuteurs terminés (#308), une seule sonnerie pour tous et une notification par minuteur. Il suit
 * [RecipeAlarmRinging] et s'arrête quand plus rien ne sonne. Démarré par l'alarme exacte, qui l'autorise en
 * arrière-plan ; sans accès aux alarmes exactes, [RecipeStepNotifications] garde la notification simple.
 */
class RecipeAlarmService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val alerts by lazy { RecipeStepNotifications(this) }
    private val settings by lazy { RecipeAlarmSettings(this) }
    private val player by lazy { playerFactory(this) }
    private val expirations = mutableMapOf<UUID, Job>()
    private var shown = emptyList<RingingTimer>()
    private var follower: Job? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        lastStartId = startId
        // Dû au système après `startForegroundService`, même si le minuteur vient d'être décoché : le service se retire
        // alors aussitôt.
        val first = RecipeAlarmRinging.timers.value.firstOrNull()
        if (first != null) {
            foreground(first.notificationId, alerts.ringingNotification(first))
        } else {
            foreground(PLACEHOLDER_ID, alerts.placeholderNotification())
        }
        if (follower == null) follower = scope.launch { RecipeAlarmRinging.timers.collect(::show) }
        if (first == null) finish()
        return START_NOT_STICKY
    }

    private fun show(ringing: List<RingingTimer>) {
        val manager = getSystemService(NotificationManager::class.java)
        val gone = shown.filter { old -> ringing.none { it.id == old.id } }
        gone.forEach { expirations.remove(it.id)?.cancel() }
        val added = ringing.filter { new -> shown.none { it.id == new.id } }
        // La première porte le service ; celle qui la remplace prend sa place avant son retrait.
        ringing.firstOrNull()?.takeIf { it.id != shown.firstOrNull()?.id }?.let {
            foreground(it.notificationId, alerts.ringingNotification(it))
        }
        added
            .filter { it.id != ringing.first().id }
            .forEach { runCatching { manager.notify(it.notificationId, alerts.ringingNotification(it)) } }
        gone.forEach { manager.cancel(it.notificationId) }
        added.forEach { timer ->
            expirations[timer.id] =
                scope.launch {
                    delay(RecipeAlarmDefaults.autoStop.toMillis())
                    alerts.expire(timer)
                }
        }
        shown = ringing
        if (ringing.isEmpty()) finish() else player.start(settings.sound)
    }

    /** Sauf si un autre minuteur vient de demander le service : son démarrage suit. */
    private fun finish() {
        player.stop()
        if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun foreground(
        id: Int,
        notification: Notification,
    ) {
        val type =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            } else {
                0
            }
        runCatching { ServiceCompat.startForeground(this, id, notification, type) }
            .onFailure {
                // Le système va arrêter le service : chaque minuteur garde au moins sa notification simple.
                Log.w("RecipeAlarm", "Service refusé au premier plan, repli sur la notification", it)
                RecipeAlarmRinging.timers.value.forEach { timer ->
                    RecipeAlarmRinging.remove(timer.id)
                    alerts.post(timer)
                }
            }
    }

    override fun onDestroy() {
        scope.cancel()
        player.stop()
        // Un minuteur fini entre-temps redémarre le service : il garde le processeur éveillé.
        if (RecipeAlarmRinging.timers.value.isEmpty()) RecipeAlarmWakeLock.release()
        super.onDestroy()
    }

    internal companion object {
        private const val PLACEHOLDER_ID = 1

        /** Remplacé dans les tests. */
        var playerFactory: (Context) -> RecipeAlarmPlaying = { RecipeAlarmPlayer(it) }

        /** `false` : le système refuse le service, l'appelant garde la notification simple. */
        fun ring(
            context: Context,
            timer: RingingTimer,
        ): Boolean {
            RecipeAlarmRinging.add(timer)
            RecipeAlarmWakeLock.acquire(context)
            return runCatching {
                ContextCompat.startForegroundService(context, Intent(context, RecipeAlarmService::class.java))
            }.onFailure {
                Log.w("RecipeAlarm", "Alarme impossible, repli sur la notification", it)
                RecipeAlarmRinging.remove(timer.id)
                if (RecipeAlarmRinging.timers.value.isEmpty()) RecipeAlarmWakeLock.release()
            }.isSuccess
        }
    }
}
