package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIllustration
import fr.parcourses.core.designsystem.KitchenIllustrations
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.RecipeStart

/**
 * Vue d'un jour (#202, lot 3 ; Android #226) : grand numéro du jour, puis une grande carte par plat (bandeau composé,
 * pastilles, durées, « Cuisiner ») ou « Soirée libre ». Jour précédent et suivant dans la barre. Même nom qu'iOS.
 */
@Composable
fun MenuDayView(
    menus: MenusUi,
    day: String,
    onBack: () -> Unit,
    onCook: (MenuEntry) -> Unit,
) {
    // Jour affiché, gardé à la rotation ; un autre jour ouvert depuis l'accueil repart de ce jour-là.
    var shown by rememberSaveable(day) { mutableStateOf(day) }
    val date = MenuWeek.date(shown) ?: menus.today
    val menuDay = MenuWeek.menuDay(date, menus.snapshot.entries, menus.calendarId, menus.today)
    val move = { days: Long -> shown = HomeSummary.dayString(date.plusDays(days)) }
    KitchenTheme {
        Scaffold(
            containerColor = Kitchen.colors.canvas,
            topBar = { MenuDayTopBar(MenuWeek.dayTitle(date), onBack, move) },
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().padding(padding).testTag(TAG_MENU_DAY),
                contentPadding =
                    PaddingValues(
                        start = TicketDimens.spaceM,
                        end = TicketDimens.spaceM,
                        top = TicketDimens.spaceXs,
                        bottom = TicketDimens.spaceM,
                    ),
                verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            ) {
                item(key = "header") { MenuDayHeader(menuDay, loaded = menus.hasSnapshot) }
                val calendar = menus.snapshot.entries.filter { it.calendarId == menus.calendarId }
                RecipeStart.banner(date, menus.today, calendar.mapNotNull { it.startEntry() })?.let { banner ->
                    item(key = "start") {
                        RecipeStartBanner(banner, open = { id -> calendar.find { it.id == id }?.let(onCook) })
                    }
                }
                if (!menus.hasSnapshot) {
                    item(key = "loading") { menus.error?.let { Notice(it) } ?: MenusLoading() }
                } else if (menuDay.entries.isEmpty()) {
                    item(key = "free") { FreeEveningCard(menuDay.isToday) }
                }
                items(menuDay.entries, key = { it.id }) { entry ->
                    DayDishCard(entry, entry.id in menus.cooked, menus.photosReady, onCook = { onCook(entry) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuDayTopBar(
    title: String,
    onBack: () -> Unit,
    move: (Long) -> Unit,
) {
    TopAppBar(
        colors = kitchenBarColors(),
        // Région annoncée ici, et non dans l'en-tête : la barre reste à l'écran quand la liste est défilée.
        title = {
            Text(
                title,
                style = Kitchen.Type.dishName,
                modifier = Modifier.testTag(TAG_MENU_DAY_TITLE).semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        navigationIcon = { BackButton(onBack) },
        actions = {
            IconButton(onClick = { move(-1) }, modifier = Modifier.testTag(TAG_MENU_DAY_PREVIOUS)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Jour précédent")
            }
            IconButton(onClick = { move(1) }, modifier = Modifier.testTag(TAG_MENU_DAY_NEXT)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Jour suivant")
            }
        },
    )
}

/** Barre de la cuisine : couleur du fond, icônes à l'encre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun kitchenBarColors(floating: Boolean = false) =
    TopAppBarDefaults.topAppBarColors(
        containerColor = if (floating) Color.Transparent else Kitchen.colors.canvas,
        scrolledContainerColor = if (floating) Color.Transparent else Kitchen.colors.canvas,
        titleContentColor = Kitchen.colors.ink,
        navigationIconContentColor = Kitchen.colors.ink,
        actionIconContentColor = Kitchen.colors.ink,
    )

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
    }
}

/**
 * Grand numéro, « Jeudi · décembre », « 2 plats · courses faites » ; illustration masquée en très grand texte. Avant
 * les premiers menus ([loaded] faux), le jour seul : « Soirée libre » serait faux.
 */
@Composable
private fun MenuDayHeader(
    day: MenuDay,
    loaded: Boolean,
) {
    val colors = Kitchen.colors
    val meta = if (loaded) MenuWeek.dayMeta(day.entries) else null
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Kitchen.Radius.card))
            .background(colors.band)
            .padding(TicketDimens.spaceM)
            .testTag(TAG_MENU_DAY_HEADER)
            .clearAndSetSemantics {
                heading()
                contentDescription =
                    listOfNotNull(MenuWeek.fullName(day.date), "aujourd'hui".takeIf { day.isToday }, meta)
                        .joinToString(", ")
            },
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                day.date.dayOfMonth.toString(),
                style =
                    Kitchen.Type.dateTitle.copy(
                        fontWeight = FontWeight.Black,
                        fontSize = Kitchen.Metrics.dayNumber,
                        lineHeight = Kitchen.Metrics.dayNumber,
                    ),
                color = colors.ink,
            )
            Text(MenuWeek.daySubtitle(day.date), style = Kitchen.Type.tonightTitle, color = colors.ink)
            if (meta != null) Text(meta, style = Kitchen.Type.meta, color = colors.inkMuted)
        }
        if (!isLargeText()) KitchenIllustration(KitchenIllustrations.Home, Modifier.width(84.dp))
    }
}

internal const val TAG_MENU_DAY = "menuDay"
internal const val TAG_MENU_DAY_TITLE = "menuDayTitle"
internal const val TAG_MENU_DAY_HEADER = "menuDayHeader"
internal const val TAG_MENU_DAY_PREVIOUS = "menuDayPrevious"
internal const val TAG_MENU_DAY_NEXT = "menuDayNext"
