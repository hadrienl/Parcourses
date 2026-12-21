package fr.parcourses.app

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException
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

    /** Rotation pendant la lecture des agents : la feuille reste ouverte et relit ses agents (relecture de #279). */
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
        overflow("Agents autorisés")
        rotate()
        gate.complete(Unit)
        awaitText("Révoquer")
        rule.onNodeWithText("Agents autorisés").assertExists()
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
    private val account = Uuid.random()

    /**
     * Demandes reçues, dans l'ordre, avec leurs arguments. Sûre entre fils : l'action ajoute la relecture qui suit
     * pendant que le test la parcourt.
     */
    val requests = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    /** Demandes retenues jusqu'à ce que leur porte s'ouvre. */
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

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

    /** Aucune session sur l'appareil. */
    var pairingSignedOut = false

    /** Approbation d'une connexion (#158, lot 2) : une demande fictive, acceptée. */
    override suspend fun pairingRequest(body: JsonObject): JsonObject {
        pairingRequests += body
        if (pairingSignedOut) throw RemoteError.Unauthorized(noLocalSession = true)
        return when (body["action"]?.jsonPrimitive?.content) {
            "claim" -> {
                buildJsonObject {
                    put("attempt_id", "11111111-1111-4111-8111-111111111111")
                    put("client_name", "Claude")
                    put("redirect_host", "claude.ai")
                    put("scope", "email")
                    put("already_consented", false)
                }
            }

            else -> {
                val decision = pairingDecision ?: throw IOException("réponse perdue")
                buildJsonObject { put("state", decision) }
            }
        }
    }

    override suspend fun menusRequest(
        action: String,
        arguments: JsonObject,
    ): JsonObject {
        requests += action to arguments
        gates[action]?.await()
        return if (action == "snapshot") snapshot else answers[action] ?: buildJsonObject {}
    }

    /** Calendriers : identifiant, nom, début proposé pour les courses (`null` : aucun). */
    var snapshotCalendars: List<Triple<String, String, String?>> =
        listOf(Triple("c1", "Maison", null), Triple("c2", "Chalet", null))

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
                putJsonArray("entries") {}
                putJsonArray("batches") {}
                putJsonArray("invitations") {}
            }
}
