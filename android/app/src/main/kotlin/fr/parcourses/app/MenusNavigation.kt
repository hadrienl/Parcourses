package fr.parcourses.app

import androidx.navigation3.runtime.NavKey
import fr.parcourses.feature.lists.HomeSummary
import fr.parcourses.feature.lists.MenuWeek
import java.time.LocalDate

/** Sorties de l'écran Menus. */
internal class MenusNavigation(
    val onBack: () -> Unit,
    val onDay: (String) -> Unit,
    val onRecipes: () -> Unit,
    /** Ouvre la recette du plat, par son identifiant. */
    val onCook: (String) -> Unit,
    val onOpenList: (String) -> Unit,
)

// Écrans des menus dans la pile (#226). Mêmes règles qu'iOS (`AppNavigation`).

/** « Menus » depuis l'accueil : la semaine de [today]. Rien si l'accueil n'est plus au sommet (double appui). */
internal fun MutableList<NavKey>.openMenus(today: LocalDate): Boolean {
    if (lastOrNull() != Route.Lists) return false
    add(Route.Menus(HomeSummary.dayString(MenuWeek.start(of = today))))
    return true
}

/**
 * Ouvre le jour [day] : depuis l'accueil, posé sur sa semaine, donc Retour ramène à cette semaine ; depuis l'écran
 * Menus, par-dessus la semaine affichée. Rien depuis un autre écran.
 */
internal fun MutableList<NavKey>.openMenuDay(day: String): Boolean {
    val date = MenuWeek.date(day)
    if (date != null && lastOrNull() == Route.Lists) openMenus(date)
    val opens = date != null && lastOrNull() is Route.Menus
    if (opens) add(Route.MenuDay(day))
    return opens
}

/** Carnet de recettes, depuis l'accueil ou l'écran Menus ; Retour y ramène. Rien depuis un autre écran. */
internal fun MutableList<NavKey>.openRecipes(): Boolean {
    val opens = lastOrNull().let { it == Route.Lists || it is Route.Menus }
    if (opens) add(Route.Recipes())
    return opens
}

/** Liste ouverte depuis l'écran Menus : elle prend sa place, Retour ramène à l'accueil. */
internal fun MutableList<NavKey>.openListFromMenus(listId: String): Boolean {
    if (lastOrNull() !is Route.Menus) return false
    closeMenus()
    add(Route.ListDetail(listId))
    return true
}

/** Déconnexion, données supprimées : les écrans des menus quittent la pile. */
internal fun MutableList<NavKey>.closeMenus() {
    removeAll { it is Route.Menus || it is Route.MenuDay || it is Route.Recipes }
    if (isEmpty()) add(Route.Lists)
}

/**
 * Recette [id] en cuisine, ouverte depuis l'écran [from] : plat suivant du même calendrier, libellé du retour, et
 * ouverture du plat suivant par [open].
 */
internal fun MenusState.kitchen(
    id: String,
    from: NavKey?,
    today: LocalDate,
    open: (String) -> Unit,
) = RecipeKitchen(
    upNext = menus.entries.find { it.id == id }?.let { MenuWeek.next(after = it, menus, today) },
    today = today,
    photosReady = photosReady,
    backTitle =
        when (from) {
            is Route.Menus, is Route.MenuDay -> "Retour au menu"
            is Route.Recipes -> "Retour au carnet"
            else -> "Retour à l'accueil"
        },
    onOpen = { open(it.id) },
)
