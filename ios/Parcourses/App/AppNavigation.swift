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

/// Pages de la vue Compte (#336), poussées dans la pile de son onglet. Mêmes destinations sur Android.
enum AccountRoute: Hashable {
  case userConnection
  case agents
  /// Marche à suivre pour connecter un agent, puis création d'un jeton pour lui.
  case agentSteps(AgentClient)
  case agentToken(AgentClient)
  /// Saisie du code court d'une connexion à approuver.
  case agentCode
  case recipeTimers
  case about
}

/// Navigation de la racine (#212) : onglet choisi et pile de chaque onglet, gardés pendant la vie du processus et les
/// allers-retours entre onglets. Les piles portent des identifiants, résolus sur les données courantes : une recette
/// supprimée entre-temps ne laisse aucune copie figée.
@MainActor @Observable final class AppNavigation {
  /// Changé par `select(_:)` et les renvois ci-dessous, qui respectent tous `blocksTabChanges`.
  private(set) var tab: AppTab = .today
  /// Opération de compte en cours dans l'onglet Compte, ou issue pas encore lue : cet onglet porte le voile et les
  /// messages, rien ne le quitte. Posé par `AccountTab`.
  var blocksTabChanges = false
  /// Pile de l'onglet Listes.
  var lists: [Route] = []
  var generatedListConfirmation: UUID?
  /// Pile de l'onglet Menus : vues jour poussées sur la semaine.
  var menus: [MenuDayRoute] = []
  /// Change à chaque `openDay` : la vue jour est neuve, même si sa route est déjà celle du jour demandé (#391). Jour
  /// précédent et suivant ne changent pas la route. Même rôle que `slot` de `Route.MenuDay` sur Android.
  private(set) var menusDayOpening = 0
  /// Pile de l'onglet Compte (#336).
  var account: [AccountRoute] = []
  /// Lundi de la semaine affichée par l'onglet Menus.
  var menusWeek = MenuWeek.start(of: .now)
  /// Recette ouverte en cuisine dans l'onglet Menus, par-dessus la semaine ou le jour.
  var menusRecipe: UUID?
  /// Recette ouverte en cuisine dans l'onglet Recettes, par-dessus le carnet.
  var bookRecipe: UUID?
  /// Recette favorite (#235) ouverte en cuisine dans l'onglet Recettes, par-dessus le carnet.
  var bookFavorite: UUID?
  /// Recette d'une notification (#235) ouverte par-dessus les courses : la visite continue dessous.
  var shoppingRecipe: UUID?
  /// Même chose pour une copie favorite.
  var shoppingFavorite: UUID?

  /// Étape à montrer dans la recette ouverte par l'alerte d'un minuteur (#243) ; effacée une fois montrée.
  var stepTarget: RecipeStepTarget?

  /// Onglet demandé (barre d'onglets ou renvoi) : faux, et rien ne change, pendant une opération de compte.
  @discardableResult func select(_ tab: AppTab) -> Bool {
    guard !blocksTabChanges || tab == self.tab else { return false }
    self.tab = tab
    return true
  }

  /// Lien d'invitation à présenter. Pendant une opération de compte, il attend dans `SharingCenter` : sa carte
  /// couvrirait le message de fin, et l'accepter quitterait l'onglet Compte.
  func presentable(_ link: OpenedInvitation?) -> OpenedInvitation? {
    blocksTabChanges ? nil : link
  }

  /// `openList(listId)` : sélectionne Listes et ouvre cette liste, à la place d'un détail déjà ouvert. Retour ramène
  /// au répertoire. Une liste déjà ouverte ne s'empile pas une seconde fois. Une invitation acceptée juste avant une
  /// opération de compte peut aboutir pendant celle-ci : la liste n'est alors pas ouverte, elle reste au répertoire.
  func openList(_ id: UUID) {
    guard select(.lists) else { return }
    if lists != [.list(id)] { lists = [.list(id)] }
  }

  func openGeneratedList(_ id: UUID) {
    guard select(.lists) else { return }
    openList(id)
    generatedListConfirmation = id
  }

  /// `onInvitations()` : invitations reçues, dans la pile Listes.
  func openInvitations() {
    guard select(.lists) else { return }
    if lists != [.invitations] { lists = [.invitations] }
  }

  /// Page de la vue Compte ouverte d'ailleurs : « Connecter mon agent » de Menus, « Changer de compte » d'une connexion
  /// d'agent. Retour ramène à Compte. Sans effet pendant une opération de compte.
  func openAccount(_ route: AccountRoute) {
    guard !blocksTabChanges, select(.account) else { return }
    if account != [route] { account = [route] }
  }

  /// « Menus » depuis l'accueil : l'onglet Menus, sur la semaine en cours.
  func openWeek(now: Date = .now) {
    guard select(.menus) else { return }
    menusRecipe = nil
    menus = []
    menusWeek = MenuWeek.start(of: now)
  }

  /// `openDay(date)` : sélectionne Menus et ouvre ce jour (date civile des menus). Retour ramène à sa semaine.
  func openDay(_ day: String) {
    guard select(.menus) else { return }
    menusRecipe = nil
    menusWeek = MenuWeek.start(of: MenuWeek.date(day) ?? .now)
    menus = [MenuDayRoute(day: day)]
    menusDayOpening += 1
  }

  /// « Cuisiner » depuis l'accueil : le jour du plat dans Menus, puis sa recette par-dessus. Fermer la recette ramène
  /// au jour, Retour à la semaine.
  func cook(_ entry: MenuEntry) {
    openDay(entry.date)
    guard tab == .menus else { return }
    menusRecipe = entry.id
  }

  /// Changement d'identifiant d'une liste (synchronisation) : la pile Listes suit.
  func remap(_ remap: IdentifierRemap) {
    generatedListConfirmation = generatedListConfirmation.map { remap[$0] }
    lists = lists.map { route in
      switch route {
      case .list(let id): .list(remap[id])
      case .invitations: .invitations
      }
    }
  }

  /// Courses finies, ou qui attendent une décision : la recette ouverte par-dessus laisse la place, avec l'étape qu'elle
  /// n'aurait pas encore montrée.
  func closeShoppingRecipe() {
    stepTarget = nil
    shoppingRecipe = nil
    shoppingFavorite = nil
  }

  /// Changement de compte : les routes des menus, données de l'ancien compte, sont vidées. Les listes locales restent.
  func closeMenusRoutes() {
    menus = []
    menusRecipe = nil
    bookRecipe = nil
    bookFavorite = nil
    closeShoppingRecipe()
    menusWeek = MenuWeek.start(of: .now)
  }

  /// Déconnexion et suppression du compte : toutes les routes privées sont vidées, listes comprises.
  func closeAccountRoutes() {
    closeMenusRoutes()
    lists = []
    generatedListConfirmation = nil
  }
}
