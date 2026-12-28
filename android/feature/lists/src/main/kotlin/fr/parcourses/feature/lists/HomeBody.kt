package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.designsystem.HomeSectionTitle
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.SwipeLanes
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.kitchenCard
import fr.parcourses.core.designsystem.rememberSwipeLanes
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.model.RecipeStart
import java.time.LocalDateTime

/**
 * Écart au-dessus d'un bloc de l'accueil. Porté par chaque bloc et non par la colonne : les lignes de « Mes listes » se
 * touchent, elles forment une seule carte.
 */
private val blockSpacing = Modifier.padding(top = TicketDimens.spaceS)

/** Écart au-dessus d'un titre de section. */
private val sectionSpacing = Modifier.padding(top = TicketDimens.spaceS + TicketDimens.spaceXs)

/**
 * Défilement unique : en-tête, menus, courses en cours, puis les listes en carte ; les listes seules sans [home]. Rien
 * des listes avant la première lecture (ni état vide, ni carte).
 */
@Composable
internal fun HomeBody(
    state: ListsUiState,
    home: HomeUi?,
    onOpen: (String) -> Unit,
    onDialog: (ListDialog) -> Unit,
    onDelete: (String) -> Unit,
    top: @Composable () -> Unit,
    /** « Se connecter » de l'état vide ; `null` avec un compte, sans serveur ou pendant une déconnexion. */
    onSignIn: (() -> Unit)?,
    hasInvitations: Boolean,
    scroll: LazyListState,
    /** Place des barres, sous lesquelles la liste défile. */
    bars: PaddingValues,
) {
    val now = home?.now ?: LocalDateTime.now()
    val lanes = rememberSwipeLanes()
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TAG_LISTS),
        state = scroll,
        contentPadding = bars.withMargins(horizontal = TicketDimens.spaceM, bottom = TicketDimens.spaceM),
    ) {
        if (home != null) {
            item(key = "header", contentType = "header") {
                HomeHeader(now, Modifier.padding(top = TicketDimens.spaceXs))
            }
            home.menus?.let { menus -> homeMenus(menus, now) }
            HomeSummary.currentShopping(state.lists)?.takeIf { state.isLoaded }?.let {
                currentShopping(it, lanes, onOpen, onDialog, onDelete)
            }
            item(key = "listsTitle", contentType = "title") {
                HomeSectionTitle(stringResource(R.string.lists_title), sectionSpacing)
                Spacer(Modifier.height(TicketDimens.spaceS))
            }
        }
        // Sans invitation, pas d'élément vide : il doublerait l'espace sous le titre.
        if (hasInvitations) {
            item(key = "invitations", contentType = "invitations") {
                Box(Modifier.padding(bottom = TicketDimens.spaceS)) { top() }
            }
        }
        when {
            !state.isLoaded -> {
                Unit
            }

            // Une invitation reçue tient lieu de contenu, comme sur iOS : pas d'« Aucune liste » sous sa carte.
            state.lists.isEmpty() -> {
                if (!hasInvitations) {
                    item(
                        key = "empty",
                        contentType = "empty",
                    ) { EmptyLists(onSignIn, Modifier.kitchenCard()) }
                }
            }

            else -> {
                itemsIndexed(
                    state.lists,
                    key = { _, list -> list.id },
                    contentType = { _, _ -> "list" },
                ) { index, list ->
                    ListRow(
                        list,
                        shape = cardSegment(first = index == 0, last = index == state.lists.lastIndex),
                        divider = index > 0,
                        lanes = lanes,
                        onOpen = { onOpen(list.id) },
                        onRename = { onDialog(ListDialog.Rename(list)) },
                        // Supprime tout de suite, sans confirmation (#213), comme le balayage iOS.
                        onDelete = { onDelete(list.id) },
                        onLeave = { onDialog(ListDialog.Leave(list)) },
                    )
                }
            }
        }
    }
}

/**
 * Section « Courses en cours » : la liste à reprendre, avec le même balayage, le même menu et les mêmes actions que sa
 * ligne de « Mes listes », comme sur iOS (#213).
 */
