package fr.parcourses.feature.shopping

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.AvatarSize
import fr.parcourses.core.designsystem.Bead
import fr.parcourses.core.designsystem.ItemLine
import fr.parcourses.core.designsystem.ItemPhoto
import fr.parcourses.core.designsystem.MemberAvatar
import fr.parcourses.core.designsystem.NotFoundSwipe
import fr.parcourses.core.designsystem.RowLane
import fr.parcourses.core.designsystem.SwipeAction
import fr.parcourses.core.designsystem.SwipeLane
import fr.parcourses.core.designsystem.SwipeLanes
import fr.parcourses.core.designsystem.ThreadBead
import fr.parcourses.core.designsystem.ThreadGutter
import fr.parcourses.core.designsystem.ThreadLayout
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketCheckBox
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.firstLineCenter
import fr.parcourses.core.designsystem.firstLineText
import fr.parcourses.core.designsystem.lanePress
import fr.parcourses.core.designsystem.onThreadMarker
import fr.parcourses.core.designsystem.threadMarker
import fr.parcourses.core.designsystem.threadMarkerLane
import fr.parcourses.core.designsystem.type
import fr.parcourses.feature.shopping.recipes.RecipeMenu
import fr.parcourses.feature.shopping.recipes.RowStatus
import fr.parcourses.feature.shopping.recipes.rowMenu

/** Lignes balayables du mode courses : une seule ouverte à la fois, fournies par l'écran. */
internal val LocalShoppingLanes = staticCompositionLocalOf { SwipeLanes() }

/** « Pas trouvé », révélé par le balayage vers le début de ligne, balayage complet permis (comme `RowLane` d'iOS). */
@Composable
private fun notFoundAction(onNotFound: () -> Unit) =
    SwipeAction(
        label = stringResource(R.string.shopping_action_not_found),
        icon = ImageVector.vectorResource(R.drawable.ic_lane_not_found),
        tint = NotFoundSwipe,
        onTint = Color.White,
        fullSwipe = true,
        perform = onNotFound,
    )

/**
 * Une ligne. Action par défaut : « Cocher » (ou « Décocher » si la ligne l'est déjà). Actions personnalisées pour
 * TalkBack : « Décocher » sur une ligne cochée, « Pas trouvé » et « Modifier la quantité et le rayon » sur une ligne à
 * prendre ; le balayage n'est jamais la seule voie. Le balayage, comme iOS (#226) : vers le début de ligne
 * seulement, il révèle « Pas trouvé » ; au-delà de 60 % de la ligne, l'action part au relâcher. Une ligne cochée ne se
 * balaie pas.
 */
@Composable
internal fun ItemRow(
    row: ShoppingRow,
    look: RowLook,
    actions: ShoppingActions,
    modifier: Modifier = Modifier,
    recipes: RecipeMenu = RecipeMenu.None,
) = ItemRowContent(row, look, actions, modifier, recipes)

/**
 * Apparence d'une ligne sur le fil : sa perle, sa clé `LazyColumn` si elle est un arrêt du fil (`null` au panier, hors
 * du fil), si c'est l'article suivant et s'il vient d'être ajouté.
 */
@Immutable
internal data class RowLook(
    val bead: Bead,
    val threadKey: Any?,
    val isNext: Boolean = false,
    val highlighted: Boolean = false,
)

/**
 * Contenu d'une ligne : la gouttière (perle) reste fixe, seul le couloir glisse (balayage), s'enfonce et ondule (#115).
 * Toute la ligne reste la cible de toucher. Appui long sur une ligne à prendre : menu « Pas trouvé », « Quantité
 * et rayon » (#110, #186), avec vibration au déclenchement ; le second ouvre le panneau de l'article, que TalkBack
 * offre aussi en action « Modifier la quantité et le rayon ».
 */
