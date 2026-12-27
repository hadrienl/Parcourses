package fr.parcourses.app

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Locale

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600
private const val TIMER_REFRESH_MILLIS = 1000L

/** Question posée pour les minuteurs, séparée de celle du rappel de la veille (#225). */
internal const val TIMER_ASKED = "timerPermissionAsked"

@Composable
internal fun RecipeStepTimerBar(
    timer: RecipeStepTimer,
    number: Int,
    modifier: Modifier = Modifier,
    alertsOff: Boolean = false,
) {
    val now by timerClock(timer.endsAt)
    // Ici et non dans le bouton : l'écran reste ouvert quand le minuteur se termine.
    var showsSound by rememberSaveable { mutableStateOf(false) }
    val seconds = timer.remainingSeconds(now)
    val fraction = timer.elapsedFraction(now).toFloat()
    val finished = stringResource(R.string.recipe_timer_finished)
    val label = stringResource(R.string.recipe_timer_a11y, number)
    // Temps restant dans la description, lue à la demande. Dans l'état ou la progression, TalkBack relirait la barre à
    // chaque seconde tant qu'elle a le focus ; seul le passage à « Terminé » change l'état.
    val spoken = if (seconds == 0) label else "$label, ${spokenTime(seconds)}"
    Column(modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .testTag("recipe_timer_$number")
                .clearAndSetSemantics {
                    contentDescription = spoken
                    if (seconds == 0) stateDescription = finished
                },
        ) {
            Text(
                if (seconds == 0) finished else timerText(seconds),
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        if (alertsOff && seconds > 0) StepAlertsOffButton(number)
        if (seconds > 0) StepSoundButton(number) { showsSound = true }
    }
    if (showsSound) RecipeAlarmSettingsDialog { showsSound = false }
}

/** Réglage de la sonnerie, depuis un minuteur en cours (#308). */
@Composable
private fun StepSoundButton(
    number: Int,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.testTag("recipe_timer_sound_$number"),
        shape = MaterialTheme.shapes.small,
    ) { Text(stringResource(R.string.recipe_alarm_change_sound)) }
}

/** « Notifications désactivées · Réglages » sous un minuteur actif : sa fin ne s'affichera pas. */
@Composable
private fun StepAlertsOffButton(number: Int) {
    val context = LocalContext.current
    TextButton(
        onClick = context::openAlertSettings,
        modifier = Modifier.testTag("recipe_timer_alerts_off_$number"),
        shape = MaterialTheme.shapes.small,
    ) { Text(stringResource(R.string.recipe_timer_alerts_off)) }
}

/** Relu à chaque retour dans l'app : après la demande du système ou un passage par les réglages. */
@Composable
internal fun stepAlertsEnabled(): Boolean {
    val context = LocalContext.current
    val alerts = remember(context) { RecipeStepNotifications(context) }
    var enabled by remember(alerts) { mutableStateOf(alerts.alertsEnabled) }
    LifecycleResumeEffect(alerts) {
        enabled = alerts.alertsEnabled
        onPauseOrDispose {}
    }
    return enabled
}

/**
 * Minuteurs arrêtés par une modification du calendrier (#229) : bandeau en tête de l'écran ouvert (onglets ou recette)
 * jusqu'à « OK », comme `StoppedTimersBanner` d'iOS (#226, écart 13) ; il pousse le contenu au lieu de le bloquer.
 */
