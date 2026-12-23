package fr.parcourses.app

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.ParcoursesTheme
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Texte exact d'iOS (`AgentFavoritesText.note`). */
internal const val FAVORITES_NOTE =
    "Dans tous les cas, l’agent pourra lire toutes vos recettes favorites, sans les modifier."

/** « Connexion agents » et ses pages (#158, #333, #334, #336). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AgentsScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val server = MenusServer()
    private val connected = AccountState(AccountKind.Email, email = "anne@exemple.test")
    private val endpoint = "https://mcp.exemple.test/menus"

    private fun state(gateway: RemoteGateway = server) =
        MenusState(gateway, app.getSharedPreferences("agents", Context.MODE_PRIVATE), {})

    private fun show(content: @Composable () -> Unit) = rule.setContent { ParcoursesTheme { content() } }

    private fun awaitText(text: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun sent(action: String) = server.requests.last { it.first == action }.second

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun grants(vararg grants: Map<String, String>) =
        buildJsonObject {
            putJsonArray("grants") {
                grants.forEach { grant ->
                    add(JsonObject(grant.mapValues { JsonPrimitive(it.value) }))
                }
            }
        }

    private val claude = mapOf("client_id" to "c", "client_name" to "Claude")

    /** La page s'affiche sans attendre la liste des agents, ni prétendre qu'il n'y en a pas. */
    @Test
    fun thePageShowsBeforeTheGrantsArrive() {
        val gate = CompletableDeferred<Unit>()
        server.gates["agent_grants"] = gate
        server.answers["agent_grants"] = grants(claude)
        val opened = mutableListOf<AgentClient>()
        val state = state()
        show { AgentsScreen(state, connected, AgentsLinks(onClient = opened::add), onBack = {}) }
        for (client in AgentClient.entries) rule.onNodeWithTag(client.testTag).performScrollTo().performClick()
        assertEquals(AgentClient.entries, opened)
        rule.onNodeWithText("Agents connectés").assertDoesNotExist()
        rule.onNodeWithText("Aucun agent connecté pour l’instant.").assertDoesNotExist()
        gate.complete(Unit)
        awaitText("Révoquer")
        rule.onNodeWithText("Agents connectés").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    /** #333 : à quoi sert « Approuver une connexion ». */
    @Test
    fun approvingAConnectionIsExplained() {
        var codes = 0
        val state = state()
        show { AgentsScreen(state, connected, AgentsLinks(onCode = { codes++ }), onBack = {}) }
        rule
            .onNodeWithText(
                "Vous connectez un agent sur un autre appareil ? Saisissez ici le code affiché sur sa page de " +
                    "connexion.",
            ).performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithTag("agentsApprove").performScrollTo().performClick()
        assertEquals(1, codes)
    }

    @Test
    fun noConnectedAgentIsSaidOnceRead() {
        server.answers["agent_grants"] = grants()
        val state = state()
        show { AgentsScreen(state, connected, AgentsLinks(), onBack = {}) }
        awaitText("Aucun agent connecté pour l’instant.")
    }

    /** Sans compte : « Se connecter », et aucune liste, qui ne pourrait pas se lire. */
    @Test
    fun withoutAnAccountThePageOffersToSignIn() {
        var signIns = 0
        val state = state()
        show { AgentsScreen(state, AccountState(AccountKind.Anonymous), AgentsLinks(onSignIn = { signIns++ }), {}) }
        rule.onNodeWithText("Connectez-vous avec votre compte e-mail pour autoriser un agent.").assertExists()
        rule.onNodeWithTag(TAG_AGENTS_SIGN_IN).performClick()
        assertEquals(1, signIns)
        rule.onNodeWithText("Agents connectés").assertDoesNotExist()
        rule.waitForIdle()
        assertEquals(0, server.requests.count { it.first == "agent_grants" })
    }

    /** Lecture en échec : dite sur la page, avec « Réessayer », et non dans Menus. */
    @Test
    fun aFailedReadingCanBeRetried() {
        var offline by mutableStateOf(true)
        val gateway =
            object : RemoteGateway by server {
                override suspend fun menusRequest(
                    action: String,
                    arguments: JsonObject,
                ): JsonObject {
                    if (offline && action == "agent_grants") throw RemoteError.Network()
                    return server.menusRequest(action, arguments)
                }
            }
        server.answers["agent_grants"] = grants(claude)
        val state = state(gateway)
        show { AgentsScreen(state, connected, AgentsLinks(), onBack = {}) }
        awaitText("Impossible de lire les agents connectés. Vérifiez la connexion.")
        assertNull(state.error)
        offline = false
        rule.onNodeWithTag(TAG_AGENTS_RETRY).performScrollTo().performClick()
        awaitText("Révoquer")
        rule.onNodeWithTag(TAG_AGENTS_RETRY).assertDoesNotExist()
    }

    /** Agent connecté avant #313 sous le nom Codex : toujours affiché et révocable ; sa ligne part aussitôt. */
    @Test
    fun anAlreadyConnectedCodexStaysListed() {
        server.answers["agent_grants"] =
            grants(mapOf("client_id" to "pat:1", "client_name" to "Codex", "kind" to "token", "hint" to "pcs_7Kf2…"))
        val state = state()
        show { AgentsScreen(state, connected, AgentsLinks(), onBack = {}) }
        rule.waitUntil(5_000) {
            rule.onAllNodesWithText("Codex", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("Jeton pcs_7Kf2…", substring = true).assertExists()
        rule.onNodeWithContentDescription("Révoquer Codex").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "agent_revoke" } }
        assertEquals("pat:1", sent("agent_revoke").text("client_id"))
        awaitText("Aucun agent connecté pour l’instant.")
    }

    /** Calendriers illisibles : jamais « Créez d’abord un calendrier. », et « Réessayer ». */
    @Test
    fun unreadCalendarsAreNotTakenForNone() {
        var offline = true
        val gateway =
            object : RemoteGateway by server {
                override suspend fun menusRequest(
                    action: String,
                    arguments: JsonObject,
                ): JsonObject {
                    if (offline) throw RemoteError.Network()
                    return server.menusRequest(action, arguments)
                }
            }
        server.snapshotCalendars = listOf(Triple("c1", "Maison", null))
        val state = state(gateway)
        show { AgentTokenScreen(AgentClient.Other, endpoint, state, onBack = {}) }
        awaitText("Calendriers indisponibles. Vérifiez la connexion et utilisez un compte e-mail.")
        rule.onNodeWithText("Créez d’abord un calendrier.").assertDoesNotExist()
        offline = false
        rule.onNodeWithTag(TAG_AGENTS_CALENDARS_RETRY).performScrollTo().performClick()
        awaitText("Maison")
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().assertIsEnabled()
    }

    @Test
    @Config(fontScale = 2f)
    fun theTokenPageIsAccessible() {
        server.snapshotCalendars = listOf(Triple("c1", "Maison", null))
        val state = state()
        show { AgentTokenScreen(AgentClient.Other, endpoint, state, onBack = {}) }
        awaitText("Maison")
        rule.auditAccessibility()
    }

    @Test
    fun personalTokenDefaultsToReadOnlyAndNinetyDays() {
        server.snapshotCalendars = listOf(Triple("c1", "Maison", null))
        val state = state()
        val token = "pcs_" + "a".repeat(43)
        server.answers["token_create"] = buildJsonObject { put("token", token) }
        var shown by mutableStateOf(true)
        show { if (shown) AgentTokenScreen(AgentClient.Other, endpoint, state, onBack = {}) }
        rule.onNodeWithText("Créer un jeton").assertExists()
        // La page lit elle-même les calendriers : aucun onglet ne l'a fait avant elle.
        awaitText("Maison")
        // Annoncé, sans case (#320).
        rule.onNodeWithTag(TAG_AGENTS_FAVORITES_NOTE).performScrollTo().assertTextEquals(FAVORITES_NOTE)
        rule.onNodeWithTag("agentsTokenSubmit").performScrollTo().performClick()
        rule.waitUntil(5_000) { server.requests.any { it.first == "token_create" } }
        val args = sent("token_create")
        assertEquals("90", args.text("days"))
        assertEquals(false, args.rows("calendars").single().flag("writable"))
        awaitText("Copier le jeton")
        rule.onNodeWithText("Jeton créé").assertExists()
        // Remontée en haut : le jeton n'est pas sous la barre.
        val bar =
            rule
                .onNodeWithTag(TAG_ACCOUNT_BACK)
                .fetchSemanticsNode()
                .boundsInRoot.bottom
        assertTrue(
            rule
                .onNodeWithText(token)
                .fetchSemanticsNode()
                .boundsInRoot.top >= bar,
        )
        rule.onNodeWithText("Authorization: Bearer $token").assertExists()
        rule.onNodeWithText("Copier l’en-tête").assertExists()
        rule.onNodeWithText("Copier le jeton").performScrollTo().performClick()
        awaitText("Copié")
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(token, clip?.getItemAt(0)?.text.toString())
        assertEquals(true, clip?.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE"))
        // Quitter la page l'oublie.
        shown = false
        rule.waitForIdle()
        shown = true
        rule.onNodeWithText("Copier le jeton").assertDoesNotExist()
    }

    /** Grok (#313) : la marche à suivre et l'adresse, copiée avec une confirmation. */
    @Test
    fun theGrokAddressIsShownAndCopied() {
        show { AgentStepsScreen(AgentClient.Grok, endpoint, onToken = {}, onBack = {}) }
        rule.onNodeWithText("grok.com/connectors", substring = true).assertExists()
        rule.onNodeWithTag(TAG_AGENTS_ENDPOINT).assertTextContains(endpoint)
        rule.onNodeWithTag(TAG_AGENTS_COPIED).assertDoesNotExist()
        rule.onNodeWithTag(TAG_AGENTS_ENDPOINT_COPY).performScrollTo().performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(TAG_AGENTS_COPIED).fetchSemanticsNodes().isNotEmpty() }
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip
        assertEquals(endpoint, clip?.getItemAt(0)?.text.toString())
    }

    /** Claude : le lien pré-rempli s'ouvre ; Grok, ChatGPT et « Autre agent » montrent l'adresse à copier. */
    @Test
    fun claudeOpensItsLinkAndOthersShowTheAddress() {
        var client by mutableStateOf(AgentClient.Claude)
        var tokens = 0
        show { AgentStepsScreen(client, endpoint, onToken = { tokens++ }, onBack = {}) }
        rule.onNodeWithTag(TAG_AGENTS_CREATE_TOKEN).performScrollTo().performClick()
        assertEquals(1, tokens)
        rule.onNodeWithTag(TAG_AGENTS_CLAUDE_OPEN).performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(AgentConnection.claudeURL(endpoint), opened.dataString)
        assertEquals(Intent.ACTION_VIEW, opened.selector?.action)
        assertEquals("https://example.invalid", opened.selector?.dataString)
        for (other in listOf(AgentClient.Grok, AgentClient.ChatGPT, AgentClient.Other)) {
            client = other
            rule.onNodeWithTag(TAG_AGENTS_ENDPOINT).assertTextContains(endpoint)
            rule.onNodeWithTag(TAG_AGENTS_ENDPOINT_COPY).assertExists()
        }
    }

    @Test
    fun thePagePassesTheAccessibilityAudit() = auditThePage()

    @Test
    @Config(fontScale = 2f)
    fun thePagePassesTheAccessibilityAuditAtTheLargestFont() = auditThePage()

    private fun auditThePage() {
        server.answers["agent_grants"] = grants(claude)
        val state = state()
        show { AgentsScreen(state, connected, AgentsLinks(), onBack = {}) }
        awaitText("Révoquer")
        rule.auditAccessibility()
    }
}
