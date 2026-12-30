package fr.parcourses.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.core.network.dto.VerifiedCode
import fr.parcourses.feature.lists.MenuWeek
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.uuid.Uuid

/**
 * Menus à travers une vraie recréation de l'activité (rotation) : calendrier choisi (#226, écart 12), dialogue ouvert
 * et saisie en cours (écart 7).
 */
@RunWith(AndroidJUnit4::class)
// Sans qualificatif de taille : sous Robolectric, avec `w…dp-h…dp`, une boîte de dialogue à la largeur de la plateforme
// qui contient un champ de texte ne se pose jamais. `DecorView` mesure son contenu à deux largeurs à chaque passe (libre,
// puis largeur minimale des boîtes) ; le champ enregistre sa mise en page dans un état Compose pendant la mesure, ce qui
// relance une passe à l'image suivante. La fenêtre de Robolectric ne prend jamais de taille stable : la boucle ne finit
// pas. Sur un vrai téléphone, la boîte se pose (mesuré sur le Samsung, #226).
@Config(application = MenusJourneyApp::class)
class MenusJourneyTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<MenusJourneyApp>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        app.container.accountKind.write(AccountKind.Email)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        // L'activité compose son premier écran après le lancement : l'onglet est attendu, pas supposé.
        val menus = "$TAG_ROOT_TAB.${AppTab.Menus.name}"
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(menus).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(menus).performClick()
        awaitText("Calendrier, Maison")
    }

    @After
    fun tearDown() = scenario.close()

    private fun awaitText(text: String) =
        rule.waitUntil(5_000) {
            rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() ||
                rule.onAllNodesWithTag(text).fetchSemanticsNodes().isNotEmpty() ||
                rule
                    .onAllNodes(
                        androidx.compose.ui.test
                            .hasContentDescription(text),
                    ).fetchSemanticsNodes()
                    .isNotEmpty()
        }

    private fun rotate() {
        scenario.recreate()
        rule.waitForIdle()
    }

    private fun overflow(item: String) {
        rule.onNodeWithTag("menusActions").performClick()
        rule.onNodeWithText(item).performClick()
        rule.waitForIdle()
    }

    @Test
    fun theChosenCalendarSurvivesARotation() {
        rule.onNodeWithTag("menusCalendarPicker").performClick()
        rule.onNodeWithText("Chalet").performClick()
        awaitText("Calendrier, Chalet")
        rotate()
        awaitText("Calendrier, Chalet")
        rule.onNodeWithTag("menusCalendarPicker").assert(
            androidx.compose.ui.test
                .hasContentDescription("Calendrier, Chalet"),
        )
    }

    /** Rotation pendant la lecture des agents : la page reste ouverte et relit ses agents (relecture de #279). */
    @Test
    fun theAgentsAreReadAgainAfterARotationDuringTheirReading() {
        val gate = CompletableDeferred<Unit>()
        app.server.gates["agent_grants"] = gate
        app.server.answers["agent_grants"] =
            buildJsonObject {
                putJsonArray("grants") {
                    addJsonObject {
                        put("client_id", "c")
                        put("client_name", "Claude")
                    }
                }
            }
        rule.onNodeWithTag("lists-account").performClick()
        awaitText(TAG_ACCOUNT_AGENTS)
        rule.onNodeWithTag(TAG_ACCOUNT_AGENTS).performClick()
        awaitText("Connecter un agent")
        rotate()
        gate.complete(Unit)
        awaitText("Révoquer")
        rule.onNodeWithText("Agents connectés").assertExists()
    }

    @Test
    fun aDialogAndItsInputSurviveARotation() {
        overflow("Nouveau calendrier")
        rule.onNodeWithText("Menus du foyer").performTextClearance()
        rule.onNodeWithText("Nom").performTextInput("Vacances")
        rotate()
        rule.onNodeWithText("Nouveau calendrier").assertExists()
        rule.onNodeWithText("Vacances").assertExists()
    }

    private val secret = PairingSecret("s".repeat(43), "7K3M9QXZ")

    private fun claims() = app.server.pairingRequests.count { it["action"]?.jsonPrimitive?.content == "claim" }

    private fun offer(secret: PairingSecret) {
        rule.runOnUiThread { app.container.offerPairing(secret) }
        rule.waitForIdle()
    }

    private fun stateOf(secret: PairingSecret) = app.container.pairingState(secret, EMAIL)

    /** Session perdue, adresse encore connue : « Se connecter » depuis la demande (#305, R3). */
    private fun signInFromThePairing() {
        rule.waitUntil(5_000) { app.container.accountSession.current.email == EMAIL }
        app.server.pairingSignedOut = true
        offer(secret)
        awaitText("pairingSignIn")
        rule.onNodeWithTag("pairingSignIn").performClick()
        awaitText(TAG_LINK_EMAIL)
    }

    /** Lien rouvert sur une demande décidée : le résultat reste, même après une rotation (#305, R2). */
    @Test
    fun reopeningTheLinkKeepsADecidedPairing() {
        rule.waitUntil(5_000) { app.container.accountSession.current.email == EMAIL }
        offer(secret)
        awaitText("pairingDeny")
        app.server.pairingDecision = "denied"
        rule.onNodeWithTag("pairingDeny").performClick()
        awaitText("Connexion refusée.")
        val state = stateOf(secret)
        offer(secret)
        assertSame(state, stateOf(secret))
        rotate()
        awaitText("Connexion refusée.")
        assertEquals(1, claims())
        val other = PairingSecret("t".repeat(43), "7K3M9QXZ")
        offer(other)
        assertNotSame(state, stateOf(other))
        awaitText("pairingDeny")
        assertEquals(2, claims())
    }

    /** Adresse relue après la connexion : la demande lue garde son état ; sans compte, elle est relue (#305, R3). */
    @Test
    fun anAddressKnownLaterKeepsThePairing() =
        runBlocking {
            val ready = app.container.pairingState(secret, null)
            ready.claim()
            assertSame(ready, stateOf(secret))
            assertEquals(PairingPhase.Ready, ready.phase)
            assertNotSame(ready, app.container.pairingState(secret, "lea@exemple.test"))
            app.server.pairingSignedOut = true
            val other = PairingSecret("t".repeat(43), "7K3M9QXZ")
            val signedOut = app.container.pairingState(other, null)
            signedOut.claim()
            assertEquals(PairingPhase.NeedsAccount, signedOut.phase)
            assertSame(signedOut, stateOf(other))
            assertEquals(PairingPhase.Loading, signedOut.phase)
        }

    /** Demande en échec encore affichée : son lien rouvert la relit (#305, R2). */
    @Test
    fun reopeningTheLinkRetriesAFailedPairing() {
        rule.waitUntil(5_000) { app.container.accountSession.current.email == EMAIL }
        app.server.pairingOffline = true
        offer(secret)
        awaitText("Le service Parcourses est indisponible")
        app.server.pairingOffline = false
        offer(secret)
        awaitText("pairingApprove")
        assertEquals(2, claims())
    }

    /** Même adresse avant et après la connexion : le dialogue revient (#305, R3). */
    @Test
    fun thePairingReturnsAfterSigningInWithTheSameAddress() {
        signInFromThePairing()
        rule.onNodeWithTag(TAG_LINK_EMAIL).performTextInput(EMAIL)
        rule.onNodeWithTag(TAG_LINK_SEND).performClick()
        awaitText(TAG_CODE_FIELD)
        rule.onNodeWithTag(TAG_CODE_FIELD).performTextInput("123456")
        awaitText(TAG_LINK_DONE)
        rule.onNodeWithTag(TAG_LINK_DONE).performClick()
        // Adresse oubliée à la connexion, puis relue : le dialogue est là une fois qu'elle est de nouveau connue.
        rule.waitUntil(5_000) { app.container.accountSession.current.email == EMAIL }
        rule.waitForIdle()
        awaitText("pairingApprove")
    }

    /** Connexion abandonnée : la demande reste de côté, sans se rouvrir en boucle (#305, R3). */
    @Test
    fun givingUpOnSigningInKeepsThePairingAside() {
        signInFromThePairing()
        rule.onNodeWithTag(TAG_LINK_CLOSE).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_LINK_CLOSE).assertDoesNotExist()
        rule.onNodeWithTag("pairingSignIn").assertDoesNotExist()
        assertEquals(1, claims())
        assertEquals(secret, app.container.pendingPairing.value)
    }

    private fun awaitTag(tag: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun dish(date: LocalDate) =
        Json.parseToJsonElement(
            """[{"id":"e1","calendar_id":"c1","date":"$date","position":0,"servings":4,"revision":1,
            "recipe":{"name":"Gratin","recipeIngredient":[],"recipeInstructions":[]}}]""",
        ) as JsonArray

    /** #385 : menus vides, page de Claude, retour ; puis le premier plat, la semaine suivante, emporte la carte. */
    @Test
    fun anEmptyCalendarLeadsToAnAgentThenToItsFirstDish() {
        // Serveur antérieur : état inconnu, aucune carte.
        rule.onNodeWithTag("menusAgentCard").assertDoesNotExist()
        app.server.agents = JsonArray(emptyList())
        awaitTag("menusAgentCard")
        // Petit écran de Robolectric : le bouton peut rester sous « Faire les courses », un toucher le manquerait.
        rule.onNodeWithTag("menusAgentCardAction").performSemanticsAction(SemanticsActions.OnClick)
        awaitTag("agentsConnectClaude")
        rule.onNodeWithTag("agentsConnectClaude").performScrollTo().performClick()
        awaitTag("agentsStep.1")
        rule.onNodeWithTag("agentsStep.7").performScrollTo().assertIsDisplayed()
        rotate()
        rule.onNodeWithTag(TAG_ACCOUNT_BACK).performClick()
        awaitTag("agentsConnectClaude")
        rule.onNodeWithTag(TAG_ACCOUNT_BACK).performClick()
        awaitTag("menusAgentCard")
        val nextWeek = MenuWeek.start(of = LocalDate.now()).plusWeeks(1)
        app.server.entries = dish(nextWeek.plusDays(2))
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("menusAgentCard").fetchSemanticsNodes().isEmpty() }
        awaitText("Revenir à cette semaine")
        rule.onNodeWithTag("menusWeekRange").assert(
            hasContentDescription(MenuWeek.spokenRange(nextWeek), substring = true),
        )
    }

    /** « Voir mes menus » ferme la demande et les pages du compte (#385). */
    @Test
    fun aConnectedAgentLeadsBackToTheMenus() {
        app.server.answers["calendars_list"] =
            Json.parseToJsonElement("""{"calendars":[{"id":"c1","name":"Maison","role":"owner"}]}""").jsonObject
        rule.onNodeWithTag("lists-account").performClick()
        awaitText(TAG_ACCOUNT_AGENTS)
        offer(secret)
        awaitTag("pairingWrite")
        rule.onNodeWithTag("pairingWrite").performScrollTo().performClick()
        rule.onNodeWithTag("pairingConfirm").performScrollTo().performClick()
        rule.onNodeWithTag("pairingApprove").performClick()
        awaitTag("pairingShowMenus")
        rule.onNodeWithTag("pairingShowMenus").performClick()
        awaitText("Calendrier, Maison")
        rule.onNodeWithTag("pairingResult").assertDoesNotExist()
        rule.onNodeWithTag(TAG_ACCOUNT_AGENTS).assertDoesNotExist()
    }

    private companion object {
        const val EMAIL = "anne@exemple.test"
    }
}

