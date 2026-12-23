package fr.parcourses.app

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavKey
import fr.parcourses.core.data.sync.IdentifierRemap
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Navigation neuve, comme au premier lancement, semaine du 7 décembre 2026. */
internal fun newNavigation(): AppNavigation =
    AppNavigation(
        mutableStateOf(AppTab.Today),
        mutableStateOf(null),
        mapOf(
            AppTab.Today to mutableListOf<NavKey>(Route.Today),
            AppTab.Menus to mutableListOf<NavKey>(Route.Menus("2026-12-07")),
            AppTab.Recipes to mutableListOf<NavKey>(Route.Recipes()),
            AppTab.Lists to mutableListOf<NavKey>(Route.Lists),
        ),
        mutableStateListOf(),
    )

/** Navigation de la racine à onglets (#212). Mêmes cas qu'`AppNavigationTests` d'iOS, puis ceux d'Android. */
class AppNavigationTest {
    private val navigation = newNavigation()
    private val today = LocalDate.of(2026, 12, 10)

    private fun dish(day: String) = MenuEntry("e1", "cal", day, 0, 2.0, MenuRecipe("Curry", emptyList()), ready = true)

    private fun names(tab: AppTab) = navigation.stack(tab).map { it::class.simpleName }

    private fun listIds() = navigation.lists.mapNotNull { (it as? Route.ListDetail)?.listId }

    private val week get() = (navigation.stack(AppTab.Menus).first() as Route.Menus).week
    private val day get() = (navigation.stack(AppTab.Menus).getOrNull(1) as? Route.MenuDay)?.day

    @Test
    fun startsOnToday() {
        assertEquals(AppTab.Today, navigation.tab)
        assertEquals(Route.Today, navigation.current)
        assertNull(navigation.recipe)
        assertTrue(navigation.showsTabBar)
    }

    /** Une liste ouverte remplace le détail précédent, et une liste déjà ouverte ne s'empile pas une seconde fois. */
    @Test
    fun openingAListSelectsListsAndReplacesTheDetail() {
        navigation.openList("a")
        assertEquals(AppTab.Lists, navigation.tab)
        val first = navigation.current
        navigation.openList("a")
        assertEquals(first, navigation.current)
        navigation.openInvitations()
        assertEquals(listOf("Lists", "Invitations"), names(AppTab.Lists))
        navigation.openInvitations()
        navigation.openList("b")
        assertEquals(listOf("b"), listIds())
        assertEquals(2, navigation.lists.size)
    }

    /** Un jour ouvert depuis l'accueil : Menus, ce jour sur sa semaine ; « Menus » revient à la semaine en cours. */
    @Test
    fun aDayOpensOnItsWeekThenMenusReturnsToThisWeek() {
        navigation.openDay("2027-01-06")
        assertEquals(AppTab.Menus, navigation.tab)
        assertEquals("2027-01-04", week)
        assertEquals("2027-01-06", day)
        navigation.back()
        assertTrue(navigation.current is Route.Menus)

        navigation.openWeek(today)
        assertEquals(listOf("Menus"), names(AppTab.Menus))
        assertEquals("2026-12-07", week)
    }

    /** Depuis l'écran Menus, le jour se pose sur la semaine affichée, qui garde son état. */
    @Test
    fun aDayOpenedFromMenusKeepsTheShownWeek() {
        navigation.select(AppTab.Menus)
        val shown = navigation.current
        navigation.openDay("2026-12-16")
        assertEquals(shown, navigation.stack(AppTab.Menus).first())
        assertEquals("2026-12-16", day)
        navigation.openDay("demain")
        assertEquals("2026-12-16", day)
    }

    /** « Cuisiner » : le jour du plat, puis sa recette par-dessus ; un autre jour ferme la recette. */
    @Test
    fun cookOpensTheDayAndTheRecipe() {
        navigation.cook(dish("2026-12-10"))
        assertEquals(AppTab.Menus, navigation.tab)
        assertEquals("2026-12-10", day)
        assertEquals("e1", navigation.recipe)
        navigation.openWeek(today)
        assertNull(navigation.recipe)
    }

    /** Changer d'onglet ne touche à aucune pile ; un second appui ramène l'onglet choisi à sa racine. */
    @Test
    fun switchingTabsKeepsEveryStackAndASecondTapReturnsToTheRoot() {
        navigation.openList("a")
        navigation.openDay("2026-12-10")
        val stacks = AppTab.entries.map { navigation.stack(it).toList() }
        for (tab in listOf(AppTab.Recipes, AppTab.Today, AppTab.Lists)) navigation.select(tab)
        assertEquals(stacks, AppTab.entries.map { navigation.stack(it).toList() })

        navigation.select(AppTab.Lists)
        assertEquals(listOf("Lists"), names(AppTab.Lists))
        assertEquals("2026-12-10", day)
    }

