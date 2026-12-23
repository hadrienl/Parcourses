package fr.parcourses.app

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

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
