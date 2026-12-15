package fr.parcourses.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.parcourses.core.model.RecipeStart
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Notifications locales « à lancer la veille » (#225), programmées avec WorkManager (elles survivent au redémarrage).
 * Reprogrammées à chaque calendrier reçu : les rappels du calendrier précédent sont annulés, puis ceux de
 * [RecipeStart.startReminders] posés. Sans autorisation, le rappel est programmé mais rien ne s'affiche.
 */
internal object RecipeStartReminders {
    const val TAG = "recipe-start"
    const val CHANNEL_ID = "recipe_start"
    const val KEY_TITLE = "title"
    const val KEY_BODY = "body"
    const val KEY_ID = "id"
    const val KEY_START_DATE = "startDate"

    fun schedule(
        context: Context,
        entries: List<RecipeStart.Entry>,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ) {
        val work = WorkManager.getInstance(context)
        // Opérations exécutées dans l'ordre : l'annulation passe avant les nouveaux rappels.
        work.cancelAllWorkByTag(TAG)
        for (reminder in RecipeStart.startReminders(now, entries)) {
            val delay = Duration.between(now.atZone(zone), reminder.fireAt.atZone(zone))
            val request =
                OneTimeWorkRequestBuilder<RecipeStartWorker>()
                    .addTag(TAG)
                    .setInitialDelay(delay)
                    .setInputData(
                        workDataOf(
                            KEY_ID to reminder.id,
                            KEY_TITLE to reminder.title,
                            KEY_BODY to reminder.notice.body,
                            KEY_START_DATE to reminder.notice.startDate.toString(),
                        ),
                    ).build()
            work.enqueueUniqueWork(reminder.id, ExistingWorkPolicy.REPLACE, request)
        }
    }

    /** Rappel exécuté après le jour du lancement : son texte (« à lancer ce soir ») ne vaut plus. */
    fun isLate(
        startDate: LocalDate?,
        today: LocalDate,
    ): Boolean = startDate != null && today.isAfter(startDate)

    /** Déconnexion ou suppression du compte : plus aucun rappel. */
    fun cancelAll(context: Context) {
        // Un rappel ne bloque jamais la purge : WorkManager absent (tests) ou en échec, l'erreur est journalisée.
        runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(TAG) }
            .onFailure { Log.w("RecipeStart", "Rappels non annulés", it) }
        // Seulement les rappels affichés : la Live Update du mode courses a son propre canal.
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications
            .filter { it.notification.channelId == CHANNEL_ID }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    /** Autorisation de notifier : accordée d'office avant Android 13. */
    fun permitted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    // Autorisation vérifiée par `permitted` juste avant ; un retrait entre-temps lève une SecurityException, absorbée.
    @SuppressLint("MissingPermission")
    internal fun post(
        context: Context,
        id: String,
        title: String,
        body: String,
    ) {
        if (!permitted(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.recipe_start_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.recipe_start_channel_description) },
        )
        // Un appui ouvre l'app là où elle en était.
        val open =
            PendingIntent.getActivity(
                context,
                id.hashCode(),
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_recipe)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, 0, notification) }
    }
}

/** Affiche un rappel programmé par [RecipeStartReminders]. */
class RecipeStartWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val data = inputData
        // WorkManager ne garantit pas l'heure (veille, téléphone éteint) : passé le jour du lancement, le texte
        // « à lancer ce soir » serait faux, rien n'est affiché.
        val startDate = data.getString(RecipeStartReminders.KEY_START_DATE)?.let(LocalDate::parse)
        if (RecipeStartReminders.isLate(startDate, LocalDate.now())) return Result.success()
        RecipeStartReminders.post(
            applicationContext,
            data.getString(RecipeStartReminders.KEY_ID).orEmpty(),
            data.getString(RecipeStartReminders.KEY_TITLE).orEmpty(),
            data.getString(RecipeStartReminders.KEY_BODY).orEmpty(),
        )
        return Result.success()
    }
}
