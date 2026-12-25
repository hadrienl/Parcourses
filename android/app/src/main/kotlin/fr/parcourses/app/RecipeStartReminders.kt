package fr.parcourses.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import fr.parcourses.core.model.RecipeStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Duration.Companion.seconds

/**
 * Notifications locales « à lancer la veille » (#225), programmées avec WorkManager (elles survivent au redémarrage).
 * Mises à jour à chaque calendrier reçu, par un écran ou en arrière-plan ([RecipeStartRefresh], #230) : les rappels
 * devenus inutiles sont annulés, puis ceux de [RecipeStart.startReminders] posés. Sans autorisation, le rappel est
 * programmé mais rien ne s'affiche.
 */
@Suppress("TooManyFunctions")
internal object RecipeStartReminders {
    const val TAG = "recipe-start"
    const val CHANNEL_ID = "recipe_start"
    const val KEY_TITLE = "title"
    const val KEY_BODY = "body"
    const val KEY_ID = "id"
    const val KEY_START_DATE = "startDate"
    private const val LOG = "RecipeStart"
    private const val ID_PREFIX = "recipe-start-"

    /** Attente du serveur à l'heure du rappel : ensuite, il s'affiche tel qu'il a été programmé. */
    private val DELIVERY_READ_LIMIT = 10.seconds

    /** Rappels posés, avec le compte et le fuseau pour lesquels ils valent. */
    private data class Plan(
        val accountId: String,
        val zone: ZoneId,
        val reminders: List<RecipeStart.Reminder>,
        /** Voir [dueToday]. */
        val due: Set<String>,
    ) {
        val ids get() = reminders.map { it.id }.toSet() + due
    }

    private fun planOf(
        accountId: String,
        entries: List<RecipeStart.Entry>,
        now: LocalDateTime,
        zone: ZoneId,
    ) = Plan(accountId, zone, RecipeStart.startReminders(now, entries), dueToday(now, entries))

    /** Derniers rappels posés dans ce processus ; `null` s'ils sont inconnus : tout est alors reposé. */
    @Volatile
    private var plan: Plan? = null

    /** Une mise à jour à la fois, dans l'ordre des demandes, hors du fil principal : elles attendent WorkManager. */
    private val oneAtATime = Dispatchers.IO.limitedParallelism(1)
    private val queue = CoroutineScope(SupervisorJob() + oneAtATime)

    /** Met les rappels à jour sans attendre, depuis un écran. */
    fun schedule(
        context: Context,
        accountId: String,
        entries: List<RecipeStart.Entry>,
    ) {
        queue.launch { replace(context, accountId, entries, LocalDateTime.now(), ZoneId.systemDefault()) }
    }

    /** Met les rappels à jour et attend la fin. [isCurrent] est vérifié juste avant ; faux : rien ne change. */
    suspend fun update(
        context: Context,
        accountId: String,
        entries: List<RecipeStart.Entry>,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
        isCurrent: () -> Boolean = { true },
    ): Boolean =
        withContext(oneAtATime) {
            isCurrent().also { if (it) replace(context, accountId, entries, now, zone) }
        }

