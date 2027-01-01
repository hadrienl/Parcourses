package fr.parcourses.app

import android.view.View
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenButton
import fr.parcourses.core.designsystem.KitchenButtonKind
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.StepPhase
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.withMargins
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Durée du bandeau « Coches effacées · Annuler » (conception §4.2). */
private const val UNDO_MILLIS = 5_000L

/**
 * Ce que la recette en cuisine reçoit de l'écran qui l'ouvre : plat suivant du calendrier ([upNext]), ouvert par
 * [onOpen] à la place de celui-ci, et libellé du retour. [photosReady] : photos des ingrédients décodées.
 * [place] : défilement gardé à la rotation. [stepTarget] : étape visée par une notification (#243), à montrer une fois
 * puis à oublier par [onStepShown]. [favorite] : cœur de la recette (#235), `null` sans compte des menus.
 */
internal data class RecipeKitchen(
    val upNext: MenuEntry? = null,
    val today: LocalDate = LocalDate.now(),
    val photosReady: Boolean = false,
    val backTitle: String = "Retour au menu",
    val onOpen: (MenuEntry) -> Unit = {},
    val place: RecipePlace? = null,
    val stepTarget: RecipeStepTarget? = null,
    val onStepShown: (RecipeStepTarget) -> Unit = {},
    val favorite: RecipeFavoriteControl? = null,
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
    val place = kitchen.place ?: remember(recipe.entryId) { RecipePlace() }
    val listState = place.list
    LaunchedEffect(place) { place.bringBack(cooking.current?.let(recipe::stepItemIndex)) }
    LaunchedEffect(place, cooking) { place.follow { cooking.current?.let(recipe::stepItemIndex) } }
    val snackbar = remember(recipe.entryId) { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val restart = rememberRestart(cooking, snackbar, scope)
    val reducedMotion = Ticket.accessibility.reducedMotion
    val resources = LocalResources.current
    val view = LocalView.current
    ShowStepTarget(recipe, kitchen, listState)
    val finishedHere = kitchen.favorite?.let { rememberFinish(recipe.entryId, cooking.finished, it) } == true
    val toggleStep = { index: Int, fromBar: Boolean ->
        val body = resources.getString(R.string.recipe_timer_notification_body, index + 1, recipe.steps[index])
        val target = cooking.toggleStep(index, body)
        cooking.announcement(recipe.steps, fromBar)?.let(view::announce)
        scope.launch { listState.bringIntoView(target, reducedMotion) }
        Unit
    }

    FloatingBarsScaffold(
        color = Kitchen.colors.canvas,
        scroll = listState,
        modifier = modifier.testTag(TAG_RECIPE_DETAIL),
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                CookingTopBar(recipe, kitchen.favorite, close)
                if (cooking.timersNotify) CookingTimerControls(cooking, snackbar, scope)
                // Un minuteur en cours pose déjà la sienne, qui vaut aussi pour le rappel : jamais deux à la fois.
                val timers = cooking.progress.stepTimers.values
                val timing = cooking.timersNotify && timers.any { it.endsAt > Instant.now() }
                RecipeFavoritePermissionPrompt(
                    pending = finishedHere && !timing && kitchen.favorite?.reminds == true,
                )
            }
        },
        bottomBar = {
            if (!cooking.finished && recipe.steps.isNotEmpty()) {
                RecipeStepBar(
                    last = cooking.progress.checkedSteps.maxOrNull(),
                    current = cooking.current,
                    onToggle = { toggleStep(it, true) },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(TicketDimens.spaceM)) },
    ) { bars ->
        CookingList(recipe, cooking, kitchen, listState, bars, { toggleStep(it, false) }) {
            if (cooking.finished) {
                RecipeEnd(kitchen, restart, close)
            } else {
                RecipeReset(enabled = !cooking.progress.isEmpty, restart)
            }
        }
    }
}

/** Autorisations des minuteurs en cours ; l'accès aux alarmes, une fois accordé, est confirmé au retour (#308). */
@Composable
private fun CookingTimerControls(
    cooking: RecipeCooking,
    snackbar: SnackbarHostState,
    scope: CoroutineScope,
) {
    val allowed = stringResource(R.string.recipe_alarm_permission_allowed)
    RecipeTimerNotificationControls(cooking.progress.stepTimers.values) {
        scope.launch { snackbar.showSnackbar(allowed) }
    }
}

/** Amène à l'étape visée par une notification (#243), et la dit. */
@Composable
private fun ShowStepTarget(
    recipe: RecipeView,
    kitchen: RecipeKitchen,
    listState: LazyListState,
) {
    val reducedMotion = Ticket.accessibility.reducedMotion
    val view = LocalView.current
    LaunchedEffect(kitchen.stepTarget) {
        val target = kitchen.stepTarget?.takeIf { it.recipeId == recipe.entryId } ?: return@LaunchedEffect
        try {
            target.step(recipe)?.let { step ->
                listState.bringIntoView(recipe.stepItemIndex(step), reducedMotion)
                view.announce("Étape ${step + 1} sur ${recipe.steps.size}. ${recipe.steps[step]}")
            }
        } finally {
            // Aussi quand un geste interrompt le défilement : la personne garde la main.
            kitchen.onStepShown(target)
        }
    }
}

/**
 * Annonce après une coche, comme iOS : la fin de la recette ; l'étape en cours si l'appui vient de la barre, où le
 * focus reste. Une étape cochée dans la liste se lit déjà sur place.
 */