    /** Retour : l'écran du dessous, la racine de l'onglet, puis Aujourd'hui. */
    @Test
    fun backGoesUpThenToToday() {
        navigation.openList("a")
        navigation.present(Route.SignIn())
        navigation.present(Route.SignIn())
        assertEquals(1, navigation.overlay.size)
        navigation.back()
        assertEquals("a", (navigation.current as Route.ListDetail).listId)
        navigation.back()
        assertEquals(Route.Lists, navigation.current)
        navigation.back()
        assertEquals(Route.Today, navigation.current)
    }

    /** Compte (#226) : par-dessus l'onglet, barre retirée ; À propos s'y pose une fois ; Retour revient à l'onglet. */
    @Test
    fun theAccountOpensOverTheTabAndGoesBackToIt() {
        navigation.openAccountPage(Route.About)
        assertEquals(Route.Today, navigation.current)
        navigation.select(AppTab.Recipes)
        repeat(2) { navigation.openAccount() }
        repeat(2) { navigation.openAccountPage(Route.About) }
        assertEquals(listOf(Route.Account, Route.About), navigation.overlay)
        assertFalse(navigation.showsTabBar)
        navigation.back()
        assertEquals(Route.Account, navigation.current)
        navigation.back()
        assertTrue(navigation.current is Route.Recipes)
        assertTrue(navigation.showsTabBar)
    }

    /** Lien d'invitation ouvert depuis Compte : refermé, il y ramène ; accepté, la liste n'a rien par-dessus. */
    @Test
    fun anInvitationAcceptedOverTheAccountShowsItsList() {
        navigation.openAccount()
        navigation.openInvitationLink()
        navigation.back()
        assertEquals(Route.Account, navigation.current)
        navigation.openInvitationLink()
        navigation.openAcceptedList("a")
        assertEquals("a", (navigation.current as Route.ListDetail).listId)
        assertTrue(navigation.showsTabBar)
    }

    @Test
    fun remapFollowsTheListIdentifier() {
        navigation.openList("old")
        navigation.select(AppTab.Today)
        navigation.remap(IdentifierRemap(mapOf("old" to "new")))
        assertEquals(listOf("new"), listIds())
    }

    /**
     * Changement de compte : les menus et la recherche de l'ancien compte partent, les listes locales restent.
     * Déconnexion et suppression : tout part, mode courses compris.
     */
    @Test
    fun accountChangesClearPrivateRoutes() {
        val book = navigation.stack(AppTab.Recipes).single()
        navigation.openList("a")
        navigation.lists.add(Route.Shopping("a", "s1"))
        navigation.cook(dish("2026-12-10"))
        navigation.closeMenusRoutes(today)
        assertEquals(listOf("Menus"), names(AppTab.Menus))
        assertNotEquals(book, navigation.stack(AppTab.Recipes).single())
        assertNull(navigation.recipe)
        assertEquals(listOf("a"), listIds())

        navigation.openAccount()
        navigation.openAccountPage(Route.About)
        navigation.closeAccountRoutes(today)
        assertEquals(listOf("Lists"), names(AppTab.Lists))
        // L'écran reste affiché sous le voile ; tout repart sur Aujourd'hui à la fin, sous Compte.
        assertEquals(Route.About, navigation.current)
        navigation.reset(today)
        // Demandé depuis Compte : on y revient, sur Aujourd'hui.
        assertEquals(listOf(Route.Account), navigation.overlay)
        navigation.back()
        assertEquals(Route.Today, navigation.current)
    }

    /** La barre se retire en magasin, pendant le partage et sous les écrans communs. */
    @Test
    fun theBarLeavesDuringShoppingAndUnderSharedScreens() {
        navigation.openList("a")
        assertTrue(navigation.showsTabBar)
        for (route in listOf(Route.StorePicker("a"), Route.Shopping("a", null), Route.ShareList("a"))) {
            navigation.lists.add(route)
            assertFalse("$route", navigation.showsTabBar)
            navigation.back()
        }
        navigation.present(Route.SignIn())
        assertFalse(navigation.showsTabBar)
    }

    /** Invitation acceptée : la liste s'ouvre dans Listes ; pendant des courses, par-dessus le magasin. */
    @Test
    fun anAcceptedInvitationOpensItsList() {
        navigation.openInvitationLink()
        val first = navigation.current as Route.Invitation
        navigation.recipe = "e1"
        navigation.openInvitationLink()
        // Un seul écran d'invitation, neuf : son modèle lit le jeton du second lien. La recette le cacherait.
        assertEquals(1, navigation.overlay.size)
        assertNotEquals(first.slot, (navigation.current as Route.Invitation).slot)
        assertNull(navigation.recipe)
        navigation.openAcceptedList("a")
        assertEquals(listOf("a"), listIds())
        assertEquals(navigation.lists.last(), navigation.current)

        navigation.lists.add(Route.Shopping("a", "s1"))
        navigation.openAcceptedList("b")
        assertEquals(listOf("Lists", "ListDetail", "Shopping", "ListDetail"), names(AppTab.Lists))
        assertFalse(navigation.showsTabBar)
    }

