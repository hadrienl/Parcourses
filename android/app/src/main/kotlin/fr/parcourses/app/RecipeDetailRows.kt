package fr.parcourses.app

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// Lignes, en-tête et carte de fin de la recette en cuisine (#184).

@Composable
internal fun RecipeHeader(
    recipe: RecipeView,
    progress: RecipeProgress,
    cooking: Boolean,
    restart: () -> Unit,
    close: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = TicketDimens.spaceM, end = 4.dp, bottom = TicketDimens.spaceXs)) {
        Column(Modifier.weight(1f)) {
            Text(
                recipe.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                listOfNotNull(
                    recipe.date
                        ?.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH))
                        ?.replaceFirstChar { it.titlecase(Locale.FRENCH) },
                    recipe.servings?.let { stringResource(R.string.recipe_servings, formatServings(it)) }
                        ?: stringResource(R.string.recipe_servings_unknown),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            RecipeTimeChips(recipe.times)
            if (cooking) ProgressLine(recipe, progress)
        }
        if (cooking) {
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.testTag(TAG_RECIPE_MORE)) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.recipe_more))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recipe_restart)) },
                        onClick = {
                            menu = false
                            restart()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.recipe_local_only)) },
                        onClick = {},
                        enabled = false,
                    )
                }
            }
        }
        IconButton(onClick = close) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.recipe_close))
        }
    }
}

private fun formatServings(value: Double) = NumberFormat.getNumberInstance(Locale.FRENCH).format(value)

/** « Ingrédients 3/6 · barre · Étapes 2/6 ». */
@Composable
internal fun ProgressLine(
    recipe: RecipeView,
    progress: RecipeProgress,
) {
    val steps = recipe.steps.size
    Row(
        Modifier.padding(top = 6.dp).testTag(TAG_RECIPE_PROGRESS),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(
            stringResource(
                R.string.recipe_ingredients_count,
                progress.checkedIngredients.size,
                recipe.ingredients.size,
            ),
            style = MaterialTheme.typography.labelMedium,
        )
        LinearProgressIndicator(
            progress = { if (steps == 0) 0f else progress.checkedSteps.size.toFloat() / steps },
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Text(
            stringResource(R.string.recipe_steps_count, progress.checkedSteps.size, steps),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun SectionHeader(
    title: String,
    count: Int?,
    total: Int,
    a11y: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = TicketDimens.spaceM, bottom = 4.dp)
            .clearAndSetSemantics {
                heading()
                contentDescription = if (count != null) a11y else title
            },
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            Text(
                stringResource(R.string.recipe_section_count, count, total),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Toute la ligne est l'interrupteur (48 dp au moins), rôle Case à cocher pour TalkBack. */
private fun Modifier.checkRow(
    checked: Boolean,
    onToggle: (() -> Unit)?,
) = if (onToggle == null) {
    this
} else {
    toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
}

@Composable
internal fun IngredientRow(
    name: String,
    quantity: String,
    spoken: String,
    checked: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Ingrédient consulté depuis la liste (#181) : graisse et repère « ▸ », pas la seule couleur.
    val weight = if (highlighted) FontWeight.Bold else null
    val nameText = @Composable {
        Text(
            if (highlighted) "▸ $name" else name,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = weight,
            color = if (checked) muted else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (checked) TextDecoration.LineThrough else null,
        )
    }
    val quantityText = @Composable {
        Text(
            quantity,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = weight,
            color = if (highlighted) MaterialTheme.colorScheme.onSurface else muted,
        )
    }
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (highlighted) {
                    Modifier.background(accent.copy(alpha = 0.10f), RoundedCornerShape(TicketDimens.radius))
                } else {
                    Modifier
                },
            ).heightIn(min = TicketDimens.touchMin)
            .checkRow(checked, onToggle)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onToggle != null) {
            Checkbox(checked = checked, onCheckedChange = null)
            Spacer(Modifier.width(TicketDimens.spaceS))
        }
        // Texte agrandi : la quantité passe sous le nom.
        if (LocalDensity.current.fontScale >= LARGE_FONT) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                nameText()
                quantityText()
            }
        } else {
            Box(Modifier.weight(1f)) { nameText() }
            Spacer(Modifier.width(TicketDimens.spaceXs))
            quantityText()
        }
    }
}

private const val LARGE_FONT = 1.3f

@Composable
internal fun StepRow(
    number: Int,
    total: Int,
    text: String,
    done: Boolean,
    current: Boolean,
    onToggle: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(TicketDimens.radius * 2)
    val spoken =
        if (current) {
            stringResource(R.string.recipe_current_step_a11y, number, total, text)
        } else {
            stringResource(R.string.recipe_step_a11y, number, total, text)
        }
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .then(
                if (current) {
                    Modifier
                        .background(accent.copy(alpha = 0.10f), shape)
                        .border(2.dp, accent, shape)
                } else {
                    Modifier
                },
            ).heightIn(min = TicketDimens.touchMin)
            .checkRow(done, onToggle)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(TicketDimens.spaceXs)
            .alpha(if (done) DONE_ALPHA else 1f),
    ) {
        if (onToggle != null) {
            Checkbox(checked = done, onCheckedChange = null)
            Spacer(Modifier.width(TicketDimens.spaceXs))
        }
        Column(Modifier.weight(1f).padding(top = if (onToggle != null) 12.dp else 0.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.recipe_step, number),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (current) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (current) {
                    Spacer(Modifier.width(TicketDimens.spaceXs))
                    Surface(color = accent, contentColor = MaterialTheme.colorScheme.onPrimary, shape = shape) {
                        Text(
                            stringResource(R.string.recipe_current),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text,
                style = if (current) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
                fontWeight = if (current) FontWeight.Medium else null,
            )
        }
    }
}

@Composable
internal fun FinishedCard(restart: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(TicketDimens.radius * 2),
        modifier = Modifier.fillMaxWidth().padding(vertical = TicketDimens.spaceS).testTag(TAG_RECIPE_FINISHED),
    ) {
        Column(Modifier.padding(TicketDimens.spaceM), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Annoncé par TalkBack dès qu'elle apparaît, à la dernière coche.
            Text(
                stringResource(R.string.recipe_finished),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text(stringResource(R.string.recipe_enjoy))
            Text(stringResource(R.string.recipe_finished_note), style = MaterialTheme.typography.bodySmall)
            Button(onClick = restart, modifier = Modifier.heightIn(min = TicketDimens.touchMin)) {
                Text(stringResource(R.string.recipe_restart))
            }
        }
    }
}

/** L'écran reste allumé pendant qu'on cuisine (même mécanisme que le mode courses). */
@Composable
internal fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

/** Opacité d'une étape faite : atténuée, pas barrée, pour pouvoir la relire. */
private const val DONE_ALPHA = 0.5f
