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
import androidx.compose.ui.test.assertIsNotFocused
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
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountDeletion
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.account.AccountLinkState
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Vue Compte (#336) : quatre lignes et ses bandeaux ; Connexion utilisateur, avec l'adresse, le prénom, la
 * déconnexion et « Vos données », avec ou sans compte ; À propos, information seulement. Libellés lus et cibles tactiles. Textes d'un compte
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

    private val suspended =
        AccountUiState(
            AccountState(AccountKind.Email, email = "hadrien@exemple.fr", needsSignIn = true, suspended = true),
        )

    /** Quatre lignes, dans l'ordre d'iOS, chacune avec sa page ; l'adresse sous Connexion utilisateur. */
    @Test
    fun theAccountViewHasFourRowsInOrder() {
        val calls = mutableListOf<String>()
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    email,
                    AccountLinks(
                        onUserConnection = { calls += "user" },
                        onAgents = { calls += "agents" },
                        onRecipeTimers = { calls += "timers" },
                        onAbout = { calls += "about" },
                    ),
                    onBack = { calls += "back" },
                )
            }
        }
        rule.onNodeWithText(text(R.string.account_title)).assertExists()
        val rows =
            listOf(
                TAG_ACCOUNT_USER to "Connexion utilisateur",
                TAG_ACCOUNT_AGENTS to "Connexion agents",
                TAG_ALARM_SETTINGS to "Minuteries",
                TAG_ACCOUNT_ABOUT to "À propos",
            )
        for ((tag, title) in rows) {
            rule
                .onNodeWithTag(tag)
                .assert(hasText(title))
                .assertHasClickAction()
                .assertHeightIsAtLeast(56.dp)
                .performClick()
        }
        rule.onNodeWithTag(TAG_ACCOUNT_USER).assert(hasText("hadrien@exemple.fr"))
        rule
            .onNodeWithTag(TAG_ACCOUNT_BACK)
            .assert(hasContentDescription(text(R.string.account_back)))
            .performClick()
        assertEquals(listOf("user", "agents", "timers", "about", "back"), calls)
        val tops =
            rows.map { (tag, _) ->
                rule
                    .onNodeWithTag(tag)
                    .fetchSemanticsNode()
                    .boundsInRoot.top
            }
        assertEquals(tops.sorted(), tops)
        // Aucun problème : aucun bandeau.
        for (tag in listOf(
            TAG_ACCOUNT_SESSION_LOST,
            TAG_ACCOUNT_SUSPENDED,
            TAG_SESSION_UNREADABLE,
            TAG_SWITCH_BLOCKED,
        )) {
            rule.onNodeWithTag(tag).assertDoesNotExist()
        }
    }

    /** « Non connecté » sans compte ; rien si l'adresse est inconnue ; sans serveur, ni agents ni valeur. */
    @Test
    fun theFirstRowSaysWhoIsSignedIn() {
        var state by mutableStateOf(AccountUiState())
        var links by mutableStateOf(AccountLinks())
        rule.setContent { ParcoursesTheme { AccountScreen(state, links, onBack = {}) } }
        rule.onNodeWithTag(TAG_ACCOUNT_USER).assert(hasText("Non connecté"))

        state = AccountUiState(AccountState(AccountKind.Email))
        rule.onNodeWithText("Non connecté").assertDoesNotExist()

        state = AccountUiState()
        links = AccountLinks(server = false)
        rule.onNodeWithText("Non connecté").assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_AGENTS).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_USER).assertIsDisplayed()
        rule.onNodeWithTag(TAG_ALARM_SETTINGS).assertIsDisplayed()
        rule.onNodeWithTag(TAG_ACCOUNT_ABOUT).assertIsDisplayed()
    }

    /** Compte suspendu : la raison, « Nous écrire », « Continuer sans compte » ; jamais « Se reconnecter ». */
    @Test
    fun aSuspendedAccountIsNeverOfferedToReconnect() {
        var anonymous = 0
        rule.setContent {
            ParcoursesTheme {
                AccountScreen(
                    suspended,
                    AccountLinks(),
                    onBack = {},
                    sessionLost = SessionLostActions(unsentChanges = 2, onContinueWithoutAccount = { anonymous++ }),
                )
            }
        }
        rule
            .onNodeWithText("Compte suspendu", substring = true)
            .assert(hasText(text(R.string.account_suspended_body)))
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        rule.onNodeWithTag(TAG_ACCOUNT_RECONNECT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_SUSPENDED_CONTACT).assertHeightIsAtLeast(48.dp).performClick()
        val intent = shadowOf(app).nextStartedActivity
        assertEquals("mailto:parcourses@hadrien.eu?subject=Parcourses%20%3A%20compte%20suspendu", intent.dataString)
        // Rien n'est perdu sans confirmation.
        rule.onNodeWithTag(TAG_ACCOUNT_SUSPENDED_ANONYMOUS).performClick()
        assertEquals(0, anonymous)
        rule.onNodeWithTag("lists-anonymous-confirm").performClick()
        assertEquals(1, anonymous)
    }

    @Test
    fun theUserConnectionShowsTheAddressTheNameSignOutAndDeletion() {
        val calls = mutableListOf<String>()
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    account = email,
                    accountActions =
                        AccountActions(
                            onSignOutRequest = { calls += "signOut" },
                            onEditName = { calls += "name" },
                        ),
                    onBack = { calls += "back" },
                    accountDeletionActions = AccountDeletionActions(onRequest = { calls += "delete" }),
                )
            }
        }
        rule.onNodeWithText(text(R.string.account_user_connection)).assertExists()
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
            .onNodeWithTag(TAG_ACCOUNT_BACK)
            .assert(hasContentDescription(text(R.string.account_back)))
            .performClick()
        assertEquals(listOf("name", "signOut", "delete", "back"), calls)
        // Déjà connecté : rien à connecter.
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertDoesNotExist()
        // Pas de reconnexion tant que la session est là.
        rule.onNodeWithTag(TAG_ACCOUNT_SESSION_LOST).assertDoesNotExist()
    }

    @Test
    fun aLostSessionOffersToReconnectAtTheTopInsteadOfSigningOut() {
        var signIns = 0
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    account = email.copy(account = email.account.copy(needsSignIn = true)),
                    accountActions = AccountActions(),
                    onBack = {},
                    sessionLost = SessionLostActions(onReconnect = { signIns++ }),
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
        // Un refus seul ne dit pas que le serveur est hors jeu : la suppression annoncée reste l'ordinaire.
        rule.onNodeWithText(text(R.string.about_account_body_email)).assertExists()
    }

    @Test
    fun aSignOutInProgressDisablesTheButtonAndTheDialogsAskFirst() {
        var state by mutableStateOf(email.copy(signingOut = true))
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    account = state,
                    accountActions = AccountActions(),
                    {},
                )
            }
        }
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
                UserConnectionScreen(
                    account = email.copy(account = email.account.copy(displayName = null)),
                    accountActions = AccountActions(),
                    onBack = {},
                )
            }
        }
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assert(hasText(text(R.string.account_name_missing)))
    }

    /** Clé de session illisible : l'adresse n'est pas connue, le prénom ne pourrait pas partir. */
    @Test
    fun anUnreadableSessionHidesTheAddressAndLocksTheName() {
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    AccountUiState(AccountState(AccountKind.Email)),
                    AccountActions(),
                    onBack = {},
                    sessionStuck = true,
                )
            }
        }
        rule.onNodeWithTag(TAG_ACCOUNT_EMAIL).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aboutIsInformationOnly() {
        rule.setContent { ParcoursesTheme { AboutScreen("1.0 (1)", {}, isEmailAccount = true) } }
        rule.onNodeWithText(text(R.string.account_title)).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_NAME).assertDoesNotExist()
        // La suppression est dans Connexion utilisateur.
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_account_title)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_privacy_deletion_account)).assertExists()
        rule.onNodeWithText(text(R.string.about_privacy_data_email)).assertExists()
        rule.onNodeWithText(text(R.string.about_privacy_data)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_privacy_deletion)).assertDoesNotExist()
        // Un compte e-mail est purgé après 3 ans sans utilisation, pas 365 jours (#118, #122). Même texte qu'iOS.
        assertEquals(
            "Vous pouvez supprimer ces données à tout moment dans Compte, Connexion utilisateur. Sur nos serveurs, " +
                "elles sont aussi supprimées après 3 ans sans utilisation de l'app ; un e-mail vous prévient au " +
                "moins 30 jours avant.",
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
    fun anAnonymousAccountSignsInOrDeletesItsDataOnTheSamePage() {
        var deletions = 0
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    AccountUiState(),
                    AccountActions(),
                    onBack = {},
                    form = UserConnectionForm(),
                    accountDeletionActions = AccountDeletionActions(onRequest = { deletions++ }),
                )
            }
        }
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertIsDisplayed().assertIsNotFocused()
        // La page porte déjà son titre.
        rule.onNodeWithText(text(R.string.link_title)).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_SIGN_OUT).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_account_body)).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).performScrollTo().performClick()
        assertEquals(1, deletions)
    }

    /** Compte suspendu : avant, la page et la confirmation disent que le compte reste sur le serveur. */
    @Test
    fun aSuspendedAccountIsToldBeforeThatOnlyTheDeviceIsErased() {
        var state by mutableStateOf(AccountDeletionUiState(deviceOnly = true))
        rule.setContent {
            ParcoursesTheme { UserConnectionScreen(suspended, AccountActions(), {}, accountDeletion = state) }
        }
        rule.onNodeWithText(text(R.string.about_account_body_device)).performScrollTo().assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assert(hasText("Effacer les données de cet appareil…"))
        rule.onNodeWithText(text(R.string.about_account_body_email)).assertDoesNotExist()

        state = AccountDeletionUiState(confirming = true, deviceOnly = true)
        rule.onNodeWithText("Effacer les données de cet appareil ?").assertIsDisplayed()
        val body = text(R.string.about_account_confirm_body_device)
        rule.onNodeWithText(body).assertIsDisplayed()
        assertTrue(body.contains("effacés de cet appareil seulement"))
        assertTrue(body.contains(STAYS_ON_SERVER))
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE_CONFIRM).assert(hasText("Effacer"))
        rule.onNodeWithText(text(R.string.about_account_confirm_body_email)).assertDoesNotExist()
    }

    /** Après : seules les données de l'appareil sont dites effacées, et la demande écrite est proposée. */
    @Test
    fun aSuspendedAccountIsToldAfterThatItStaysOnTheServer() {
        rule.setContent {
            ParcoursesTheme {
                AccountDeletionOverlay(
                    AccountDeletionState.DoneLocally(emailAccount = true, deviceOnly = true),
                    AccountDeletionOverlayActions(),
                )
            }
        }
        rule.onNodeWithText("Les données de cet appareil ont été effacées.").assertIsDisplayed()
        rule.onNodeWithTag(TAG_ACCOUNT_MESSAGE).assert(hasText(STAYS_ON_SERVER, substring = true))
        rule.onNodeWithTag(TAG_ACCOUNT_WRITE).assertIsDisplayed()
        for (absent in listOf("supprimées", "supprimé", "3 ans", "365 jours")) {
            rule.onNodeWithText(absent, substring = true).assertDoesNotExist()
        }
    }

    /** Déconnexion en attente de purge : se reconnecter ouvrirait un compte que la purge effacerait. */
    @Test
    fun theFormIsDisabledWhileASignOutWaitsForItsPurge() {
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(AccountUiState(), AccountActions(), {}, form = UserConnectionForm(enabled = false))
            }
        }
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertIsNotEnabled()
    }

    /** Le code prend toute la page ; pendant sa vérification, ni retour ni suppression. */
    @Test
    fun theCodeStepTakesTheWholePage() {
        var link by mutableStateOf(AccountLinkState(phase = AccountLinkPhase.EnterCode))
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    AccountUiState(),
                    AccountActions(),
                    onBack = {},
                    form = UserConnectionForm(AccountLinkUiState(link)),
                )
            }
        }
        rule.onNodeWithTag(TAG_CODE_FIELD).assertExists()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_BACK).assertExists()
        link = link.copy(busy = true)
        rule.onNodeWithTag(TAG_ACCOUNT_BACK).assertDoesNotExist()
    }

    /** Sans serveur : ni compte ni formulaire, « Vos données » seulement. */
    @Test
    fun withoutAServerOnlyTheDataSectionIsLeft() {
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    AccountUiState(),
                    AccountActions(),
                    onBack = {},
                    accountDeletion = AccountDeletionUiState(localOnly = true),
                )
            }
        }
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.about_account_body_local)).assertIsDisplayed()
        rule.onNodeWithTag(TAG_ACCOUNT_DELETE).assertIsDisplayed()
    }

    /** #122 : un compte anonyme ne peut pas partager de liste, sa confirmation n'en parle pas. Même texte qu'iOS. */
    @Test
    fun theConfirmationOfAnAnonymousAccountSaysNothingAboutSharedLists() {
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
                    AccountUiState(),
                    AccountActions(),
                    onBack = {},
                    form = UserConnectionForm(),
                    accountDeletion = AccountDeletionUiState(confirming = true),
                )
            }
        }
        val body = text(R.string.about_account_confirm_body)
        rule.onNodeWithText(body).assertIsDisplayed()
        assertEquals(
            "Vos listes, vos visites et vos articles cochés seront effacés de cet appareil et de nos serveurs, ainsi " +
                "que votre identifiant anonyme. Votre contribution anonyme au plan des rayons des magasins est " +
                "conservée. C'est définitif.",
            body,
        )
        assertFalse(body.contains(SHARED_LISTS))
    }

    @Test
    fun theDeletionInTheAccountScreenNamesTheEmailAccount() {
        rule.setContent {
            ParcoursesTheme {
                UserConnectionScreen(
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
            confirmation.contains("ainsi que votre compte (adresse e-mail et prénom). $SHARED_LISTS"),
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
                    UserConnectionScreen(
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

    private companion object {
        /** Purge réservée aux comptes anonymes (`about_privacy_deletion`, `about_account_done_local_body`). */
        const val ANONYMOUS_PURGE = "365 jours"
        const val TIMEOUT_MS = 5_000L

        /** Compte suspendu (#336), avant et après l'effacement de l'appareil. */
        const val STAYS_ON_SERVER =
            "Votre compte et ses données restent sur nos serveurs tant que votre demande écrite n'est pas traitée."

        /**
         * #87, lot 87.8 : à la suppression, une liste partagée change de propriétaire au lieu de disparaître. Compte
         * e-mail seulement (#122).
         */
        const val SHARED_LISTS = "Une liste que vous partagez avec d'autres passe à l'un de ses membres."
    }
}
