package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountDeletion
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.account.InMemoryAccountDeletionFlag
import fr.parcourses.core.data.account.InMemoryAccountKindFlag
import fr.parcourses.core.data.account.LocalDataPurge
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.data.sync.InMemorySyncCursors
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Écran Compte (#108) et À propos sans section Compte : adresse, prénom, déconnexion et suppression sont dans Compte ;
 * À propos ne garde « Vos données » que pour un compte anonyme. Libellés lus et cibles tactiles. Textes d'un compte
 * e-mail (#87, lot 87.8, #122) : purgé après 3 ans sans utilisation, jamais les 365 jours d'un compte anonyme.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AccountScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val app = RuntimeEnvironment.getApplication()
    private val text = { id: Int -> app.getString(id) }

    private val email =
        AccountUiState(account = AccountState(AccountKind.Email, email = "hadrien@exemple.fr", displayName = "Hadrien"))

    /** Réglage de l'appareil (#235) : sans compte aussi, actif par défaut, gardé. */
    @Test
    fun theRecipeReminderIsSetWithoutAnAccount() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        rule.setContent { ParcoursesTheme { AccountScreen(AccountUiState(), AccountActions(), onBack = {}) } }
        rule
            .onNodeWithTag(TAG_REMINDER_SETTING)
            .performScrollTo()
            .assertIsOn()
            .performClick()
            .assertIsOff()
        assertFalse(RecipeFavoriteReminders.isEnabled(context))
        rule.onNodeWithTag(TAG_REMINDER_SETTING).performClick()
        assertTrue(RecipeFavoriteReminders.isEnabled(context))
    }

    @Test
    fun theAccountScreenShowsTheAddressTheNameSignOutAndDeletion() {
        val calls = mutableListOf<String>()
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    account = email,
                    accountActions =
                        AccountActions(
                            onSignOutRequest = { calls += "signOut" },
                            onEditName = { calls += "name" },
                        ),
                    onBack = { calls += "back" },
                    links = AccountLinks(onAbout = { calls += "about" }),
                    accountDeletionActions = AccountDeletionActions(onRequest = { calls += "delete" }),
                )
            }
        }
        rule.onNodeWithText(text(R.string.account_title)).assertExists()
        // Libellé et valeur en une seule annonce, sur une ligne de 56 dp.
        rule
            .onNodeWithTag(TAG_ACCOUNT_EMAIL)
            .assert(hasText(text(R.string.account_email)))
            .assert(hasText("hadrien@exemple.fr"))
            .assertHeightIsAtLeast(56.dp)
        rule
            .onNodeWithTag(TAG_ACCOUNT_NAME)
            .assert(hasText("Hadrien"))
            .assertHasClickAction()
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        rule.onNodeWithText(text(R.string.account_note)).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertHeightIsAtLeast(48.dp).performClick()
        // « Vos données », lu comme un titre, puis « Supprimer mes données… ».
        rule
            .onNodeWithText(text(R.string.about_account_title))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule
            .onNodeWithTag(TAG_ACCOUNT_DELETE)
            .performScrollTo()
            .assert(hasText(text(R.string.about_account_action)))
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        rule
            .onNodeWithTag(TAG_ACCOUNT_ABOUT)
            .performScrollTo()
            .assertHeightIsAtLeast(56.dp)
            .performClick()
        rule
            .onNodeWithTag(TAG_ACCOUNT_BACK)
            .assert(hasContentDescription(text(R.string.account_back)))
            .performClick()
        assertEquals(listOf("name", "signOut", "delete", "about", "back"), calls)
        // Déjà connecté : rien à connecter.
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_IN).assertDoesNotExist()
        // Pas de reconnexion tant que la session est là.
        rule.onNodeWithTag(TAG_ACCOUNT_SESSION_LOST).assertDoesNotExist()
    }

    @Test
    fun aLostSessionOffersToReconnectAtTheTopInsteadOfSigningOut() {
        var signIns = 0
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    account = email.copy(account = email.account.copy(needsSignIn = true)),
                    accountActions = AccountActions(onSignIn = { signIns++ }),
                    onBack = {},
                )
            }
        }
        rule
            .onNodeWithText(text(R.string.account_session_lost))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        rule.onNodeWithTag(TAG_ACCOUNT_RECONNECT).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, signIns)
        // Session perdue : pas de déconnexion ici, on se reconnecte ou on continue sans compte depuis les listes.
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertDoesNotExist()
        // Le prénom ne pourrait pas partir sans session : la ligne n'est pas modifiable (comme iOS).
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assertIsNotEnabled()
    }

    @Test
    fun aSignOutInProgressDisablesTheButtonAndTheDialogsAskFirst() {
        var state by mutableStateOf(email.copy(signingOut = true))
        rule.setContent { ParcoursesTheme { AccountScreen(account = state, accountActions = AccountActions(), {}) } }
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertIsNotEnabled()

        state = email.copy(confirmingSignOut = true, unsentChanges = 2)
        rule.onNodeWithText(text(R.string.account_sign_out_title)).assertExists()
        rule.onNodeWithText(text(R.string.account_sign_out_unsent)).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT_CONFIRM).assertExists()

        state = email.copy(editingName = true)
        rule.onNodeWithTag(TAG_ACCOUNT_NAME_FIELD).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_NAME_SAVE).assertExists()
    }

    @Test
    fun withoutAFirstNameTheRowOffersToAddOne() {
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    account = email.copy(account = email.account.copy(displayName = null)),
                    accountActions = AccountActions(),
                    onBack = {},
                )
            }
        }
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assert(hasText(text(R.string.account_name_missing)))
    }

    @Test
    fun aboutNoLongerHasAnAccountSection() {
        rule.setContent { ParcoursesTheme { AboutScreen("1.0 (1)", {}, isEmailAccount = true) } }
        rule.onNodeWithText(text(R.string.account_title)).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assertDoesNotExist()
        // Compte e-mail : la suppression est dans l'écran Compte, pas « ci-dessous ».
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_account_title)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_privacy_deletion_account)).assertExists()
        rule.onNodeWithText(text(R.string.about_privacy_data_email)).assertExists()
        rule.onNodeWithText(text(R.string.about_privacy_data)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_privacy_deletion)).assertDoesNotExist()
        // Un compte e-mail est purgé après 3 ans sans utilisation, pas 365 jours (#118, #122). Même texte qu'iOS.
        assertEquals(
            "Vous pouvez supprimer ces données à tout moment depuis l'écran Compte. Sur nos serveurs, elles " +
                "sont aussi supprimées après 3 ans sans utilisation de l'app ; un e-mail vous prévient au moins " +
                "30 jours avant.",
            text(R.string.about_privacy_deletion_account),
        )
        rule.onNodeWithText(ANONYMOUS_PURGE, substring = true).assertDoesNotExist()
        // La politique de confidentialité reste dans À propos, pour tous les comptes.
        rule
            .onNodeWithTag(TAG_PRIVACY_POLICY)
            .performScrollTo()
            .assert(hasText(text(R.string.about_privacy_policy)))
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun anAnonymousAccountKeepsItsDataSectionInAbout() {
        var deletions = 0
        rule.setContent {
            ParcoursesTheme {
                AboutScreen("1.0 (1)", {}, accountDeletionActions = AccountDeletionActions(onRequest = { deletions++ }))
            }
        }
        rule.onNodeWithText(text(R.string.account_title)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_privacy_deletion)).assertExists()
        rule.onNodeWithText(text(R.string.about_account_body)).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().performClick()
        assertEquals(1, deletions)
    }

    @Test
    fun theDeletionInTheAccountScreenNamesTheEmailAccount() {
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    account = email,
                    accountActions = AccountActions(),
                    onBack = {},
                    accountDeletion = AccountDeletionUiState(confirming = true),
                )
            }
        }
        // Mêmes textes qu'iOS : l'adresse et le prénom partent aussi, pas un « identifiant anonyme ».
        rule.onNodeWithText(text(R.string.about_account_body_email)).performScrollTo().assertExists()
        rule.onNodeWithText(text(R.string.about_account_body)).assertDoesNotExist()
        val confirmation = text(R.string.about_account_confirm_body_email)
        rule.onNodeWithText(confirmation).assertExists()
        // Une liste partagée passe à un membre (#87, lot 87.8) ; rien sur la purge d'un compte anonyme.
        assertTrue(
            confirmation.contains("ainsi que votre compte (adresse e-mail et prénom). ${AboutScreenTest.SHARED_LISTS}"),
        )
        rule.onNodeWithText(ANONYMOUS_PURGE, substring = true).assertDoesNotExist()
    }

    /**
     * Suppression lancée depuis l'écran Compte, serveur hors d'atteinte (C3) : la purge efface le drapeau
     * `account.kind`, mais le message final reste celui d'un compte e-mail (écrire), sans les 365 jours : le type de
     * compte a été noté dans le drapeau de suppression (#122).
     */
    @Test
    fun aDeletionFromTheAccountScreenOutOfReachAsksToWriteToUs() {
        val db = ParcoursesDatabaseFactory.createInMemory(app, Dispatchers.IO, AndroidSQLiteDriver())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val kindFlag = InMemoryAccountKindFlag().apply { write(AccountKind.Email) }
            val controller =
                AccountDeletionController(
                    AccountDeletion(
                        gatewayWithoutSession(),
                        InMemoryAccountDeletionFlag(),
                        LocalDataPurge(db, InMemorySyncCursors(), accountKind = kindFlag),
                        IdleAccountDeletionHost(),
                        isOnline = { true },
                        accountKind = { kindFlag.kind.value },
                    ),
                    scope,
                )
            val model = AccountDeletionViewModel(controller.state, { false }, controller::start, localOnly = false)
            rule.setContent {
                ParcoursesTheme {
                    val deletion by model.state.collectAsState()
                    val outcome by controller.state.collectAsState()
                    AccountScreen(
                        account = email,
                        accountActions = AccountActions(),
                        onBack = {},
                        accountDeletion = deletion,
                        accountDeletionActions = model.actions,
                    )
                    AccountDeletionOverlay(outcome, AccountDeletionOverlayActions(), localOnly = false)
                }
            }
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().performClick()
            rule.waitUntil(
                TIMEOUT_MS,
            ) { rule.onAllNodesWithTag(TAG_ACCOUNT_DELETE_CONFIRM).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag(TAG_ACCOUNT_DELETE_CONFIRM).performClick()

            rule.waitUntil(TIMEOUT_MS) { controller.state.value is AccountDeletionState.DoneLocally }
            assertEquals(AccountDeletionState.DoneLocally(emailAccount = true), controller.state.value)
            // La purge a bien effacé le drapeau : le type du compte a été noté avant, dans le drapeau de suppression.
            assertEquals(AccountKind.Anonymous, kindFlag.kind.value)
            rule
                .onNodeWithTag(TAG_ACCOUNT_MESSAGE)
                .assert(hasText(text(R.string.about_account_done_local_body_email)))
            rule.onNodeWithText(text(R.string.about_account_done_local_body)).assertDoesNotExist()
            rule.onNodeWithTag(TAG_ACCOUNT_WRITE).assertIsDisplayed()
        } finally {
            scope.cancel()
            db.close()
        }
    }

    /** Compte anonyme : connexion et À propos, sans données de compte ; sans serveur, À propos seul (#233). */
    @Test
    fun anAnonymousAccountCanSignInAndReadAbout() {
        var links by mutableStateOf(AccountLinks(signIn = true))
        var signIns = 0
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(AccountUiState(), AccountActions(onSignIn = { signIns++ }), {}, links = links)
            }
        }
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_IN).assertHeightIsAtLeast(56.dp).performClick()
        assertEquals(1, signIns)
        rule.onNodeWithTag(TAG_ACCOUNT_EMAIL).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT_BADGE, useUnmergedTree = true).assertDoesNotExist()

        // Déconnexion en attente de purge : se reconnecter ouvrirait un compte que la purge effacerait.
        links = AccountLinks(signIn = true, signInEnabled = false, aboutNeedsAttention = true)
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_IN).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT).assert(hasContentDescription("À propos, action requise"))
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT_BADGE, useUnmergedTree = true).assertExists()

        links = AccountLinks()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_IN).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT).assertIsDisplayed()
    }

    private companion object {
        /** Purge réservée aux comptes anonymes (`about_privacy_deletion`, `about_account_done_local_body`). */
        const val ANONYMOUS_PURGE = "365 jours"
        const val TIMEOUT_MS = 5_000L
    }
}
