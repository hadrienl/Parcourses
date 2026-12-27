package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.HomeSectionTitle
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.floatingBarInsets
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.MenusAgentCard
import java.time.LocalDate

/** Ce que montrent l'écran Menus et la vue jour. */
@Immutable
data class MenusUi(
    val snapshot: MenuSnapshot,
    /** Calendrier choisi. */
    val calendarId: String?,
    /** Lundi de la semaine affichée. */
    val week: LocalDate,
    val today: LocalDate,
    /** Plats dont toutes les étapes sont cochées sur ce téléphone (« Cuisiné »). */
    val cooked: Set<String> = emptySet(),
    /** [cooked] lu pour les menus affichés : sinon, « Déjà cuisinées » attend au lieu de paraître vide. */
    val cookedReady: Boolean = true,
    val photosReady: Boolean = true,
    /** Menus reçus au moins une fois, ou relus dans le cache : sinon, ni état vide, ni semaine, ni soirée libre. */
    val hasSnapshot: Boolean = true,
    val offline: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    /** Change à chaque erreur, même de texte identique. */
    val errorCount: Int = 0,
    /** Aucun compte e-mail : les menus demandent de se connecter, rien n'est chargé (#212). */
    val signedOut: Boolean = false,
    /** Prénom du propriétaire du calendrier partagé affiché (#173) ; `null` : pas encore lu, ou absent. */
    val ownerName: String? = null,
    /** Issue d'un signalement ou d'un blocage à montrer (#173). */
    val outcome: ModerationOutcome? = null,
    /** Invitation, calendrier ou membre dont le signalement ou le blocage est en cours. */
    val moderating: String? = null,
    /** Le droit d'écrire n'a pas pu être donné à l'agent (#385), pour le calendrier choisi. */
    val writingFailed: Boolean = false,
) {
    val calendar: MenuCalendar? get() = snapshot.calendars.find { it.id == calendarId }
}

/** Actions de l'écran Menus. */
@Immutable
class MenusActions(
    val onWeek: (LocalDate) -> Unit = {},
    val onCalendar: (String) -> Unit = {},
    val onDay: (String) -> Unit = {},
    val onCook: (MenuEntry) -> Unit = {},
    val onCreate: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onAgents: () -> Unit = {},
    val onShopping: () -> Unit = {},
    val onAccept: (MenuInvitation) -> Unit = {},
    val onDecline: (MenuInvitation) -> Unit = {},
    val onRetry: () -> Unit = {},
    /** Signaler et bloquer (#173) ; `null` sans serveur. */
    val moderation: MenuModeration? = null,
    val onOutcomeShown: () -> Unit = {},
    /** « Actions du calendrier » s'ouvre. */
    val onOpenActions: () -> Unit = {},
    /** Droit d'écrire donné à un agent (`clientId`) dans un calendrier (#385), une fois confirmé. */
    val onAllowWriting: (String, String) -> Unit = { _, _ -> },
)

/**
 * Écran Menus, direction « Marché » (#202, lot 3 ; Android #226) : semaine du lundi au dimanche, cartes de plat, soirée
 * libre, jours passés repliés, état vide illustré. Même nom qu'iOS.
 */
@Composable
fun MenusView(
    menus: MenusUi,
    actions: MenusActions,
    chrome: RootChrome = RootChrome(),
) {
    val list = rememberLazyListState()
    // Une erreur s'affiche en tête : y remonter, sinon une action lancée du bas de l'écran échoue sans rien dire.
    LaunchedEffect(menus.error, menus.errorCount) { if (menus.error != null) list.scrollToItem(0) }
    val snackbar = remember { SnackbarHostState() }
    ModerationOutcomeEffect(snackbar, menus.outcome, actions.onOutcomeShown)
    KitchenTheme {
        FloatingBarsScaffold(
            color = Kitchen.colors.canvas,
            scroll = list,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Column {
                    MenusTopBar(menus, actions, chrome)
                    RootChromeBanner(chrome.account)
                }
            },
            bottomBar = { if (menus.calendar != null) ShoppingButton(menus, actions.onShopping) },
        ) { padding -> MenusWeek(menus, actions, chrome.account, list, padding) }
    }
}

