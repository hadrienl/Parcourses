package fr.parcourses.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens

/** Ce que l'écran montre ; les autorisations sont relues à chaque retour des réglages du téléphone. */
internal data class RecipeAlarmSettingsState(
    val sound: RecipeAlarmSound = RecipeAlarmDefaults.sound,
    val playing: RecipeAlarmSound? = null,
    val exactAllowed: Boolean = true,
    val alertsEnabled: Boolean = true,
    val fullScreen: Boolean = false,
    val fullScreenAllowed: Boolean = true,
)

internal class RecipeAlarmSettingsActions(
    val onSound: (RecipeAlarmSound) -> Unit = {},
    val onPlay: (RecipeAlarmSound) -> Unit = {},
    val onFullScreen: (Boolean) -> Unit = {},
    val onAllowExact: () -> Unit = {},
    val onAllowAlerts: () -> Unit = {},
    val onAllowFullScreen: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/**
 * « Minuteurs de recette » (#308), en plein écran par-dessus Compte ou la recette en cours. L'écoute s'arrête en
 * quittant l'écran. iOS : `RecipeAlarmSettingsView`.
 */
@Composable
internal fun RecipeAlarmSettingsDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val settings = remember(context) { RecipeAlarmSettings(context) }
    val alerts = remember(context) { RecipeStepNotifications(context) }
    var state by remember { mutableStateOf(RecipeAlarmSettingsState()) }
    // Son pris par une autre app ou illisible : le bouton redevient « Écouter ».
    val player =
        remember(context) {
            RecipeAlarmPlayer(context, vibrates = false, onSilenced = { state = state.copy(playing = null) })
        }

    fun stop() {
        player.stop()
        state = state.copy(playing = null)
    }
    // Un minuteur se met à sonner : l'écoute se tait, sans reprendre après lui.
    val ringing by RecipeAlarmRinging.timers.collectAsState()
    LaunchedEffect(ringing.isEmpty()) { if (ringing.isNotEmpty()) stop() }
    LifecycleResumeEffect(settings) {
        state =
            RecipeAlarmSettingsState(
                sound = settings.sound,
                exactAllowed = alerts.exactAllowed,
                alertsEnabled = alerts.alertsEnabled,
                fullScreen = settings.fullScreen,
                fullScreenAllowed = settings.fullScreenAllowed,
            )
        onPauseOrDispose { stop() }
    }
    val actions =
        RecipeAlarmSettingsActions(
            onSound = {
                settings.sound = it
                state = state.copy(sound = it)
            },
            onPlay = { sound ->
                val wasPlaying = state.playing
                stop()
                // Une alarme sonne déjà : l'écoute attendra.
                if (wasPlaying != sound && RecipeAlarmRinging.timers.value.isEmpty()) {
                    state = state.copy(playing = sound)
                    player.start(sound)
                }
            },
            onFullScreen = {
                settings.fullScreen = it
                state = state.copy(fullScreen = it)
                if (it && !settings.fullScreenAllowed) context.openFullScreenSettings()
            },
            onAllowExact = context::openExactAlarmSettings,
            onAllowAlerts = context::openAlertSettings,
            onAllowFullScreen = context::openFullScreenSettings,
            onBack = onClose,
        )
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        RecipeAlarmSettingsScreen(state, actions)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeAlarmSettingsScreen(
    state: RecipeAlarmSettingsState,
    actions: RecipeAlarmSettingsActions,
) = KitchenTheme {
    val scroll = rememberScrollState()
    FloatingBarsScaffold(
        color = Kitchen.colors.canvas,
        scroll = scroll,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                title = { Text(stringResource(R.string.recipe_alarm_settings), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = actions.onBack, modifier = Modifier.testTag(TAG_ALARM_SETTINGS_BACK)) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.account_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(padding)
                .padding(vertical = TicketDimens.spaceS),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceM),
        ) {
            // Cet écran cache le bandeau de la racine : « Arrêter » reste à portée.
            RingingTimersBanner()
            if (!state.exactAllowed) {
                val text =
                    if (state.alertsEnabled) {
                        R.string.recipe_alarm_exact_text
                    } else {
                        R.string.recipe_alarm_exact_silent_text
                    }
                Notice(R.string.recipe_alarm_exact_title, text, actions.onAllowExact)
            }
            if (!state.alertsEnabled) {
                val text =
                    if (state.exactAllowed) {
                        R.string.recipe_alarm_alerts_text
                    } else {
                        R.string.recipe_alarm_alerts_silent_text
                    }
                Notice(R.string.recipe_alarm_alerts_title, text, actions.onAllowAlerts)
            }
            InfoSection(stringResource(R.string.recipe_alarm_sound)) {
                Column(Modifier.selectableGroup()) {
                    RecipeAlarmSound.entries.forEach { SoundRow(it, state, actions) }
                }
            }
            InfoCard { FullScreenRow(state, actions) }
        }
    }
}