@Suppress("LongMethod") // Une ligne : gestes, menu, sémantique TalkBack et contenu se lisent ensemble.
@Composable
internal fun ItemRowContent(
    row: ShoppingRow,
    look: RowLook,
    actions: ShoppingActions,
    modifier: Modifier = Modifier,
    recipes: RecipeMenu = RecipeMenu.None,
) {
    val lanes = LocalShoppingLanes.current
    val swipeActions = if (row.isChecked) emptyList() else listOf(notFoundAction { actions.onNotFound(row) })
    val colors = Ticket.colors
    val checkLabel = stringResource(R.string.shopping_action_check)
    val uncheckLabel = stringResource(R.string.shopping_action_uncheck)
    val state = rowStateDescription(row)
    val menu = rowMenu(if (row.isChecked) RowStatus.Checked else RowStatus.ToBuy, recipes)
    val custom = rowAccessibilityActions(row, actions) + recipeAccessibilityActions(row, menu, recipes, actions)
    var menuOpen by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box(modifier) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        interactionSource = interaction,
                        // L'ondulation est dans le couloir (`lanePress`), jamais sur la gouttière.
                        indication = null,
                        onClickLabel = if (row.isChecked) uncheckLabel else checkLabel,
                        role = Role.Checkbox,
                        // Ligne cochée sans recette : l'appui long ne fait rien (#181, décision 4).
                        onLongClick = if (menu.hasMenu) ({ menuOpen = true }) else null,
                        hapticFeedbackEnabled = true,
                    ) {
                        // Ligne ouverte ailleurs : ce toucher la referme seulement, comme sur iOS.
                        if (!lanes.close()) {
                            if (row.isChecked) actions.onUncheckFeedback() else actions.onCheckFeedback()
                            actions.onToggle(row)
                        }
                    }.semantics(mergeDescendants = true) {
                        contentDescription = row.accessibilityLabel
                        stateDescription = state
                        customActions = custom
                    }.padding(start = ThreadLayout.start),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThreadGutter(look.threadKey, onThreadMarker()) { ThreadBead(look.bead) }
            RowLane(threadMarkerLane()) {
                SwipeLane(row.id, lanes, swipeActions, onSwiping = actions.onSwiping) {
                    // Contenu centré dans le couloir ; dedans, case, vignette et marque se centrent sur la première
                    // ligne du libellé, comme iOS. Un `alignBy` place ses enfants en haut : il ne doit pas porter la
                    // hauteur minimale.
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                // Article tout juste ajouté : surligné dans son couloir seulement (D3).
                                .then(
                                    if (look.highlighted) {
                                        Modifier.background(colors.accent.copy(alpha = HIGHLIGHT_ALPHA))
                                    } else {
                                        Modifier
                                    },
                                ).lanePress(interaction)
                                .heightIn(min = TicketDimens.rowMin)
                                .padding(
                                    start = TicketDimens.spaceXs,
                                    end = ThreadLayout.end,
                                    top = 6.dp,
                                    bottom = 6.dp,
                                ).testTag(TAG_ROW_LANE),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(Modifier.fillMaxWidth()) {
                            // L'état se lit sans couleur : case pleine et cochée, texte barré.
                            val style = if (look.isNext) Ticket.type.itemNext else Ticket.type.item
                            TicketCheckBox(row.isChecked, firstLineCenter(style).threadMarker())
                            ItemPhoto(
                                row.label,
                                row.aisleId,
                                row.isChecked,
                                firstLineCenter(style).padding(start = TicketDimens.spaceS),
                            )
                            ItemLine(
                                name = row.label,
                                quantity = row.quantity,
                                style = style,
                                color = if (row.isChecked) colors.checked else colors.ink,
                                decoration = if (row.isChecked) TextDecoration.LineThrough else null,
                                modifier = firstLineText().weight(1f).padding(start = TicketDimens.spaceS),
                            )
                            CheckedByMark(row.checkedBy, firstLineCenter(style))
                        }
                    }
                }
            }
        }
        RowMenuPopup(
            expanded = menuOpen && menu.hasMenu,
            menu = menu,
            recipes = recipes,
            onDismiss = { menuOpen = false },
            onNotFound = {
                menuOpen = false
                actions.onNotFound(row)
            },
            onQuantity = {
                menuOpen = false
                actions.onEditItem(row)
            },
            onRecipe = { entryId ->
                menuOpen = false
                actions.onOpenRecipe(row.id, entryId)
            },
        )
    }
}

/** État lu par TalkBack : « dans le panier, par Léa » si un autre membre l'a coché, sinon coché ou non coché. */
@Composable
private fun rowStateDescription(row: ShoppingRow): String =
    checkedByDescription(row)
        ?: stringResource(if (row.isChecked) R.string.shopping_state_checked else R.string.shopping_state_unchecked)

/**
 * Actions TalkBack d'une ligne, chacune là où elle a un sens : « Décocher » sur une ligne cochée ; « Pas trouvé » et
 * « Modifier la quantité et le rayon » (#110, #186) sur une ligne à prendre.
 */
