package fr.parcourses.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.model.MenuEntry
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds

/**
 * Notification de recette touchée (#243) : ouverte une fois les menus relus, à froid comme à chaud. Pendant les
 * courses, la recette se pose par-dessus, sans les arrêter.
 *
 * [ready] : reprise au lancement finie, aucune opération de compte en cours ; sinon elle attend.
 * [sessionLost] : plus de compte e-mail connecté, les menus gardés ne s'ouvrent pas.
 */
@Composable
internal fun RecipeNotificationHost(
    router: RecipeNotificationRouter,
    navigation: AppNavigation,
    menus: MenusState,
    ready: Boolean,
    sessionLost: Boolean,
) {
    val pending by router.pending.collectAsState()
    val scope = rememberCoroutineScope()
    val lost by rememberUpdatedState(sessionLost)
    var failure by rememberSaveable { mutableStateOf<RecipeNotificationFailure?>(null) }
    // Connexion en cours : la recette attend, son compte va peut-être revenir.
    val canOpen = ready && navigation.overlay.none { it is Route.SignIn }
    LaunchedEffect(pending, canOpen, menus) {
        val destination = pending?.takeIf { canOpen } ?: return@LaunchedEffect
        val wasOpen = navigation.recipe?.let { it == destination.entryId || it == destination.favoriteId } == true
        // Menus relus d'abord : le plat a pu changer ou disparaître depuis la notification.
        val isFresh = lost || menus.reloadWithin(RECIPE_READ_LIMIT, scope)
        val outcome = menus.resolve(destination, isFresh, lost)
        val opened = (outcome as? RecipeDestinationOutcome.OpenEntry)?.entryId
        val entry = opened?.let { id -> menus.entries.find { it.id == id } }
        // Rien ne suspend après la relecture : traitée une seule fois, même si l'effet repart.
        router.consume(destination)
        if (entry != null) {
            failure = null
            if (navigation.canMoveToMenus(menus) && navigation.recipe != entry.id) menus.choose(entry.calendarId)
            navigation.openNotifiedRecipe(entry, RecipeStepTarget.of(destination, entry.id), menus)
        } else if (outcome is RecipeDestinationOutcome.OpenFavorite) {
            failure = null
            navigation.openNotifiedFavorite(outcome.favoriteId, destination, menus)
        } else if (!wasOpen || navigation.recipe != null) {
            navigation.leaveNotifiedRecipe(menus)
            failure = RecipeNotificationFailure.of(outcome)
        }
        // Sinon, ouverte et retirée par cette relecture : [CookingRecipe] l'a déjà fermée et dit pourquoi.
    }
    failure?.let { RecipeNotificationFailureDialog(it) { failure = null } }
}

/** Attente maximale du serveur avant d'ouvrir la recette gardée sur l'appareil, comme iOS. */
private val RECIPE_READ_LIMIT = 3.seconds

/** Pourquoi une notification n'a pas ouvert sa recette. */
internal enum class RecipeNotificationFailure {
    Unavailable,
    NotLoaded,
    ;

    companion object {
        fun of(outcome: RecipeDestinationOutcome) =
            if (outcome == RecipeDestinationOutcome.NotLoaded) NotLoaded else Unavailable
    }
}

/** Ce que [destination] peut ouvrir dans les menus relus. */
private fun MenusState.resolve(
    destination: RecipeDestination,
    isFresh: Boolean,
    sessionLost: Boolean,
) = RecipeDestinationOutcome.resolve(
    destination,
    accountId,
    entries.map { it.id }.toSet(),
    menus.favorites.map { it.id }.toSet(),
    isFresh,
    // Refusée par cette relecture : la synchronisation ne l'a peut-être pas encore constaté.
    sessionLost = sessionLost || sessionRefused,
)

/**
 * L'écran affiché peut laisser la place au jour du plat : une racine ou un jour des menus, sans dialogue des menus
 * ouvert (saisie, jeton d'agent affiché). Ailleurs (courses, liste, partage, compte, invitation), la recette se pose
 * par-dessus et la fermer y ramène, sans rien perdre.
 */
internal fun AppNavigation.canMoveToMenus(menus: MenusState): Boolean =
    overlay.isEmpty() && menus.dialog == null && menus.completing == null && !menus.busy &&
        when (current) {
            is Route.Today, is Route.Lists, is Route.Menus, is Route.MenuDay, is Route.Recipes -> true
            else -> false
        }

/** Ouvre la recette de la notification à l'étape [target] ; déjà ouverte, elle y revient sans se rouvrir. */
internal fun AppNavigation.openNotifiedRecipe(
    entry: MenuEntry,
    target: RecipeStepTarget?,
    menus: MenusState,
) {
    stepTarget = target
    when {
        recipe == entry.id -> Unit

        // Comme « Cuisiner » depuis l'accueil : le jour du plat, puis sa recette ; la fermer ramène au jour.
        canMoveToMenus(menus) -> cook(entry)

        else -> recipe = entry.id
    }
}

/** Ouvre la copie favorite [id] dans le carnet, ou par-dessus un écran à ne pas quitter. */
private fun AppNavigation.openNotifiedFavorite(
    id: String,
    destination: RecipeDestination,
    menus: MenusState,
) {
    stepTarget = RecipeStepTarget.of(destination, id)
    if (recipe == id) return
    if (canMoveToMenus(menus)) select(AppTab.Recipes)
    recipe = id
}

/** Recette indisponible : retour aux menus si l'écran le permet, sinon le message seul par-dessus. */
private fun AppNavigation.leaveNotifiedRecipe(menus: MenusState) {
    recipe = null
    if (canMoveToMenus(menus) && tab != AppTab.Menus) openWeek(LocalDate.now())
}

@Composable
private fun RecipeNotificationFailureDialog(
    failure: RecipeNotificationFailure,
    onClose: () -> Unit,
) = KitchenTheme {
    val notLoaded = failure == RecipeNotificationFailure.NotLoaded
    MarketModal {
        AlertDialog(
            onDismissRequest = onClose,
            title = {
                Text(
                    stringResource(
                        if (notLoaded) R.string.recipe_not_loaded_title else R.string.recipe_unavailable_title,
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (notLoaded) R.string.recipe_not_loaded_text else R.string.recipe_unavailable_text,
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = onClose) { Text(stringResource(R.string.recipe_timer_stopped_ok)) }
            },
        )
    }
}
