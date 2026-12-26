package fr.parcourses.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.compose.LifecycleStartEffect
import fr.parcourses.core.designsystem.MonthlyLook
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.designsystem.kitchenColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * Réglage « Couleurs du mois » (#285), en tête d'À propos ; allumé par défaut. Propre à l'appareil, gardé à la
 * déconnexion : il ne dit rien du compte. iOS : `MonthlyThemeSettings`.
 */
internal class MonthlyColors(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY, true))

    val enabled: StateFlow<Boolean> = state.asStateFlow()

    fun setEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY, value) }
        state.value = value
    }

    private companion object {
        const val KEY = "monthly_colors"
    }
}

/**
 * Habillage du jour, relu quand l'app revient à l'écran et, tant qu'elle y est, à minuit et au changement d'heure ou de
 * fuseau. Rien d'autre n'est rechargé.
 */
@Composable
internal fun rememberMonthlyLook(
    monthlyColors: MonthlyColors,
    today: () -> LocalDate = { LocalDate.now() },
): MonthlyLook {
    val context = LocalContext.current
    val enabled by monthlyColors.enabled.collectAsState()
    var date by remember { mutableStateOf(today()) }
    LifecycleStartEffect(context) {
        date = today()
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    date = today()
                }
            }
        val changes =
            IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return remember(date, enabled) { MonthlyLook.on(date, enabled) }
}

/** Thème d'une activité, aux couleurs du mois. Le fond de la fenêtre, visible pendant les fondus, les suit aussi. */
@Composable
internal fun MonthlyTheme(
    monthlyColors: MonthlyColors,
    content: @Composable () -> Unit,
) {
    val look = rememberMonthlyLook(monthlyColors)
    val window = LocalActivity.current?.window
    val dark = isSystemInDarkTheme()
    LaunchedEffect(window, dark, look.palette) {
        window?.setBackgroundDrawable(kitchenColors(dark, palette = look.palette).canvas.toArgb().toDrawable())
    }
    ParcoursesTheme(look = look, content = content)
}
