package fr.parcourses.feature.shopping

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.ListSurface
import fr.parcourses.core.designsystem.ListSurfaceTheme
import fr.parcourses.core.designsystem.NoticeCard
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.feature.shopping.recipes.ListRecipe
import fr.parcourses.feature.shopping.recipes.RecipeSheet
import fr.parcourses.feature.shopping.recipes.RecipeSheetTarget
import fr.parcourses.feature.shopping.recipes.recipeSheet
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Corps de la feuille de recette (#181), fourni par l'app : le composant de recette commun avec l'écran Menus
 * (`RecipeDetail`, mode lecture seule), avec [lead] (carte « Pour cette recette » et puces « Aussi dans ») en tête et
 * les ingrédients [highlighted] (index dans `recipeIngredient`) marqués.
 */
typealias RecipeContent = @Composable (
    recipe: ListRecipe,
    highlighted: List<Int>,
    containerColor: Color,
    lead: @Composable () -> Unit,
    close: () -> Unit,
) -> Unit

/** Corps de la feuille : celui de l'app, ou un rendu minimal (tests de ce module). */
val LocalRecipeContent =
    staticCompositionLocalOf<RecipeContent> {
        {
            recipe,
            _,
            _,
            lead,
            close,
            ->
            PlainRecipe(recipe, lead, close)
        }
    }

@Composable
private fun PlainRecipe(
    recipe: ListRecipe,
    lead: @Composable () -> Unit,
    close: () -> Unit,
) {
    Column(Modifier.padding(horizontal = TicketDimens.spaceM)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                recipe.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = close) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.shopping_recipe_close))
            }
        }
        lead()
    }
}

/**
 * Feuille de recette posée sur le mode courses (#181) : aucune navigation, le `ShoppingViewModel` et la visite
 * restent en place. Partiellement dépliée, ou directement en grand avec un texte agrandi. Le retour (prédictif
 * compris) la referme sans quitter le mode courses.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeSheetHost(
    state: ShoppingUiState,
    actions: ShoppingActions,
) {
    val open = state.openRecipe() ?: return
    val target = open.target
    val large = LocalDensity.current.fontScale >= LARGE_FONT
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = large)
    val content = LocalRecipeContent.current
    // Même fond pour la poignée de la feuille et les bandes floutées de son contenu.
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ModalBottomSheet(
        onDismissRequest = actions.onCloseRecipe,
        sheetState = sheetState,
        containerColor = containerColor,
        modifier = Modifier.testTag(TAG_RECIPE_SHEET),
    ) {
        ListSurface(theme = ListSurfaceTheme.Ticket) {
            content(
                open.recipe,
                open.sheet.entry.ingredientIndexes,
                containerColor,
                {
                    ListSurface {
                        RecipeUseCard(
                            open.sheet,
                            open.row,
                            onSelect = { actions.onOpenRecipe(target.itemId, it) },
                        )
                    }
                },
                actions.onCloseRecipe,
            )
        }
    }
}

/** Ce que montre la feuille ouverte : cible, contenu, recette et ligne de l'article. */
private data class OpenRecipe(
    val target: RecipeSheetTarget,
    val sheet: RecipeSheet,
    val recipe: ListRecipe,
    val row: ShoppingRow,
)

/** Feuille ouverte, si l'article et sa recette sont encore là ; `null` sinon. */
private fun ShoppingUiState.openRecipe(): OpenRecipe? =
    recipeSheet?.let { target ->
        val row = (toBuy + basket + notFound).firstOrNull { it.id == target.itemId }
        val recipe = listRecipes?.recipe(target.entryId)
        recipeSheet(listRecipes, target.itemId, target.entryId)?.let { sheet ->
            if (row != null && recipe != null) OpenRecipe(target, sheet, recipe, row) else null
        }
    }

/**
 * Carte « Pour cette recette » : la part de cette recette dans la ligne, en grand ; puis la quantité de la ligne et,
 * si elle est fusionnée, les autres recettes. Puces « Aussi dans » : une par autre recette, qui la remplace.
 */
