package fr.parcourses.app

import android.app.Application
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
