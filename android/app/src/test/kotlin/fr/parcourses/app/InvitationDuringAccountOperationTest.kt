package fr.parcourses.app

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountDeletionMarker
import fr.parcourses.core.data.account.AccountDeletionPhase
import fr.parcourses.core.data.account.AccountDeletionTiming
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import fr.parcourses.core.network.dto.InvitationPreview
import fr.parcourses.core.network.dto.ReceivedInvitation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid

/**
 * Lien d'invitation touché pendant la reprise d'une suppression ou d'une déconnexion (#311, iOS : #248) : il attend la
 * fin de l'opération et la lecture de son message, puis s'ouvre, que le compte soit gardé ou non.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = InterruptedDeletionApp::class)
class InvitationDuringAccountOperationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<InterruptedAccountApp>()
    private val server get() = app.server
    private val container get() = app.container
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"

    @After
    fun tearDown() {
        container.deletionFlag.clear()
        container.signOutFlag.clear()
    }

    private fun shows(tag: String) = rule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun await(tag: String) = rule.waitUntil(10_000) { shows(tag) }

    private fun tap(tag: String) = rule.onNodeWithTag(tag).performClick()

    private fun assertLinkWaits() {
        rule.waitForIdle()
        assertFalse("carte ouverte trop tôt", shows(INVITATION_CLOSE))
        assertFalse("connexion ouverte trop tôt", shows(TAG_LINK_INVITATION))
        assertEquals(token, container.pendingInvitation.value)
    }

    /** L'app est rouverte par le lien pendant que la reprise attend le serveur, qui répond ensuite par [answer]. */
    private fun resumeWithALink(
        answer: Result<Unit>,
        veil: String = TAG_ACCOUNT_RUNNING,
        during: (ActivityScenario<MainActivity>) -> Unit = {},
        then: () -> Unit,
    ) {
        val link = viewIntent("parcourses://invitation#$token").setClass(app, MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(link.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use { scenario ->
            // Voile affiché : base ouverte, navigation en place, opération reprise. Le lien aurait déjà pu s'ouvrir.
            await(veil)
            assertLinkWaits()
            during(scenario)
            server.answer.complete(answer)
            then()
        }
    }

    /** Compte supprimé : plus de compte, l'invitation demande de se connecter. */
    @Test
    fun theLinkOpensOnceTheDeletionMessageIsRead() =
        resumeWithALink(Result.success(Unit)) {
            await(TAG_ACCOUNT_OK)
            assertLinkWaits()
            tap(TAG_ACCOUNT_OK)
            await(TAG_LINK_INVITATION)
        }

    /** Rotation pendant l'attente : le lien n'est pas perdu avec l'écran. */
    @Test
    fun theWaitingLinkSurvivesARecreation() =
        resumeWithALink(Result.success(Unit), during = {
            it.recreate()
            await(TAG_ACCOUNT_RUNNING)
            assertLinkWaits()
        }) {
            await(TAG_ACCOUNT_OK)
            assertLinkWaits()
            tap(TAG_ACCOUNT_OK)
            await(TAG_LINK_INVITATION)
        }

    /** Suppression refusée faute de réseau : le compte reste, la carte s'ouvre. */
    @Test
    fun theLinkOpensOnceTheRefusalIsRead() =
        resumeWithALink(Result.failure(RemoteError.Network(notSent = true))) {
            await(TAG_ACCOUNT_OK)
            assertLinkWaits()
            tap(TAG_ACCOUNT_OK)
            await(INVITATION_CLOSE)
        }

    /** Doute, puis « Annuler » : le compte reste, la carte s'ouvre sans autre message. */
    @Test
    fun theLinkOpensOnceTheDeletionIsCancelled() =
        resumeWithALink(Result.failure(RemoteError.Network(notSent = false))) {
            await(TAG_ACCOUNT_UNCONFIRMED_CANCEL)
            assertLinkWaits()
            server.reachable = true
            tap(TAG_ACCOUNT_UNCONFIRMED_CANCEL)
            await(INVITATION_CLOSE)
        }

    /** Déconnexion interrompue : même attente ; elle finit sans message, l'invitation demande de se connecter. */
    @Test
    @Config(application = InterruptedSignOutApp::class)
    fun theLinkOpensOnceTheSignOutIsOver() =
        resumeWithALink(Result.success(Unit), veil = TAG_SIGN_OUT_RUNNING) {
            await(TAG_LINK_INVITATION)
        }

    private companion object {
        /** Balise interne de `:feature:lists`. */
        const val INVITATION_CLOSE = "invitation-close"
    }
}

/** [ParcoursesApp] d'un compte e-mail dont une opération a été interrompue par la mort du processus. */
abstract class InterruptedAccountApp : ParcoursesApp() {
    /** Posé ici et non à la déclaration : le conteneur peut naître avant les propriétés de cette classe. */
    internal lateinit var server: AccountOperationServer

    internal abstract fun interrupt(container: AppContainer)

    override fun createContainer(): AppContainer {
        server = AccountOperationServer()
        goOnline()
        // Un démarrage lent ne doit pas dépasser la limite d'un appel ; « Annuler » est cru tout de suite.
        val timing = AccountDeletionTiming(timeout = 5.minutes, cancelAfter = Duration.ZERO)
        return AppContainer(this, config = null, remote = server, deletionTiming = timing) { context ->
            ParcoursesDatabaseFactory.createInMemory(context, Dispatchers.IO, AndroidSQLiteDriver())
        }.also {
            it.accountKind.write(AccountKind.Email)
            interrupt(it)
        }
    }
}

class InterruptedDeletionApp : InterruptedAccountApp() {
    override fun interrupt(container: AppContainer) {
        val phase = AccountDeletionPhase.Requested
        container.deletionFlag.write(AccountDeletionMarker(phase, null, accountKind = AccountKind.Email))
    }
}

class InterruptedSignOutApp : InterruptedAccountApp() {
    override fun interrupt(container: AppContainer) = container.signOutFlag.write()
}

/** Serveur qui retient la suppression ou la déconnexion jusqu'à [answer]. Le reste ne répond pas. */
internal class AccountOperationServer : RemoteGateway by unreachable() {
    private val account = Uuid.random()
    val answer = CompletableDeferred<Result<Unit>>()

    /** Le serveur répond à la vérification du compte. */
    @Volatile
    var reachable = false

    override suspend fun ensureSession(captchaToken: String?): Uuid = account

    override suspend fun sessionAccountId(): Uuid = account

    override suspend fun storedSessionAccount() = StoredSessionAccount(account, "anne@exemple.test")

    override suspend fun accountEmail(): String? = "anne@exemple.test"

    override suspend fun deleteAccount() = answer.await().getOrThrow()

    override suspend fun verifySession(refresh: Boolean) {
        if (!reachable) throw RemoteError.Network()
    }

    override suspend fun signOut() = answer.await().getOrThrow()

    override suspend fun signOutLocally() = Unit

    override suspend fun myInvitations(): List<ReceivedInvitation> = emptyList()

    override suspend fun previewInvitation(token: String) = InvitationPreview(status = "invalid")
}
