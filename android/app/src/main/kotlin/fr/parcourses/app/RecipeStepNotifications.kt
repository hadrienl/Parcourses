package fr.parcourses.app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import java.time.Instant
import java.util.Date
import java.util.UUID

internal interface RecipeStepNotifying {
    fun schedule(
        account: String,
        entry: String,
        index: Int,
        timer: RecipeStepTimer,
    )

    fun cancel(id: UUID)
}

@Suppress("TooManyFunctions") // pose, arrêt, reprise et affichage d'une même alerte
internal class RecipeStepNotifications(
    context: Context,
) : RecipeStepNotifying {
    private val context = context.applicationContext
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)
    private val prefs get() = context.getSharedPreferences("menus", Context.MODE_PRIVATE)

    /** Minuteurs dont la fin a déjà été signalée ou arrêtée, hors des menus (#308). */
    private val delivered get() = context.getSharedPreferences("recipe_alarm", Context.MODE_PRIVATE)

    val exactAllowed: Boolean
        get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    /** Un minuteur terminé peut se faire entendre : notifications autorisées et canal des minuteurs actif. */
    val alertsEnabled: Boolean
        get() =
            RecipeStartReminders.permitted(context) && notifications.areNotificationsEnabled() &&
                notifications
                    .getNotificationChannel(if (exactAllowed) ALARM_CHANNEL_ID else CHANNEL_ID)
                    ?.importance != NotificationManager.IMPORTANCE_NONE

    @SuppressLint("ScheduleExactAlarm")
    override fun schedule(
        account: String,
        entry: String,
        index: Int,
        timer: RecipeStepTimer,
    ) {
        val intent =
            alarmIntent(timer.id)
                .putExtra(ACCOUNT, account)
                .putExtra(ENTRY, entry)
                .putExtra(INDEX, index)
        RecipeTimersWidget.refresh(context)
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
                // Vraie alarme (#308) : jamais décalée, même en veille, et annoncée par le système.
                val show = openIntent(timer.id, destination(account, entry, index))
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, show), pending)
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
        RecipeAlarmRinging.remove(id)
        notifications.cancel(id.toString(), NOTIFICATION_ID)
        // Restée d'une sonnerie coupée par l'arrêt de l'app : le service n'est plus là pour la retirer.
        notifications.cancel(RingingTimer.notificationId(id))
        RecipeTimersWidget.refresh(context)
    }

    /**
     * « Arrêter », ou recette ouverte depuis un minuteur (#308) : la sonnerie se tait et le widget oublie un minuteur
     * fini. L'étape reste cochée ; un minuteur qui court encore continue.
     */
    fun acknowledge(id: UUID) =
        synchronized(deliveryLock) {
            RecipeAlarmRinging.remove(id)
            notifications.cancel(RingingTimer.notificationId(id))
            val timers = storedTimers()
            if (timers.any { it.id == id && it.endsAt <= Instant.now() }) {
                val stored = timers.map { it.id.toString() }.toSet()
                val known = delivered.getStringSet(STOPPED, emptySet()).orEmpty()
                delivered.edit { putStringSet(STOPPED, known.intersect(stored) + id.toString()) }
            }
            RecipeTimersWidget.refresh(context)
        }

    /** Minuteurs à montrer dans le widget (#308), la fin la plus proche d'abord. */
    fun widgetTimers(now: Instant): List<RecipeTimerSummary> {
        val stopped = delivered.getStringSet(STOPPED, emptySet()).orEmpty()
        return storedAccounts()
            .flatMap { account ->
                store(account).storedProgress().flatMap { (entry, progress) ->
                    progress.stepTimers.map { (index, timer) ->
                        RecipeTimerSummary(
                            id = timer.id,
                            recipe = timer.title,
                            stepNumber = index + 1,
                            step = timer.step,
                            endsAt = timer.endsAt,
                            destination = destination(account, entry, index, progress.revision),
                        )
                    }
                }
            }.filter {
                it.endsAt > now ||
                    (it.id.toString() !in stopped && it.endsAt + RecipeAlarmDefaults.finishedFor > now)
            }.sortedWith(compareBy({ it.endsAt }, { it.id.toString() }))
    }

    private fun storedTimers() =
        storedAccounts().flatMap { account ->
            store(account).storedProgress().values.flatMap { it.stepTimers.values }
        }

    /** Sonnerie jouée jusqu'au bout (#308) : une notification silencieuse dit l'heure de fin. */
    fun expire(timer: RingingTimer) =
        synchronized(deliveryLock) {
            RecipeAlarmRinging.remove(timer.id)
            // Déconnexion au même instant : le plat ne doit plus apparaître.
            if (storedTimers().any { it.id == timer.id }) postEnded(timer)
        }

    /** Redémarrage : minuteurs finis téléphone éteint, sans sonner après coup (#308). */
    fun postMissed(now: Instant = Instant.now()) =
        synchronized(deliveryLock) {
            val known = delivered.getStringSet(DELIVERED, emptySet()).orEmpty()
            for (account in storedAccounts()) {
                for ((entry, progress) in store(account).storedProgress()) {
                    for ((index, timer) in progress.stepTimers) {
                        val isRecent = timer.endsAt <= now && timer.endsAt > now - RecipeAlarmDefaults.missedWithin
                        if (!isRecent || timer.id.toString() in known) continue
                        markDelivered(timer.id)
                        postEnded(timer.ringing(destination(account, entry, index, progress.revision)))
                    }
                }
            }
        }

    /** Ne garde que les minuteurs encore enregistrés. */
    private fun markDelivered(id: UUID) {
        val stored = storedTimers().map { it.id.toString() }
        val known = delivered.getStringSet(DELIVERED, emptySet()).orEmpty()
        delivered.edit { putStringSet(DELIVERED, known.intersect(stored.toSet()) + id.toString()) }
    }

    fun rearmFuture(now: Instant = Instant.now()) =
        synchronized(deliveryLock) {
            for (account in storedAccounts()) {
                for ((entry, progress) in store(account).storedProgress()) {
                    for ((index, timer) in progress.stepTimers) {
                        if (timer.endsAt > now) schedule(account, entry, index, timer)
                    }
                }
            }
        }

    fun clearMenus() =
        synchronized(deliveryLock) {
            val ids = storedTimers().map { it.id }
            check(prefs.edit().clear().commit()) { "Le cache des menus n’a pas pu être effacé." }
            delivered.edit { clear() }
            ids.forEach(::cancel)
        }

    fun deliver(intent: Intent) =
        synchronized(deliveryLock) {
            val account = intent.getStringExtra(ACCOUNT) ?: return@synchronized
            val entry = intent.getStringExtra(ENTRY) ?: return@synchronized
            val index = intent.getIntExtra(INDEX, -1)
            val id = timerId(intent) ?: return@synchronized
            val progress = store(account).storedProgress()[entry] ?: return@synchronized
            val timer = progress.stepTimers[index] ?: return@synchronized
            if (timer.id != id) return@synchronized
            val now = Instant.now()
            if (RecipeStepTimer.isDue(id, timer, now)) {
                markDelivered(id)
                RecipeTimersWidget.refresh(context)
                // Parts ou date changées depuis le lancement : un minuteur n'est gardé que si son étape est inchangée.
                // La révision des coches désigne donc toujours la même.
                val ringing = timer.ringing(destination(account, entry, index, progress.revision))
                when {
                    // Alerte retenue par le téléphone, accès accordé depuis : plus l'heure de sonner.
                    exactAllowed && timer.endsAt < now - RecipeAlarmDefaults.autoStop -> postEnded(ringing)

                    // Le service qui sonne exige l'accès aux alarmes exactes ; sans lui, la notification simple.
                    !exactAllowed || !RecipeAlarmService.ring(context, ringing) -> post(ringing)
                }
            } else {
                schedule(account, entry, index, timer)
            }
        }

    private fun alarmIntent(id: UUID) =
        Intent(context, RecipeStepAlarmReceiver::class.java)
            .setAction(FIRE)
            .setData(Uri.fromParts(SCHEME, id.toString(), null))

    private fun RecipeStepTimer.ringing(destination: RecipeDestination) =
        RingingTimer(id, title, body, endsAt, destination)

    private fun destination(
        account: String,
        entry: String,
        index: Int,
        revision: Long? = store(account).storedProgress()[entry]?.revision,
    ) = RecipeDestination(
        accountId = account,
        // Plat ou copie favorite (#235) : le minuteur ne les distingue pas, l'identifiant est cherché des deux côtés.
        entryId = entry,
        favoriteId = entry,
        revision = revision,
        source = RecipeDestination.STEP_TIMER,
        stepIndex = index,
    )

    /**
     * Ouvre la recette à son étape (#243). Adresse propre au minuteur : [MainActivity] y lit la sonnerie à couper
     * (#308).
     */
    fun openIntent(
        id: UUID,
        destination: RecipeDestination,
    ): PendingIntent = destination.openIntent(context, Uri.fromParts(SCHEME, id.toString(), null))

    /** Ce qui distingue une ligne de la liste du widget ; [openTemplate] porte le reste. */
    fun openFillIn(
        id: UUID,
        destination: RecipeDestination,
    ): Intent =
        Intent()
            .setData(Uri.fromParts(SCHEME, id.toString(), null))
            .putExtra(RecipeDestination.KEY, destination.toJson())

    /** Modifiable, comme l'exige une liste de widget ; l'activité visée, elle, est fixée. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun openTemplate(): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(OPEN_FLAGS),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** Alarme en cours : « Arrêter » et « Ouvrir la recette » coupent le son, l'écarter aussi. */
    fun ringingNotification(timer: RingingTimer): Notification {
        createAlarmChannel()
        val stop =
            PendingIntent.getBroadcast(
                context,
                0,
                alarmIntent(timer.id).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val open = openIntent(timer.id, timer.destination)
        val stopAction = NotificationCompat.Action(0, context.getString(R.string.recipe_alarm_stop), stop)
        val openAction = NotificationCompat.Action(0, context.getString(R.string.recipe_alarm_open), open)
        val settings = RecipeAlarmSettings(context)
        val fullScreen =
            if (settings.fullScreen && settings.fullScreenAllowed) {
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, RecipeAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                null
            }
        return NotificationCompat
            .Builder(context, ALARM_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recipe)
            .setContentTitle(timer.title)
            .setContentText(timer.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(timer.body))
            .setContentIntent(open)
            .setDeleteIntent(stop)
            .addAction(stopAction)
            .addAction(openAction)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(ALARM_CHANNEL_ID, timer, listOf(stopAction, openAction)))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setWhen(timer.endsAt.toEpochMilli())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { if (fullScreen != null) setFullScreenIntent(fullScreen, true) }
            .build()
    }

    /**
     * Montrée, et lue par TalkBack, à la place de l'alerte quand le téléphone est verrouillé et masque les contenus
     * sensibles : ni plat, ni étape.
     */
    private fun publicVersion(
        channel: String,
        timer: RingingTimer,
        actions: List<NotificationCompat.Action> = emptyList(),
    ): Notification =
        NotificationCompat
            .Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_recipe)
            .setContentTitle(context.getString(R.string.recipe_alarm_hidden))
            .setWhen(timer.endsAt.toEpochMilli())
            .apply { actions.forEach(::addAction) }
            .build()

    /** Montrée le temps que [RecipeAlarmService] se retire, minuteur décoché pendant son démarrage. */
    fun placeholderNotification(): Notification {
        createEndedChannel()
        return NotificationCompat
            .Builder(context, ENDED_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_recipe)
            .setContentTitle(context.getString(R.string.recipe_timer_channel))
            .build()
    }

    /** Canal silencieux : le service joue lui-même le son choisi, sur le volume des alarmes. */
    private fun createAlarmChannel() =
        notifications.createNotificationChannel(
            NotificationChannel(
                ALARM_CHANNEL_ID,
                context.getString(R.string.recipe_alarm_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )

    private fun createEndedChannel() =
        notifications.createNotificationChannel(
            NotificationChannel(
                ENDED_CHANNEL_ID,
                context.getString(R.string.recipe_ended_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )

    private fun postEnded(timer: RingingTimer) {
        if (!RecipeStartReminders.permitted(context)) return
        createEndedChannel()
        val time = DateFormat.getTimeFormat(context).format(Date.from(timer.endsAt))
        val text = context.getString(R.string.recipe_timer_ended_at, time)
        val notification =
            NotificationCompat
                .Builder(context, ENDED_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_recipe)
                .setContentTitle(timer.title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${timer.body}"))
                .setContentIntent(openIntent(timer.id, timer.destination))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(ENDED_CHANNEL_ID, timer))
                .setAutoCancel(true)
                .build()
        runCatching { notifications.notify(timer.id.toString(), NOTIFICATION_ID, notification) }
    }

    private fun store(account: String) = RecipeProgressStore(prefs, { account })

    private fun storedAccounts() =
        prefs.all.keys
            .filter { it.startsWith("progress.") }
            .map { it.removePrefix("progress.") }

    @SuppressLint("MissingPermission")
    fun post(timer: RingingTimer) {
        if (!RecipeStartReminders.permitted(context)) return
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.recipe_timer_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val open = openIntent(timer.id, timer.destination)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_recipe)
                .setContentTitle(timer.title)
                .setContentText(timer.body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(timer.body))
                .setContentIntent(open)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(CHANNEL_ID, timer))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        runCatching { notifications.notify(timer.id.toString(), NOTIFICATION_ID, notification) }
    }

    companion object {
        const val FIRE = "fr.parcourses.RECIPE_STEP_TIMER"
        const val STOP = "fr.parcourses.RECIPE_STEP_TIMER_STOP"
        internal const val CHANNEL_ID = "recipe_step_timer"
        internal const val ALARM_CHANNEL_ID = "recipe_timer_alarm"
        internal const val ENDED_CHANNEL_ID = "recipe_timer_ended"
        private const val DELIVERED = "delivered"
        private const val STOPPED = "stopped"
        private const val OPEN_FLAGS =
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        private const val ACCOUNT = "account"
        private const val ENTRY = "entry"
        private const val INDEX = "index"
        private const val SCHEME = "parcourses-recipe-step"
        private const val NOTIFICATION_ID = 0
        private const val NANOS_PER_MILLISECOND = 1_000_000

        // Le récepteur et les coches passent sur le fil principal, la purge du compte peut s’exécuter ailleurs.
        private val deliveryLock = Any()

        /** Minuteur visé par une intention des minuteurs, sinon `null`. */
        fun timerId(intent: Intent?): UUID? =
            intent
                ?.data
                ?.takeIf { it.scheme == SCHEME }
                ?.schemeSpecificPart
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    }
}

class RecipeStepAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val notifications = RecipeStepNotifications(context)
        when (intent.action) {
            RecipeStepNotifications.FIRE -> {
                notifications.deliver(intent)
            }

            // « Arrêter » : l'étape reste cochée, « Terminé ».
            RecipeStepNotifications.STOP -> {
                RecipeStepNotifications.timerId(intent)?.let(notifications::acknowledge)
            }

            Intent.ACTION_BOOT_COMPLETED -> {
                // Même instant : un minuteur sonne ou est signalé manqué, jamais les deux.
                val now = Instant.now()
                notifications.rearmFuture(now)
                notifications.postMissed(now)
                RecipeTimersWidget.refresh(context)
            }

            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> {
                notifications.rearmFuture()
            }
        }
    }
}
