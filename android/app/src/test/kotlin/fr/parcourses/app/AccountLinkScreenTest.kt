package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountLinkError
import fr.parcourses.core.data.account.AccountLinkOutcome
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.account.AccountLinkState
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.network.dto.EmailCodePurpose
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** « Se connecter » (#87) : saisie, code à 6 chiffres (validation au 6ᵉ, autofill), « Bon retour », TalkBack. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AccountLinkScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val requested = mutableListOf<Pair<String, String?>>()
    private val verified = mutableListOf<String>()
    private var resent = 0
    private var changed = 0
    private var closed = 0

    private val actions =
        AccountLinkActions(
            onRequestCode = { email, name -> requested += email to name },
            onVerify = { verified += it },
            onResend = { resent++ },
            onChangeEmail = { changed++ },
        )

    private fun show(state: () -> AccountLinkUiState) {
        rule.setContent { ParcoursesTheme { AccountLinkScreen(state(), actions, onClose = { closed++ }) } }
    }

    @Test
    fun theCodeIsRequestedOnceTheAddressAndTheNameAreValid() {
        show { AccountLinkUiState(AccountLinkState()) }
        rule.onNodeWithText("Se connecter").assertExists()
        rule.onNodeWithTag(TAG_LINK_SEND).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_LINK_EMAIL).performTextInput("lea@exemple.fr")
        // Prénom facultatif ; s'il est saisi, il doit être valable.
        rule.onNodeWithTag(TAG_LINK_SEND).assertIsEnabled()
        rule.onNodeWithTag(TAG_LINK_NAME).performTextInput("lea@exemple.fr")
        rule.onNodeWithTag(TAG_LINK_SEND).assertIsNotEnabled()
        rule.onNodeWithTag(TAG_LINK_NAME).performTextClearance()
        rule.onNodeWithTag(TAG_LINK_NAME).performTextInput("Léa")
        rule.onNodeWithTag(TAG_LINK_SEND).assertIsEnabled().performClick()
        assertEquals(listOf("lea@exemple.fr" to "Léa"), requested)
        rule.onNodeWithTag(TAG_LINK_EMAIL).assert(hasContentType(ContentType.EmailAddress))
    }

    /** Le texte dit pourquoi la connexion s'ouvre ; le champ de l'adresse est prêt à la saisie. */
    @Test
    fun theReasonIsExplainedAndTheAddressHasTheFocus() {
        var context by mutableStateOf(SignInContext.SignIn)
        rule.setContent {
            ParcoursesTheme { AccountLinkScreen(AccountLinkUiState(), actions, onClose = {}, context = context) }
        }
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertIsFocused()
        rule.onNodeWithText("Se connecter").assertExists()
        rule.onNodeWithTag(TAG_LINK_INVITATION).assertDoesNotExist()
        context = SignInContext.Share
        rule.onNodeWithText("Pour partager, liez une adresse e-mail").assertExists()
        rule.onNodeWithText("Se connecter").assertDoesNotExist()
        context = SignInContext.Invitation
        rule.onNodeWithText("Se connecter").assertExists()
        rule
            .onNodeWithText("Vous avez ouvert une invitation. Connectez-vous avec l'adresse qui l'a reçue.")
            .assertExists()
    }

    /** Une rotation ne reprend pas le focus au prénom ; le code est prêt à la saisie à son tour. */
    @Test
    fun theFocusIsTakenOncePerStep() {
        val restoration = StateRestorationTester(rule)
        var phase by mutableStateOf(AccountLinkPhase.EnterEmail)
        restoration.setContent {
            ParcoursesTheme {
                AccountLinkScreen(AccountLinkUiState(AccountLinkState(phase = phase)), actions, onClose = {})
            }
        }
        rule.onNodeWithTag(TAG_LINK_NAME).performClick()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertIsNotFocused()
        phase = AccountLinkPhase.EnterCode
        rule.onNodeWithTag(TAG_CODE_FIELD).assertIsFocused()
        phase = AccountLinkPhase.EnterEmail
        rule.onNodeWithTag(TAG_LINK_EMAIL).assertIsFocused()
    }

    /** Code refusé : le champ, désactivé pendant la vérification, se vide et reprend le focus. */
    @Test
    fun aRefusedCodeGivesTheFocusBack() {
        var link by mutableStateOf(AccountLinkState(phase = AccountLinkPhase.EnterCode))
        show { AccountLinkUiState(link) }
        link = link.copy(busy = true)
        rule.onNodeWithTag(TAG_CODE_FIELD).assertIsNotEnabled()
        link = link.copy(busy = false, error = AccountLinkError.InvalidCode)
        rule.onNodeWithTag(TAG_CODE_FIELD).assertIsFocused()
    }

    @Test
    fun aReconnectionToAnAddressWithoutAccountSaysSo() {
        show { AccountLinkUiState(AccountLinkState(asksDisplayName = false, error = AccountLinkError.InvalidEmail)) }
        rule.onNodeWithTag(TAG_LINK_EMAIL).performTextInput("lea@exemple.fr")
        rule.onNodeWithText("Aucun compte n'utilise cette adresse.").assertExists()
    }

    @Test
    fun aReconnectionAsksOnlyForTheAddressAndShowsItsError() {
        show { AccountLinkUiState(AccountLinkState(asksDisplayName = false, error = AccountLinkError.RateLimited)) }
        rule.onNodeWithTag(TAG_LINK_NAME).assertDoesNotExist()
        rule.onNodeWithText("Trop de codes demandés. Réessayez dans 1 min.").assertExists()
        rule.onNodeWithTag(TAG_LINK_EMAIL).performTextInput("lea@exemple.fr")
        rule.onNodeWithTag(TAG_LINK_SEND).performClick()
        assertEquals(listOf("lea@exemple.fr" to null), requested)
    }

    @Test
    fun theSixthDigitVerifiesAndResendWaitsSixtySeconds() {
        var state by mutableStateOf(codeState(resendIn = 42))
        show { state }
        rule.onNodeWithText("Envoyé à lea@exemple.fr. Il expire dans 15 minutes.").assertExists()
        val field = rule.onNodeWithTag(TAG_CODE_FIELD)
        field.assert(hasContentType(ContentType.SmsOtpCode))
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Code à 6 chiffres")))
        rule.onNodeWithText("Renvoyer le code dans 42 s").assertExists()
        rule.onNodeWithTag(TAG_CODE_RESEND).assertIsNotEnabled()

        field.performTextInput("12 34")
        assertEquals(emptyList<String>(), verified)
        field.performTextInput("56")
        assertEquals(listOf("123456"), verified)

        state = codeState(resendIn = 0, error = AccountLinkError.InvalidCode)
        rule.onNodeWithText("Ce code ne correspond pas. Vérifiez le dernier e-mail reçu.").assertExists()
        rule.onNodeWithTag(TAG_CODE_RESEND).assertIsEnabled().performClick()
        assertEquals(1, resent)
        rule.onNodeWithTag(TAG_CODE_CHANGE).performClick()
        assertEquals(1, changed)
    }

    @Test
    fun aSignInToAnExistingAccountWelcomesBack() {
        show {
            AccountLinkUiState(
                AccountLinkState(
                    phase = AccountLinkPhase.Done,
                    outcome = AccountLinkOutcome.SignedIn("Léa", addedLists = 2),
                ),
            )
        }
        rule.onNodeWithText("Bon retour, Léa !").assertExists()
        rule.onNodeWithText("Les 2 listes de ce téléphone ont été ajoutées à votre compte.").assertExists()
        rule.onNodeWithText("Voir mes listes").performClick()
        assertEquals(1, closed)
    }

    @Test
    fun theMergeCannotBeLeft() {
        show { AccountLinkUiState(AccountLinkState(phase = AccountLinkPhase.Merging)) }
        rule.onNodeWithText("Rapprochement de vos listes…").assertExists()
        rule.onNodeWithTag(TAG_LINK_CLOSE).assertDoesNotExist()
    }

    private fun codeState(
        resendIn: Int,
        error: AccountLinkError? = null,
    ) = AccountLinkUiState(
        AccountLinkState(
            phase = AccountLinkPhase.EnterCode,
            email = "lea@exemple.fr",
            purpose = EmailCodePurpose.Link,
            error = error,
        ),
        resendIn = resendIn,
    )

    private fun hasContentType(type: ContentType) = SemanticsMatcher.expectValue(SemanticsProperties.ContentType, type)
}
