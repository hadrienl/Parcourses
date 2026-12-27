package fr.parcourses.app

import androidx.navigation3.runtime.NavKey
import java.time.LocalDate

// Ouvertures qui ne viennent pas des onglets : reprise au lancement, Live Update, invitations, compte (#212).

/** Ouvre la liste [listId] dans l'onglet Listes, à la place du détail déjà ouvert. */
internal fun AppNavigation.openList(listId: String) = openInLists(Route.ListDetail(listId))

/** Invitations reçues, dans l'onglet Listes. */
internal fun AppNavigation.openInvitations() = openInLists(Route.Invitations)

/** Pastille du compte, en tête des onglets : la vue Compte par-dessus. Retour ramène à l'onglet d'où l'on vient. */
internal fun AppNavigation.openAccount() = present(Route.Account)

/** « Voir mes listes », à la fin d'une connexion : « Mes listes », rien par-dessus. */
internal fun AppNavigation.showLists() {
    overlay.clear()
    recipe = null
    select(AppTab.Lists)
    lists.popToRoot()
}

/** « Voir mes menus », une fois un agent connecté (#385) : la semaine de [today], rien par-dessus. */
internal fun AppNavigation.showMenus(today: LocalDate) {
    overlay.clear()
    openWeek(today)
}

/**
 * Pose [route] par-dessus les onglets, une seule fois même sur un double appui. « Se connecter » déjà ouvert est
 * remplacé sur place par sa nouvelle raison : même écran, l'adresse et l'étape du code restent.
 */
internal fun AppNavigation.present(route: NavKey) {
    val top = overlay.lastOrNull()
    when {
        top == route -> Unit
        top is Route.SignIn && route is Route.SignIn -> overlay[overlay.lastIndex] = route
        else -> overlay.add(route)
    }
}

/** Nombre d'écrans de l'onglet ouvert restés sous la barre d'onglets ; les suivants la recouvrent ([coversTabs]). */
internal val AppNavigation.underTabs: Int
    get() = stack(tab).let { stack -> stack.indexOfFirst(NavKey::coversTabs).let { if (it < 0) stack.size else it } }

private val NavKey.isShopping get() = this is Route.Shopping || this is Route.ShoppingSummary

/** Écran d'où une invitation reçue s'accepte, sans recette par-dessus. */
internal val AppNavigation.showsInvitations: Boolean
    get() = recipe == null && (current == Route.Today || current == Route.Lists || current == Route.Invitations)

/**
 * Liste d'une invitation acceptée : elle s'ouvre dans Listes, rien par-dessus (invitation, et vue Compte d'où un lien a
 * pu l'ouvrir). Pendant des courses, elle se pose sur le magasin : Retour y ramène.
 */
internal fun AppNavigation.openAcceptedList(listId: String) {
    overlay.clear()
    when {
        lists.none { it.isShopping } -> openList(listId)
        lists.none { it is Route.ListDetail && it.listId == listId } -> lists.add(Route.ListDetail(listId))
    }
}

/**
 * Invitation du dernier lien reçu : l'écran d'un lien précédent est remplacé, un écran neuf lit le nouveau jeton. Une
 * recette ouverte la cacherait : elle se ferme.
 */
internal fun AppNavigation.openInvitationLink() {
    recipe = null
    overlay.removeAll { it is Route.Invitation }
    overlay.add(Route.Invitation())
}

/**
 * Reprise au lancement d'une visite ouverte : sa liste puis le mode courses, dans Listes. Rien si l'app n'est plus sur
 * un Aujourd'hui neuf (pile restaurée, ou l'utilisateur a déjà navigué).
 */
internal fun AppNavigation.resumeShopping(visit: ResumableVisit): Boolean {
    if (current != Route.Today || lists.size != 1) return false
    openList(visit.listId)
    lists.add(Route.Shopping(visit.listId, visit.storeId))
    return true
}

/** Lien de la Live Update : le mode courses de [visit], rien par-dessus. */
internal fun AppNavigation.openLinkedShopping(visit: ResumableVisit) {
    overlay.clear()
    recipe = null
    if (tab != AppTab.Lists) select(AppTab.Lists)
    lists.openLinkedShopping(visit)
}

/** Données supprimées (#68) ou déconnexion : retour à Aujourd'hui, sous la vue Compte si l'on en venait (#336). */
internal fun AppNavigation.reset(today: LocalDate) {
    closeAccountRoutes(today)
    val fromAccount = Route.Account in overlay
    overlay.clear()
    if (fromAccount) overlay.add(Route.Account)
    if (tab != AppTab.Today) select(AppTab.Today)
}
