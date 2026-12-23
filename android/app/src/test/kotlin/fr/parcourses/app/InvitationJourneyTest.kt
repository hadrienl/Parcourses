package fr.parcourses.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import fr.parcourses.core.network.dto.EmailCodePurpose
import fr.parcourses.core.network.dto.InvitationAcceptance
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ReceivedInvitation
import fr.parcourses.core.network.dto.VerifiedCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** Lien d'invitation de bout en bout dans l'app (#226) : sans compte, connexion, puis l'invitation, avec rotations. */
@RunWith(AndroidJUnit4::class)
@Config(application = InvitationJourneyApp::class, qualifiers = "w360dp-h740dp-xxhdpi")
class InvitationJourneyTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<InvitationJourneyApp>()
    private val server get() = app.server
    private val container get() = app.container
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() {
        runBlocking {
            container.categories.seedIfNeeded()
            val list = container.lists.createList("Famille", Clock.System.now())
            server.preview = pending.copy(listId = Uuid.parse(list.id))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() = scenario.close()

    private fun await(tag: String) =
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun awaitText(text: String) =
        rule.waitUntil(5_000) { rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun openLink(token: String) {
        container.offerInvitation(token)
        rule.waitForIdle()
    }

    private fun rotate() {
        scenario.recreate()
        rule.waitForIdle()
    }

    private fun askForACode() {
        await(TAG_LINK_EMAIL)
        rule.onNodeWithTag(TAG_LINK_EMAIL).performTextInput("anne@exemple.test")
        rule.onNodeWithTag(TAG_LINK_SEND).performClick()
        await(TAG_CODE_FIELD)
    }

    private fun typeTheCode() {
        rule.onNodeWithTag(TAG_CODE_FIELD).performTextInput("123456")
        await(TAG_LINK_DONE)
    }

    private fun signIn() {
        askForACode()
        typeTheCode()
        rule.onNodeWithTag(TAG_LINK_DONE).performClick()
    }

    /** Aucun écran par-dessus Aujourd'hui : la barre des onglets est là, « Se connecter » n'attend pas dessous. */
    private fun assertBackOnToday() {
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(TAG_ROOT_TABS).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_LINK_CLOSE).assertDoesNotExist()
        rule.onNodeWithTag(INVITATION_CLOSE).assertDoesNotExist()
    }

    /** Code demandé, lien touché dans la messagerie : le code attend, puis l'invitation s'ouvre, seule. */
    @Test
    fun aLinkTouchedWhileSigningInKeepsTheCodeStep() {
        rule.onNodeWithTag("lists-account").performClick()
        rule.onNodeWithTag(TAG_ACCOUNT_USER).performClick()
        await(TAG_LINK_EMAIL)
        askForACode()
        openLink("t1")
        rule.onNodeWithTag(TAG_CODE_FIELD).assertIsDisplayed()
        rotate()
        rule.onNodeWithTag(TAG_CODE_FIELD).assertIsDisplayed()
        typeTheCode()
        rotate()
        rule.onNodeWithTag(TAG_LINK_DONE).performClick()
        await(INVITATION_CLOSE)
        rule.onNodeWithTag(INVITATION_CLOSE).performClick()
        // Le lien a été suivi depuis la vue Compte : elle seule reste dessous.
        await(TAG_ACCOUNT_BACK)
        rule.waitForIdle()
        rule.onNodeWithTag(TAG_LINK_CLOSE).assertDoesNotExist()
        assertNull(container.pendingInvitation.value)
    }

    /** Sans compte : la raison, la connexion, l'invitation, puis sa liste. */
    @Test
    fun aLinkWithoutAnAccountOpensTheListAfterSigningIn() {
        openLink("t1")
        await(TAG_LINK_INVITATION)
        rotate()
        awaitText("Vous avez ouvert une invitation")
        signIn()
        await(INVITATION_ACCEPT)
        rotate()
        rule.onNodeWithTag(INVITATION_ACCEPT).performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("quickEntry")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("preview:t1", "accept:t1"), server.calls)
        rule.onNodeWithTag(INVITATION_CLOSE).assertDoesNotExist()
    }

    /** « Bon retour » quitté par Retour : l'invitation reprend, comme avec le bouton. Retour la ferme ensuite. */
    @Test
    fun systemBackResumesTheInvitationLikeTheButton() {
        openLink("t1")
        askForACode()
        typeTheCode()
        Espresso.pressBack()
        await(INVITATION_CLOSE)
        Espresso.pressBack()
        assertBackOnToday()
        assertNull(container.pendingInvitation.value)
    }

    /** « Changer de compte » abandonné par Retour : l'invitation revient. */
    @Test
    fun givingUpOnAnotherAccountReturnsToTheInvitation() {
        server.preview = pending.copy(emailMatches = false, listId = null)
        server.signedIn = true
        container.accountKind.write(AccountKind.Email)
        rule.waitForIdle()
        openLink("t1")
        awaitText("Changer de compte")
        rule.onNodeWithText("Changer de compte").performClick()
        await(TAG_LINK_EMAIL)
        Espresso.pressBack()
        awaitText("Changer de compte")
        rule.onNodeWithTag(TAG_LINK_CLOSE).assertDoesNotExist()
    }

    /** Abandonnée sans compte, la connexion n'ouvre rien. */
    @Test
    fun givingUpOnSigningInOpensNothing() {
        openLink("t1")
        await(TAG_LINK_INVITATION)
        Espresso.pressBack()
        assertBackOnToday()
        assertNull(container.afterSignIn)
    }

    @Test
    fun aUsedInvitationSaysSo() {
        server.preview = InvitationPreview(status = "used")
        openLink("t1")
        signIn()
        awaitText("déjà été utilisée")
        rotate()
        awaitText("déjà été utilisée")
        rule.onNodeWithText("Fermer").performClick()
        assertBackOnToday()
    }

    /** Déjà membre : la liste s'ouvre sans rien demander. */
    @Test
    fun aMemberGoesStraightToTheList() {
        server.preview = server.preview.copy(status = "member")
        openLink("t1")
        signIn()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag("quickEntry")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(INVITATION_CLOSE).assertDoesNotExist()
    }

    /** Aperçu hors ligne : le jeton reste, « Réessayer » suffit. */
    @Test
    fun anOfflinePreviewCanBeRetried() {
        server.offline = true
        openLink("t1")
        signIn()
        awaitText("Il faut du réseau")
        rotate()
        awaitText("Il faut du réseau")
        server.offline = false
        rule.onNodeWithText("Réessayer").performClick()
        await(INVITATION_ACCEPT)
    }

    /** Processus relancé : la connexion est restaurée, le jeton non. Le lien rouvert rend la raison. */
    @Test
    fun aRestoredSignInAsksForTheLinkAgain() {
        openLink("t1")
        await(TAG_LINK_INVITATION)
        container.forgetInvitation()
        container.afterSignIn = null
        rotate()
        awaitText("puis rouvrez son lien")
        rule.onNode(hasText("Vous avez ouvert une invitation", substring = true)).assertDoesNotExist()
        openLink("t2")
        awaitText("Vous avez ouvert une invitation")
    }

    private val pending
        get() =
            InvitationPreview(
                status = "pending",
                invitationId = Uuid.random(),
                listName = "Famille",
                inviterName = "Léa",
                role = ListRole.Editor,
                emailMatches = true,
            )

    private companion object {
        /** Balises internes de `:feature:lists`. */
        const val INVITATION_CLOSE = "invitation-close"
        const val INVITATION_ACCEPT = "invitation-accept"
    }
}

/** [ParcoursesApp] branchée sur [InvitationServer], base en mémoire. */
class InvitationJourneyApp : ParcoursesApp() {
    /** Posé ici et non à la déclaration : le conteneur peut naître avant les propriétés de cette classe. */
    internal lateinit var server: InvitationServer

    override fun createContainer(): AppContainer {
        server = InvitationServer()
        goOnline()
        return AppContainer(this, config = null, remote = server) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }
    }
}

