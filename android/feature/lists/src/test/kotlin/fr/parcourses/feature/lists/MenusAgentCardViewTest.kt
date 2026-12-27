package fr.parcourses.feature.lists

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuAgentCalendar
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Carte « agent » des Menus vides (#385) : boutons, confirmation, échec. Les règles sont dans `MenusAgentCardTest`. */
@RunWith(AndroidJUnit4::class)
// Assez haut pour que la carte ne passe pas sous « Faire les courses ».
@Config(qualifiers = "w411dp-h891dp", application = Application::class)
class MenusAgentCardViewTest {
    @get:Rule
    val rule = createComposeRule()

    private val events = mutableListOf<String>()

    private fun claude(writable: Boolean) =
        MenuAgent("c", "Claude", MenuAgent.Kind.OAuth, listOf(MenuAgentCalendar("cal", writable)))

    private fun menus(agents: List<MenuAgent>?) =
        MenusUi(
            MenuSnapshot(calendars = listOf(MenuCalendar("cal", "Menus du foyer", "owner")), agents = agents),
            "cal",
            LocalDate.of(2026, 12, 7),
            LocalDate.of(2026, 12, 9),
        )

    private var ui by mutableStateOf(menus(null))

    private fun show(menus: MenusUi) {
        ui = menus
        rule.setContent {
            ParcoursesTheme {
                MenusView(
                    ui,
                    MenusActions(
                        onAgents = { events += "agents" },
                        onAllowWriting = { agent, calendar -> events += "allow $agent $calendar" },
                    ),
                )
            }
        }
    }

    private fun action() =
        rule.onNodeWithTag(TAG_MENUS_WEEK).performScrollToNode(hasTestTag(TAG_MENUS_AGENT_CARD_ACTION)).let {
            rule.onNodeWithTag(TAG_MENUS_AGENT_CARD_ACTION)
        }

    /** La semaine reste entière sous la carte. */
    @Test
    fun withoutAnAgentTheCardLeadsToTheAgents() {
        show(menus(emptyList()))
        rule.onNodeWithText("Vos menus, préparés par votre agent IA").assert(isHeading())
        action().performClick()
        assertEquals(listOf("agents"), events)
        rule.onNodeWithTag(TAG_MENUS_WEEK).performScrollToNode(
            androidx.compose.ui.test
                .hasText("Rien de prévu aujourd'hui.", substring = true),
        )
    }

    @Test
    fun unknownAgentsShowNoCard() {
        show(menus(null))
        rule.onNodeWithTag(TAG_MENUS_AGENT_CARD).assertDoesNotExist()
    }

    @Test
    fun theRequestIsCopied() {
        show(menus(listOf(claude(writable = true))))
        action().performClick()
        rule.waitForIdle()
        val clipboard =
            ApplicationProvider.getApplicationContext<Application>().getSystemService(ClipboardManager::class.java)
        assertEquals(
            AGENT_REQUEST,
            clipboard.primaryClip
                ?.getItemAt(0)
                ?.text
                .toString(),
        )
        rule
            .onNodeWithTag(TAG_AGENT_REQUEST_COPIED)
            .assertTextEquals("Demande copiée")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun writingIsGivenOnlyOnceConfirmed() {
        show(menus(listOf(claude(writable = false))))
        action().performClick()
        val question = "Autoriser Claude à ajouter, modifier et supprimer des plats dans « Menus du foyer » ?"
        rule.onNodeWithText(question).assertExists()
        rule.onNodeWithText("Annuler").performClick()
        rule.onNodeWithText(question).assertDoesNotExist()
        assertEquals(emptyList<String>(), events)
        action().performClick()
        rule.onNodeWithTag(TAG_MENUS_AGENT_ALLOW).performClick()
        assertEquals(listOf("allow c cal"), events)
        rule.onNodeWithText(question).assertDoesNotExist()
        ui = ui.copy(busy = true)
        action().assertIsNotEnabled()
        ui = ui.copy(busy = false, writingFailed = true)
        rule.onNodeWithTag(TAG_MENUS_WEEK).performScrollToNode(hasTestTag(TAG_MENUS_AGENT_CARD_FAILURE))
        rule
            .onNodeWithTag(TAG_MENUS_AGENT_CARD_FAILURE)
            .assertTextEquals("Le droit n’a pas pu être donné. Vérifiez la connexion, puis réessayez.")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
    }

    /** Droit donné ailleurs pendant la question : elle disparaît avec la carte. */
    @Test
    fun theQuestionLeavesWithItsCard() {
        show(menus(listOf(claude(writable = false))))
        action().performClick()
        ui = menus(listOf(claude(writable = true)))
        rule.onNodeWithTag(TAG_MENUS_AGENT_ALLOW).assertDoesNotExist()
        rule.onNodeWithText("Claude peut remplir ce calendrier").assertExists()
    }

    /** Un jeton ne change pas de droits : la page des agents. */
    @Test
    fun aTokenLeadsToTheAgents() {
        show(menus(listOf(claude(writable = false).copy(clientId = "pat:1", kind = MenuAgent.Kind.Token))))
        action().performClick()
        assertEquals(listOf("agents"), events)
    }
}
