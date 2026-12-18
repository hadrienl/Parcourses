package fr.parcourses.feature.lists

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenButtonRow
import fr.parcourses.core.designsystem.KitchenKicker
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuInvitation
import java.time.LocalDate

// Blocs de la semaine de l'écran Menus (#202, lot 3 ; Android #226).

/** Calendrier choisi (menu déroulant), puis titre de la semaine. */
@Composable
internal fun WeekTitle(
    menus: MenusUi,
    onCalendar: (String) -> Unit,
) {
    val colors = Kitchen.colors
    val name = menus.calendar?.name.orEmpty()
    var expanded by remember { mutableStateOf(false) }
    Column {
        Box {
            Row(
                Modifier
                    .clip(RoundedCornerShape(TicketDimens.radius))
                    .clickable(onClickLabel = "Changer de calendrier", role = Role.DropdownList) { expanded = true }
                    .heightIn(min = TicketDimens.touchMin)
                    .semantics(mergeDescendants = true) { contentDescription = "Calendrier, $name" }
                    .testTag(TAG_MENUS_CALENDAR),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = Kitchen.Type.dishName,
                    color = colors.inkMuted,
                    modifier = Modifier.weight(1f, fill = false).clearAndSetSemantics {},
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = colors.inkMuted)
            }
            MarketModal {
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    menus.snapshot.calendars.forEach { calendar ->
                        val selected = calendar.id == menus.calendarId
                        DropdownMenuItem(
                            text = { Text(calendar.name) },
                            onClick = {
                                expanded = false
                                onCalendar(calendar.id)
                            },
                            trailingIcon =
                                if (selected) ({ Icon(Icons.Filled.Check, contentDescription = "Choisi") }) else null,
                        )
                    }
                }
            }
        }
        Text(
            MenuWeek.title(menus.week, menus.today),
            style = Kitchen.Type.screenTitle,
            color = colors.ink,
            modifier = Modifier.semantics { heading() }.testTag(TAG_MENUS_WEEK_TITLE),
        )
    }
}

