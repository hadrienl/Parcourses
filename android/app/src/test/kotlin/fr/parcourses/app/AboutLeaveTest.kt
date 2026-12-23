package fr.parcourses.app

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Confirmations de la vue Compte et de Connexion utilisateur dans l'activité réelle (#226) : un lien reçu recouvre l'écran, et rien ne se rouvre au
 * retour ; une rotation les garde.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = InMemoryParcoursesApp::class)
class AboutLeaveTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<InMemoryParcoursesApp>()
    private val container get() = app.container

    @Before
    fun setUp() {
        container.deletionFlag.clear()
        // La carte d'invitation s'ouvre directement, sans passer par la connexion.
        container.accountKind.write(AccountKind.Email)
    }

    /** Même action et même composant au lancement et pour le lien : sinon `ActivityScenario` perd son activité. */
    private fun intent() = Intent(Intent.ACTION_VIEW).setClass(app, MainActivity::class.java)

    private fun await(tag: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun openConfirmation() {
        await("lists-account")
        rule.onNodeWithTag("lists-account").performClick()
        rule.onNodeWithTag(TAG_ACCOUNT_USER).performClick()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().performClick()
        await(TAG_ACCOUNT_DELETE_CONFIRM)
    }

    @Test
    fun aLinkClosesTheDeletionConfirmationForGood() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            openConfirmation()
            val link = intent().setData(Uri.parse("parcourses://invitation#$TOKEN"))
            scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, link) }
            await(TAG_INVITATION_CLOSE)
            rule.onNodeWithTag(TAG_INVITATION_CLOSE).performClick()

            // La page attendait dessous : elle se retrouve dès l'invitation fermée.
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE_CONFIRM).assertDoesNotExist()
        }
    }

    @Test
    fun aRotationKeepsTheDeletionConfirmation() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            openConfirmation()
            scenario.recreate()
            await(TAG_ACCOUNT_DELETE_CONFIRM)
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE_CONFIRM).assertIsDisplayed()
        }
    }

    /** « Réinitialiser la session » : le blocage vient du stockage chiffré, imité ici autour de l'écran seul. */
    @Test
    fun leavingClosesTheSessionResetConfirmation() {
        val navigation = newNavigation()
        val stuck = MutableStateFlow(true)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    ParcoursesTheme {
                        if (navigation.current == Route.Account) {
                            AccountRoute(container, navigation, SessionLostActions(), stuck)
                        }
                    }
                }
            }
            rule.runOnIdle { navigation.openAccount() }
            rule.onNodeWithTag(TAG_SESSION_RESET).performScrollTo().performClick()
            rule.onNodeWithTag(TAG_SESSION_RESET_CONFIRM).assertIsDisplayed()

            rule.runOnIdle { navigation.present(Route.SignIn()) }
            rule.onNodeWithTag(TAG_SESSION_RESET_CONFIRM).assertDoesNotExist()
            rule.runOnIdle { navigation.back() }

            rule.onNodeWithTag(TAG_SESSION_RESET).performScrollTo().assertIsDisplayed()
            rule.onNodeWithTag(TAG_SESSION_RESET_CONFIRM).assertDoesNotExist()
        }
    }

    private companion object {
        const val TAG_INVITATION_CLOSE = "invitation-close"
        const val TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"
    }
}
