import SwiftUI

/// Les cinq destinations de la racine (#212), dans l'ordre de la barre d'onglets. Noms communs à iOS et Android.
enum AppTab: Hashable {
  case today
  case menus
  case recipes
  case lists
  case account
}

/// Routes de la pile de l'onglet Listes (#9 §9).
enum Route: Hashable {
  case list(UUID)
  /// « Invitations (n) » : invitations reçues (#87, lot 87.4).
  case invitations
}

/// Vue d'un jour des menus, poussée sur la semaine de l'onglet Menus. `day` : date civile au format des menus.
struct MenuDayRoute: Hashable {
  let day: String
}

/// Navigation de la racine (#212) : onglet choisi et pile de chaque onglet, gardés pendant la vie du processus et les
/// allers-retours entre onglets. Les piles portent des identifiants, résolus sur les données courantes : une recette
/// supprimée entre-temps ne laisse aucune copie figée.
@MainActor @Observable final class AppNavigation {
  var tab: AppTab = .today
  /// Pile de l'onglet Listes.
  var lists: [Route] = []
  /// Pile de l'onglet Menus : vues jour poussées sur la semaine.
  var menus: [MenuDayRoute] = []
  /// Lundi de la semaine affichée par l'onglet Menus.
  var menusWeek = MenuWeek.start(of: .now)
  /// Recette ouverte en cuisine dans l'onglet Menus, par-dessus la semaine ou le jour.
  var menusRecipe: UUID?
  /// Recette ouverte en cuisine dans l'onglet Recettes, par-dessus le carnet.
  var bookRecipe: UUID?

  /// `openList(listId)` : sélectionne Listes et ouvre cette liste, à la place d'un détail déjà ouvert. Retour ramène
  /// au répertoire. Une liste déjà ouverte ne s'empile pas une seconde fois.
  func openList(_ id: UUID) {
    tab = .lists
    if lists != [.list(id)] { lists = [.list(id)] }
  }

  /// `onInvitations()` : invitations reçues, dans la pile Listes.
  func openInvitations() {
    tab = .lists
    if lists != [.invitations] { lists = [.invitations] }
  }

  /// « Menus » depuis l'accueil : l'onglet Menus, sur la semaine en cours.
  func openWeek(now: Date = .now) {
    tab = .menus
    menusRecipe = nil
    menus = []
    menusWeek = MenuWeek.start(of: now)
  }

  /// `openDay(date)` : sélectionne Menus et ouvre ce jour (date civile des menus). Retour ramène à sa semaine.
  func openDay(_ day: String) {
    tab = .menus
    menusRecipe = nil
    menusWeek = MenuWeek.start(of: MenuWeek.date(day) ?? .now)
    menus = [MenuDayRoute(day: day)]
  }

  /// « Cuisiner » depuis l'accueil : le jour du plat dans Menus, puis sa recette par-dessus. Fermer la recette ramène
  /// au jour, Retour à la semaine.
  func cook(_ entry: MenuEntry) {
    openDay(entry.date)
    menusRecipe = entry.id
  }

  /// Changement d'identifiant d'une liste (synchronisation) : la pile Listes suit.
  func remap(_ remap: IdentifierRemap) {
    lists = lists.map { route in
      switch route {
      case .list(let id): .list(remap[id])
      case .invitations: .invitations
      }
    }
  }

  /// Changement de compte : les routes des menus, données de l'ancien compte, sont vidées. Les listes locales restent.
  func closeMenusRoutes() {
    menus = []
    menusRecipe = nil
    bookRecipe = nil
    menusWeek = MenuWeek.start(of: .now)
  }

  /// Déconnexion et suppression du compte : toutes les routes privées sont vidées, listes comprises.
  func closeAccountRoutes() {
    closeMenusRoutes()
    lists = []
  }
}
