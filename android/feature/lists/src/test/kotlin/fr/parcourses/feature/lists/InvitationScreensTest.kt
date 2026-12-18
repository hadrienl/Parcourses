package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sharing.InvitationCardState
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.dto.InvitationPreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.uuid.Uuid

/** Invitation ouverte par son lien et invitations reçues (#87, #226). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class InvitationScreensTest {
    @get:Rule
    val rule = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun showLink(
        card: InvitationCardState,
        fontScale: Float = 1f,
    ) = rule.setContent {
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            ParcoursesTheme {
                InvitationLinkScreen(
                    InvitationLinkUiState(
                        loading = false,
                        preview =
                            InvitationPreview(
                                "pending",
                                invitationId = Uuid.random(),
                                inviterName = "Camille",
                                role = ListRole.Editor,
                                invitedEmailMasked = "b•••@exemple.test",
                            ),
                        card = card,
                        accountEmail = "anne@exemple.test",
                    ),
                    onAccept = { calls += "accept" },
                    onRetry = {},
                    onSwitchAccount = { calls += "switch" },
                    onClose = {},
                    onDecline = { calls += "decline" },
                )
            }
        }
    }

    /** Petit écran à 200 % : les actions du bas restent atteignables. */
    @Test
    fun largeTextScrollsToTheLastAction() {
        showLink(InvitationCardState.OtherAddress, fontScale = 2f)
        rule.onNodeWithTag(TAG_INVITATION_ACCEPT).performScrollTo().assertIsDisplayed()
        rule
            .onNodeWithText("Changer de compte")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf("switch"), calls)
        rule.onNodeWithTag(TAG_INVITATION_DECLINE).assertDoesNotExist()
    }

    @Test
    fun decliningFromALinkAsksFirst() {
        showLink(InvitationCardState.Acceptable)
        rule.onNodeWithTag(TAG_INVITATION_DECLINE).performClick()
        rule.onNodeWithText("Elle disparaîtra. Camille pourra vous en envoyer une autre.").assertIsDisplayed()
        assertEquals(emptyList<String>(), calls)
        rule.onNodeWithText("Annuler").performClick()
        rule.onNodeWithTag(TAG_INVITATION_DECLINE).performClick()
        rule.onNodeWithTag(TAG_CONFIRM_SHARING).performClick()
        assertEquals(listOf("decline"), calls)
    }

    @Test
    fun noInvitationSaysWhyAndCanBeReadAgain() {
        var state by mutableStateOf(InvitationsUiState(loading = true))
        rule.setContent {
            ParcoursesTheme {
                ReceivedInvitationsScreen(
                    state,
                    {},
                    {},
                    onBack = {},
                    onRefresh = { calls += "refresh" },
                    accountEmail = "anne@exemple.test",
                )
            }
        }
        // Première lecture en cours, puis en échec : on ne dit pas « aucune invitation ».
        rule.onNodeWithTag(TAG_INVITATIONS_EMPTY).assertDoesNotExist()
        rule.onNodeWithTag(TAG_INVITATIONS_UNREAD).assertDoesNotExist()
        state = InvitationsUiState(readFailed = true)
        rule.onNodeWithTag(TAG_INVITATIONS_UNREAD).assertIsDisplayed()
        rule.onNodeWithText("Réessayer").performClick()
        state = InvitationsUiState(isLoaded = true)
        rule.onNodeWithText("Aucune invitation n’attend anne@exemple.test.").assertIsDisplayed()
        rule.onNodeWithTag(TAG_INVITATIONS_EMPTY).performTouchInput { swipeDown(startY = 0f, endY = 900f) }
        rule.waitForIdle()
        assertEquals(listOf("refresh", "refresh"), calls)
    }
}
