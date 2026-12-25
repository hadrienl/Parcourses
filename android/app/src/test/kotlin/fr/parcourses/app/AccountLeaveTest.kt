package fr.parcourses.app

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.network.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** [ParcoursesApp] reliée à un serveur qui ne répond jamais : sans configuration, la vue Compte n'a pas de compte. */
class UnreachableServerParcoursesApp : ParcoursesApp() {
    override fun createContainer(): AppContainer =
        AppContainer(this, config = SupabaseConfig.create("http://127.0.0.1:9", "sb_publishable_test")) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }
}

/** Connexion utilisateur recouverte par un lien d'invitation (#260) : sa confirmation est fermée pour de bon. */
@RunWith(AndroidJUnit4::class)
@Config(application = UnreachableServerParcoursesApp::class)
class AccountLeaveTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<UnreachableServerParcoursesApp>()

    @Before
    fun setUp() {
        app.container.accountKind.write(AccountKind.Email)
    }

    /** Même action et même composant au lancement et pour le lien : sinon `ActivityScenario` perd son activité. */
    private fun intent() = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java)

    private fun await(tag: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    @Test
    fun aLinkClosesTheDeletionConfirmationForGood() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            await("lists-account")
            rule.onNodeWithTag("lists-account").performClick()
            await(TAG_ACCOUNT_USER)
            rule.onNodeWithTag(TAG_ACCOUNT_USER).performClick()
            await(TAG_ACCOUNT_DELETE)
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().performClick()
            await(TAG_ACCOUNT_DELETE_CONFIRM)

            val link = intent().setData(Uri.parse("parcourses://invitation#$TOKEN"))
            scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, link) }
            await(TAG_INVITATION_CLOSE)
            rule.onNodeWithTag(TAG_INVITATION_CLOSE).performClick()

            // Connexion utilisateur attendait dessous, sans sa confirmation.
            await(TAG_ACCOUNT_DELETE)
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE_CONFIRM).assertDoesNotExist()
        }
    }

    private companion object {
        const val TAG_INVITATION_CLOSE = "invitation-close"
        const val TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"
    }
}
