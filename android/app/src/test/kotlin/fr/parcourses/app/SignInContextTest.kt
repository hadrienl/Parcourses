package fr.parcourses.app

import android.app.Application
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Raison de « Se connecter » et action reprise ensuite. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SignInContextTest {
    private val container =
        AppContainer(RuntimeEnvironment.getApplication(), config = null) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }

    @After
    fun tearDown() = container.database.close()

    @Test
    fun theReasonFollowsWhatTheAccountWanted() {
        val navigation = newNavigation()
        navigation.signIn(container, AfterSignIn.Share("liste"))
        assertEquals(Route.SignIn(SignInContext.Share), navigation.current)
        assertEquals(AfterSignIn.Share("liste"), container.afterSignIn)
        navigation.back()
        navigation.signIn(container, AfterSignIn.Invitation)
        assertEquals(Route.SignIn(SignInContext.Invitation), navigation.current)
    }

    /** « Partager » abandonné par Retour : une connexion ordinaire, plus tard, n'ouvre pas le partage. */
    @Test
    fun anAbandonedShareIsForgotten() {
        val navigation = newNavigation()
        navigation.signIn(container, AfterSignIn.Share("liste"))
        navigation.back()
        navigation.signIn(container)
        assertEquals(Route.SignIn(), navigation.current)
        assertNull(container.afterSignIn)
    }

    /** Lien touché pendant que « Se connecter » est ouvert : un seul écran, sa raison change sur place. */
    @Test
    fun aLinkReplacesTheReasonOfAnOpenSignIn() {
        val navigation = newNavigation()
        navigation.openAccount()
        navigation.signIn(container)
        navigation.signIn(container, AfterSignIn.Invitation)
        assertEquals(listOf(Route.Account, Route.SignIn(SignInContext.Invitation)), navigation.overlay)
        assertEquals(AfterSignIn.Invitation, container.afterSignIn)
        // Même sur « Bon retour », compte déjà connecté : la fin de la connexion ouvre l'invitation.
        container.offerInvitation("jeton")
        container.accountKind.write(AccountKind.Email)
        navigation.openInvitationLink(container, signedIn = true)
        assertEquals(2, navigation.overlay.size)
        navigation.back(container)
        assertEquals(2, navigation.overlay.size)
        assertTrue(navigation.current is Route.Invitation)
        navigation.back(container)
        assertEquals(listOf<Any>(Route.Account), navigation.overlay)
        assertNull(container.pendingInvitation.value)
    }

    /** Même chose depuis Connexion utilisateur (#336) : la page tenue par une saisie garde sa place et son étape. */
    @Test
    fun aLinkKeepsAUserConnectionUnderWay() {
        val navigation = newNavigation()
        navigation.openUserConnection(container)
        assertEquals(listOf(Route.Account, Route.UserConnection()), navigation.overlay)
        assertFalse(navigation.isSigningIn)
        navigation.holdsUserConnection = true
        assertTrue(navigation.isSigningIn)
        navigation.signIn(container, AfterSignIn.Invitation)
        assertEquals(listOf(Route.Account, Route.UserConnection(SignInContext.Invitation)), navigation.overlay)
        container.offerInvitation("jeton")
        container.accountKind.write(AccountKind.Email)
        navigation.closeSignIn(container, showsLists = true)
        assertTrue(navigation.current is Route.Invitation)
    }

    /** Rien de saisi : la page n'est pas une connexion en cours, « Se connecter » s'ouvre par-dessus. */
    @Test
    fun anIdleUserConnectionDoesNotHoldALink() {
        val navigation = newNavigation()
        navigation.openUserConnection(container)
        navigation.signIn(container, AfterSignIn.Invitation)
        assertEquals(Route.SignIn(SignInContext.Invitation), navigation.current)
    }

    /** « Voir mes listes » ouvre les listes ; Retour ramène à Compte. */
    @Test
    fun theEndOfAUserConnectionShowsTheLists() {
        val navigation = newNavigation()
        container.accountKind.write(AccountKind.Email)
        navigation.openUserConnection(container)
        navigation.closeSignIn(container, showsLists = true)
        assertTrue(navigation.overlay.isEmpty())
        assertEquals(AppTab.Lists, navigation.tab)

        navigation.openUserConnection(container)
        navigation.back(container)
        assertEquals(listOf<Any>(Route.Account), navigation.overlay)
    }

    /** « Se reconnecter » depuis une page de Compte : « Voir mes listes » ouvre aussi les listes. */
    @Test
    fun theListsOpenAfterReconnectingFromAnAccountPage() {
        for (page in listOf(Route.UserConnection(), Route.Agents)) {
            val navigation = newNavigation()
            container.accountKind.write(AccountKind.Email)
            navigation.present(Route.Account)
            navigation.present(page)
            navigation.signIn(container)
            navigation.closeSignIn(container, showsLists = true)
            assertTrue(navigation.overlay.isEmpty())
            assertEquals(AppTab.Lists, navigation.tab)
        }
    }

    /** Compte e-mail sans session : la carte ne pourrait pas se lire, la connexion passe d'abord. */
    @Test
    fun aLinkWithoutASessionSignsInFirst() {
        val navigation = newNavigation()
        navigation.recipe = "e1"
        navigation.openInvitationLink(container, signedIn = false)
        assertEquals(Route.SignIn(SignInContext.Invitation), navigation.current)
        assertNull(navigation.recipe)
    }

    /** Carte directe pour un compte e-mail connecté ; connexion d'abord pour un anonyme ou une session perdue. */
    @Test
    fun onlyASignedInEmailAccountOpensTheInvitationDirectly() {
        assertTrue(AccountState(AccountKind.Email).opensInvitationDirectly)
        assertFalse(AccountState(AccountKind.Email, needsSignIn = true).opensInvitationDirectly)
        assertFalse(AccountState(AccountKind.Anonymous).opensInvitationDirectly)
    }
}
