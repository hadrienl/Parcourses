package fr.parcourses.app

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.Duration

/** Rappels après une recette, vus par l'état des menus. */
internal interface RecipeFavoriteReminding {
    val enabled: Boolean

    /** Plat terminé : rappel dans une heure, à la place d'un précédent pour ce plat. */
    fun schedule(
        destination: RecipeDestination,
        recipe: String,
    )

    /** Plats mis en favori ou repris : leur rappel n'a plus lieu d'être, en attente comme affiché. */
    fun cancel(entryIds: Set<String>)
}

/**
 * Rappel après une recette (#235) : une heure après la dernière étape cochée sur cet appareil, une notification
 * silencieuse propose d'ajouter le plat aux favoris. Un seul par plat. Programmé avec WorkManager : il survit au
 * redémarrage, et peut tarder si le téléphone est en veille profonde.
 *
 * Les demandes au système passent dans l'ordre, par [scope], hors du fil principal : elles attendent sa réponse, et un
 * système lent figeait l'app sur iOS (#301).
 */
internal class RecipeFavoriteReminders(
    context: Context,
    private val scope: CoroutineScope = queue,
) : RecipeFavoriteReminding {
    private val context = context.applicationContext

    override val enabled get() = isEnabled(context)

    override fun schedule(
        destination: RecipeDestination,
        recipe: String,
    ) {
        val entryId = destination.entryId ?: return
        if (!enabled) return
        val request =
            OneTimeWorkRequestBuilder<RecipeFavoriteWorker>()
                .addTag(TAG)
                .setInitialDelay(DELAY)
                .setInputData(workDataOf(RecipeDestination.KEY to destination.toJson(), KEY_RECIPE to recipe))
                .build()
        inOrder { work ->
            notifications(context).cancel(id(entryId), 0)
            work.enqueueUniqueWork(id(entryId), ExistingWorkPolicy.REPLACE, request)
        }
    }

    override fun cancel(entryIds: Set<String>) {
        if (entryIds.isEmpty()) return
        inOrder { work ->
            entryIds.forEach {
                work.cancelUniqueWork(id(it))
                notifications(context).cancel(id(it), 0)
            }
        }
    }

    /** Réglage de l'appareil (Compte → Réglages) ; coupé, il retire tous les rappels. */
    fun setEnabled(value: Boolean) {
        preferences(context).edit { putBoolean(ENABLED, value) }
        if (!value) scope.launch { cancelAll(context) }
    }

    private fun inOrder(change: (WorkManager) -> Unit) {
        scope.launch {
            // Un rappel ne fait jamais échouer la recette : WorkManager absent (tests) ou en échec, c'est journalisé.
            runCatching { change(WorkManager.getInstance(context)) }
                .onFailure { Log.w(LOG, "Rappel non modifié", it) }
        }
    }

    companion object {
        const val TAG = "recipe-favorite"
        const val CHANNEL_ID = "recipe_favorite"
        const val KEY_RECIPE = "recipe"
        private const val ENABLED = "recipeFavoriteReminder.enabled"
        private const val LOG = "RecipeFavorite"
        private val DELAY = Duration.ofHours(1)

        /** Une demande à la fois : l'annulation demandée après une programmation passe après elle. */
        private val queue = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** Même identifiant qu'iOS. */
        fun id(entryId: String) = "recipe-favorite.$entryId"

        /** Propre à l'appareil, hors du cache des menus : il reste à la déconnexion. */
        private fun preferences(context: Context) = context.getSharedPreferences("recipe_favorite", 0)

        fun isEnabled(context: Context) = preferences(context).getBoolean(ENABLED, true)

        private fun notifications(context: Context) = context.getSystemService(NotificationManager::class.java)

        /** Réglage coupé, déconnexion ou suppression du compte : plus aucun rappel. Jamais sur le fil principal. */
        fun cancelAll(context: Context) {
            runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(TAG) }
                .onFailure { Log.w(LOG, "Rappels non annulés", it) }
            val manager = notifications(context)
            manager.activeNotifications
                .filter { it.notification.channelId == CHANNEL_ID }
                .forEach { manager.cancel(it.tag, it.id) }
        }

        /** Sortie du compte : tout de suite, puis après les programmations encore en file, qui nomment ses plats. */
        fun purge(context: Context) {
            cancelAll(context)
            queue.launch { cancelAll(context) }
        }

        /**
         * Le rappel vaut encore, d'après les menus gardés sur l'appareil : réglage actif, même compte, plat toujours au
         * menu et pas en favori.
         */
        fun isDue(
            context: Context,
            destination: RecipeDestination,
        ): Boolean {
            val cached = context.getSharedPreferences("menus", 0).getString(destination.accountId, null)
            val entry =
                cached
                    ?.takeIf { isEnabled(context) }
                    ?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
                    ?.rows("entries")
                    ?.find { it.text("id") == destination.entryId }
            return entry != null && entry.text("favorite_id").isBlank()
        }

        /**
         * Affiche le rappel s'il vaut encore. Autorisation vérifiée juste avant ; un retrait entre-temps lève une
         * SecurityException, absorbée.
         */
        @SuppressLint("MissingPermission")
        fun deliver(
            context: Context,
            destination: RecipeDestination,
            recipe: String,
        ) {
            if (!RecipeStartReminders.permitted(context) || !isDue(context, destination)) return
            val id = id(destination.entryId.orEmpty())
            val manager = notifications(context)
            // Importance basse : sans son ni bannière, il tombe souvent en soirée.
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.recipe_favorite_reminder),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { description = context.getString(R.string.recipe_favorite_reminder_text) },
            )
            val body = context.getString(R.string.recipe_favorite_notification_body, recipe)
            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_recipe)
                    .setContentTitle(context.getString(R.string.recipe_favorite_notification_title))
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    .setContentIntent(destination.openIntent(context, Uri.fromParts("parcourses-$TAG", id, null)))
                    .setAutoCancel(true)
                    .build()
            runCatching { manager.notify(id, 0, notification) }
        }
    }
}

/** Affiche un rappel programmé par [RecipeFavoriteReminders]. */
class RecipeFavoriteWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val destination = RecipeDestination.fromJson(inputData.getString(RecipeDestination.KEY))
        if (destination != null && !isStopped) {
            RecipeFavoriteReminders.deliver(
                applicationContext,
                destination,
                inputData.getString(RecipeFavoriteReminders.KEY_RECIPE).orEmpty(),
            )
        }
        return Result.success()
    }
}
