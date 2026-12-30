package fr.parcourses.app

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.feature.lists.MenuWeek
import java.time.LocalDate

/** Sorties de l'écran Menus. */
internal class MenusNavigation(
    val onDay: (String) -> Unit,
    /** Ouvre la recette du plat, par son identifiant. */
    val onCook: (String) -> Unit,
    val onOpenList: (String) -> Unit,
    val onGeneratedList: (String) -> Unit = onOpenList,
    /** « Connecter mon agent », sans calendrier : la page « Connexion agents ». */
    val onAgents: () -> Unit = {},
)

/**
 * Recette [id] en cuisine, ouverte dans l'onglet [from] : plat suivant du même calendrier, sans les plats déjà
 * cuisinés (#408), libellé du retour, et ouverture du plat suivant par [open].
 */
internal fun MenusState.kitchen(
    id: String,
    from: AppTab,
    today: LocalDate,
    open: (String) -> Unit,
) = RecipeKitchen(
    upNext = menus.entries.find { it.id == id }?.let { MenuWeek.next(after = it, menus, today, cooked) },
    today = today,
    photosReady = photosReady,
    backTitle =
        if (from == AppTab.Recipes) "Retour au carnet" else "Retour au menu",
    onOpen = { open(it.id) },
)

/** Recette d'une notification (#243) posée sur un écran étranger aux menus : courses, liste, compte, invitation. */
private val AppNavigation.coversAnotherScreen
    get() =
        when (current) {
            is Route.Today, is Route.Menus, is Route.MenuDay, is Route.Recipes -> false
            else -> true
        }

private val AppNavigation.backTitle
    get() = if (current is Route.Shopping) "Retour aux courses" else "Fermer la recette"

/**
 * Recette ouverte en cuisine, par-dessus les onglets. Retirée du calendrier entre-temps : elle se ferme et le dit. Une
 * copie favorite (#235) s'ouvre de même, sans plat suivant ; retirée des favoris, elle se ferme sans message.
 */
@Composable
internal fun CookingRecipe(
    navigation: AppNavigation,
    menus: MenusState,
) {
    val id = navigation.recipe
    // Recette refermée, ou remplacée par une autre : ses coches ont pu changer « Cuisiné », donc le plat suivant (#408).
    LaunchedEffect(id, menus) { menus.refreshCooked() }
    var gone by rememberSaveable { mutableStateOf(false) }
    val entry = id?.let(menus::entryJson)
    val heart = rememberFavoriteHeart(menus)
    // Copie quittée sans réponse (notification, lien, Live Update) : sa question ne resurgit pas à la réouverture.
    LaunchedEffect(id) { if (heart.removing != id) heart.removing = null }
    var isCopy by rememberSaveable(id) { mutableStateOf(false) }
    if (id != null && entry != null) {
        SideEffect { isCopy = menus.isFavoriteCopy(id) }
        val kitchen =
            menus
                .kitchen(id, navigation.tab, LocalDate.now()) { navigation.recipe = it }
                .copy(
                    stepTarget = navigation.stepTarget,
                    onStepShown = navigation::stepShown,
                    favorite = heart.control(id),
                ).let {
                    if (navigation.coversAnotherScreen) {
                        it.copy(
                            upNext = null,
                            backTitle = navigation.backTitle,
                        )
                    } else {
                        it
                    }
                }
        val place = rememberSaveable(id, saver = RecipePlace.Saver) { RecipePlace() }
        RecipeDetailSheet(
            entry,
            menus.progress,
            kitchen.copy(place = place),
            banner = {
                RingingTimersBanner()
                StoppedTimersBanner(menus)
            },
        ) { navigation.recipe = null }
    } else if (id != null && menus.hasSnapshot) {
        // Sans instantané (activité recréée), les menus se relisent : la recette revient avec eux.
        LaunchedEffect(id) {
            navigation.recipe = null
            gone = !isCopy
        }
    }
    RecipeFavoriteDialogs(heart, menus, id.takeIf { entry != null })
    if (gone) RecipeGoneDialog { gone = false }
}

/** Recette ouverte, puis retirée du calendrier ailleurs : la feuille se ferme, ce message dit pourquoi. */
@Composable
internal fun RecipeGoneDialog(onClose: () -> Unit) =
    KitchenTheme {
        MarketModal {
            AlertDialog(
                onDismissRequest = onClose,
                title = { Text(stringResource(R.string.recipe_gone_title)) },
                text = { Text(stringResource(R.string.recipe_gone_text)) },
                confirmButton = {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.recipe_timer_stopped_ok)) }
                },
            )
        }
    }
