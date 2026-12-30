import Foundation
import Testing

@testable import Parcourses

/// Navigation de la racine à onglets (#212) : renvois de l'accueil, piles gardées, remappage, comptes.
@MainActor
struct AppNavigationTests {
  private static func entry(day: String) -> MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: UUID(), date: day, position: 0, servings: 2,
      recipe: MenuRecipe(name: "Curry", recipeIngredient: [], recipeInstructions: []), ready: true,
      shoppingOutdated: false)
  }

  @Test func startsOnTodayWithEmptyStacks() {
    let navigation = AppNavigation()
    #expect(navigation.tab == .today)
    #expect(navigation.lists.isEmpty)
    #expect(navigation.menus.isEmpty)
    #expect(navigation.menusRecipe == nil)
    #expect(navigation.bookRecipe == nil)
  }

  /// Une liste ouverte remplace le détail précédent, et une liste déjà ouverte ne s'empile pas une seconde fois.
  @Test func openListSelectsListsAndReplacesTheDetail() {
    let navigation = AppNavigation()
    let first = UUID()
    let second = UUID()
    navigation.openList(first)
    #expect(navigation.tab == .lists)
    #expect(navigation.lists == [.list(first)])
    navigation.openList(first)
    #expect(navigation.lists == [.list(first)])
    navigation.openInvitations()
    #expect(navigation.lists == [.invitations])
    navigation.openList(second)
    #expect(navigation.lists == [.list(second)])
  }

  @Test func generatedListOpensWithConfirmation() {
    let navigation = AppNavigation()
    let id = UUID()
    navigation.select(.menus)
    navigation.openGeneratedList(id)
    #expect(navigation.tab == .lists)
    #expect(navigation.lists == [.list(id)])
    #expect(navigation.generatedListConfirmation == id)
    navigation.closeAccountRoutes()
    #expect(navigation.generatedListConfirmation == nil)
  }

  /// Un jour ouvert depuis l'accueil : Menus, ce jour sur sa semaine ; « Menus » revient à la semaine en cours.
  @Test func openDayThenWeek() throws {
    let navigation = AppNavigation()
    navigation.openDay("2027-01-06")
    #expect(navigation.tab == .menus)
    #expect(navigation.menus == [MenuDayRoute(day: "2027-01-06")])
    let wednesday = try #require(MenuWeek.date("2027-01-06"))
    #expect(navigation.menusWeek == MenuWeek.start(of: wednesday))

    let now = try #require(MenuWeek.date("2026-12-10"))
    navigation.openWeek(now: now)
    #expect(navigation.menus.isEmpty)
    #expect(navigation.menusWeek == MenuWeek.start(of: now))
  }

  /// « Cuisiner » : le jour du plat, puis sa recette par-dessus ; un autre jour ferme la recette.
  @Test func cookOpensTheDayAndTheRecipe() {
    let navigation = AppNavigation()
    let dish = Self.entry(day: "2026-12-10")
    navigation.cook(dish)
    #expect(navigation.tab == .menus)
    #expect(navigation.menus == [MenuDayRoute(day: "2026-12-10")])
    #expect(navigation.menusRecipe == dish.id)
    navigation.openDay("2026-12-11")
    #expect(navigation.menusRecipe == nil)
  }

  /// Le même jour rouvert : même route, mais la page est prévenue (#391) ; Jour précédent ou suivant a pu la déplacer.
  @Test func reopeningTheSameDayTellsItsPage() {
    let navigation = AppNavigation()
    navigation.openDay("2026-12-10")
    let opening = navigation.menusDayOpening
    navigation.cook(Self.entry(day: "2026-12-10"))
    #expect(navigation.menus == [MenuDayRoute(day: "2026-12-10")])
    #expect(navigation.menusDayOpening != opening)
  }

  /// Changer d'onglet ne touche à aucune pile.
  @Test func switchingTabsKeepsEveryStack() {
    let navigation = AppNavigation()
    let list = UUID()
    navigation.openList(list)
    navigation.openDay("2026-12-10")
    navigation.bookRecipe = UUID()
    navigation.select(.recipes)
    navigation.select(.today)
    navigation.select(.lists)
    #expect(navigation.lists == [.list(list)])
    #expect(navigation.menus == [MenuDayRoute(day: "2026-12-10")])
    #expect(navigation.bookRecipe != nil)
  }

  /// Opération de compte dans l'onglet Compte : ni la barre d'onglets ni un renvoi ne le quittent, aucune pile ne
  /// change, et un lien d'invitation attend la fin.
  @Test func accountOperationKeepsTheAccountTab() {
    let navigation = AppNavigation()
    let link = OpenedInvitation(token: "jeton")
    navigation.select(.account)
    navigation.blocksTabChanges = true
    #expect(!navigation.select(.today))
    navigation.openList(UUID())
    navigation.openInvitations()
    navigation.openWeek()
    navigation.cook(Self.entry(day: "2026-12-10"))
    #expect(navigation.tab == .account)
    #expect(navigation.lists.isEmpty)
    #expect(navigation.menus.isEmpty)
    #expect(navigation.menusRecipe == nil)
    #expect(navigation.presentable(link) == nil)

    navigation.blocksTabChanges = false
    #expect(navigation.presentable(link) == link)
    let list = UUID()
    navigation.openList(list)
    #expect(navigation.tab == .lists)
    #expect(navigation.lists == [.list(list)])
  }

  /// Page de Compte ouverte d'ailleurs (#336) : elle remplace celle qui l'était, et une opération de compte la garde.
  @Test func anAccountPageOpensFromElsewhere() {
    let navigation = AppNavigation()
    navigation.select(.menus)
    navigation.openAccount(.agents)
    #expect(navigation.tab == .account)
    #expect(navigation.account == [.agents])
    navigation.openAccount(.userConnection)
    #expect(navigation.account == [.userConnection])
    navigation.blocksTabChanges = true
    navigation.openAccount(.agents)
    #expect(navigation.account == [.userConnection])
  }

  @Test func remapFollowsTheListIdentifier() {
    let navigation = AppNavigation()
    let old = UUID()
    let new = UUID()
    navigation.lists = [.invitations, .list(old)]
    navigation.remap(IdentifierRemap(identifiers: [old: new]))
    #expect(navigation.lists == [.invitations, .list(new)])
  }

  /// Changement de compte : les menus de l'ancien compte partent, les listes locales restent. Déconnexion et
  /// suppression : tout part.
  @Test func accountChangesClearPrivateRoutes() {
    let navigation = AppNavigation()
    let list = UUID()
    navigation.openList(list)
    navigation.cook(Self.entry(day: "2026-12-10"))
    navigation.bookRecipe = UUID()
    let timer = RecipeDestination(
      accountId: UUID(), entryId: UUID(), revision: 1, source: RecipeDestination.stepTimer, stepIndex: 0)
    navigation.stepTarget = RecipeStepTarget(timer, recipeId: UUID())
    #expect(navigation.stepTarget != nil)
    navigation.closeShoppingRecipe()
    #expect(navigation.stepTarget == nil)
    navigation.stepTarget = RecipeStepTarget(timer, recipeId: UUID())
    navigation.closeMenusRoutes()
    #expect(navigation.stepTarget == nil)
    #expect(navigation.menus.isEmpty)
    #expect(navigation.menusRecipe == nil)
    #expect(navigation.bookRecipe == nil)
    #expect(navigation.lists == [.list(list)])
    navigation.closeAccountRoutes()
    #expect(navigation.lists.isEmpty)
  }
}