/** [ParcoursesApp] branchée sur [MenusServer], base en mémoire. */
class MenusJourneyApp : ParcoursesApp() {
    internal val server = MenusServer()

    override fun createContainer(): AppContainer {
        goOnline()
        return AppContainer(this, config = null, remote = server) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }
    }
}

/** Serveur des menus : un compte e-mail et deux calendriers dont il est propriétaire. */
internal class MenusServer : RemoteGateway by unreachable() {
    val account = Uuid.random()

    /**
     * Demandes reçues, dans l'ordre, avec leurs arguments. Sûre entre fils : l'action ajoute la relecture qui suit
     * pendant que le test la parcourt.
     */
    val requests = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    /** Demandes retenues jusqu'à ce que leur porte s'ouvre. */
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

    /** Demandes reçues mais sans réponse, comme un réseau coupé. */
    val offlineActions = mutableSetOf<String>()

    /** Réponses propres à une demande ; sinon un objet vide. */
    val answers = mutableMapOf<String, JsonObject>()

    override val menusEndpoint = "https://mcp.exemple.test/menus"

    override suspend fun ensureSession(captchaToken: String?): Uuid = account

    override suspend fun currentAccountId(): Uuid = account

    override suspend fun storedSessionAccount() = StoredSessionAccount(account, "anne@exemple.test")