@Composable
private fun rowAccessibilityActions(
    row: ShoppingRow,
    actions: ShoppingActions,
): List<CustomAccessibilityAction> {
    val uncheckLabel = stringResource(R.string.shopping_action_uncheck)
    val notFoundLabel = stringResource(R.string.shopping_action_not_found)
    val editLabel = stringResource(R.string.shopping_action_quantity_and_aisle)
    return if (row.isChecked) {
        listOf(
            CustomAccessibilityAction(uncheckLabel) {
                actions.onUncheckFeedback()
                actions.onToggle(row).let { true }
            },
        )
    } else {
        listOf(
            CustomAccessibilityAction(notFoundLabel) { actions.onNotFound(row).let { true } },
            CustomAccessibilityAction(editLabel) { actions.onEditItem(row).let { true } },
        )
    }
}

/** Coché par un autre membre : « dans le panier, par Léa » ; `null` sinon. */
@Composable
private fun checkedByDescription(row: ShoppingRow): String? =
    row.checkedBy?.let {
        stringResource(
            R.string.shopping_by_a11y,
            row.checkedByName?.takeIf(String::isNotBlank) ?: stringResource(R.string.shopping_someone),
        )
    }

/** Initiale de qui a coché, décorative : sa valeur passe dans l'état lu de la ligne. */
@Composable
private fun CheckedByMark(
    mark: String?,
    modifier: Modifier = Modifier,
) {
    if (mark == null) return
    MemberAvatar(
        mark,
        size = AvatarSize.mark,
        outlined = true,
        modifier = modifier.padding(start = TicketDimens.spaceXs).testTag(TAG_CHECKED_BY),
    )
}

internal const val TAG_CHECKED_BY = "shopping-checked-by"
internal const val TAG_ROW_LANE = "shopping-row-lane"
internal const val TAG_ROW_MENU = "shopping-row-menu"
internal const val TAG_ROW_MENU_NOT_FOUND = "shopping-row-menu-not-found"
internal const val TAG_ROW_MENU_QUANTITY = "shopping-row-menu-quantity"

/**
 * Ligne introuvable : toucher la remet dans la liste. Appui long : ses recettes (#181, décision 4), s'il y en a ;
 * sinon l'appui long ne fait rien.
 */
@Composable
internal fun NotFoundRow(
    row: ShoppingRow,
    onRestore: () -> Unit,
    modifier: Modifier = Modifier,
    recipes: RecipeMenu = RecipeMenu.None,
    actions: ShoppingActions = ShoppingActions(),
) {
    val menu = rowMenu(RowStatus.NotFound, recipes)
    var menuOpen by remember { mutableStateOf(false) }
    val custom = recipeAccessibilityActions(row, menu, recipes, actions)
    Box(modifier) {
        NotFoundRowContent(row, onRestore, menu.hasMenu, custom) { menuOpen = true }
        RowMenuPopup(
            expanded = menuOpen && menu.hasMenu,
            menu = menu,
            recipes = recipes,
            onDismiss = { menuOpen = false },
            onNotFound = {},
            onQuantity = {},
            onRecipe = { entryId ->
                menuOpen = false
                actions.onOpenRecipe(row.id, entryId)
            },
        )
    }
}

@Composable
private fun NotFoundRowContent(
    row: ShoppingRow,
    onRestore: () -> Unit,
    hasMenu: Boolean,
    custom: List<CustomAccessibilityAction>,
    openMenu: () -> Unit,
) {
    val colors = Ticket.colors
    val state = stringResource(R.string.shopping_state_not_found)
    val hint = stringResource(R.string.shopping_restore_hint)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .combinedClickable(
                    onClickLabel = hint,
                    role = Role.Button,
                    onLongClick = if (hasMenu) openMenu else null,
                    hapticFeedbackEnabled = true,
                    onClick = onRestore,
                ).semantics(mergeDescendants = true) {
                    contentDescription = row.accessibilityLabel
                    stateDescription = state
                    if (custom.isNotEmpty()) customActions = custom
                }.padding(start = ThreadLayout.contentStart, end = ThreadLayout.end, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Introuvable : un « ? » à la place de la case, pour ne pas le dire par la seule couleur.
        Text(
            "?",
            style = Ticket.type.item,
            color = colors.inkMuted,
            modifier = Modifier.padding(horizontal = 9.dp).clearAndSetSemantics { },
        )
        ItemLine(
            name = row.label,
            quantity = null,
            style = Ticket.type.item,
            color = colors.inkMuted,
            modifier = Modifier.weight(1f).padding(start = TicketDimens.spaceS).clearAndSetSemantics { },
        )
        Text(
            stringResource(R.string.shopping_restore),
            style = MaterialTheme.typography.labelLarge,
            color = colors.accent,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

private const val HIGHLIGHT_ALPHA = 0.12f
