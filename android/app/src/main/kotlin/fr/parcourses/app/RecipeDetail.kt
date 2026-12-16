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
import androidx.compose.ui.platform.LocalResources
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
import fr.parcourses.core.model.RecipeTimes
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Usage du composant de recette : en cuisine (cases) ou depuis la liste de courses (#181, lecture seule). */
internal enum class RecipeDetailMode { Cooking, Shopping }

internal const val TAG_RECIPE_DETAIL = "recipe_detail"
internal const val TAG_RECIPE_FINISHED = "recipe_finished"
internal const val TAG_RECIPE_MORE = "recipe_more"
internal const val TAG_RECIPE_PROGRESS = "recipe_progress"

internal fun recipeIngredientTag(index: Int) = "recipe_ingredient_$index"

internal fun recipeStepTag(index: Int) = "recipe_step_$index"

/** Durée du bandeau « Coches effacées · Annuler » (conception §4.2). */
private const val UNDO_MILLIS = 5_000L

private val TIMER_PADDING = Modifier.padding(horizontal = TicketDimens.spaceXs)

private val UNITS =
    mapOf("GRM" to "g", "KGM" to "kg", "MLT" to "ml", "CLT" to "cl", "LTR" to "l", "C62" to "pièce(s)")

// Unités lues en toutes lettres par TalkBack : « 500 grammes » plutôt que « 500 g ».
private val SPOKEN_UNITS =
    mapOf(
        "GRM" to "grammes",
        "KGM" to "kilogrammes",
        "MLT" to "millilitres",
        "CLT" to "centilitres",
        "LTR" to "litres",
        "C62" to "pièce(s)",
    )

/** Recette d'une entrée du calendrier, lue dans le JSON du cache des menus. */
internal class RecipeView(
    entry: JsonObject,
) {
    val entryId = entry.text("id")
    val revision = entry.text("revision").toLongOrNull() ?: 1L
    private val recipe = entry["recipe"] as? JsonObject ?: JsonObject(emptyMap())
    val name = recipe.text("name")
    val servings = entry.text("servings").toDoubleOrNull()
    val date = runCatching { LocalDate.parse(entry.text("date")) }.getOrNull()
    val ingredients = recipe.rows("recipeIngredient")
    val steps = recipe.rows("recipeInstructions").map { it.text("text") }

    /** Temps de préparation, de cuisson et avant de passer à table (#225). */
    val times = RecipeTimes.of(recipe)

    /** Quantité pour les parts du repas, affichée puis lue par TalkBack. */
    fun quantity(
        ingredient: JsonObject,
        spoken: Boolean = false,
    ): String {
        val amount = (ingredient.text("value").toDoubleOrNull() ?: 0.0) * (servings ?: 1.0)
        val number = NumberFormat.getNumberInstance(Locale.FRENCH).format(amount)
        val unit = (if (spoken) SPOKEN_UNITS else UNITS)[ingredient.text("unitCode")].orEmpty()
        return "$number $unit".trim()
    }
}

/** Feuille dépliée de l'écran Menus, à la place de l'ancienne boîte de dialogue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeDetailSheet(
    entry: JsonObject,
    store: RecipeProgressStore,
    close: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = close, sheetState = sheetState) {
        RecipeDetail(entry, RecipeDetailMode.Cooking, store, close, Modifier.fillMaxHeight())
    }
}

/** État de la recette ouverte en cuisine : coches relues à l'ouverture, écrites à chaque toucher. */
internal class RecipeCooking(
    private val recipe: RecipeView,
    private val store: RecipeProgressStore?,
) {
    // Ouvrir la recette relit les coches ; une revision différente les efface.
    var progress by mutableStateOf(
        store?.progressFor(recipe.entryId, recipe.revision, recipe.steps)
            ?: RecipeProgress(recipe.entryId, recipe.revision),
    )
        private set

    val current get() = progress.currentStepIndex(recipe.steps.size)
    val finished get() = progress.isFinished(recipe.steps.size)
    val timersNotify get() = store?.supportsTimerNotifications == true

    fun toggleIngredient(index: Int) {
        store?.let { progress = it.toggleIngredient(recipe.entryId, recipe.revision, index) }
    }

    /** Coche ou décoche une étape ; rend la ligne à montrer ensuite (nouvelle étape en cours ou carte de fin). */
    fun toggleStep(
        index: Int,
        notificationBody: String,
    ): Int {
        val step = recipe.steps.getOrNull(index).orEmpty()
        val duration = RecipeStepDuration.seconds(null, step)
        store?.let {
            progress =
                it.toggleStep(recipe.entryId, recipe.revision, index, duration, recipe.name, notificationBody, step)
        }
        return current?.let(recipe::stepItemIndex) ?: recipe.finishItemIndex()
    }

    /** « Recommencer » : rend l'état d'avant pour « Annuler », `null` s'il n'y avait rien à effacer. */
    fun reset(): RecipeProgress? {
        val previous = store?.reset(recipe.entryId)
        progress = RecipeProgress(recipe.entryId, recipe.revision)
        return previous
    }

    fun restore(previous: RecipeProgress) {
        store?.restore(previous)
        progress = previous
    }
}

/**
 * Composant commun de recette (#184, repris par #181). En cuisine : une case par ingrédient et par étape,
 * étape en cours mise en avant, écran allumé tant que la recette est ouverte et pas terminée.
 * Depuis la liste de courses (#181) : lecture seule, [lead] (carte « Pour cette recette ») en tête de la liste et
 * ingrédients [highlighted] (index dans `recipeIngredient`) marqués par la graisse et « ▸ ».
 */
@Composable
internal fun RecipeDetail(
    entry: JsonObject,
    mode: RecipeDetailMode,
    store: RecipeProgressStore?,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Set<Int> = emptySet(),
    lead: (@Composable () -> Unit)? = null,
) {
    val recipe = remember(entry) { RecipeView(entry) }
    val cookingStore = store?.takeIf { mode == RecipeDetailMode.Cooking }
    val cooking = remember(recipe.entryId, recipe.revision, cookingStore) { RecipeCooking(recipe, cookingStore) }
    val enabled = cookingStore != null
    KeepScreenOn(enabled = enabled && !cooking.finished)

    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val cleared = stringResource(R.string.recipe_cleared)
    val undo = stringResource(R.string.recipe_undo)
    val restart: () -> Unit = {
        cooking.reset()?.let { previous ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result =
                    withTimeoutOrNull(UNDO_MILLIS) {
                        snackbar.showSnackbar(cleared, undo, duration = SnackbarDuration.Indefinite)
                    }
                if (result == null) snackbar.currentSnackbarData?.dismiss()
                if (result == SnackbarResult.ActionPerformed) cooking.restore(previous)
            }
        }
    }
    val resources = LocalResources.current
    val toggleStep: (Int) -> Unit = { index ->
        val body = resources.getString(R.string.recipe_timer_notification_body, index + 1, recipe.steps[index])
        val target = cooking.toggleStep(index, body)
        scope.launch { listState.bringIntoView(target, reducedMotion) }
    }

    Box(modifier.fillMaxWidth().testTag(TAG_RECIPE_DETAIL)) {
        Column {
            RecipeHeader(recipe, cooking.progress, enabled, restart, close)
            HorizontalDivider()
            if (cookingStore?.supportsTimerNotifications == true) {
                RecipeTimerNotificationControls(cooking.progress.stepTimers.values)
            }
            RecipeList(recipe, cooking, enabled, listState, toggleStep, restart, highlighted, lead)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(TicketDimens.spaceM))
    }
}