@Composable
internal fun RecipeUseCard(
    sheet: RecipeSheet,
    row: ShoppingRow,
    onSelect: (entryId: String) -> Unit,
) {
    val headline = stringResource(R.string.shopping_recipe_use, sheet.entry.quantity, partitive(row.label))
    val detail =
        listOfNotNull(
            row.quantity?.let { stringResource(R.string.shopping_recipe_in_list, it) },
            sheet.others
                .takeIf { it.isNotEmpty() }
                ?.let { others ->
                    stringResource(R.string.shopping_recipe_rest, others.joinToString(", ") { it.name })
                },
        ).joinToString(" · ")
    val title = stringResource(R.string.shopping_recipe_for_this)
    Column(Modifier.fillMaxWidth().padding(vertical = TicketDimens.spaceXs)) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(TicketDimens.radius * 2),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(TAG_RECIPE_USE_CARD)
                    .clearAndSetSemantics {
                        contentDescription =
                            listOf("$title : $headline", detail).filter(String::isNotBlank).joinToString(", ")
                    },
        ) {
            Column(Modifier.padding(TicketDimens.spaceM), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (sheet.others.isNotEmpty()) {
            Text(
                stringResource(R.string.shopping_recipe_also_in),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = TicketDimens.spaceS).semantics { heading() },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs)) {
                sheet.others.forEach { other ->
                    AssistChip(
                        onClick = { onSelect(other.entryId) },
                        label = { Text("${other.name} · ${other.quantity}") },
                        modifier = Modifier.testTag(recipeChipTag(other.entryId)),
                    )
                }
            }
        }
    }
}

/** « de tomates », « d’huile d’olive » : article partitif devant le libellé de l'article, en minuscule. */
internal fun partitive(label: String): String {
    val lower = label.trim().replaceFirstChar { it.lowercase(Locale.FRENCH) }
    val elides = lower.firstOrNull()?.lowercaseChar()?.let { it in ELIDING } == true
    return if (elides) "d’$lower" else "de $lower"
}

private const val ELIDING = "aàâäeéèêëiîïoôöuùûüyh"

/** « mardi 9 déc. » : jour du repas dans le menu d'appui long. */
internal fun recipeDay(date: String): String? =
    runCatching { LocalDate.parse(date).format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH)) }.getOrNull()

/** Astuce unique (#181), comme celle de la quantité (#110) : discrète, en tête du ticket, à fermer pour toujours. */
@Composable
internal fun RecipeTip(onDismiss: () -> Unit) {
    NoticeCard(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
            .testTag(TAG_RECIPE_TIP),
        caution = false,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = Ticket.colors.ink)
            Column(Modifier.weight(1f).padding(horizontal = TicketDimens.spaceXs)) {
                Text(
                    stringResource(R.string.shopping_recipe_tip_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = Ticket.colors.ink,
                )
                Text(
                    stringResource(R.string.shopping_recipe_tip),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ticket.colors.ink,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.testTag(TAG_RECIPE_TIP_CLOSE)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = stringResource(R.string.shopping_recipe_tip_close),
                    tint = Ticket.colors.inkMuted,
                )
            }
        }
    }
}

private const val LARGE_FONT = 1.3f

internal const val TAG_RECIPE_SHEET = "shopping-recipe-sheet"
internal const val TAG_RECIPE_USE_CARD = "shopping-recipe-use"
internal const val TAG_RECIPE_TIP = "shopping-recipe-tip"
internal const val TAG_RECIPE_TIP_CLOSE = "shopping-recipe-tip-close"
internal const val TAG_ROW_MENU_RECIPE = "shopping-row-menu-recipe"
internal const val TAG_ROW_MENU_RECIPES = "shopping-row-menu-recipes"
internal const val TAG_ROW_MENU_UNAVAILABLE = "shopping-row-menu-unavailable"

internal fun recipeChipTag(entryId: String) = "shopping-recipe-chip-$entryId"

internal fun rowMenuRecipeTag(entryId: String) = "$TAG_ROW_MENU_RECIPE-$entryId"