    override suspend fun accountEmail(): String = "anne@exemple.test"

    override suspend fun displayName(): String = "Anne"

    val pairingRequests = mutableListOf<JsonObject>()

    /** Décision rendue par le serveur, quelle que soit celle demandée ; `null` : réponse perdue. */
    var pairingDecision: String? = "approved"

    /** Réponses à `status` (#335), dans l'ordre ; `null` : réseau coupé. La dernière se répète. */
    var pairingStatuses: List<String?> = listOf("""{"state":"delivered"}""")

    /** Secondes avant l'échéance de la demande. */
    var pairingExpiresIn = 180

    /** Aucune session sur l'appareil. */
    var pairingSignedOut = false

    /** Le service du jumelage ne répond pas. */
    var pairingOffline = false

    /** Refus rendu par le service à une décision ; `null` : aucun. */
    var pairingError: String? = null

    /** Demandes du jumelage retenues jusqu'à ce que leur porte s'ouvre, par action. */
    val pairingGates = mutableMapOf<String, CompletableDeferred<Unit>>()

    override suspend fun signInWithEmail(email: String) = Unit

    override suspend fun verifyCode(
        email: String,
        code: String,
        purpose: EmailCodePurpose,
    ): VerifiedCode {
        pairingSignedOut = false
        return VerifiedCode(account, previousAnonymousToken = null)
    }

