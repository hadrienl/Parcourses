package fr.parcourses.feature.shopping

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.ThreadLayout
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.feature.shopping.recipes.RecipeMenu
import fr.parcourses.feature.shopping.recipes.RowMenu
import fr.parcourses.feature.shopping.recipes.RowMenuItem

// Menu d'appui long d'une ligne du mode courses et actions TalkBack de ses recettes (#110, #181).

/**
 * Menu de l'appui long d'une ligne, en tête de la ligne : « Pas trouvé », « Quantité et rayon » sur une ligne à
 * prendre, puis, après un séparateur, les recettes de l'article (#181) : une entrée par recette (quantité et jour en
 * sous-titre), une entrée « Recettes (n) » au-delà de trois, ou l'entrée inactive « Recettes indisponibles » hors
 * connexion.
 */
@Composable
internal fun RowMenuPopup(
    expanded: Boolean,
    menu: RowMenu,
    recipes: RecipeMenu,
    onDismiss: () -> Unit,
    onNotFound: () -> Unit,
    onQuantity: () -> Unit,
    onRecipe: (entryId: String) -> Unit,
) {
    MarketModal {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            containerColor = Ticket.colors.paper,
            modifier = Modifier.testTag(TAG_ROW_MENU),
            offset = DpOffset(ThreadLayout.contentStart, 0.dp),
        ) {
            var previousWasAction = false
            menu.items.forEach { item ->
                val isAction = item == RowMenuItem.NotFound || item == RowMenuItem.Quantity
                if (previousWasAction && !isAction) HorizontalDivider()
                previousWasAction = isAction
                RowMenuEntry(item, recipes, onNotFound, onQuantity, onRecipe)
            }
        }
    }
}

@Composable
private fun RowMenuEntry(
    item: RowMenuItem,
    recipes: RecipeMenu,
    onNotFound: () -> Unit,
    onQuantity: () -> Unit,
    onRecipe: (entryId: String) -> Unit,
) {
    when (item) {
        RowMenuItem.NotFound -> {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shopping_action_not_found)) },
                onClick = onNotFound,
                modifier = Modifier.testTag(TAG_ROW_MENU_NOT_FOUND),
            )
        }

        RowMenuItem.Quantity -> {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shopping_menu_quantity)) },
                onClick = onQuantity,
                modifier = Modifier.testTag(TAG_ROW_MENU_QUANTITY),
            )
        }

        is RowMenuItem.Recipe -> {
            // Menu et recettes viennent du même état ; une entrée introuvable n'est simplement pas montrée.
            val entry = recipes.entries.firstOrNull { it.entryId == item.entryId } ?: return
            DropdownMenuItem(
                text = {
                    TwoLines(
                        stringResource(R.string.shopping_menu_recipe, entry.name),
                        listOfNotNull(entry.quantity.takeIf(String::isNotBlank), recipeDay(entry.date))
                            .joinToString(" · "),
                    )
                },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                onClick = { onRecipe(item.entryId) },
                modifier = Modifier.testTag(rowMenuRecipeTag(item.entryId)),
            )
        }

        is RowMenuItem.Recipes -> {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.shopping_menu_recipes, item.count)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                onClick = { onRecipe(item.entryId) },
                modifier = Modifier.testTag(TAG_ROW_MENU_RECIPES),
            )
        }

        RowMenuItem.Unavailable -> {
            DropdownMenuItem(
                text = {
                    TwoLines(
                        stringResource(R.string.shopping_menu_recipes_unavailable),
                        stringResource(R.string.shopping_menu_recipes_unavailable_detail),
                    )
                },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                onClick = {},
                enabled = false,
                modifier = Modifier.testTag(TAG_ROW_MENU_UNAVAILABLE),
            )
        }
    }
}

/** Libellé d'entrée de menu sur deux lignes : titre, puis détail atténué. */
@Composable
private fun TwoLines(
    title: String,
    detail: String,
) {
    Column {
        Text(title)
        if (detail.isNotBlank()) {
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Actions TalkBack des recettes (#181), après celles de la ligne : « Recette Ratatouille » par recette, ou
 * « Recettes » au-delà de trois. L'entrée inactive hors connexion n'en donne pas.
 */
@Composable
internal fun recipeAccessibilityActions(
    row: ShoppingRow,
    menu: RowMenu,
    recipes: RecipeMenu,
    actions: ShoppingActions,
): List<CustomAccessibilityAction> {
    val grouped = stringResource(R.string.shopping_action_recipes)
    val names = recipes.entries.associate { it.entryId to it.name }
    val resources = LocalContext.current.resources
    return menu.accessibilityActions.mapNotNull { item ->
        when (item) {
            is RowMenuItem.Recipe -> {
                CustomAccessibilityAction(
                    resources.getString(R.string.shopping_action_recipe, names[item.entryId].orEmpty()),
                ) {
                    actions.onOpenRecipe(row.id, item.entryId).let { true }
                }
            }

            is RowMenuItem.Recipes -> {
                CustomAccessibilityAction(grouped) { actions.onOpenRecipe(row.id, item.entryId).let { true } }
            }

            else -> {
                null
            }
        }
    }
}
