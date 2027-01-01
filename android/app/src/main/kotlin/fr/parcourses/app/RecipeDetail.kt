package fr.parcourses.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.MenuImageView
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.withMargins
import fr.parcourses.core.model.RecipeTimes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/** Usage du composant de recette : en cuisine (cases) ou depuis la liste de courses (#181, lecture seule). */
internal enum class RecipeDetailMode { Cooking, Shopping }

internal const val TAG_RECIPE_DETAIL = "recipe_detail"
internal const val TAG_RECIPE_FINISHED = "recipe_finished"

internal fun recipeIngredientTag(index: Int) = "recipe_ingredient_$index"

internal fun recipeStepTag(index: Int) = "recipe_step_$index"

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
    val isFavoriteCopy = entry.text("calendar_id") == fr.parcourses.core.model.MenuFavorite.NO_CALENDAR
    val revision = entry.text("revision").toLongOrNull() ?: 1L
    private val recipe = entry["recipe"] as? JsonObject ?: JsonObject(emptyMap())
    val name = recipe.text("name")
    val servings = entry.text("servings").toDoubleOrNull()
    val date = runCatching { LocalDate.parse(entry.text("date")) }.getOrNull()
    val ingredients = recipe.rows("recipeIngredient")
    val steps = recipe.rows("recipeInstructions").map { it.text("text") }

    /** Photo du plat et photos des étapes (#182), `null` là où la recette n'en donne pas. */
    val image = recipe.menuImage()
    val stepImages = recipe.rows("recipeInstructions").map { it.menuImage() }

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

/** Ce qui peut refermer la feuille de la recette, voir [RecipeDetailSheet]. */
@OptIn(ExperimentalMaterial3Api::class)
@Stable
private class RecipeSheetGate {
    /** Arrivée en haut une première fois, ou refermée par Retour. */
    var closable by mutableStateOf(false)

    /** Fermetures refusées pendant la montée : la feuille redescend peut-être. */
    var refusals by mutableIntStateOf(0)
        private set

    fun allows(value: SheetValue): Boolean {
        val allowed = value != SheetValue.Hidden || closable
        if (!allowed) refusals++
        return allowed
    }
}

/**
 * Feuille dépliée de la recette en cuisine, ouverte depuis l'accueil, les menus ou le carnet.
 *
 * Un geste pendant qu'elle monte ne la referme pas (#258) : Material prend pour une fermeture l'appui sur le voile
 * encore découvert, la montée interrompue par un défilement, et le geste vers le haut quand la feuille dépasse un
 * instant sa place. Une fermeture refusée la ramène à son état d'avant, « fermée » : la montée est donc relancée.
 * Retour et « Fermer » la referment toujours ; une fois en haut, le glissement et le voile aussi.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecipeDetailSheet(
    entry: JsonObject,
    store: RecipeProgressStore,
    kitchen: RecipeKitchen,
    banner: @Composable () -> Unit = {},
    close: () -> Unit,
) = KitchenTheme {
    val gate = remember { RecipeSheetGate() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = gate::allows)
    val scope = rememberCoroutineScope()
    LaunchedEffect(sheetState) {
        // « Visible » pour Material : arrivée en haut une première fois.
        snapshotFlow { sheetState.isVisible }.first { it }
        gate.closable = true
    }
    LaunchedEffect(gate.refusals) {
        // Seulement si elle redescend : relancer une montée en cours l'interromprait, avec un nouveau refus.
        if (gate.refusals > 0 && sheetState.targetValue == SheetValue.Hidden) sheetState.show()
    }
    MarketModal {
        ModalBottomSheet(
            // Montée interrompue par un geste : elle reprend.
            onDismissRequest = { if (gate.closable) close() else scope.launch { sheetState.show() } },
            sheetState = sheetState,
            containerColor = Kitchen.colors.canvas,
        ) {
            // Retour pendant la montée ; ensuite, celui de la feuille, prédictif, reprend la main.
            BackHandler(enabled = !gate.closable) {
                gate.closable = true
                scope.launch { sheetState.hide() }.invokeOnCompletion { close() }
            }
            // Bandeau « Minuteur arrêté » en tête de la recette, comme iOS : la feuille couvre celui de l'écran.
            Column(Modifier.fillMaxHeight()) {
                banner()
                RecipeDetail(entry, RecipeDetailMode.Cooking, store, close, Modifier.weight(1f), kitchen = kitchen)
            }
        }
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
 * Composant commun de recette (#184, repris par #181). En cuisine, avec un [store] : [RecipeCookingView]. Depuis la
 * liste de courses (#181) : lecture seule, [lead] (carte « Pour cette recette ») en tête de la liste et ingrédients
 * [highlighted] (index dans `recipeIngredient`) marqués par la graisse et « ▸ ».
 */
