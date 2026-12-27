package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import fr.parcourses.core.data.sync.IdentifierRemap
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.feature.lists.HomeSummary
import fr.parcourses.feature.lists.MenuWeek
import java.time.LocalDate

/** Les quatre destinations de la racine (#212), dans l'ordre de la barre. Noms communs à iOS et Android. */
enum class AppTab { Today, Menus, Recipes, Lists }

/**
 * Navigation de la racine (#212) : onglet choisi, une pile par onglet, et [overlay], les écrans communs posés
 * par-dessus les onglets (compte, À propos, connexion, lien d'invitation : des feuilles ou un onglet sur iOS). Tout
 * est gardé par `SavedState`. Les piles portent des identifiants, résolus sur les données courantes. Même nom et
 * mêmes contrats qu'iOS.
 */
@Stable
internal class AppNavigation(
    tab: MutableState<AppTab>,
    recipe: MutableState<String?>,
    private val stacks: Map<AppTab, MutableList<NavKey>>,
    val overlay: MutableList<NavKey>,
) {
    var tab by tab
        private set

    /** Recette ouverte en cuisine, par-dessus l'onglet Menus ou Recettes. La feuille couvre la barre. */
    var recipe by recipe

    /** Étape à montrer dans la recette ouverte par l'alerte d'un minuteur (#243) ; effacée une fois montrée. */
    var stepTarget by mutableStateOf<RecipeStepTarget?>(null)

    /** [target] a été montrée ; une autre, demandée entre-temps, reste à montrer. */
    fun stepShown(target: RecipeStepTarget) {
        if (stepTarget == target) stepTarget = null
    }

    /** Agent dont la vidéo n'a pas pu s'ouvrir (#385) : sa page le dit. */
    var failedVideo by mutableStateOf<AgentClient?>(null)

    /** « Connexion utilisateur » porte une adresse saisie, un code ou un rapprochement en cours (#336). */
    var holdsUserConnection by mutableStateOf(false)

    /** Connexion en cours, dans l'un ou l'autre écran : ni notification ni demande d'agent ne l'interrompt. */
    val isSigningIn: Boolean
        get() = overlay.any { it is Route.SignIn || (it is Route.UserConnection && holdsUserConnection) }

    /** Pile de l'onglet Listes : listes, partage, choix du magasin, mode courses. */
    val lists: MutableList<NavKey> get() = stack(AppTab.Lists)

    /** Écran affiché. */
    val current: NavKey? get() = overlay.lastOrNull() ?: stack(tab).lastOrNull()

    fun stack(tab: AppTab): MutableList<NavKey> = stacks.getValue(tab)

    /** Appui sur un onglet ; sur l'onglet déjà choisi, retour à sa racine. */
    fun select(tab: AppTab) {
        if (this.tab == tab) stack(tab).popToRoot() else this.tab = tab
    }

    /** Retour : écran précédent, puis racine de l'onglet, puis Aujourd'hui (règle d'Android). */
    fun back() {
        val stack = stack(tab)
        when {
            overlay.isNotEmpty() -> overlay.removeAt(overlay.lastIndex)
            stack.size > 1 -> stack.removeAt(stack.lastIndex)
            else -> tab = AppTab.Today
        }
    }

    /**
     * Sélectionne Listes et y ouvre [route] à la place du détail déjà ouvert : Retour ramène à « Mes listes ». Une
     * liste déjà ouverte ne s'empile pas une seconde fois.
     */
    fun openInLists(route: NavKey) {
        recipe = null
        tab = AppTab.Lists
        val open = lists.getOrNull(1)
        val same = if (route is Route.ListDetail) (open as? Route.ListDetail)?.listId == route.listId else open == route
        if (same && lists.size == 2) return
        lists.popToRoot()
        lists.add(route)
    }

    /** « Menus » depuis l'accueil : la semaine de [today]. */
    fun openWeek(today: LocalDate) {
        recipe = null
        tab = AppTab.Menus
        stack(AppTab.Menus).restart(menusRoot(today))
    }

    /**
     * Ouvre le jour [day] (`yyyy-MM-dd`) : sur la semaine affichée depuis l'écran Menus, sinon sur celle du jour.
     * Retour y ramène. Rien si la date est illisible.
     */
    fun openDay(day: String) {
        val date = MenuWeek.date(day) ?: return
        if (current !is Route.Menus) openWeek(date)
        stack(AppTab.Menus).add(Route.MenuDay(day))
    }

    /** « Cuisiner » depuis l'accueil : le jour du plat dans Menus, puis sa recette par-dessus. */
    fun cook(entry: MenuEntry) {
        openDay(entry.date)
        recipe = entry.id
    }

    /** Changement d'identifiant d'une liste (synchronisation) : ses écrans suivent. */
    fun remap(remap: IdentifierRemap) = lists.applyRemap(remap)

    /** Changement de compte : semaine, jour, recherche et recette de l'ancien compte partent ; les listes restent. */
    fun closeMenusRoutes(today: LocalDate) {
        recipe = null
        stepTarget = null
        stack(AppTab.Menus).restart(menusRoot(today))
        stack(AppTab.Recipes).restart(Route.Recipes())
    }

    /** Déconnexion et suppression du compte : toutes les routes privées partent, listes et mode courses compris. */
    fun closeAccountRoutes(today: LocalDate) {
        closeMenusRoutes(today)
        lists.popToRoot()
    }
}

/** Semaine affichée à l'ouverture de l'onglet Menus. Un [Route.Menus] neuf : un écran neuf. */
private fun menusRoot(day: LocalDate) = Route.Menus(HomeSummary.dayString(MenuWeek.start(of = day)))

internal fun MutableList<NavKey>.popToRoot() {
    while (size > 1) removeAt(lastIndex)
}

private fun MutableList<NavKey>.restart(root: NavKey) {
    popToRoot()
    this[0] = root
}

@Composable
internal fun rememberAppNavigation(): AppNavigation {
    val tab = rememberSaveable { mutableStateOf(AppTab.Today) }
    val recipe = rememberSaveable { mutableStateOf<String?>(null) }
    val today = rememberNavBackStack(routeConfiguration, Route.Today)
    val menus = rememberNavBackStack(routeConfiguration, remember { menusRoot(LocalDate.now()) })
    val recipes = rememberNavBackStack(routeConfiguration, remember { Route.Recipes() })
    val lists = rememberNavBackStack(routeConfiguration, Route.Lists)
    val overlay = rememberNavBackStack(routeConfiguration)
    return remember(tab, recipe, today, menus, recipes, lists, overlay) {
        AppNavigation(
            tab,
            recipe,
            mapOf(AppTab.Today to today, AppTab.Menus to menus, AppTab.Recipes to recipes, AppTab.Lists to lists),
            overlay,
        )
    }
}
