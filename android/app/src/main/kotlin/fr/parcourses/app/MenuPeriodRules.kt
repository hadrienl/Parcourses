package fr.parcourses.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Période de « Faire les courses » : du premier jour au dernier inclus, 32 jours au plus (`MENU_PERIOD_LIMIT`). */
internal object MenuPeriodRules {
    /** Derniers jours possibles pour un début donné. */
    fun untilRange(from: LocalDate): ClosedRange<LocalDate> = from..from.plusDays(MENU_PERIOD_LIMIT)

    /** Début changé : la fin reste si elle est encore possible, sinon elle revient dans la période permise. */
    fun clampUntil(
        from: LocalDate,
        until: LocalDate,
    ): LocalDate = until.coerceIn(untilRange(from))

    private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE)

    /** « Lundi 21 décembre 2026 ». */
    fun dayText(day: LocalDate): String = day.format(dayFormat).replaceFirstChar { it.titlecase(Locale.FRANCE) }
}

/**
 * Dates de « Faire les courses », choisies au calendrier comme les `DatePicker` d'iOS (#226, écart 6) : « Du » sans
 * limite, « Au inclus » entre le début et 31 jours plus tard.
 */
@Composable
internal fun MenuPeriodFields(
    from: LocalDate,
    onFrom: (LocalDate) -> Unit,
    until: LocalDate,
    onUntil: (LocalDate) -> Unit,
    enabled: Boolean = true,
) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Column {
        PeriodRow("Du", from, TAG_PERIOD_FROM, enabled) { picking = FROM }
        PeriodRow("Au inclus", until, TAG_PERIOD_UNTIL, enabled) { picking = UNTIL }
        Text(
            "Tous les plats de ces dates seront inclus. La liste sera partagée avec les membres du calendrier. " +
                "Les changements ultérieurs des menus ne modifieront pas cette liste.",
        )
    }
    val close = { picking = null }
    when (picking) {
        FROM -> PeriodPicker(from, allowed = { true }, onPick = onFrom, onDismiss = close)
        UNTIL -> PeriodPicker(until, allowed = { it in MenuPeriodRules.untilRange(from) }, onPick = onUntil, close)
    }
}

/** Ligne « Du » ou « Au inclus » et sa date : un toucher ouvre le calendrier. */
@Composable
private fun PeriodRow(
    label: String,
    day: LocalDate,
    tag: String,
    enabled: Boolean,
    onPick: () -> Unit,
) {
    val text = MenuPeriodRules.dayText(day)
    // Libellé au-dessus de la date : à 200 %, côte à côte, « Au inclus » se coupait lettre par lettre.
    Column(
        Modifier
            .testTag(tag)
            .fillMaxWidth()
            .heightIn(min = TicketDimens.touchMin)
            .clickable(enabled = enabled, onClick = onPick)
            .clearAndSetSemantics {
                contentDescription = "$label, $text"
                role = Role.Button
                if (enabled) {
                    onClick("Changer la date") { onPick().let { true } }
                } else {
                    disabled()
                }
            }.padding(vertical = TicketDimens.spaceXs),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Text(text, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun PeriodPicker(
    initial: LocalDate,
    allowed: (LocalDate) -> Boolean,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = initial.utcMillis(),
            selectableDates =
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long) = allowed(utcTimeMillis.utcDay())
                },
        )
    MarketModal {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { onPick(it.utcDay()) }
                        onDismiss()
                    },
                    modifier = Modifier.testTag(TAG_PERIOD_PICK),
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        ) {
            DatePicker(state, showModeToggle = false)
        }
    }
}

/** Le sélecteur compte en millisecondes UTC, à minuit. */
private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.utcDay(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

private const val FROM = "from"
private const val UNTIL = "until"
internal const val TAG_PERIOD_FROM = "menusPeriodFrom"
internal const val TAG_PERIOD_UNTIL = "menusPeriodUntil"
internal const val TAG_PERIOD_PICK = "menusPeriodPick"
