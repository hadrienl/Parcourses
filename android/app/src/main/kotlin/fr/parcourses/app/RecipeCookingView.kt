package fr.parcourses.app

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.StepPhase
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.feature.lists.CookingIngredientRow
import fr.parcourses.feature.lists.CookingStepRow
import fr.parcourses.feature.lists.MenuWeek
import fr.parcourses.feature.lists.RecipeDoneView
import fr.parcourses.feature.lists.RecipeHeader
import fr.parcourses.feature.lists.RecipeRowPlace
import fr.parcourses.feature.lists.RecipeSectionTitle
import fr.parcourses.feature.lists.RecipeStepBar
import fr.parcourses.feature.lists.UpNextCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Durée du bandeau « Coches effacées · Annuler » (conception §4.2). */
private const val UNDO_MILLIS = 5_000L

/**
 * Ce que la recette en cuisine reçoit de l'écran qui l'ouvre : plat suivant du calendrier ([upNext]), ouvert par
 * [onOpen] à la place de celui-ci, et libellé du retour. [photosReady] : photos des ingrédients décodées.
 */
internal data class RecipeKitchen(
    val upNext: MenuEntry? = null,
    val today: LocalDate = LocalDate.now(),
    val photosReady: Boolean = false,
    val backTitle: String = "Retour au menu",
    val onOpen: (MenuEntry) -> Unit = {},
)

/**
 * Recette en cuisine au style Marché (#202, lot 3 ; Android #226) : en-tête, une case par ingrédient et par étape,
 * minuteur sous son étape (#229), barre « Précédente » / « Étape faite », fin de recette. Écran allumé tant que la
 * recette est ouverte et pas terminée (#184).
 */
@Composable
internal fun RecipeCookingView(
    recipe: RecipeView,
    store: RecipeProgressStore,
    kitchen: RecipeKitchen,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) = KitchenTheme {
    val cooking = remember(recipe.entryId, recipe.revision, store) { RecipeCooking(recipe, store) }
    KeepScreenOn(enabled = !cooking.finished)
    // Plat suivant ouvert à la place de celui-ci : la liste repart du haut.
    val listState = remember(recipe.entryId) { LazyListState() }
    val snackbar = remember(recipe.entryId) { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val restart = rememberRestart(cooking, snackbar, scope)
    val reducedMotion = Ticket.accessibility.reducedMotion
    val resources = LocalResources.current
    // Après la barre, le focus reste sur son bouton : la nouvelle étape en cours s'annonce d'elle-même.
    var announces by remember(recipe.entryId) { mutableStateOf(false) }
    val toggleStep = { index: Int, fromBar: Boolean ->
        announces = fromBar
        val body = resources.getString(R.string.recipe_timer_notification_body, index + 1, recipe.steps[index])
        val target = cooking.toggleStep(index, body)
        scope.launch { listState.bringIntoView(target, reducedMotion) }
        Unit
    }

    Surface(
        modifier.fillMaxWidth().testTag(TAG_RECIPE_DETAIL),
        color = Kitchen.colors.canvas,
        contentColor = Kitchen.colors.ink,
    ) {
        Column {
            CookingTopBar(recipe, canRestart = !cooking.progress.isEmpty, restart, close)
            if (cooking.timersNotify) RecipeTimerNotificationControls(cooking.progress.stepTimers.values)
            Box(Modifier.weight(1f)) {
                CookingList(recipe, cooking, kitchen, listState, announces, { toggleStep(it, false) }) {
                    RecipeEnd(kitchen, restart, close)
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(TicketDimens.spaceM))
            }
            if (!cooking.finished && recipe.steps.isNotEmpty()) {
                RecipeStepBar(
                    last = cooking.progress.checkedSteps.maxOrNull(),
                    current = cooking.current,
                    onToggle = { toggleStep(it, true) },
                )
            }
        }
    }
}

/** « Recommencer », avec « Annuler » pendant cinq secondes. */
@Composable
private fun rememberRestart(
    cooking: RecipeCooking,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
): () -> Unit {
    val cleared = stringResource(R.string.recipe_cleared)
    val undo = stringResource(R.string.recipe_undo)
    return {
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
}

/** Jour du plat, « Recommencer » et « Fermer ». Le nom de la recette est dans l'en-tête, sous sa vignette. */
@Composable
private fun CookingTopBar(
    recipe: RecipeView,
    canRestart: Boolean,
    restart: () -> Unit,
    close: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = TicketDimens.spaceM, end = TicketDimens.spaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            recipe.date
                ?.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH))
                ?.replaceFirstChar { it.titlecase(Locale.FRENCH) }
                .orEmpty(),
            style = Kitchen.Type.meta,
            color = Kitchen.colors.inkMuted,
            modifier = Modifier.weight(1f),
        )
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag(TAG_RECIPE_MORE)) {
                Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.recipe_more))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recipe_restart)) },
                    enabled = canRestart,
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
        IconButton(onClick = close) {
            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.recipe_close))
        }
    }
}