/** Sous Robolectric, le réseau actif n'annonce aucun accès à Internet. */
internal fun Application.goOnline() {
    val manager = getSystemService(ConnectivityManager::class.java)
    val capabilities = ShadowNetworkCapabilities.newInstance()
    shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, capabilities)
}

/** Serveur du parcours : connexion par code et invitation par lien. Le reste ne répond pas. */
internal class InvitationServer : RemoteGateway by unreachable() {
    private val account = Uuid.random()
    var preview = InvitationPreview(status = "invalid")
    var offline = false

    /** Compte e-mail ouvert : par le code, ou d'avance pour un test. */
    var signedIn = false
    val calls = mutableListOf<String>()

    override suspend fun ensureSession(captchaToken: String?): Uuid = account

    override suspend fun storedSessionAccount() = StoredSessionAccount(account, "anne@exemple.test".takeIf { signedIn })

    override suspend fun linkEmail(email: String) = Unit

    override suspend fun signInWithEmail(email: String) = Unit

    override suspend fun verifyCode(
        email: String,
        code: String,
        purpose: EmailCodePurpose,
    ): VerifiedCode {
        signedIn = true
        return VerifiedCode(account, previousAnonymousToken = null)
    }

    override suspend fun displayName(): String? = "Anne"

    override suspend fun accountEmail(): String? = "anne@exemple.test".takeIf { signedIn }

    override suspend fun myInvitations(): List<ReceivedInvitation> = emptyList()

    override suspend fun previewInvitation(token: String): InvitationPreview {
        if (offline) throw RemoteError.Network(notSent = true)
        calls += "preview:$token"
        return preview
    }

    override suspend fun acceptInvitation(token: String): InvitationAcceptance {
        calls += "accept:$token"
        return InvitationAcceptance("accepted", preview.listId, ListRole.Editor)
    }
}

/** Chaque appel échoue faute de réseau, par sa continuation : levée par le proxy, l'erreur serait enveloppée. */
internal fun unreachable(): RemoteGateway =
    java.lang.reflect.Proxy.newProxyInstance(
        RemoteGateway::class.java.classLoader,
        arrayOf(RemoteGateway::class.java),
    ) { _, _, args ->
        @Suppress("UNCHECKED_CAST")
        (args?.lastOrNull() as? Continuation<Any?>)?.let {
            it.resumeWith(Result.failure(RemoteError.Network(notSent = true)))
            COROUTINE_SUSPENDED
        }
    } as RemoteGateway