@Composable
private fun SoundRow(
    sound: RecipeAlarmSound,
    state: RecipeAlarmSettingsState,
    actions: RecipeAlarmSettingsActions,
) = Row(verticalAlignment = Alignment.CenterVertically) {
    val title = stringResource(sound.title)
    val playing = state.playing == sound
    val play = stringResource(if (playing) R.string.recipe_sound_stop else R.string.recipe_sound_play)
    Row(
        Modifier
            .weight(1f)
            .selectable(state.sound == sound, role = Role.RadioButton) { actions.onSound(sound) }
            .heightIn(min = TicketDimens.rowMin)
            .padding(start = TicketDimens.spaceM)
            .testTag("recipe_sound_${sound.name}"),
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = state.sound == sound, onClick = null)
        Text(title, style = MaterialTheme.typography.bodyLarge, color = Kitchen.colors.ink)
    }
    TextButton(
        onClick = { actions.onPlay(sound) },
        modifier =
            Modifier
                .heightIn(min = TicketDimens.touchMin)
                .testTag("recipe_sound_play_${sound.name}")
                .semantics { contentDescription = "$play $title" },
    ) { Text(play) }
}

@Composable
private fun FullScreenRow(
    state: RecipeAlarmSettingsState,
    actions: RecipeAlarmSettingsActions,
) = Column {
    Row(
        Modifier
            .toggleable(state.fullScreen, role = Role.Switch, onValueChange = actions.onFullScreen)
            .fillMaxWidth()
            .heightIn(min = TicketDimens.rowMin)
            .padding(horizontal = TicketDimens.spaceM)
            .testTag(TAG_ALARM_FULL_SCREEN),
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.recipe_alarm_full_screen),
                style = MaterialTheme.typography.bodyLarge,
                color = Kitchen.colors.ink,
            )
            Text(
                stringResource(R.string.recipe_alarm_full_screen_text),
                style = MaterialTheme.typography.bodySmall,
                color = Kitchen.colors.inkMuted,
            )
        }
        Switch(checked = state.fullScreen, onCheckedChange = null)
    }
    if (state.fullScreen && !state.fullScreenAllowed) {
        TextButton(
            onClick = actions.onAllowFullScreen,
            modifier = Modifier.padding(horizontal = TicketDimens.spaceXs),
            shape = MaterialTheme.shapes.small,
        ) { Text(stringResource(R.string.recipe_alarm_full_screen_allow)) }
    }
}

@Composable
private fun Notice(
    title: Int,
    text: Int,
    onAllow: () -> Unit,
) = InfoCard {
    Column(
        Modifier.padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = Kitchen.colors.ink)
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = Kitchen.colors.ink)
        TextButton(onClick = onAllow, shape = MaterialTheme.shapes.small) {
            Text(stringResource(R.string.recipe_alarm_open_settings))
        }
    }
}

private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent) }
}

internal fun Context.openAlertSettings() =
    open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

internal fun Context.openExactAlarmSettings() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", packageName, null)))
}

internal fun Context.openFullScreenSettings() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
    open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.fromParts("package", packageName, null)))
}

internal const val TAG_ALARM_SETTINGS = "recipeAlarmSettings"
internal const val TAG_ALARM_SETTINGS_BACK = "recipeAlarmSettingsBack"
internal const val TAG_ALARM_FULL_SCREEN = "recipeAlarmFullScreen"
