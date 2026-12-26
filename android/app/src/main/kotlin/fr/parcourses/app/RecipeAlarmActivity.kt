package fr.parcourses.app

import android.app.KeyguardManager
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

/**
 * Alarme en plein écran, téléphone verrouillé (#308) : option de [RecipeAlarmSettings]. Elle ne montre que les
 * minuteurs qui sonnent et se ferme avec le dernier ; ouvrir la recette demande de déverrouiller.
 */
class RecipeAlarmActivity : ComponentActivity() {
    /** Contenus sensibles masqués par le réglage du téléphone, tant qu'il est verrouillé. */
    private var hidesDetails by mutableStateOf(true)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION") // seule façon avant Android 8.1
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        readPrivacy()
        // Verrouiller ou déverrouiller sous cet écran ne le relance pas forcément (`onResume`), et l'annonce du système
        // précède le nouvel état du verrou : l'état est relu tant que l'alarme est visible, dans les deux sens.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    readPrivacy()
                    delay(LOCK_CHECK_MS)
                }
            }
        }
        // Pas d'image gardée par le système : elle pourrait montrer le plat un instant au réveil.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        val alerts = RecipeStepNotifications(this)
        val monthlyColors = MonthlyColors(this)
        setContent {
            val ringing by RecipeAlarmRinging.timers.collectAsState()
            LaunchedEffect(ringing.isEmpty()) { if (ringing.isEmpty()) finish() }
            MonthlyTheme(monthlyColors) {
                RecipeAlarmScreen(ringing, hidesDetails, onStop = { alerts.acknowledge(it.id) }) { timer ->
                    openRecipe(alerts.openIntent(timer.id, timer.destination))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readPrivacy()
    }

    /** Écran éteint : le détail est retiré avant que l'alarme ne revienne sur le verrouillage. */
    override fun onStop() {
        hidesDetails = RecipeAlarmPrivacy.hidesSensitiveContent(this)
        super.onStop()
    }

    private fun readPrivacy() {
        hidesDetails = RecipeAlarmPrivacy.hidesDetails(this)
    }

    private fun openRecipe(recipe: PendingIntent) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) {
            recipe.send()
            return
        }
        // Déverrouillage annulé : l'alarme reste affichée et continue de sonner.
        keyguard.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() = recipe.send()
            },
        )
    }

    private companion object {
        const val LOCK_CHECK_MS = 500L
    }
}

@Composable
internal fun RecipeAlarmScreen(
    ringing: List<RingingTimer>,
    hidesDetails: Boolean,
    onStop: (RingingTimer) -> Unit,
    onOpen: (RingingTimer) -> Unit,
) = KitchenTheme {
    val colors = Kitchen.colors
    val format = DateFormat.getTimeFormat(LocalContext.current)
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceL, Alignment.CenterVertically),
    ) {
        if (!hidesDetails) {
            Text(
                pluralStringResource(R.plurals.recipe_alarm_ringing_title, ringing.size, ringing.size),
                style = MaterialTheme.typography.titleMedium,
                color = colors.inkMuted,
                modifier = Modifier.semantics { heading() },
            )
        }
        ringing.forEach { timer ->
            // Lu par TalkBack : le nom du plat ne doit pas s'entendre non plus.
            val stop =
                if (hidesDetails) {
                    stringResource(R.string.recipe_alarm_stop_hidden_a11y)
                } else {
                    stringResource(R.string.recipe_alarm_stop_a11y, timer.title)
                }
            Column(verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS)) {
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(
                        if (hidesDetails) stringResource(R.string.recipe_alarm_hidden) else timer.title,
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.ink,
                    )
                    if (!hidesDetails) {
                        Text(timer.body, style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                        Text(
                            stringResource(R.string.recipe_timer_ended_at, format.format(Date.from(timer.endsAt))),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.inkMuted,
                        )
                    }
                }
                Button(
                    onClick = { onStop(timer) },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = ACTION_HEIGHT)
                            .testTag(TAG_ALARM_STOP)
                            .semantics { contentDescription = stop },
                ) { Text(stringResource(R.string.recipe_alarm_stop), style = MaterialTheme.typography.titleMedium) }
                OutlinedButton(
                    onClick = { onOpen(timer) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = ACTION_HEIGHT),
                ) { Text(stringResource(R.string.recipe_alarm_open), style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
}

private val ACTION_HEIGHT = 60.dp
internal const val TAG_ALARM_STOP = "recipeAlarmStop"
