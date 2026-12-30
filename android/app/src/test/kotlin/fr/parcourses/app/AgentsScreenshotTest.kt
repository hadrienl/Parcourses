package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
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

    /** Page entière, pas à pas compris (#385). */
    private fun page(
        name: String,
        client: AgentClient,
        dark: Boolean = false,
        fontScale: Float = 1f,
        video: AgentVideoStatus = AgentVideoStatus.Available,
    ) = capture(name, dark, fontScale) {
        AgentStepsScreen(client, "https://mcp.exemple.fr/functions/v1/menus-mcp", {}, {}, video)
    }

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun claudeLight() = page("agent-guide-claude-light", AgentClient.Claude)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun claudeDark() = page("agent-guide-claude-dark", AgentClient.Claude, dark = true)

    @Test
    @Config(qualifiers = "w411dp-h3300dp-xhdpi")
    fun claudeLarge() = page("agent-guide-claude-200", AgentClient.Claude, fontScale = 2f)

    /** Retour du navigateur sans connexion (#407). */
    private fun unconnected(
        name: String,
        dark: Boolean = false,
        fontScale: Float = 1f,
    ) = capture(name, dark, fontScale) {
        AgentStepsScreen(
            AgentClient.Claude,
            "https://mcp.exemple.fr/functions/v1/menus-mcp",
            {},
            {},
            claude = ClaudeReturn(isUnconnected = true),
        )
    }

    @Test
    fun claudeUnconnectedLight() = unconnected("agent-claude-unconnected-light")

    @Test
    fun claudeUnconnectedDark() = unconnected("agent-claude-unconnected-dark", dark = true)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xhdpi")
    fun claudeUnconnectedLarge() = unconnected("agent-claude-unconnected-200", fontScale = 2f)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun chatGPTOffline() =
        page("agent-guide-chatgpt-offline-light", AgentClient.ChatGPT, video = AgentVideoStatus.Offline)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun chatGPTLight() = page("agent-guide-chatgpt-light", AgentClient.ChatGPT)

    @Test
    @Config(qualifiers = "w411dp-h1500dp-xxhdpi")
    fun grokDark() = page("agent-guide-grok-dark", AgentClient.Grok, dark = true)

    @Test
    fun claudeVideoFailed() =
        page("agent-guide-claude-failed-dark", AgentClient.Claude, dark = true, video = AgentVideoStatus.Failed)

    /** Lecteur, l'image d'attente à la place du film. */
    private val player: @Composable () -> Unit = {
        val video = AgentClient.Claude.guide.video!!
        AgentVideoScreen(AgentClient.Claude, video, {}, {}) { shown, _, ready, _ ->
            SideEffect { ready(true) }
            Image(painterResource(shown.poster), null, Modifier.fillMaxSize())
        }
    }

    @Test
    fun videoPlayer() = capture("agent-video-light", content = player)

    @Test
    fun videoPlayerLarge() = capture("agent-video-200", fontScale = 2f, content = player)

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    fun videoPlayerLandscape() = capture("agent-video-landscape", content = player)
}
