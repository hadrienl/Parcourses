package fr.parcourses.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Agents de l'instantané, et droit d'écrire donné depuis la carte (#385). */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MenusAgentsStateTest {
    private val server = MenusServer()

    /** Demandes qui échouent ; [lost] : enregistrées par le serveur, réponse perdue. */
    private val failing = mutableSetOf<String>()
    private var lost = false

    /** Prochaine lecture retenue après sa réponse, comme sur un réseau lent. */
    private var slow: CompletableDeferred<Unit>? = null

    /** Comme le serveur : `agent_grant` remplace tous les droits de l'agent. */
    private val gateway =
        object : RemoteGateway by server {
            override suspend fun menusRequest(
                action: String,
                arguments: JsonObject,
            ): JsonObject {
                if (action in failing) throw RemoteError.Network()
                val answer = server.menusRequest(action, arguments)
                if (action == "snapshot") slow?.also { slow = null }?.await()
                if (action == "agent_grant") {
                    agents("oauth", arguments.getValue("calendars").toString())
                    if (lost) throw RemoteError.Network()
                }
                return answer
            }
        }

    private val state =
        MenusState(
            gateway,
            ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("m", Context.MODE_PRIVATE),
            {},
        )

    private fun agents(
        kind: String,
        calendars: String,
    ) {
        server.agents =
            Json
                .parseToJsonElement("""[{"client_id":"c","name":"Claude","kind":"$kind","calendars":$calendars}]""")
                .jsonArray
    }

    private fun granted() = server.requests.filter { it.first == "agent_grant" }.map { it.second }

    private val both = """[{"id":"c1","writable":false},{"id":"c2","writable":true}]"""

    private fun parsed(agents: String) = Json.parseToJsonElement("""{"agents":$agents}""").jsonObject.toMenuSnapshot()

    /** Illisible vaut inconnu : jamais « aucun agent », et le reste de l'instantané se lit. */
    @Test
    fun anUnreadableFieldIsUnknown() {
        assertNull(JsonObject(emptyMap()).toMenuSnapshot().agents)
        assertEquals(0, parsed("[]").agents?.size)
        for (broken in listOf(
            "null",
            "{}",
            "[1]",
            """[{"name":"Claude","kind":"oauth","calendars":[]}]""",
            """[{"client_id":"c","kind":"autre","calendars":[]}]""",
            """[{"client_id":"c","kind":"oauth"}]""",
            """[{"client_id":"c","kind":"oauth","calendars":[{"writable":true}]}]""",
            """[{"client_id":"c","kind":"oauth","calendars":[{"id":"c1"}]}]""",
        )) {
            assertNull(broken, parsed(broken).agents)
        }
    }

    @Test
    fun givingTheRightKeepsTheOtherCalendars() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            state.allowWriting("c", "c1")
            val sent = granted().single()
            assertEquals(
                """[{"id":"c2","writable":true},{"id":"c1","writable":true}]""",
                sent.getValue("calendars").toString(),
            )
            assertEquals("c", sent.text("client_id"))
            assertTrue(sent.text("request_id").isNotBlank())
            assertNull(state.writingFailedFor)
            assertFalse(state.busy)
            // Relu aussitôt : la carte change sans attendre.
            assertTrue(
                state.menus.agents!!
                    .single()
                    .canWrite("c1"),
            )
        }

    /** Droits changés ailleurs depuis l'affichage : ce sont les droits relus qui partent. */
    @Test
    fun theRightsAreReadAgainBeforeWriting() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            agents("oauth", """[{"id":"c1","writable":false}]""")
            state.allowWriting("c", "c1")
            assertEquals("""[{"id":"c1","writable":true}]""", granted().single().getValue("calendars").toString())
        }

    @Test
    fun aFailureIsSaidAndSendsNothingWithoutTheRights() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            failing += "snapshot"
            state.allowWriting("c", "c1")
            assertTrue(granted().isEmpty())
            assertEquals("c1", state.writingFailedFor)
            failing.clear()
            failing += "agent_grant"
            state.allowWriting("c", "c1")
            assertEquals("c1", state.writingFailedFor)
            assertFalse(state.busy)
            failing.clear()
            state.allowWriting("c", "c1")
            assertNull(state.writingFailedFor)
        }

    /** Enregistré, réponse perdue : la relecture le montre, aucun échec n'est annoncé. */
    @Test
    fun aLostAnswerIsNotAFailure() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            lost = true
            state.allowWriting("c", "c1")
            assertNull(state.writingFailedFor)
        }

    /** Relecture partie avant l'accord, reçue après : elle ne remet pas « Lecture seule ». */
    @Test
    fun aLateReadDoesNotBringBackTheOldRights() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            val gate = CompletableDeferred<Unit>()
            slow = gate
            val late = launch { state.reload() }
            while (slow != null) yield()
            state.allowWriting("c", "c1")
            gate.complete(Unit)
            late.join()
            assertTrue(
                state.menus.agents!!
                    .single()
                    .canWrite("c1"),
            )
        }

    /** Agent révoqué, ou jeton : rien n'est envoyé. */
    @Test
    fun aRevokedAgentOrATokenIsNotGivenAccess() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            server.agents = JsonArray(emptyList())
            state.allowWriting("c", "c1")
            agents("token", both)
            state.allowWriting("c", "c1")
            assertTrue(granted().isEmpty())
            assertEquals("c1", state.writingFailedFor)
        }

    /** Écriture donnée ailleurs entre-temps : rien à envoyer. */
    @Test
    fun aRightAlreadyGivenIsNotSentAgain() =
        runBlocking {
            agents("oauth", both)
            state.reload()
            agents("oauth", """[{"id":"c1","writable":true}]""")
            state.allowWriting("c", "c1")
            assertTrue(granted().isEmpty())
            assertNull(state.writingFailedFor)
        }
}