/** ‹ 8 – 14 décembre › ; hors de la semaine en cours, « Revenir à cette semaine ». Le changement est annoncé. */
@Composable
internal fun WeekNavigation(
    week: LocalDate,
    today: LocalDate,
    onWeek: (LocalDate) -> Unit,
) {
    val colors = Kitchen.colors
    val current = MenuWeek.start(of = today)
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Semaine précédente", TAG_MENUS_PREVIOUS) {
            onWeek(week.minusDays(MenuWeek.DAYS))
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                MenuWeek.range(week),
                style = Kitchen.Type.dishName,
                color = colors.ink,
                textAlign = TextAlign.Center,
                modifier =
                    Modifier.testTag(TAG_MENUS_RANGE).clearAndSetSemantics {
                        contentDescription = "${MenuWeek.title(week, today)}, ${MenuWeek.spokenRange(week)}"
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            if (week != current) {
                TextButton(onClick = { onWeek(current) }, modifier = Modifier.testTag(TAG_MENUS_THIS_WEEK)) {
                    Text(
                        "Revenir à cette semaine",
                        style = Kitchen.Type.chip,
                        color = colors.accent,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        RoundButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Semaine suivante", TAG_MENUS_NEXT) {
            onWeek(week.plusDays(MenuWeek.DAYS))
        }
    }
}

@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    val colors = Kitchen.colors
    Box(
        Modifier
            .size(TicketDimens.touchMin)
            .clip(CircleShape)
            .background(colors.card)
            .border(1.dp, colors.outline, CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = colors.ink)
    }
}

/** Jours passés de la semaine en cours, repliés : « Lun. et mar. · 2 plats ». */
@Composable
internal fun PastToggle(
    past: List<MenuDay>,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = Kitchen.colors
    val summary = MenuWeek.pastSummary(past)
    // Sans animation si le système les retire (échelle de durée à 0).
    val angle by animateFloatAsState(if (expanded) QUARTER_TURN else 0f, label = "jours passés")
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .heightIn(min = TicketDimens.touchMin)
            .testTag(TAG_MENUS_PAST)
            .clearAndSetSemantics {
                contentDescription = "Jours passés, $summary"
                stateDescription = if (expanded) "affichés" else "masqués"
                role = Role.Button
                onClick(if (expanded) "Masquer les jours passés" else "Afficher les jours passés") {
                    onToggle()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.inkMuted,
            modifier = Modifier.rotate(angle),
        )
        Text(summary, style = Kitchen.Type.meta, color = colors.inkMuted)
    }
}

/** Titre d'un jour : ouvre la vue jour. « AUJOURD'HUI » passe à la ligne s'il ne tient pas à côté. */
@Composable
internal fun DayTitle(
    day: MenuDay,
    onOpen: () -> Unit,
) {
    val colors = Kitchen.colors
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = TicketDimens.spaceXs)
            .clickable(onClick = onOpen)
            .heightIn(min = TicketDimens.touchMin)
            .testTag("$TAG_MENUS_DAY.${day.id}")
            .clearAndSetSemantics {
                heading()
                contentDescription = dayLabel(day)
                role = Role.Button
                onClick("Ouvrir la journée") {
                    onOpen()
                    true
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        FlowRow(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(MenuWeek.dayTitle(day.date), style = Kitchen.Type.dayTitle, color = colors.ink)
            if (day.isToday) KitchenKicker("Aujourd'hui")
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.inkMuted)
    }
}

private fun dayLabel(day: MenuDay): String =
    listOfNotNull(
        MenuWeek.fullName(day.date),
        "aujourd'hui".takeIf { day.isToday },
        if (day.entries.isEmpty()) "soirée libre" else MenuWeek.dishCount(day.entries.size),
    ).joinToString(", ")

@Composable
internal fun MenuInvitationCard(
    invitation: MenuInvitation,
    enabled: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    MenuCard(invitation.name) {
        KitchenButtonRow {
            KitchenButton("Accepter", onAccept, enabled = enabled)
            KitchenButton("Refuser", onDecline, kind = KitchenButtonKind.Tonal, enabled = enabled)
        }
    }
}

/** Courses préparées : période, « Achats terminés » ou les deux actions. */
@Composable
internal fun MenuBatchCard(
    batch: MenuBatch,
    canComplete: Boolean,
    enabled: Boolean,
    onOpenList: (String) -> Unit,
    onComplete: () -> Unit,
) {
    val colors = Kitchen.colors
    MenuCard(MenuWeek.period(batch.startDate, batch.endDate)) {
        if (batch.completedAt != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = colors.herb, modifier = Modifier.size(20.dp))
                Text("Achats terminés", style = Kitchen.Type.meta, color = colors.herb)
            }
        }
        val listId = batch.listId ?: return@MenuCard
        KitchenButtonRow {
            KitchenButton("Ouvrir la liste", { onOpenList(listId) }, kind = KitchenButtonKind.Tonal)
            if (batch.completedAt == null && canComplete) {
                KitchenButton(
                    "Déclarer les achats terminés",
                    onComplete,
                    kind = KitchenButtonKind.Tonal,
                    enabled = enabled,
                )
            }
        }
    }
}

@Composable
private fun MenuCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.kitchenCard().padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceS),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(title, style = Kitchen.Type.dishName, color = Kitchen.colors.ink)
        content()
    }
}

private const val QUARTER_TURN = 90f
internal const val TAG_MENUS_CALENDAR = "menusCalendarPicker"
internal const val TAG_MENUS_WEEK_TITLE = "menusWeekTitle"
internal const val TAG_MENUS_RANGE = "menusWeekRange"
internal const val TAG_MENUS_PREVIOUS = "menusPreviousWeek"
internal const val TAG_MENUS_NEXT = "menusNextWeek"
internal const val TAG_MENUS_THIS_WEEK = "menusThisWeek"
internal const val TAG_MENUS_PAST = "menusPastDays"
internal const val TAG_MENUS_DAY = "menusDay"