@Composable
private fun RecipeList(
    recipe: RecipeView,
    cooking: RecipeCooking,
    enabled: Boolean,
    listState: LazyListState,
    toggleStep: (Int) -> Unit,
    restart: () -> Unit,
    highlighted: Set<Int>,
    lead: (@Composable () -> Unit)?,
) {
    val progress = cooking.progress
    val consulted = stringResource(R.string.recipe_ingredient_consulted)
    val ingredientsA11y =
        stringResource(
            R.string.recipe_ingredients_heading_a11y,
            progress.checkedIngredients.size,
            recipe.ingredients.size,
        )
    val stepsA11y = stringResource(R.string.recipe_steps_heading_a11y, progress.checkedSteps.size, recipe.steps.size)
    val ingredientsTitle = stringResource(R.string.recipe_ingredients)
    val stepsTitle = stringResource(R.string.recipe_steps)
    val alertsOff = cooking.timersNotify && !stepAlertsEnabled()
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
    ) {
        // Mode liste seulement (pas de case) : la position des étapes de la cuisine ([stepItemIndex]) ne bouge pas.
        if (lead != null) item(key = "lead") { lead() }
        item(key = "ingredients") {
            SectionHeader(
                ingredientsTitle,
                progress.checkedIngredients.size.takeIf { enabled },
                recipe.ingredients.size,
                ingredientsA11y,
            )
        }
        recipe.ingredients.forEachIndexed { index, ingredient ->
            item(key = "i$index") {
                ConsultableIngredient(recipe, ingredient, index, cooking, enabled, index in highlighted, consulted)
            }
        }
        item(key = "steps") {
            SectionHeader(stepsTitle, progress.checkedSteps.size.takeIf { enabled }, recipe.steps.size, stepsA11y)
        }
        if (recipe.steps.isEmpty()) item(key = "none") { Text(stringResource(R.string.recipe_no_steps)) }
        recipe.steps.forEachIndexed { index, text ->
            item(key = "s$index") {
                Column {
                    StepRow(
                        number = index + 1,
                        total = recipe.steps.size,
                        text = text,
                        done = enabled && index in progress.checkedSteps,
                        current = enabled && index == cooking.current,
                        onToggle = if (enabled) ({ toggleStep(index) }) else null,
                        modifier = Modifier.testTag(recipeStepTag(index)),
                    )
                    progress.stepTimers[index]?.takeIf { enabled }?.let { timer ->
                        RecipeStepTimerBar(timer, index + 1, TIMER_PADDING, alertsOff)
                    }
                }
            }
        }
        if (enabled && cooking.finished) item(key = "finished") { FinishedCard(restart) }
    }
}