    /** Approbation d'une connexion (#158, lot 2) : une demande fictive, acceptée. */
    override suspend fun pairingRequest(body: JsonObject): JsonObject {
        pairingRequests += body
        val failure =
            when {
                pairingSignedOut -> RemoteError.Unauthorized(noLocalSession = true)
                pairingOffline -> IOException("hors ligne")
                else -> null
            }
        if (failure != null) throw failure
        val action = body["action"]?.jsonPrimitive?.content
        pairingGates[action]?.await()
        return when (action) {
            "claim" -> {
                buildJsonObject {
                    put("attempt_id", "11111111-1111-4111-8111-111111111111")
                    put("client_name", "Claude")
                    put("redirect_host", "claude.ai")
                    put("scope", "email")
                    put("already_consented", false)
                    put("expires_in", pairingExpiresIn)
                }
            }

            "status" -> {
                val answer = pairingStatuses.first()
                if (pairingStatuses.size > 1) pairingStatuses = pairingStatuses.drop(1)
                Json.parseToJsonElement(checkNotNull(answer) { "hors ligne" }).jsonObject
            }

            "release" -> {
                buildJsonObject { put("ok", true) }
            }

            else -> {
                val refusal = pairingError
                val decision = pairingDecision ?: throw IOException("réponse perdue")
                buildJsonObject { if (refusal != null) put("error", refusal) else put("state", decision) }
            }
        }
    }

    override suspend fun menusRequest(
        action: String,
        arguments: JsonObject,
    ): JsonObject {
        requests += action to arguments
        gates[action]?.await()
        if (action in offlineActions) throw RemoteError.Network()
        return if (action == "snapshot") snapshot else answers[action] ?: buildJsonObject {}
    }

    /** Calendriers : identifiant, nom, début proposé pour les courses (`null` : aucun). */
    var snapshotCalendars: List<Triple<String, String, String?>> =
        listOf(Triple("c1", "Maison", null), Triple("c2", "Chalet", null))

    /** Plats des calendriers. */
    var entries = JsonArray(emptyList())

    /** Agents connectés (#385) ; `null` : champ absent, comme un serveur antérieur. */
    var agents: JsonArray? = null

    private val snapshot
        get() =
            buildJsonObject {
                putJsonArray("calendars") {
                    for ((id, name, suggested) in snapshotCalendars) {
                        addJsonObject {
                            put("id", id)
                            put("name", name)
                            put("role", "owner")
                            suggested?.let { put("suggested_start", it) }
                        }
                    }
                }
                put("entries", entries)
                agents?.let { put("agents", it) }
                putJsonArray("batches") {}
                putJsonArray("invitations") {}
            }
}
