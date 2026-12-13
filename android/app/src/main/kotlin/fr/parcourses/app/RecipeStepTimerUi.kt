package fr.parcourses.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Locale

private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600
private const val TIMER_REFRESH_MILLIS = 1000L

@Composable
internal fun RecipeStepTimerBar(
    timer: RecipeStepTimer,
    number: Int,
    modifier: Modifier = Modifier,
) {
    val now by timerClock(timer.endsAt)
    val seconds = timer.remainingSeconds(now)
    val fraction = timer.elapsedFraction(now).toFloat()
    val finished = stringResource(R.string.recipe_timer_finished)
    val label = stringResource(R.string.recipe_timer_a11y, number)
    val spoken = if (seconds == 0) finished else spokenTime(seconds)
    Column(
        modifier
            .fillMaxWidth()
            .testTag("recipe_timer_$number")
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            },
    ) {
        Text(
            if (seconds == 0) finished else timerText(seconds),
            style = MaterialTheme.typography.bodyMedium,
        )
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun RecipeTimerNotificationControls(timers: Collection<RecipeStepTimer>) {
    val lastDeadline = timers.maxOfOrNull { it.endsAt } ?: return
    val now by timerClock(lastDeadline)
    if (now >= lastDeadline) return
    RecipeStartPermissionPrompt(
        pending = true,
        title = R.string.recipe_timer_permission_title,
        explanation = R.string.recipe_timer_permission_text,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ExactRecipeAlarmControl()
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun ExactRecipeAlarmControl() {
    val context = LocalContext.current
    val alarms = remember(context) { RecipeStepNotifications(context) }
    var exact by remember(alarms) { mutableStateOf(alarms.exactAllowed) }
    LifecycleResumeEffect(alarms) {
        exact = alarms.exactAllowed
        onPauseOrDispose {}
    }
    if (!exact && RecipeStartReminders.permitted(context)) {
        TextButton(
            onClick = {
                val settings =
                    Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.fromParts("package", context.packageName, null),
                    )
                runCatching { context.startActivity(settings) }
            },
            modifier = Modifier.padding(horizontal = TicketDimens.spaceM),
        ) {
            Column {
                Text(stringResource(R.string.recipe_timer_exact_late), style = MaterialTheme.typography.bodySmall)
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