private fun RecipeCooking.announcement(
    steps: List<String>,
    fromBar: Boolean,
): String? {
    val step = current
    return when {
        finished -> "Recette terminée. Bon appétit !"
        fromBar && step != null -> "Étape ${step + 1} sur ${steps.size} en cours. ${steps[step]}"
        else -> null
    }
}

/**
 * Une région active (`liveRegion`) ne suffit pas : TalkBack n'annonce pas toujours une ligne que le défilement vient
 * de faire entrer à l'écran.
 */
@Suppress("DEPRECATION")
internal fun View.announce(text: String) = announceForAccessibility(text)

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

/**
 * Nom de la recette en titre, jour du plat en sous-titre (#226, écart 14 : le titre de barre d'iOS), puis le
 * cœur des favoris (#235) et « Fermer ». Le nom reste en vue quand l'en-tête a défilé.
 */
@Composable
private fun CookingTopBar(
    recipe: RecipeView,
    favorite: RecipeFavoriteControl?,
    close: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = TicketDimens.spaceM, end = TicketDimens.spaceXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val day =
            recipe.date
                ?.format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.FRENCH))
                ?.replaceFirstChar { it.titlecase(Locale.FRENCH) }
        Column(Modifier.weight(1f).padding(vertical = TicketDimens.spaceXs).testTag(TAG_RECIPE_BAR_TITLE)) {
            Text(
                recipe.name,
                style = MaterialTheme.typography.titleMedium,
                color = Kitchen.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            day?.let { Text(it, style = Kitchen.Type.meta, color = Kitchen.colors.inkMuted) }
        }
        favorite?.let { RecipeFavoriteButton(it) }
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
    bars: PaddingValues,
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
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = bars.withMargins(horizontal = TicketDimens.spaceM, bottom = TicketDimens.spaceM),
    ) {
        item(key = "header") {
            val photos = if (kitchen.photosReady) DishPhotos.photos(names) else emptyList()
            val context = LocalContext.current
            val localPhoto by produceState<android.graphics.Bitmap?>(null, recipe.entryId, recipe.isFavoriteCopy) {
                value = null
                if (recipe.isFavoriteCopy) {
                    value =
                        withContext(Dispatchers.IO) {
                            RecipePhotoStore.image(context, recipe.entryId)
                        }
                }
            }
            RecipeHeader(
                recipe.name,
                photos,
                recipe.times,
                recipe.servings,
                image = recipe.image,
                localPhoto =
                    localPhoto?.let { bitmap ->
                        { Image(bitmap.asImageBitmap(), recipe.name, Modifier.fillMaxWidth()) }
                    },
            )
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
                    image = ingredient.menuImage(),
                    modifier = Modifier.testTag(recipeIngredientTag(index)),
                )
            }
        }
        item(key = "steps") {
            RecipeSectionTitle(stepsTitle, progress.checkedSteps.size, recipe.steps.size, stepsA11y)
        }
        if (recipe.steps.isEmpty()) item(key = "none") { Text(stringResource(R.string.recipe_no_steps)) }
        cookingSteps(recipe, cooking, alertsOff, toggleStep)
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
        } else {
            // Même place que la carte de fin ([finishItemIndex]).
            item(key = "reset") { end() }
        }
    }
}

/** Étapes, chacune suivie de son minuteur (#229) : hors de la case, il se lit et se touche à part. */
private fun LazyListScope.cookingSteps(
    recipe: RecipeView,
    cooking: RecipeCooking,
    alertsOff: Boolean,
    toggleStep: (Int) -> Unit,
) = recipe.steps.forEachIndexed { index, text ->
    item(key = "s$index") {
        val current = index == cooking.current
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
            modifier = Modifier.testTag(recipeStepTag(index)),
            photo = recipe.stepImages[index]?.let { { StepPhoto(index, it, Modifier.padding(TicketDimens.spaceXs)) } },
            below = timer?.let { { RecipeStepTimerBar(it, index + 1, alertsOff = alertsOff) } },
        )
    }
}

/** « Recommencer » en cours de recette, sous les étapes (#235) : toujours présent, désactivé sans coche. */
@Composable
private fun RecipeReset(
    enabled: Boolean,
    restart: () -> Unit,
) = Column(
    Modifier.padding(top = TicketDimens.spaceM),
    verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
) {
    KitchenButton(
        stringResource(R.string.recipe_restart),
        onClick = restart,
        kind = KitchenButtonKind.Tonal,
        enabled = enabled,
        onClickLabel = stringResource(R.string.recipe_restart_hint),
        modifier = Modifier.fillMaxWidth().testTag(TAG_RECIPE_RESET),
    )
    Text(stringResource(R.string.recipe_local_only), style = Kitchen.Type.meta, color = Kitchen.colors.inkMuted)
}

/** Suite de la recette terminée : plat suivant, favoris, retour, « Recommencer ». */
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
    kitchen.favorite?.let { RecipeFinishedFavorite(it) }
    KitchenButton(kitchen.backTitle, onClick = close, modifier = Modifier.fillMaxWidth())
    KitchenButton(
        stringResource(R.string.recipe_restart),
        onClick = restart,
        kind = KitchenButtonKind.Tonal,
        modifier = Modifier.fillMaxWidth(),
    )
}

internal const val TAG_RECIPE_RESET = "recipe.reset"
internal const val TAG_RECIPE_BAR_TITLE = "recipeBarTitle"
