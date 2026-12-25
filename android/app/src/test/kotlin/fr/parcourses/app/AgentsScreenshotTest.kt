package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** « Connexion agents » (#333, #334, #336) : liste, compte absent, étapes d'un agent. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class AgentsScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private val email = AccountState(AccountKind.Email, email = "lea.martin-dubois@exemple.fr")
    private val state by lazy {
        val server = MenusServer()
        server.answers["agent_grants"] =
            Json.parseToJsonElement("""{"grants":[{"client_id":"c","client_name":"Claude"}]}""").jsonObject
        val preferences = ApplicationProvider.getApplicationContext<Application>()
        MenusState(server, preferences.getSharedPreferences("agents", Context.MODE_PRIVATE), {})
    }

    private fun capture(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
        awaited: String? = null,
        content: @Composable () -> Unit,
    ) {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ParcoursesTheme(darkTheme = dark) { content() }
            }
        }
        awaited?.let { text ->
            rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        }
        rule.waitForIdle()
        val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.01f))
        rule.onRoot().captureRoboImage("src/test/screenshots/$name.png", roborazziOptions = options)
    }

    @Composable
    private fun Agents() = AgentsScreen(state, email, AgentsLinks(), onBack = {})

    @Test
    fun agentsLight() = capture("agents-light", awaited = "Révoquer") { Agents() }

    @Test
    fun agentsDark() = capture("agents-dark", dark = true, awaited = "Révoquer") { Agents() }

    @Test
    fun agentsLarge() = capture("agents-200", fontScale = 2f, awaited = "Révoquer") { Agents() }

    @Test
    fun agentsAnonymousLight() =
        capture("agents-anonymous-light") {
            AgentsScreen(state, AccountState(AccountKind.Anonymous), AgentsLinks(), onBack = {})
        }

    @Test
    fun agentStepsLight() =
        capture("agent-steps-light") { AgentStepsScreen(AgentClient.Claude, "https://mcp.exemple.fr/menus", {}, {}) }
}