/** Ingrédient de la recette ; depuis la liste (#181), l'ingrédient consulté est marqué et lu comme tel. */
@Composable
private fun ConsultableIngredient(
    recipe: RecipeView,
    ingredient: JsonObject,
    index: Int,
    cooking: RecipeCooking,
    enabled: Boolean,
    isConsulted: Boolean,
    consulted: String,
) {
    IngredientRow(
        name = ingredient.text("name"),
        quantity = recipe.quantity(ingredient),
        spoken =
            listOfNotNull(
                ingredient.text("name"),
                recipe.quantity(ingredient, spoken = true),
                consulted.takeIf { isConsulted },
            ).joinToString(", "),
        checked = index in cooking.progress.checkedIngredients,
        onToggle = if (enabled) ({ cooking.toggleIngredient(index) }) else null,
        highlighted = isConsulted,
        modifier = Modifier.testTag(recipeIngredientTag(index)),
    )
}

// Position des lignes dans la LazyColumn : en-tête, ingrédients, en-tête, étapes, carte de fin.
internal fun RecipeView.stepItemIndex(step: Int) = ingredients.size + 2 + step

internal fun RecipeView.finishItemIndex() = stepItemIndex(steps.size)

/** Fait apparaître la nouvelle étape en cours si elle est hors de l'écran ; saut direct en mouvement réduit. */
private suspend fun LazyListState.bringIntoView(
    target: Int,
    reducedMotion: Boolean,
) {
    val visible = layoutInfo.visibleItemsInfo
    val fully =
        visible.any {
            it.index == target && it.offset >= layoutInfo.viewportStartOffset &&
                it.offset + it.size <= layoutInfo.viewportEndOffset
        }
    if (fully) return
    if (reducedMotion) scrollToItem(target) else animateScrollToItem(target)
}

@Composable
private fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}