private fun LazyListScope.currentShopping(
    current: ListSummary,
    lanes: SwipeLanes,
    onOpen: (String) -> Unit,
    onDialog: (ListDialog) -> Unit,
    onDelete: (String) -> Unit,
) {
    item(key = "currentTitle", contentType = "title") {
        HomeSectionTitle(
            stringResource(R.string.home_current_shopping),
            sectionSpacing,
        )
    }
    item(key = "current", contentType = "current") {
        Box(blockSpacing) {
            ListRow(
                current,
                shape = RoundedCornerShape(Kitchen.Radius.card),
                divider = false,
                lanes = lanes,
                onOpen = { onOpen(current.id) },
                onRename = { onDialog(ListDialog.Rename(current)) },
                onDelete = { onDelete(current.id) },
                onLeave = { onDialog(ListDialog.Leave(current)) },
                laneId = "current-${current.id}",
                tag = TAG_CURRENT_SHOPPING,
            ) { ShoppingCard(current) }
        }
    }
}

/** Sections « Aujourd'hui » et « Cette semaine » : seulement avec un calendrier. */
private fun LazyListScope.homeMenus(
    menus: HomeMenusUi,
    now: LocalDateTime,
) {
    val today = now.toLocalDate()
    // Plats de tous les calendriers : le rappel ne dépend pas de celui qui est affiché.
    RecipeStart.banner(today, today, menus.entries.mapNotNull { it.startEntry() })?.let { banner ->
        item(key = "start", contentType = "start") {
            RecipeStartBanner(banner, open = { id ->
                menus.entries.find { it.id == id }?.let(menus.onCook)
            }, blockSpacing)
        }
    }
    item(key = "tonight", contentType = "tonight") {
        val dishes = HomeSummary.tonight(menus.entries, menus.calendarId, HomeSummary.dayString(today))
        TonightCard(
            dishes = HomeSummary.cookedLast(dishes, menus.cooked),
            onCook = menus.onCook,
            onMenus = menus.onMenus,
            photosReady = menus.photosReady,
            onTomorrow = { menus.onDay(HomeSummary.tomorrow(after = today)) },
            modifier = blockSpacing.kitchenCard().padding(horizontal = TicketDimens.spaceM),
        )
    }
    item(key = "weekTitle", contentType = "title") {
        HomeSectionTitle(stringResource(R.string.home_week), sectionSpacing) {
            val label = stringResource(R.string.home_open_menus)
            TextButton(
                onClick = menus.onMenus,
                modifier =
                    Modifier
                        .heightIn(min = TicketDimens.touchMin)
                        .semantics { contentDescription = label }
                        .testTag(TAG_HOME_MENUS),
            ) {
                Text(stringResource(R.string.home_menus), style = Kitchen.Type.meta, color = Kitchen.colors.accent)
            }
        }
    }
    item(key = "week", contentType = "week") {
        WeekStrip(
            days = HomeSummary.week(today, menus.entries, menus.calendarId),
            onDay = menus.onDay,
            photosReady = menus.photosReady,
            modifier = blockSpacing.kitchenCard().padding(horizontal = TicketDimens.spaceXs),
        )
    }
}

/** Forme d'une ligne dans une carte de plusieurs lignes : coins arrondis en tête et en pied de carte seulement. */
internal fun cardSegment(
    first: Boolean,
    last: Boolean,
): Shape {
    val radius = Kitchen.Radius.card
    return RoundedCornerShape(
        topStart = if (first) radius else 0.dp,
        topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp,
        bottomEnd = if (last) radius else 0.dp,
    )
}

@Composable
private fun EmptyLists(
    onSignIn: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Kitchen.colors
    Column(
        modifier = modifier.padding(TicketDimens.spaceM),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(R.string.lists_empty_title),
            style = Kitchen.Type.dishName,
            color = colors.ink,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(if (onSignIn != null) R.string.lists_empty_body_anonymous else R.string.lists_empty_body),
            style = Kitchen.Type.meta,
            color = colors.inkMuted,
        )
        // Le texte dit de se connecter : le bouton est là, la pastille du haut n'a plus ce libellé.
        onSignIn?.let {
            KitchenButton(
                stringResource(R.string.lists_sign_in),
                it,
                Modifier.padding(top = TicketDimens.spaceXs).testTag(TAG_LISTS_SIGN_IN),
                kind = KitchenButtonKind.Tonal,
            )
        }
    }
}