@Composable
internal fun RecipeDetail(
    entry: JsonObject,
    mode: RecipeDetailMode,
    store: RecipeProgressStore?,
    close: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Set<Int> = emptySet(),
    kitchen: RecipeKitchen = RecipeKitchen(),
    lead: (@Composable () -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    importPreview: (@Composable () -> Unit)? = null,
) {
    val recipe = remember(entry) { RecipeView(entry) }
    if (mode == RecipeDetailMode.Cooking && store != null) {
        RecipeCookingView(recipe, store, kitchen, close, modifier)
        return
    }
    val scroll = rememberLazyListState()
    FloatingBarsScaffold(
        color = containerColor,
        scroll = scroll,
        modifier = modifier.testTag(TAG_RECIPE_DETAIL),
        topBar = {
            Column(Modifier.statusBarsPadding()) {
                ShoppingRecipeHeader(
                    recipe,
                    close,
                    showClose =
                        importPreview == null,
                )
            }
        },
    ) { bars ->
        ShoppingRecipeList(recipe, highlighted, lead, scroll, bars, importPreview)
    }
}

@Composable
private fun ShoppingRecipeList(
    recipe: RecipeView,
    highlighted: Set<Int>,
    lead: (@Composable () -> Unit)?,
    scroll: LazyListState,
    bars: PaddingValues,
    importPreview: (@Composable () -> Unit)?,
) {
    val consulted = stringResource(R.string.recipe_ingredient_consulted)
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = scroll,
        contentPadding =
            bars.withMargins(
                horizontal = TicketDimens.spaceM,
                top = TicketDimens.spaceXs,
                bottom = TicketDimens.spaceXs,
            ),
    ) {
        if (importPreview != null) item(key = "import-photo") { importPreview() }
        recipe.image?.let { image ->
            item(key = "photo") {
                MenuImageView(image, recipe.name, Modifier.padding(vertical = TicketDimens.spaceXs))
            }
        }
        if (lead != null) item(key = "lead") { lead() }
        item(key = "ingredients") { SectionHeader(stringResource(R.string.recipe_ingredients)) }
        recipe.ingredients.forEachIndexed { index, ingredient ->
            item(key = "i$index") {
                IngredientRow(
                    name = ingredient.text("name"),
                    quantity = recipe.quantity(ingredient),
                    spoken =
                        listOfNotNull(
                            ingredient.text("name"),
                            recipe.quantity(ingredient, spoken = true),
                            consulted.takeIf { index in highlighted },
                        ).joinToString(", "),
                    highlighted = index in highlighted,
                    image = ingredient.menuImage(),
                    modifier = Modifier.testTag(recipeIngredientTag(index)),
                )
            }
        }
        item(key = "steps") { SectionHeader(stringResource(R.string.recipe_steps)) }
        if (recipe.steps.isEmpty()) item(key = "none") { Text(stringResource(R.string.recipe_no_steps)) }
        recipe.steps.forEachIndexed { index, text ->
            item(key = "s$index") {
                StepRow(index + 1, recipe.steps.size, text, Modifier.testTag(recipeStepTag(index)))
                recipe.stepImages[index]?.let { StepPhoto(index, it, Modifier.padding(TicketDimens.spaceXs)) }
            }
        }
    }
}
