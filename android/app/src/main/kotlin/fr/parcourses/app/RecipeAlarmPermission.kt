package fr.parcourses.app

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens

/** Fenêtre « Autoriser l'alarme ? » déjà vue : une fois par installation (#308). */
internal const val ALARM_ASKED = "alarmPermissionAsked"
internal const val TAG_ALARM_PERMISSION = "recipeAlarmPermission"

/** Question d'autorisation affichée, ou dont la réponse est attendue du système : une seule à la fois. */
private var askingPrompt by mutableStateOf<Any?>(null)

/** La fenêtre de l'alarme doit suivre aussitôt la question des minuteurs sur les notifications. */
private var alarmPromptWaits by mutableStateOf(false)

/**
 * `true` quand c'est à cette question d'occuper l'écran. Elle garde son tour tant que [wanted] vaut `true`, fenêtre du
 * système comprise, et le rend en quittant l'écran. [yields] : elle laisse passer la fenêtre de l'alarme.
 */
@Composable
internal fun hasPromptTurn(
    wanted: Boolean,
    yields: Boolean = false,
): Boolean {
    val prompt = remember { Any() }
    val holder = askingPrompt
    val blocked = yields && alarmPromptWaits
    DisposableEffect(wanted, holder == null, blocked) {
        if (wanted && !blocked && askingPrompt == null) askingPrompt = prompt
        onDispose {}
    }
    DisposableEffect(wanted) {
        onDispose { if (askingPrompt === prompt) askingPrompt = null }
    }
    return wanted && holder === prompt
}

/**
 * Accès aux alarmes exactes, refusé par défaut depuis Android 14 : sans lui, la fin d'un minuteur peut n'être signalée
 * qu'à la réouverture de l'app (#308). Demandé une fois, au premier minuteur, déjà lancé et qui le reste quelle que
 * soit la réponse. Ensuite, le réglage s'ouvre depuis la recette ou « Minuteries ». La question sur les notifications
 * passe d'abord.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun RecipeAlarmPermissionPrompt() {
    val context = LocalContext.current
    val prefs = context.startPreferences()
    var asked by remember(prefs) { mutableStateOf(prefs.getBoolean(ALARM_ASKED, false)) }
    DisposableEffect(asked) {
        alarmPromptWaits = !asked
        onDispose { alarmPromptWaits = false }
    }
    if (!hasPromptTurn(wanted = !asked && context.timerNotificationsSettled())) return

    fun answered() {
        prefs.edit { putBoolean(ALARM_ASKED, true) }
        asked = true
    }
    // Lu quand la fenêtre s'ouvre : la réponse aux notifications vient peut-être d'arriver.
    val alertsEnabled = remember(context) { RecipeStepNotifications(context).alertsEnabled }
    val consequence =
        if (alertsEnabled) R.string.recipe_alarm_permission_late else R.string.recipe_alarm_permission_silent
    MarketModal {
        AlertDialog(
            onDismissRequest = ::answered,
            modifier = Modifier.testTag(TAG_ALARM_PERMISSION),
            title = { Text(stringResource(R.string.recipe_alarm_permission_title)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
                ) {
                    Text(stringResource(R.string.recipe_alarm_permission_text) + " " + stringResource(consequence))
                    Text(stringResource(R.string.recipe_alarm_permission_next))
                }
            },
            confirmButton = {
                Column(Modifier.fillMaxWidth()) {
                    KitchenButton(
                        title = stringResource(R.string.recipe_alarm_permission_allow),
                        onClick = {
                            answered()
                            context.openExactAlarmSettings()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        onClick = ::answered,
                        modifier = Modifier.fillMaxWidth().heightIn(min = TicketDimens.touchMin),
                    ) { Text(stringResource(R.string.recipe_start_permission_later)) }
                }
            },
        )
    }
}

/** Notifications accordées, déjà demandées pour les minuteurs, ou sans demande avant Android 13. */
private fun Context.timerNotificationsSettled() =
    RecipeStartReminders.permitted(this) || startPreferences().getBoolean(TIMER_ASKED, false)

/**
 * Accès accordé pendant un minuteur : son alarme approximative devient une vraie alarme au retour dans l'app, sans
 * dépendre du seul signal du système ([RecipeStepAlarmReceiver]), qu'un téléphone peut retenir.
 */
internal class RecipeAlarmAccess(
    private val alerts: RecipeStepNotifications,
) {
    private var allowed = alerts.exactAllowed

    fun onForeground() {
        val before = allowed
        allowed = alerts.exactAllowed
        if (allowed && !before) alerts.rearmFuture()
    }
}
