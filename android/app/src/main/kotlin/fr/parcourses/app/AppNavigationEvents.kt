package fr.parcourses.app

import androidx.navigation3.runtime.NavKey
import java.time.LocalDate

// Ouvertures qui ne viennent pas des onglets : reprise au lancement, Live Update, invitations, compte (#212).

/** Ouvre la liste [listId] dans l'onglet Listes, à la place du détail déjà ouvert. */
internal fun AppNavigation.openList(listId: String) = openInLists(Route.ListDetail(listId))

/** Invitations reçues, dans l'onglet Listes. */
internal fun AppNavigation.openInvitations() = openInLists(Route.Invitations)

/** Pastille du compte, en tête des autres onglets : l'onglet Compte, à sa racine. */
internal fun AppNavigation.openAccount() {
    if (tab != AppTab.Account) select(AppTab.Account)
    while (stack(AppTab.Account).size > 1) stack(AppTab.Account).removeAt(stack(AppTab.Account).lastIndex)
}

/** « À propos », dans l'onglet Compte. Un double appui ne l'empile pas deux fois. */
internal fun AppNavigation.openAbout() {
    if (current == Route.Account) stack(AppTab.Account).add(Route.About)
}

/** Pose [route] par-dessus les onglets, une seule fois même sur un double appui. */
internal fun AppNavigation.present(route: NavKey) {
    if (overlay.lastOrNull() != route) overlay.add(route)
}

/** Ferme [route] si elle est encore au sommet : un double appui ne ferme pas l'écran du dessous. */
internal fun AppNavigation.dismiss(route: NavKey) {
    if (overlay.lastOrNull() == route) overlay.removeAt(overlay.lastIndex)
}

/**
 * Barre absente en magasin (choix du magasin, mode courses, résumé), pendant le partage et sous les écrans communs. Une
 * recette la couvre d'elle-même.
 */
internal val AppNavigation.showsTabBar: Boolean
    get() =
        overlay.isEmpty() &&
            (tab != AppTab.Lists || lists.none { it.isShopping || it is Route.StorePicker || it is Route.ShareList })

private val NavKey.isShopping get() = this is Route.Shopping || this is Route.ShoppingSummary

/** Écran d'où une invitation reçue s'accepte, sans recette par-dessus. */
internal val AppNavigation.showsInvitations: Boolean
    get() = recipe == null && (current == Route.Today || current == Route.Lists || current == Route.Invitations)

/**
 * Liste d'une invitation acceptée : elle s'ouvre dans Listes, les écrans d'invitation fermés. Pendant des courses, elle
 * se pose par-dessus : Retour ramène au magasin.
 */
internal fun AppNavigation.openAcceptedList(listId: String) {
    overlay.removeAll { it is Route.Invitation }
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

/** Données supprimées (#68) : tout repart sur Aujourd'hui. */
internal fun AppNavigation.reset(today: LocalDate) {
    closeAccountRoutes(today)
    overlay.clear()
    if (tab != AppTab.Today) select(AppTab.Today)
}