@Composable
internal fun StoppedTimersBanner(
    state: MenusState,
    modifier: Modifier = Modifier,
) {
    val stopped = state.stoppedTimers
    if (stopped.isEmpty()) return
    val colors = Kitchen.colors
    val lines =
        stopped.map {
            stringResource(
                when {
                    !it.removed -> R.string.recipe_timer_stopped_changed
                    it.favorite -> R.string.recipe_timer_stopped_unfavorited
                    else -> R.string.recipe_timer_stopped_removed
                },
                it.recipe,
                it.stepNumber,
            )
        }
    Row(
        modifier
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(BANNER_RADIUS))
            .background(colors.card)
            .border(1.dp, colors.divider, RoundedCornerShape(BANNER_RADIUS))
            .padding(start = TicketDimens.spaceM, top = TicketDimens.spaceS, bottom = TicketDimens.spaceS)
            .testTag(TAG_TIMERS_STOPPED),
        verticalAlignment = Alignment.Top,
    ) {
        // Titre et lignes lus d'un trait, et annoncés à l'arrivée du bandeau (région polie).
        Column(
            Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                pluralStringResource(R.plurals.recipe_timer_stopped_title, stopped.size),
                style = MaterialTheme.typography.titleMedium,
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.ink) }
        }
        TextButton(
            onClick = { state.stoppedTimers = emptyList() },
            modifier = Modifier.heightIn(min = TicketDimens.touchMin).testTag(TAG_TIMERS_STOPPED_OK),
        ) {
            Text(stringResource(R.string.recipe_timer_stopped_ok), fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Minuteurs qui sonnent (#308), en tête de l'écran ouvert : « Arrêter » reste à portée même quand les notifications
 * sont refusées, donc l'alarme invisible. Même nom qu'iOS.
 */
@Composable
internal fun RingingTimersBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val alerts = remember(context) { RecipeStepNotifications(context) }
    val ringing by RecipeAlarmRinging.timers.collectAsState()
    if (ringing.isEmpty()) return
    val colors = Kitchen.colors
    Column(
        modifier
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
            .fillMaxWidth()
            .clip(RoundedCornerShape(BANNER_RADIUS))
            .background(colors.card)
            .border(1.dp, colors.divider, RoundedCornerShape(BANNER_RADIUS))
            .padding(start = TicketDimens.spaceM, top = TicketDimens.spaceS, bottom = TicketDimens.spaceS),
    ) {
        ringing.forEach { timer ->
            val stop = stringResource(R.string.recipe_alarm_stop_a11y, timer.title)
            Row(verticalAlignment = Alignment.Top) {
                // Annoncé à son arrivée : notifications refusées, rien d'autre ne le dit à TalkBack.
                Column(
                    Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(timer.title, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                    Text(
                        timer.body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = { alerts.acknowledge(timer.id) },
                    modifier =
                        Modifier
                            .heightIn(min = TicketDimens.touchMin)
                            .testTag(TAG_TIMER_RINGING_STOP)
                            .semantics { contentDescription = stop },
                ) { Text(stringResource(R.string.recipe_alarm_stop), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

private val BANNER_RADIUS = 14.dp
internal const val TAG_TIMER_RINGING_STOP = "recipeTimerRingingStop"
internal const val TAG_TIMERS_STOPPED = "recipeTimerStopped"
internal const val TAG_TIMERS_STOPPED_OK = "recipeTimerStoppedOk"

@Composable
internal fun RecipeTimerNotificationControls(
    timers: Collection<RecipeStepTimer>,
    onAlarmAllowed: () -> Unit = {},
) {
    val lastDeadline = timers.maxOfOrNull { it.endsAt } ?: return
    val now by timerClock(lastDeadline)
    if (now >= lastDeadline) return
    val context = LocalContext.current
    // Fenêtre de l'alarme encore à venir, aussitôt après celle-ci.
    val alarmFollows =
        remember(context) {
            !RecipeStepNotifications(context).exactAllowed &&
                !context.startPreferences().getBoolean(ALARM_ASKED, false)
        }
    RecipeStartPermissionPrompt(
        pending = true,
        title = R.string.recipe_timer_permission_title,
        // L'alarme manque aussi : accepter les notifications ne doit pas laisser croire que le téléphone sonnera.
        explanation =
            if (alarmFollows) R.string.recipe_timer_permission_both else R.string.recipe_timer_permission_text,
        askedKey = TIMER_ASKED,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ExactRecipeAlarmControl(onAlarmAllowed)
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun ExactRecipeAlarmControl(onAllowed: () -> Unit) {
    val context = LocalContext.current
    val alarms = remember(context) { RecipeStepNotifications(context) }
    val currentOnAllowed by rememberUpdatedState(onAllowed)
    // Gardé si l'activité est recréée pendant le passage par les réglages.
    var exact by rememberSaveable { mutableStateOf(alarms.exactAllowed) }
    // Relu aussi : les notifications viennent peut-être d'être accordées, ou coupées dans les réglages.
    var alertsEnabled by remember(alarms) { mutableStateOf(alarms.alertsEnabled) }
    LifecycleResumeEffect(alarms) {
        val before = exact
        exact = alarms.exactAllowed
        if (exact && !before) currentOnAllowed()
        alertsEnabled = alarms.alertsEnabled
        onPauseOrDispose {}
    }
    if (!exact) {
        RecipeAlarmPermissionPrompt()
        val late =
            if (alertsEnabled) {
                R.string.recipe_timer_exact_late
            } else {
                R.string.recipe_timer_exact_silent
            }
        TextButton(
            onClick = context::openExactAlarmSettings,
            modifier = Modifier.padding(horizontal = TicketDimens.spaceM),
            // Pas la pilule par défaut : sur plusieurs lignes (texte agrandi), son arrondi rognerait des lettres.
            shape = MaterialTheme.shapes.small,
        ) {
            Column {
                Text(stringResource(late), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.recipe_timer_exact_settings))
            }
        }
    }
}

@Composable
private fun timerClock(until: Instant): State<Instant> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(Instant.now(), until, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                value = Instant.now()
                if (value >= until) break
                delay(TIMER_REFRESH_MILLIS)
            } while (true)
        }
    }
}

private fun timerText(seconds: Int): String {
    val hours = seconds / SECONDS_PER_HOUR
    val minutes = (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val rest = seconds % SECONDS_PER_MINUTE
    return if (hours > 0) {
        String.format(Locale.FRANCE, "%d:%02d:%02d", hours, minutes, rest)
    } else {
        String.format(Locale.FRANCE, "%d:%02d", minutes, rest)
    }
}

@Composable
private fun spokenTime(seconds: Int): String {
    val hours = seconds / SECONDS_PER_HOUR
    val minutes = (seconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val rest = seconds % SECONDS_PER_MINUTE
    return listOfNotNull(
        if (hours > 0) pluralStringResource(R.plurals.recipe_timer_hours, hours, hours) else null,
        if (minutes > 0) pluralStringResource(R.plurals.recipe_timer_minutes, minutes, minutes) else null,
        if (rest > 0) pluralStringResource(R.plurals.recipe_timer_seconds, rest, rest) else null,
    ).joinToString(" ")
}
