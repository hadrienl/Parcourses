package fr.parcourses.app

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.util.UUID

/** Minuteur terminé dont la sonnerie joue. */
internal data class RingingTimer(
    val id: UUID,
    val title: String,
    val body: String,
    val endsAt: Instant,
    val destination: RecipeDestination,
) {
    /** Notification du minuteur dans [RecipeAlarmService] : jamais 0, refusé par `startForeground`. */
    val notificationId: Int get() = notificationId(id)

    companion object {
        fun notificationId(id: UUID): Int = id.hashCode().let { if (it == 0) 1 else it }
    }
}

/**
 * Minuteurs qui sonnent (#308), seule source du son, des notifications et du bandeau. [RecipeStepNotifications] ajoute
 * et retire, [RecipeAlarmService] suit. Dans le processus : si le système l'arrête, la sonnerie s'arrête avec lui.
 */
internal object RecipeAlarmRinging {
    private val state = MutableStateFlow<List<RingingTimer>>(emptyList())
    val timers: StateFlow<List<RingingTimer>> = state.asStateFlow()

    fun add(timer: RingingTimer) = state.update { ringing -> ringing.filterNot { it.id == timer.id } + timer }

    fun remove(id: UUID) = state.update { ringing -> ringing.filterNot { it.id == id } }
}

/**
 * Garde le processeur éveillé entre le réveil de l'alarme et la fin de la sonnerie : le système ne le garantit que
 * pendant `onReceive`. La durée limite couvre un service qui ne démarrerait pas.
 */
internal object RecipeAlarmWakeLock {
    private const val MARGIN_MILLIS = 60_000L
    private var lock: PowerManager.WakeLock? = null

    @Synchronized
    fun acquire(context: Context) {
        val held =
            lock ?: context
                .getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "parcourses:recipe-alarm")
                .apply { setReferenceCounted(false) }
                .also { lock = it }
        held.acquire(RecipeAlarmDefaults.autoStop.toMillis() + MARGIN_MILLIS)
    }

    @Synchronized
    fun release() {
        lock?.takeIf { it.isHeld }?.release()
    }
}