/** Contenu défilant de l'écran : avis, invitations, puis la semaine, ou ce qui la remplace. */
@Composable
private fun MenusWeek(
    menus: MenusUi,
    actions: MenusActions,
    account: ListsAccountUi,
    list: LazyListState,
    bars: PaddingValues,
) {
    // Jours passés de la semaine en cours : repliés par défaut, et de nouveau après un changement de semaine.
    var showsPast by rememberSaveable(menus.week.toString()) { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize().testTag(TAG_MENUS_WEEK),
        state = list,
        contentPadding = bars.withMargins(horizontal = TicketDimens.spaceM, bottom = TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        notices(menus, actions.onRetry)
        invitations(menus, actions)
        when {
            menus.signedOut -> {
                item(key = "signedOut") { MenusSignedOut(MENUS_SIGNED_OUT, account) }
            }

            menus.calendar != null -> {
                week(menus, actions, showsPast, onTogglePast = { showsPast = !showsPast })
            }

            // Calendrier choisi introuvable : on attend la relecture, sans inviter à en créer un de plus.
            menus.hasSnapshot && menus.snapshot.calendars.isEmpty() -> {
                item(key = "empty") { MenusEmptyState(actions.onCreate, actions.onAgents) }
            }

            menus.error == null -> {
                item(key = "loading") { MenusLoading() }
            }
        }
    }
}

private fun LazyListScope.notices(
    menus: MenusUi,
    onRetry: () -> Unit,
) {
    // Toujours présent, même vide : la liste reste calée sur son premier élément, et un avis (ou une invitation) qui
    // arrive ensuite s'insérerait au-dessus, hors de l'écran.
    item(key = "notices") {
        Column {
            if (menus.offline && menus.hasSnapshot) Notice("Hors connexion · dernière version reçue")
            menus.error?.let { message ->
                Notice(message)
                TextButton(onClick = onRetry) { Text("Réessayer", color = Kitchen.colors.accent) }
            }
        }
    }
}

private fun LazyListScope.invitations(
    menus: MenusUi,
    actions: MenusActions,
) {
    if (menus.snapshot.invitations.isEmpty()) return
    item(key = "invitationsTitle") { HomeSectionTitle("Invitations") }
    items(menus.snapshot.invitations, key = { "invitation.${it.id}" }) { invitation ->
        MenuInvitationCard(
            invitation,
            enabled = !menus.busy,
            onAccept = { actions.onAccept(invitation) },
            onDecline = { actions.onDecline(invitation) },
            moderation = actions.moderation,
            moderating = menus.moderating == invitation.id,
        )
    }
}

private fun LazyListScope.week(
    menus: MenusUi,
    actions: MenusActions,
    showsPast: Boolean,
    onTogglePast: () -> Unit,
) {
    val days = MenuWeek.days(menus.week, menus.snapshot.entries, menus.calendarId, menus.today)
    val past = if (days.any { it.isToday }) days.filter { it.isPast } else emptyList()
    item(key = "title") { WeekTitle(menus, actions.onCalendar) }
    item(key = "navigation") { WeekNavigation(menus.week, menus.today, actions.onWeek) }
    if (MenusAgentCard.of(menus.snapshot, menus.calendarId) != MenusAgentCard.None) {
        item(key = "agentCard") { MenusAgentCardView(menus, actions) }
    }
    if (past.isNotEmpty()) item(key = "past") { PastToggle(past, showsPast, onTogglePast) }
    val shown = if (showsPast) days else days - past.toSet()
    shown.forEach { day ->
        item(key = "day.${day.id}") { DayTitle(day, onOpen = { actions.onDay(day.id) }) }
        if (day.entries.isEmpty()) item(key = "free.${day.id}") { FreeEveningCard(day.isToday) }
        items(day.entries, key = { "dish.${it.id}" }) { entry ->
            DishCard(entry, entry.id in menus.cooked, menus.photosReady, onOpen = { actions.onCook(entry) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenusTopBar(
    menus: MenusUi,
    actions: MenusActions,
    chrome: RootChrome,
) {
    TopAppBar(
        colors = kitchenBarColors(),
        title = { Text("Mes menus", style = Kitchen.Type.dishName) },
        actions = {
            AccountButton(chrome.account)
            // Sans compte, ces actions échoueraient toutes.
            if (menus.signedOut) return@TopAppBar
            var expanded by remember { mutableStateOf(false) }
            // Calendrier partagé avec moi (#173) : « Signaler le calendrier », « Bloquer {propriétaire} ».
            var sheet by rememberSaveable(menus.calendarId) { mutableStateOf<MenuModerationSheet?>(null) }
            val moderation = actions.moderation
            val target =
                menus.calendar?.let { MenuModerationTarget.of(it, menus.ownerName) }?.takeIf { moderation != null }
            val choose = { action: () -> Unit ->
                {
                    expanded = false
                    action()
                }
            }
            Box {
                if (target != null && menus.moderating == target.id) {
                    ModerationProgress()
                } else {
                    IconButton(
                        onClick = {
                            actions.onOpenActions()
                            expanded = true
                        },
                        modifier = Modifier.testTag(TAG_MENUS_ACTIONS),
                    ) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Actions du calendrier")
                    }
                }
                MarketModal {
                    DropdownMenu(
                        expanded,
                        onDismissRequest = { expanded = false },
                        // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des menus (#285).
                        containerColor = Kitchen.colors.canvas,
                    ) {
                        DropdownMenuItem({ Text("Nouveau calendrier") }, onClick = choose(actions.onCreate))
                        DropdownMenuItem(
                            { Text("Partager") },
                            onClick = choose(actions.onShare),
                            // Comme iOS : refusée pendant une autre action, la lecture ouvrirait une feuille vide.
                            enabled = menus.calendar?.isOwner == true && !menus.busy,
                        )
                        target?.let {
                            menuModerationEntries(it) { asked -> sheet = asked }.forEach { entry ->
                                ModerationMenuItem(entry, enabled = !menus.busy, onClick = choose(entry.onClick))
                            }
                        }
                    }
                }
                if (target != null && moderation != null) {
                    MenuModerationDialogs(target, sheet, moderation, onClose = { sheet = null })
                }
            }
        },
    )
}

/** « Faire les courses » : bouton plein dans la zone du pouce, posé sur la semaine qui défile dessous. */
@Composable
private fun ShoppingButton(
    menus: MenusUi,
    onShopping: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(floatingBarInsets)
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    ) {
        KitchenButton(
            "Faire les courses",
            onClick = onShopping,
            icon = KitchenIcons.shopping,
            enabled = menus.calendar?.canWrite == true && !menus.busy && !menus.offline,
            modifier = Modifier.fillMaxWidth().testTag(TAG_MENUS_SHOPPING),
        )
    }
}

@Composable
internal fun MenusLoading() {
    Box(Modifier.fillMaxWidth().padding(TicketDimens.spaceL).testTag(TAG_MENUS_LOADING), Alignment.Center) {
        CircularProgressIndicator(color = Kitchen.colors.accent)
    }
}

/** Avis ou erreur, lu par TalkBack quand il apparaît. */
@Composable
internal fun Notice(text: String) {
    Text(
        text,
        style = Kitchen.Type.meta,
        color = Kitchen.colors.inkMuted,
        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private const val MENUS_SIGNED_OUT =
    "Connectez-vous avec votre adresse e-mail pour créer un calendrier, puis laissez votre agent y proposer des " +
        "recettes."

internal const val TAG_MENUS_LOADING = "menusLoading"

internal const val TAG_MENUS_WEEK = "menusWeek"
internal const val TAG_MENUS_ACTIONS = "menusActions"
internal const val TAG_MENUS_SHOPPING = "menusShopping"
