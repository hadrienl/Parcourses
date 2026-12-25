package fr.parcourses.app

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.seconds

/**
 * Rappels « à lancer la veille » tenus à jour sans écran (#230) : au premier plan, à la connexion, toutes les 3 h, et à
 * [EVENING], juste avant l'heure des rappels. WorkManager garde ces travaux après un redémarrage du téléphone.
 */
internal object RecipeStartRefresh {
    const val TAG = "recipe-start-refresh"
    const val NOW = "recipe-start-refresh-now"
    const val PERIODIC = "recipe-start-refresh-periodic"

    /** Une demi-heure avant [fr.parcourses.core.model.RecipeStart.REMINDER_TIME]. */
    val EVENING: LocalTime = LocalTime.of(17, 30)
    private val PERIOD = Duration.ofHours(3)
    private val BACKOFF = Duration.ofMinutes(1)
    private val READ_LIMIT = 30.seconds
    private const val MAX_ATTEMPTS = 3
    private const val LOG = "RecipeStart"

    enum class Outcome { Updated, NoAnswer, Closed }

    /**
     * Compte e-mail ouvert : relectures régulières, et une tout de suite si [readNow]. Répéter l'appel ne décale rien.
     */
    fun start(
        context: Context,
        readNow: Boolean,
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        // Un rappel ne gêne jamais l'ouverture de l'app : WorkManager absent (tests) ou en échec, c'est journalisé.
        runCatching {
            val work = WorkManager.getInstance(context)
            if (readNow) {
                work.enqueueUniqueWork(
                    NOW,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<RecipeStartRefreshWorker>()
                        .addTag(TAG)
                        .setConstraints(connected())
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF)
                        .build(),
                )
            }
            work.enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<RecipeStartRefreshWorker>(PERIOD)
                    .addTag(TAG)
                    // La première relecture est celle de l'ouverture.
                    .setInitialDelay(PERIOD)
                    .setConstraints(connected(batteryNotLow = true))
                    .build(),
            )
            scheduleEvening(context, now)
        }.onFailure { Log.w(LOG, "Relecture des menus non programmée", it) }
    }

    /**
     * Prochaine relecture du soir. Un travail par jour, nommé par sa date : le travail en cours programme le suivant
     * sans se remplacer lui-même, et un appel répété garde celui qui attend.
     */
    fun scheduleEvening(
        context: Context,
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val today = now.with(EVENING)
        val next =
            if (today.isAfter(now)) {
                today
            } else {
                now
                    .toLocalDate()
                    .plusDays(1)
                    .atTime(EVENING)
                    .atZone(now.zone)
            }
        WorkManager.getInstance(context).enqueueUniqueWork(
            eveningName(next),
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<RecipeStartRefreshWorker>()
                .addTag(TAG)
                .setInitialDelay(Duration.between(now, next))
                .setConstraints(connected())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF)
                .build(),
        )
    }

    fun eveningName(day: ZonedDateTime) = "$TAG-${day.toLocalDate()}"

    /** Compte quitté : plus aucune relecture. */
    fun cancelAll(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(TAG) }
            .onFailure { Log.w(LOG, "Relectures non annulées", it) }
    }

    /** Relit les menus et met les rappels à jour. */
    suspend fun run(
        context: Context,
        menus: RecipeStartMenus,
    ): Outcome {
        val marker = menus.marker()
        return when (val reading = menus.read(READ_LIMIT, marker)) {
            is RecipeStartReading.Fresh -> {
                // Compte quitté avant que la mise à jour ne passe : elle nommerait ses plats.
                val updated =
                    RecipeStartReminders.update(context, reading.accountId, reading.entries) { menus.isCurrent(marker) }
                if (updated) Outcome.Updated else Outcome.Closed
            }

            is RecipeStartReading.NoAnswer -> {
                Outcome.NoAnswer
            }

            RecipeStartReading.Closed -> {
                Outcome.Closed
            }
        }
    }

    fun shouldRetry(
        outcome: Outcome,
        attempt: Int,
    ) = outcome == Outcome.NoAnswer && attempt < MAX_ATTEMPTS

    private fun connected(batteryNotLow: Boolean = false) =
        Constraints
            .Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(batteryNotLow)
            .build()
}

/** Relecture demandée par [RecipeStartRefresh]. */
class RecipeStartRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val menus = (applicationContext as? ParcoursesApp)?.container?.startMenus ?: return Result.success()
        val outcome = RecipeStartRefresh.run(applicationContext, menus)
        val retries = RecipeStartRefresh.shouldRetry(outcome, runAttemptCount)
        // Compte quitté : la chaîne du soir s'arrête, la connexion suivante la relance.
        if (!retries && outcome != RecipeStartRefresh.Outcome.Closed) {
            RecipeStartRefresh.scheduleEvening(applicationContext)
        }
        return if (retries) Result.retry() else Result.success()
    }
}