@Composable
private fun CookingList(
    recipe: RecipeView,
    cooking: RecipeCooking,
    kitchen: RecipeKitchen,
    listState: LazyListState,
    announces: Boolean,
    toggleStep: (Int) -> Unit,
    end: @Composable () -> Unit,
) {
    val progress = cooking.progress
    val names = recipe.ingredients.map { it.text("name") }
    val ingredientsTitle = stringResource(R.string.recipe_ingredients)
    val stepsTitle = stringResource(R.string.recipe_steps)
    val ingredientsA11y =
        stringResource(R.string.recipe_ingredients_heading_a11y, progress.checkedIngredients.size, names.size)
    val stepsA11y = stringResource(R.string.recipe_steps_heading_a11y, progress.checkedSteps.size, recipe.steps.size)
    val alertsOff = cooking.timersNotify && !stepAlertsEnabled()
    LazyColumn(
        state = listState,
        contentPadding =
            PaddingValues(
                start = TicketDimens.spaceM,
                end = TicketDimens.spaceM,
                bottom = TicketDimens.spaceM,
            ),
    ) {
        item(key = "header") {
            val photos = if (kitchen.photosReady) DishPhotos.photos(names) else emptyList()
            RecipeHeader(recipe.name, photos, recipe.times, recipe.servings)
        }
        item(key = "ingredients") {
            RecipeSectionTitle(ingredientsTitle, progress.checkedIngredients.size, names.size, ingredientsA11y)
        }
        recipe.ingredients.forEachIndexed { index, ingredient ->
            item(key = "i$index") {
                CookingIngredientRow(
                    name = names[index],
                    quantity = recipe.quantity(ingredient),
                    spoken = "${names[index]}, ${recipe.quantity(ingredient, spoken = true)}",
                    checked = index in progress.checkedIngredients,
                    place = RecipeRowPlace.of(index, names.size),
                    onToggle = { cooking.toggleIngredient(index) },
                    modifier = Modifier.testTag(recipeIngredientTag(index)),
                )
            }
        }
        item(key = "steps") {
            RecipeSectionTitle(stepsTitle, progress.checkedSteps.size, recipe.steps.size, stepsA11y)
        }
        if (recipe.steps.isEmpty()) item(key = "none") { Text(stringResource(R.string.recipe_no_steps)) }
        cookingSteps(recipe, cooking, announces, alertsOff, toggleStep)
        if (cooking.finished) {
            item(key = "finished") {
                Column {
                    RecipeDoneView(
                        checkedIngredients = progress.checkedIngredients.size,
                        ingredients = names.size,
                        steps = recipe.steps.size,
                        minutes = recipe.times.activeMinutes,
                        modifier = Modifier.testTag(TAG_RECIPE_FINISHED),
                    )
                    end()
                }
            }
        }
    }
}