    /** Réponse lente : l'invitation acceptée n'arrache pas à la recette ou à l'onglet ouverts entre-temps. */
    @Test
    fun anInvitationAcceptedLateIsOnlyFollowedFromWhereItWasAccepted() {
        assertTrue(navigation.showsInvitations)
        navigation.openInvitations()
        assertTrue(navigation.showsInvitations)
        navigation.recipe = "e1"
        assertFalse(navigation.showsInvitations)
        navigation.recipe = null
        navigation.select(AppTab.Menus)
        assertFalse(navigation.showsInvitations)
        navigation.select(AppTab.Today)
        navigation.present(Route.SignIn())
        assertFalse(navigation.showsInvitations)
    }

    /** Lien de la Live Update : le magasin, sans rien par-dessus, même depuis un autre onglet. */
    @Test
    fun aLiveUpdateLinkShowsTheShop() {
        navigation.cook(dish("2026-12-10"))
        navigation.present(Route.SignIn())
        navigation.openLinkedShopping(visit)
        assertTrue(navigation.current is Route.Shopping)
        assertNull(navigation.recipe)
        val shop = navigation.current
        navigation.openLinkedShopping(visit)
        assertEquals(shop, navigation.current)
    }

    // region Reprise au lancement

    private val visit = ResumableVisit("a", "s1", "v1")
    private val resumed = listOf("Lists", "ListDetail", "Shopping")

    @Test
    fun aColdStartResumesTheOpenVisitOnce() =
        runTest {
            assertTrue(navigation.resumeOnLaunch(LaunchResume(), coldStart = true) { visit })
            assertEquals(AppTab.Lists, navigation.tab)
            assertEquals(resumed, names(AppTab.Lists))
        }

    @Test
    fun aRecreationNeverResumesAgain() =
        runTest {
            val gate = LaunchResume()
            navigation.resumeOnLaunch(gate, coldStart = true) { visit }
            // La personne revient à l'accueil, puis tourne le téléphone : l'effet de lancement est rejoué.
            repeat(resumed.size) { navigation.back() }
            assertEquals(Route.Today, navigation.current)
            var looked = false
            assertFalse(navigation.resumeOnLaunch(gate, coldStart = false) { visit.also { looked = true } })
            // Même un second « lancement à froid » du même processus (activité refermée puis rouverte) ne reprend rien.
            assertFalse(navigation.resumeOnLaunch(gate, coldStart = true) { visit.also { looked = true } })
            assertEquals(Route.Today, navigation.current)
            assertFalse(looked)
        }

    @Test
    fun aRestoredActivityDoesNotResumeEvenOnItsFirstComposition() =
        runTest {
            // Mort du processus : nouveau conteneur, mais l'activité revient avec son état et ses piles.
            assertFalse(navigation.resumeOnLaunch(LaunchResume(), coldStart = false) { visit })
            assertEquals(Route.Today, navigation.current)
        }

    @Test
    fun aRecreationDuringTheLookupStillResumes() =
        runTest {
            // #54, M2 : rotation pendant la lecture de la visite, dans les premières millisecondes du lancement.
            val gate = LaunchResume()
            val lookup = launch { navigation.resumeOnLaunch(gate, coldStart = true) { awaitCancellation() } }
            runCurrent()
            lookup.cancelAndJoin()

            // L'activité recréée n'est pas un lancement à froid, mais la reprise n'a jamais eu lieu.
            assertTrue(navigation.resumeOnLaunch(gate, coldStart = false) { visit })
            assertEquals(resumed, names(AppTab.Lists))
            // Et une seule fois.
            repeat(resumed.size) { navigation.back() }
            assertFalse(navigation.resumeOnLaunch(gate, coldStart = false) { visit })
        }

    @Test
    fun nothingIsResumedWithoutAVisitOrAfterTheUserMoved() =
        runTest {
            assertFalse(navigation.resumeOnLaunch(LaunchResume(), coldStart = true) { null })
            assertEquals(Route.Today, navigation.current)
            navigation.select(AppTab.Recipes)
            assertFalse(navigation.resumeShopping(visit))
            assertEquals(AppTab.Recipes, navigation.tab)
        }

    // endregion
}

/** La barre se voit tant qu'aucun écran ne la recouvre. */
private val AppNavigation.showsTabBar: Boolean get() = overlay.isEmpty() && underTabs == stack(tab).size