    /** Les rappels de [entries] sont bien les derniers posés, pour ce compte et à l'heure locale. */
    fun areScheduled(
        accountId: String,
        entries: List<RecipeStart.Entry>,
        now: LocalDateTime = LocalDateTime.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = plan == planOf(accountId, entries, now, zone)

    /** Un échec est journalisé : le plan reste inconnu, la mise à jour suivante recommence. */
    private fun replace(
        context: Context,
        accountId: String,
        entries: List<RecipeStart.Entry>,
        now: LocalDateTime,
        zone: ZoneId,
    ) {
        val wanted = planOf(accountId, entries, now, zone)
        if (wanted == plan) return
        plan = null
        runCatching {
            val work = WorkManager.getInstance(context)
            val kept = wanted.ids
            work
                .getWorkInfosByTag(TAG)
                .get()
                .filter { info -> !info.state.isFinished && info.tags.none { it in kept } }
                .forEach { work.cancelWorkById(it.id).result.get() }
            for (reminder in wanted.reminders) {
                val delay = Duration.between(now.atZone(zone), reminder.fireAt.atZone(zone))
                work
                    .enqueueUniqueWork(reminder.id, ExistingWorkPolicy.REPLACE, request(reminder, accountId, delay))
                    .result
                    .get()
            }
            plan = wanted
        }.onFailure { Log.w(LOG, "Rappels non programmés", it) }
    }

    /**
     * Rappels de ce soir dont l'heure est passée : en retard (veille du téléphone) ou en train de s'afficher, ils ne
     * sont plus à programmer mais pas à annuler non plus.
     */
    private fun dueToday(
        now: LocalDateTime,
        entries: List<RecipeStart.Entry>,
    ): Set<String> =
        if (now.toLocalTime() < RecipeStart.REMINDER_TIME) {
            emptySet()
        } else {
            RecipeStart.startsToday(now.toLocalDate(), entries).map { ID_PREFIX + it.entryId }.toSet()
        }

    private fun request(
        reminder: RecipeStart.Reminder,
        accountId: String,
        delay: Duration,
    ) = OneTimeWorkRequestBuilder<RecipeStartWorker>()
        .addTag(TAG)
        // Relu par `replace` pour ne garder que les rappels encore utiles.
        .addTag(reminder.id)
        .setInitialDelay(delay)
        .setInputData(inputData(reminder, accountId))
        .build()

    /** Ce que le rappel emporte : son texte, s'il faut l'afficher sans réseau, et la recette à ouvrir. */
    fun inputData(
        reminder: RecipeStart.Reminder,
        accountId: String,
    ): Data =
        workDataOf(
            KEY_ID to reminder.id,
            KEY_TITLE to reminder.title,
            KEY_BODY to reminder.notice.body,
            KEY_START_DATE to reminder.notice.startDate.toString(),
            RecipeDestination.KEY to
                RecipeDestination(
                    accountId = accountId,
                    entryId = reminder.notice.entryId,
                    source = RecipeDestination.START_REMINDER,
                ).toJson(),
        )

    /** Rappel exécuté après le jour du lancement : son texte (« à lancer ce soir ») ne vaut plus. */
    fun isLate(
        startDate: LocalDate?,
        today: LocalDate,
    ): Boolean = startDate != null && today.isAfter(startDate)

    /** Sortie du compte : tout de suite, puis après les mises à jour encore en file, qui nomment ses plats. */
    fun purge(context: Context) {
        cancelAll(context)
        queue.launch { cancelAll(context) }
    }

    /** Déconnexion ou suppression du compte : plus aucun rappel. */
    fun cancelAll(context: Context) {
        plan = null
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

    /**
     * À l'heure dite, relit les menus : plat retiré ou déplacé, rien ne s'affiche ; nom ou durée changés, le texte est
     * à jour. Sans réponse du serveur, le rappel vaut tel qu'il a été programmé, sauf pour un autre compte.
     */
    suspend fun deliver(
        context: Context,
        data: Data,
        menus: RecipeStartMenus?,
        today: LocalDate = LocalDate.now(),
    ) {
        // WorkManager ne garantit pas l'heure (veille, téléphone éteint) : passé le jour du lancement, le texte
        // « à lancer ce soir » serait faux, rien n'est affiché.
        val startDate = data.getString(KEY_START_DATE)?.let(LocalDate::parse)
        if (isLate(startDate, today)) return
        val id = data.getString(KEY_ID).orEmpty()
        val title = data.getString(KEY_TITLE).orEmpty()
        val body = data.getString(KEY_BODY).orEmpty()
        val destination = RecipeDestination.fromJson(data.getString(RecipeDestination.KEY))
        // Rappel d'une version antérieure, ou build sans Supabase : rien à vérifier.
        if (destination == null || menus == null) {
            post(context, id, title, body, destination)
            return
        }
        val marker = menus.marker()
        val text =
            when (val reading = menus.read(DELIVERY_READ_LIMIT, marker)) {
                is RecipeStartReading.Fresh -> reading.reminderText(destination, today)
                is RecipeStartReading.NoAnswer -> (title to body).takeUnless { reading.isOtherThan(destination) }
                RecipeStartReading.Closed -> null
            }
        // Revérifié au dernier moment : après une déconnexion, le rappel nommerait un plat du compte quitté.
        if (text != null && menus.isCurrent(marker)) post(context, id, text.first, text.second, destination)
    }

    /** Titre et texte d'après les menus relus ; `null` si le plat n'est plus à lancer [today]. */
    private fun RecipeStartReading.Fresh.reminderText(
        destination: RecipeDestination,
        today: LocalDate,
    ): Pair<String, String>? {
        val entry = entries.find { it.entryId == destination.entryId && accountId == destination.accountId }
        val notice = entry?.let { RecipeStart.startsToday(today, listOf(it)).firstOrNull() }
        return notice?.let { entry.name to it.body }
    }

    private fun RecipeStartReading.NoAnswer.isOtherThan(destination: RecipeDestination) =
        accountId != null && accountId != destination.accountId

    // Autorisation vérifiée par `permitted` juste avant ; un retrait entre-temps lève une SecurityException, absorbée.
    @SuppressLint("MissingPermission")
    internal fun post(
        context: Context,
        id: String,
        title: String,
        body: String,
        destination: RecipeDestination? = null,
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
        // Un appui ouvre la recette (#230) ; un rappel d'une version antérieure, l'app là où elle en était.
        val open =
            destination?.openIntent(context, Uri.fromParts("parcourses-$TAG", id, null)) ?: PendingIntent.getActivity(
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
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RecipeStartReminders.deliver(
            applicationContext,
            inputData,
            (applicationContext as? ParcoursesApp)?.container?.startMenus,
        )
        return Result.success()
    }
}
