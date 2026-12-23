package fr.parcourses.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Minuteur montré par le widget (#308) ; mêmes noms que sur iOS. */
internal data class RecipeTimerSummary(
    val id: UUID,
    val recipe: String,
    /** À partir de 1. */
    val stepNumber: Int,
    val step: String,
    val endsAt: Instant,
    val destination: RecipeDestination,
) {
    fun isFinished(at: Instant) = endsAt <= at
}

/**
 * Minuteurs de recette sur l'écran d'accueil (#308) : un à la fois, qui défilent seuls, ou la liste en grande taille.
 * Il ne lit que les coches de l'appareil. iOS : `RecipeTimersWidget`, avec « Suivant » à la place du défilement.
 */
class RecipeTimersWidget : AppWidgetProvider() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        when (intent.action) {
            NEXT -> {
                val next = RemoteViews(context.packageName, R.layout.widget_timers)
                next.showNext(R.id.widget_flipper)
                AppWidgetManager.getInstance(context).partiallyUpdateAppWidget(id, next)
            }

            REFRESH -> {
                refreshThenFinish(context)
            }

            else -> {
                super.onReceive(context, intent)
            }
        }
    }

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) = refreshThenFinish(context)

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) = refreshThenFinish(context)

    private fun refreshThenFinish(context: Context) {
        // `null` quand un test appelle le récepteur directement.
        val pending: PendingResult? = goAsync()
        refresh(context) { pending?.finish() }
    }

    internal companion object {
        const val NEXT = "fr.parcourses.RECIPE_TIMERS_NEXT"
        const val REFRESH = "fr.parcourses.RECIPE_TIMERS_REFRESH"
        private const val LIST_LIMIT = 4

        // Deux rangées d'icônes font environ 220 dp : la taille par défaut garde le défilement, trois passent en liste.
        private const val LARGE_HEIGHT_DP = 280
        private const val SHORT_HEIGHT_DP = 150
        private const val MEDIUM_WIDTH_DP = 220

        /** Immédiat dans les tests. */
        var worker: Executor = Executors.newSingleThreadExecutor { Thread(it, "recipe-timers-widget") }
        private val queued = AtomicBoolean()

        /** Hors du fil principal ; plusieurs demandes rapprochées n'en font qu'une. */
        fun refresh(
            context: Context,
            onDone: () -> Unit = {},
        ) {
            val app = context.applicationContext
            val isFirst = queued.compareAndSet(false, true)
            worker.execute {
                if (isFirst) {
                    queued.set(false)
                    runCatching { update(app) }.onFailure { Log.w("RecipeAlarm", "Widget non mis à jour", it) }
                }
                onDone()
            }
        }

        internal fun update(
            context: Context,
            now: Instant = Instant.now(),
        ) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RecipeTimersWidget::class.java))
            if (ids.isEmpty()) return
            val timers = RecipeStepNotifications(context).widgetTimers(now)
            for (id in ids) {
                val options = manager.getAppWidgetOptions(id)
                val height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
                val width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
                val views =
                    when {
                        timers.isEmpty() -> empty(context)
                        height >= LARGE_HEIGHT_DP -> list(context, timers, now)
                        else -> flipper(context, timers, now, id, StepText.of(width, height, timers.size))
                    }
                manager.updateAppWidget(id, views)
            }
            scheduleNext(context, timers, now)
        }

        /** Ligne de l'étape, selon la place : complète, son seul numéro, ou laissée à « Suivant ». */
        private enum class StepText {
            Full,
            Number,
            Hidden,
            ;

            companion object {
                fun of(
                    width: Int,
                    height: Int,
                    timers: Int,
                ) = when {
                    timers > 1 && height < SHORT_HEIGHT_DP -> Hidden
                    width < MEDIUM_WIDTH_DP -> Number
                    else -> Full
                }
            }
        }

        /**
         * Prochain changement sans l'app : une fin, ou le retrait d'un minuteur fini. Sans réveiller le téléphone, donc
         * parfois avec quelques minutes de retard ; la fin, elle, est aussi signalée par l'alarme exacte.
         */
        private fun scheduleNext(
            context: Context,
            timers: List<RecipeTimerSummary>,
            now: Instant,
        ) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            val refresh =
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(context, RecipeTimersWidget::class.java).setAction(REFRESH),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            val next =
                timers
                    .flatMap { listOf(it.endsAt, it.endsAt + RecipeAlarmDefaults.finishedFor) }
                    .filter { it > now }
                    .minOrNull()
            if (next == null) alarms.cancel(refresh) else alarms.set(AlarmManager.RTC, next.toEpochMilli() + 1, refresh)
        }

        private fun empty(context: Context) =
            RemoteViews(context.packageName, R.layout.widget_timers_empty).apply {
                setOnClickPendingIntent(android.R.id.background, openApp(context))
            }

        private fun flipper(
            context: Context,
            timers: List<RecipeTimerSummary>,
            now: Instant,
            widgetId: Int,
            stepText: StepText,
        ) = RemoteViews(
            context.packageName,
            // Un seul minuteur : rien à faire défiler.
            if (timers.size > 1) R.layout.widget_timers else R.layout.widget_timers_single,
        ).apply {
            removeAllViews(R.id.widget_flipper)
            timers.forEachIndexed { index, timer ->
                val page = RemoteViews(context.packageName, R.layout.widget_timer_page)
                page.fill(context, timer, now, stepText)
                val open = RecipeStepNotifications(context).openIntent(timer.id, timer.destination)
                page.setOnClickPendingIntent(R.id.widget_timer, open)
                page.setViewVisibility(R.id.widget_position, if (timers.size > 1) View.VISIBLE else View.GONE)
                page.setTextViewText(
                    R.id.widget_position,
                    context.getString(R.string.widget_timers_position, index + 1, timers.size),
                )
                addView(R.id.widget_flipper, page)
            }
            if (timers.size > 1) setOnClickPendingIntent(R.id.widget_next, next(context, widgetId))
        }

        private fun list(
            context: Context,
            timers: List<RecipeTimerSummary>,
            now: Instant,
        ): RemoteViews {
            val alerts = RecipeStepNotifications(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val items =
                    RemoteViews.RemoteCollectionItems
                        .Builder()
                        .setHasStableIds(true)
                        .setViewTypeCount(1)
                for (timer in timers) {
                    val row = RemoteViews(context.packageName, R.layout.widget_timer_row)
                    row.fill(context, timer, now, StepText.Full)
                    row.setOnClickFillInIntent(R.id.widget_timer, alerts.openFillIn(timer.id, timer.destination))
                    items.addItem(timer.id.mostSignificantBits, row)
                }
                return RemoteViews(context.packageName, R.layout.widget_timers_list).apply {
                    setRemoteAdapter(R.id.widget_list, items.build())
                    setPendingIntentTemplate(R.id.widget_list, alerts.openTemplate())
                }
            }
            // Avant Android 12, une liste défilante demanderait un service : les premiers, puis le nombre des autres.
            return RemoteViews(context.packageName, R.layout.widget_timers_column).apply {
                removeAllViews(R.id.widget_column)
                for (timer in timers.take(LIST_LIMIT)) {
                    val row = RemoteViews(context.packageName, R.layout.widget_timer_row)
                    row.fill(context, timer, now, StepText.Full)
                    row.setOnClickPendingIntent(R.id.widget_timer, alerts.openIntent(timer.id, timer.destination))
                    addView(R.id.widget_column, row)
                }
                val more = timers.size - LIST_LIMIT
                setViewVisibility(R.id.widget_more, if (more > 0) View.VISIBLE else View.GONE)
                if (more > 0) {
                    setTextViewText(
                        R.id.widget_more,
                        context.resources.getQuantityString(R.plurals.widget_timers_more, more, more),
                    )
                }
            }
        }

        /** Le décompte avance seul, sans réveiller l'app. */
        private fun RemoteViews.fill(
            context: Context,
            timer: RecipeTimerSummary,
            now: Instant,
            stepText: StepText,
        ) {
            val finished = timer.isFinished(now)
            setViewVisibility(R.id.widget_countdown, if (finished) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_finished, if (finished) View.VISIBLE else View.GONE)
            val left = Duration.between(now, timer.endsAt).toMillis().coerceAtLeast(0)
            setChronometer(R.id.widget_countdown, SystemClock.elapsedRealtime() + left, null, !finished)
            setTextViewText(R.id.widget_recipe, timer.recipe)
            setViewVisibility(R.id.widget_step, if (stepText == StepText.Hidden) View.GONE else View.VISIBLE)
            setTextViewText(
                R.id.widget_step,
                if (stepText == StepText.Full && timer.step.isNotBlank()) {
                    context.getString(R.string.widget_timer_step_text, timer.stepNumber, timer.step)
                } else {
                    context.getString(R.string.widget_timer_step, timer.stepNumber)
                },
            )
        }

        private fun next(
            context: Context,
            widgetId: Int,
        ) = PendingIntent.getBroadcast(
            context,
            widgetId,
            Intent(context, RecipeTimersWidget::class.java)
                .setAction(NEXT)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Widget vide : l'app, sur l'onglet Menus. */
        private fun openApp(context: Context) =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .setAction(OPEN_MENUS)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    ),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        const val OPEN_MENUS = "fr.parcourses.OPEN_MENUS"
    }
}
