package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuAgentCalendar
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.feature.lists.MenusActions
import fr.parcourses.feature.lists.MenusUi
import fr.parcourses.feature.lists.MenusView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Audit TalkBack de la vue Compte et de ses pages (#336), en taille par défaut et à 200 %. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AccountPagesAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val email =
        AccountUiState(AccountState(AccountKind.Email, email = "lea.martin-dubois@exemple.fr", displayName = "Léa"))
    private val suspended = email.copy(account = email.account.copy(needsSignIn = true, suspended = true))

    private fun audit(content: @Composable () -> Unit) {
        rule.setContent { ParcoursesTheme { content() } }
        rule.auditAccessibility()
    }

    @Test
    fun account() = audit { Suspended() }

    @Test
    @Config(fontScale = 2f)
    fun accountLarge() = audit { Suspended() }

    @Composable
    private fun Suspended() =
        AccountScreen(suspended, AccountLinks(), {}, sessionReset = SessionResetUiState(visible = true))

    @Test
    fun userConnection() = audit { UserConnectionScreen(email, AccountActions(), {}) }

    @Test
    @Config(fontScale = 2f)
    fun userConnectionLarge() = audit { UserConnectionScreen(email, AccountActions(), {}) }

    @Test
    fun form() = audit { Form() }

    @Test
    @Config(fontScale = 2f)
    fun formLarge() = audit { Form() }

    @Composable
    private fun Form() = UserConnectionScreen(AccountUiState(), AccountActions(), {}, form = UserConnectionForm())

    @Test
    fun recipeTimers() = audit { Timers() }

    @Test
    @Config(fontScale = 2f)
    fun recipeTimersLarge() = audit { Timers() }

    @Composable
    private fun Timers() = RecipeAlarmSettingsScreen(RecipeAlarmSettingsState(), RecipeAlarmSettingsActions())

    @Test
    fun agentSteps() = audit { AgentStepsScreen(AgentClient.Claude, "https://mcp.exemple.test/menus", {}, {}) }

    @Test
    @Config(fontScale = 2f)
    fun agentStepsLarge() = audit { AgentStepsScreen(AgentClient.ChatGPT, "https://mcp.exemple.test/menus", {}, {}) }

    /** Carte « agent » des Menus vides, dans ses trois états (#385). */
    @Composable
    private fun EmptyMenus(writable: Boolean?) {
        val rights =
            writable?.let {
                MenuAgent(
                    "c",
                    "Claude",
                    MenuAgent.Kind.OAuth,
                    listOf(MenuAgentCalendar("a", it)),
                )
            }
        val snapshot = MenuSnapshot(listOf(MenuCalendar("a", "Maison", "owner")), agents = listOfNotNull(rights))
        val day = LocalDate.of(2026, 12, 7)
        MenusView(MenusUi(snapshot, "a", day, day, writingFailed = true), MenusActions())
    }

    @Test
    @Config(fontScale = 2f)
    fun emptyMenusConnectLarge() = audit { EmptyMenus(null) }

    @Test
    @Config(fontScale = 2f)
    fun emptyMenusAskLarge() = audit { EmptyMenus(true) }

    @Test
    @Config(fontScale = 2f)
    fun emptyMenusReadOnlyLarge() = audit { EmptyMenus(false) }

    @Test
    @Config(fontScale = 2f)
    fun agentVideoLarge() =
        audit {
            AgentVideoScreen(AgentClient.ChatGPT, AgentClient.ChatGPT.guide.video!!, {}, {}) { _, _, ready, _ ->
                SideEffect { ready(true) }
            }
        }

    @Test
    fun agentCode() = audit { AgentCodeScreen({}, {}) }

    @Test
    fun about() = audit { AboutScreen("1.0", onBack = {}) }

    @Test
    fun deviceOnlyConfirmation() =
        audit {
            val confirming = AccountDeletionUiState(confirming = true, deviceOnly = true)
            UserConnectionScreen(suspended, AccountActions(), {}, accountDeletion = confirming)
        }
}
