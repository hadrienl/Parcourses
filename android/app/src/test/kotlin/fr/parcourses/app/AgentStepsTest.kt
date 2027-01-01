package fr.parcourses.app

import android.app.Application
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.designsystem.ParcoursesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Pas à pas des pages d'agent (#385). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AgentStepsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun page(client: AgentClient) =
        rule.setContent {
            ParcoursesTheme { AgentStepsScreen(client, "https://mcp.exemple.test/menus", {}, {}) }
        }

    @Test
    fun claudeShowsEveryStep() {
        page(AgentClient.Claude)
        rule.onNodeWithTag("agentsStep.4").performScrollTo().assertContentDescriptionEquals(
            "Étape 4 sur 7 : Touchez « Ouvrir dans Parcourses ». Sur un ordinateur : scannez le QR code, ou " +
                "saisissez le code dans « Approuver une connexion ».",
        )
        rule.onNodeWithTag("agentsStep.7").assertExists()
    }

    @Test
    fun chatGPTShowsEveryStep() {
        page(AgentClient.ChatGPT)
        rule.onNodeWithTag("agentsStep.9").assertExists()
    }

    @Test
    fun grokShowsEveryStep() {
        page(AgentClient.Grok)
        rule.onNodeWithTag("agentsStep.8").assertExists()
    }

    @Test
    fun anotherAgentHasNoSteps() {
        page(AgentClient.Other)
        rule.onNodeWithTag("agentsStep.1").assertDoesNotExist()
    }
}