/** Étapes, chacune suivie de son minuteur (#229) : hors de la case, il se lit et se touche à part. */
private fun LazyListScope.cookingSteps(
    recipe: RecipeView,
    cooking: RecipeCooking,
    announces: Boolean,
    alertsOff: Boolean,
    toggleStep: (Int) -> Unit,
) = recipe.steps.forEachIndexed { index, text ->
    item(key = "s$index") {
        val current = index == cooking.current
        val announced =
            if (current &&
                announces
            ) {
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            } else {
                Modifier
            }
        val timer = cooking.progress.stepTimers[index]
        CookingStepRow(
            number = index + 1,
            total = recipe.steps.size,
            text = text,
            phase =
                when {
                    index in cooking.progress.checkedSteps -> StepPhase.Done
                    current -> StepPhase.Current
                    else -> StepPhase.Upcoming
                },
            place = RecipeRowPlace.of(index, recipe.steps.size),
            onToggle = { toggleStep(index) },
            modifier = Modifier.testTag(recipeStepTag(index)).then(announced),
            below = timer?.let { { RecipeStepTimerBar(it, index + 1, alertsOff = alertsOff) } },
        )
    }
}

/** Suite de la recette terminée : plat suivant, retour, « Recommencer ». */
@Composable
private fun RecipeEnd(
    kitchen: RecipeKitchen,
    restart: () -> Unit,
    close: () -> Unit,
) = Column(
    Modifier.padding(top = TicketDimens.spaceM),
    verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
) {
    kitchen.upNext?.let { next ->
        UpNextCard(
            MenuWeek.upNextTitle(next, kitchen.today),
            next,
            kitchen.photosReady,
            onOpen = { kitchen.onOpen(next) },
        )
    }
    KitchenButton(kitchen.backTitle, onClick = close, modifier = Modifier.fillMaxWidth())
    KitchenButton(
        stringResource(R.string.recipe_restart),
        onClick = restart,
        kind = KitchenButtonKind.Tonal,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Lignes de la LazyColumn avant les étapes, hors ingrédients : en-tête et deux titres de section. */
private const val ROWS_BEFORE_STEPS = 3

internal fun RecipeView.stepItemIndex(step: Int) = ingredients.size + ROWS_BEFORE_STEPS + step

internal fun RecipeView.finishItemIndex() = stepItemIndex(steps.size)

/**
 * Fait apparaître la ligne [target], nouvelle étape en cours ou fin de recette ; saut direct en mouvement réduit.
 * Mesurée une fois la coche affichée : le minuteur qui s'ouvre sous l'étape cochée (#229) la pousse vers le bas. Une
 * ligne en partie visible ne défile que du nécessaire, pour garder ce minuteur à l'écran.
 */
private suspend fun LazyListState.bringIntoView(
    target: Int,
    reducedMotion: Boolean,
) {
    repeat(FRAMES_TO_LAYOUT) { withFrameNanos {} }
    val row = layoutInfo.visibleItemsInfo.find { it.index == target }
    if (row == null) {
        val offset = offsetFromBottom(target)
        if (reducedMotion) scrollToItem(target, offset) else animateScrollToItem(target, offset)
        return
    }
    val above = row.offset - layoutInfo.viewportStartOffset
    val below = row.offset + row.size - (layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding)
    // Ligne plus haute que l'écran : son début d'abord.
    val delta = if (above < 0) above else below.coerceIn(0, above)
    if (delta == 0) return
    if (reducedMotion) scrollBy(delta.toFloat()) else animateScrollBy(delta.toFloat())
}

/**
 * Décalage qui pose la ligne [target], hors de l'écran, au bas de celui-ci : le minuteur qui vient de s'ouvrir juste
 * au-dessus reste visible. Zéro (en haut) si elle est plus haut dans la liste. Sa taille n'est connue qu'affichée : la
 * liste y va et en revient dans la même image, sans rien dessiner. La fin de recette, dernière ligne, se cale seule.
 */
private suspend fun LazyListState.offsetFromBottom(target: Int): Int {
    if (target < firstVisibleItemIndex || target == layoutInfo.totalItemsCount - 1) return 0
    val index = firstVisibleItemIndex
    val offset = firstVisibleItemScrollOffset
    scrollToItem(target)
    val size = layoutInfo.visibleItemsInfo.find { it.index == target }?.size ?: 0
    val room = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding - layoutInfo.viewportStartOffset
    scrollToItem(index, offset)
    return (size - room).coerceAtMost(0)
}

/** La première image recompose et mesure la liste, la seconde la lit. */
private const val FRAMES_TO_LAYOUT = 2
