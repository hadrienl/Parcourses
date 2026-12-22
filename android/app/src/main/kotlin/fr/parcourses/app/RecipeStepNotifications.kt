package fr.parcourses.app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import java.time.Instant
import java.util.UUID

internal interface RecipeStepNotifying {
    fun schedule(
        account: String,
        entry: String,
        index: Int,
        revision: Long,
        timer: RecipeStepTimer,
    )

    fun cancel(id: UUID)
}

internal class RecipeStepNotifications(
    context: Context,
) : RecipeStepNotifying {
    private val context = context.applicationContext
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val prefs get() = context.getSharedPreferences("menus", Context.MODE_PRIVATE)

    val exactAllowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    /** Un minuteur terminé peut se faire entendre : notifications autorisées et canal des minuteurs actif. */
    val alertsEnabled: Boolean
        get() =
            RecipeStartReminders.permitted(context) && notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE

    @SuppressLint("ScheduleExactAlarm")
    override fun schedule(
        account: String,
        entry: String,
        index: Int,
        revision: Long,
        timer: RecipeStepTimer,
    ) {
        val intent =
            alarmIntent(timer.id)
                .putExtra(ACCOUNT, account)
                .putExtra(ENTRY, entry)
                .putExtra(INDEX, index)
                .putExtra(REVISION, revision)
        val pending =
            PendingIntent.getBroadcast(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        // Arrondir à la milliseconde supérieure pour éviter un réveil anticipé.
        val instant = timer.endsAt
        val trigger = instant.toEpochMilli() + if (instant.nano % NANOS_PER_MILLISECOND == 0) 0 else 1
        if (exactAllowed) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
                return
            } catch (_: SecurityException) {
                // L’accès exact peut être retiré entre le contrôle et l’appel.
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
    }

    override fun cancel(id: UUID) {
        val pending =
            PendingIntent.getBroadcast(
                context,
                0,
                alarmIntent(id),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
            )
        if (pending != null) {
            alarms.cancel(pending)
            pending.cancel()
        }
        notifications.cancel(id.toString(), NOTIFICATION_ID)
    }

    fun rearmFuture() =
        synchronized(deliveryLock) {
            val now = Instant.now()
            for (account in storedAccounts()) {
                for ((entry, progress) in store(account).storedProgress()) {
                    for ((index, timer) in progress.stepTimers) {
                        if (timer.endsAt > now) schedule(account, entry, index, progress.revision, timer)
                    }
                }
            }
        }

    fun clearMenus() =
        synchronized(deliveryLock) {
            val ids =
                storedAccounts().flatMap { account ->
                    store(account).storedProgress().values.flatMap { it.stepTimers.values.map(RecipeStepTimer::id) }
                }
            check(prefs.edit().clear().commit()) { "Le cache des menus n’a pas pu être effacé." }
            ids.forEach(::cancel)
        }

    fun deliver(intent: Intent) =
        synchronized(deliveryLock) {
            val account = intent.getStringExtra(ACCOUNT) ?: return@synchronized
            val entry = intent.getStringExtra(ENTRY) ?: return@synchronized
            val index = intent.getIntExtra(INDEX, -1)
            val id =
                intent.data?.schemeSpecificPart?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    ?: return@synchronized
            val progress = store(account).storedProgress()[entry] ?: return@synchronized
            val timer = progress.stepTimers[index] ?: return@synchronized
            // Révision des coches au réveil ; absente d'une alarme posée par une version antérieure.
            val revision = intent.getLongExtra(REVISION, progress.revision)
            if (timer.id != id) return@synchronized
            if (RecipeStepTimer.isDue(id, timer, Instant.now())) {
                post(
                    timer,
                    RecipeDestination(
                        accountId = account,
                        entryId = entry,
                        revision = revision,
                        source = RecipeDestination.STEP_TIMER,
                        stepIndex = index,
                    ),
                )
            } else {
                schedule(account, entry, index, revision, timer)
            }
        }

    private fun alarmIntent(id: UUID) =
        Intent(context, RecipeStepAlarmReceiver::class.java)
            .setAction(FIRE)
            .setData(Uri.fromParts(SCHEME, id.toString(), null))

    private fun store(account: String) = RecipeProgressStore(prefs, { account })

    private fun storedAccounts() =
        prefs.all.keys
            .filter { it.startsWith("progress.") }
            .map { it.removePrefix("progress.") }

    @SuppressLint("MissingPermission")
    private fun post(
        timer: RecipeStepTimer,
        destination: RecipeDestination,
    ) {
        if (!RecipeStartReminders.permitted(context)) return
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.recipe_timer_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        // Ouvre la recette à son étape (#243). Adresse propre au minuteur : sans elle, deux notifications partageraient
        // la même intention. Mêmes drapeaux que les liens relayés (`AppLinkIntents.relayed`) : l'activité ouverte
        // reçoit la destination par `onNewIntent`, sans seconde instance.
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .setData(Uri.fromParts(SCHEME, timer.id.toString(), null))
                    .putExtra(RecipeDestination.KEY, destination.toJson())
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_recipe)
                .setContentTitle(timer.title)
                .setContentText(timer.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(timer.body))
                .setContentIntent(open)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        runCatching { notifications.notify(timer.id.toString(), NOTIFICATION_ID, notification) }
    }

    companion object {
        const val FIRE = "fr.parcourses.RECIPE_STEP_TIMER"
        internal const val CHANNEL_ID = "recipe_step_timer"
        private const val ACCOUNT = "account"
        private const val ENTRY = "entry"
        private const val INDEX = "index"
        private const val REVISION = "revision"
        private const val SCHEME = "parcourses-recipe-step"
        private const val NOTIFICATION_ID = 0
        private const val NANOS_PER_MILLISECOND = 1_000_000

        // Le récepteur et les coches passent sur le fil principal, la purge du compte peut s’exécuter ailleurs.
        private val deliveryLock = Any()
    }
}

class RecipeStepAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val notifications = RecipeStepNotifications(context)
        when (intent.action) {
            RecipeStepNotifications.FIRE -> notifications.deliver(intent)

            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> notifications.rearmFuture()
        }
    }
}
