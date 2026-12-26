package fr.parcourses.feature.lists

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Signaler et bloquer depuis l'écran Menus (#173, lot 3). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusModerationTest {
    @get:Rule
    val rule = createComposeRule()

    private val today = LocalDate.of(2026, 12, 9)
    private val events = mutableListOf<String>()

    private val snapshot =
        MenuSnapshot(
            calendars =
                listOf(
                    MenuCalendar("mine", "Menus du foyer", "owner", ownerId = "me"),
                    MenuCalendar("shared", "Menus de Camille", "editor", ownerId = "camille"),
                ),
            invitations = listOf(MenuInvitation("inv", "Été", "bruno", "Bruno")),
        )

    private var ui by mutableStateOf(
        MenusUi(snapshot, "shared", LocalDate.of(2026, 12, 7), today, ownerName = "Camille"),
    )

    private fun show(moderated: Boolean = true) {
        val moderation =
            MenuModeration(
                onReport = { target, block -> events += "report:${target.kind.wireName}:${target.id}:$block" },
                onBlock = { target -> events += "block:${target.userId}" },
            ).takeIf { moderated }
        rule.setContent {
            ParcoursesTheme {
                MenusView(
                    ui,
                    MenusActions(moderation = moderation, onOutcomeShown = { ui = ui.copy(outcome = null) }),
                )
            }
        }
    }

    private fun openCalendarMenu() = rule.onNodeWithTag(TAG_MENUS_ACTIONS).performClick()

    @Test
    fun aSharedCalendarIsReported() {
        show()
        openCalendarMenu()
        rule.onNodeWithText("Signaler le calendrier").performClick()
        rule.onNodeWithText("Signaler le calendrier «\u00a0Menus de Camille\u00a0»\u00a0?").assertExists()
        rule.onNodeWithTag(TAG_REPORT_CONFIRM).performClick()
        assertEquals(listOf("report:calendar:shared:false"), events)
        rule.onNodeWithTag(TAG_REPORT_CONFIRM).assertDoesNotExist()
    }

    @Test
    fun aSharedCalendarIsReportedAndItsOwnerBlocked() {
        show()
        openCalendarMenu()
        rule.onNodeWithText("Signaler le calendrier").performClick()
        rule.onNodeWithText("Signaler et bloquer Camille").performClick()
        assertEquals(listOf("report:calendar:shared:true"), events)
    }

    @Test
    fun theOwnerOfASharedCalendarIsBlocked() {
        show()
        openCalendarMenu()
        rule.onNodeWithText("Bloquer Camille").performClick()
        rule.onNodeWithText("Vous quittez ses listes et ses menus", substring = true).assertExists()
        assertEquals(emptyList<String>(), events)
        rule.onNodeWithTag(TAG_CONFIRM_SHARING).performClick()
        assertEquals(listOf("block:camille"), events)
    }

    /** Mon calendrier ne se signale pas. */
    @Test
    fun myCalendarIsNotReported() {
        ui = ui.copy(calendarId = "mine")
        show()
        openCalendarMenu()
        rule.onNodeWithText("Partager").assertExists()
        rule.onNodeWithTag(TAG_MENU_REPORT).assertDoesNotExist()
        rule.onNodeWithTag(TAG_MENU_BLOCK).assertDoesNotExist()
    }

    /** Prénom du propriétaire pas encore lu : le menu reste utilisable. */
    @Test
    fun anUnknownOwnerHasAFallbackName() {
        ui = ui.copy(ownerName = null)
        show()
        openCalendarMenu()
        rule.onNodeWithText("Bloquer Un autre membre").assertExists()
    }

    @Test
    fun aCalendarInvitationIsReported() {
        show()
        rule.onNodeWithContentDescription("Plus d’actions pour Bruno").performClick()
        rule.onNodeWithText("Signaler l’invitation").performClick()
        rule.onNodeWithText("Signaler cette invitation\u00a0?").assertExists()
        rule.onNodeWithTag(TAG_REPORT_CONFIRM).performClick()
        assertEquals(listOf("report:invitation:inv:false"), events)
    }

    @Test
    fun theSenderOfACalendarInvitationIsBlocked() {
        show()
        rule.onNodeWithContentDescription("Plus d’actions pour Bruno").performClick()
        rule.onNodeWithText("Bloquer Bruno").performClick()
        rule.onNodeWithTag(TAG_CONFIRM_SHARING).performClick()
        assertEquals(listOf("block:bruno"), events)
    }

    @Test
    fun theInvitationMenuWaitsForTheActionInProgress() {
        ui = ui.copy(busy = true)
        show()
        rule.onNodeWithContentDescription("Plus d’actions pour Bruno", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("$TAG_MODERATION_MORE-inv").assertIsNotEnabled()
    }

    @Test
    fun nothingIsOfferedWithoutAServer() {
        show(moderated = false)
        rule.onNodeWithTag("$TAG_MODERATION_MORE-inv").assertDoesNotExist()
        openCalendarMenu()
        rule.onNodeWithTag(TAG_MENU_REPORT).assertDoesNotExist()
    }

    /** L'issue reste affichée après son acquittement. */
    @Test
    fun theOutcomeIsShown() {
        ui = ui.copy(outcome = ModerationOutcome.Blocked("Camille", "Menus de Camille"))
        show()
        rule
            .onNodeWithText("Vous avez bloqué Camille. Vous avez quitté «\u00a0Menus de Camille\u00a0».")
            .assertExists()
        assertEquals(null, ui.outcome)
    }
}
