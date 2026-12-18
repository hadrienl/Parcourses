package fr.parcourses.app

import android.app.Application
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountDeletionHost
import fr.parcourses.core.data.account.AccountSignOut
import fr.parcourses.core.data.account.InMemoryAccountSignOutFlag
import fr.parcourses.core.data.account.LocalDataPurge
import fr.parcourses.core.data.sync.InMemorySyncCursors
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** « Se déconnecter » (#87, suites de la relecture) : la synchro arrêtée pour compter reprend toujours. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AccountSignOutViewModelTest {
    // Dispatcher de test : les lancements du contrôleur ne s'exécutent qu'à la demande, la course existe vraiment.
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private var flushGate = CompletableDeferred<Unit>().also { it.complete(Unit) }
    private var unsentFails = false
    private val steps = mutableListOf<String>()
    private val db =
        ParcoursesDatabaseFactory.createInMemory(
            ApplicationProvider.getApplicationContext(),
            Dispatchers.IO,
            AndroidSQLiteDriver(),
        )

    private val host =
        object : AccountDeletionHost {
            override suspend fun suspendSync() {
                steps += "suspend"
            }

            override suspend fun endShopping() = Unit

            override suspend fun clearLocalState() = Unit

            override fun resumeSync() {
                steps += "resume"
            }

            override suspend fun rebuild() = Unit
        }

    // `prepare` et `abandon` ne parlent pas au serveur.
    private val gateway =
        Proxy.newProxyInstance(RemoteGateway::class.java.classLoader, arrayOf(RemoteGateway::class.java)) { _, m, _ ->
            throw UnsupportedOperationException(m.name)
        } as RemoteGateway

    private val controller =
        AccountSignOutController(
            AccountSignOut(
                gateway,
                LocalDataPurge(db, InMemorySyncCursors()),
                host,
                InMemoryAccountSignOutFlag(),
                isOnline = { true },
                flush = { flushGate.await() },
                unsent = { if (unsentFails) error("SQLite verrouillé") else 2 },
            ),
            scope,
        )

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher(dispatcher.scheduler))

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    /** Mineur 1 : écran quitté pendant la confirmation, la synchro arrêtée par `prepare` reprend. */
    @Test
    fun leavingTheScreenBeforeConfirmingResumesTheSync() {
        val model = AccountViewModel(session = null, signOut = controller)
        model.actions.onSignOutRequest()
        scope.advanceUntilIdle()
        assertTrue(model.state.value.confirmingSignOut)
        assertEquals(2, model.state.value.unsentChanges)
        assertEquals(listOf("suspend"), steps)

        model.release()
        scope.advanceUntilIdle()

        assertEquals(listOf("suspend", "resume"), steps)
        // Une seule reprise, même si la fermeture suit.
        model.actions.onSignOutDismiss()
        scope.advanceUntilIdle()
        assertEquals(listOf("suspend", "resume"), steps)
    }

    /**
     * Relecture de #95 : Retour pendant l'envoi de la file. La reprise attend la fin de la préparation, sinon elle
     * passerait avant l'arrêt et la synchro resterait arrêtée jusqu'au relancement.
     */
    @Test
    fun backDuringTheFlushResumesTheSyncAfterThePreparation() {
        flushGate = CompletableDeferred()
        val model = AccountViewModel(session = null, signOut = controller)
        model.actions.onSignOutRequest()
        scope.runCurrent()
        // Retour pendant l'envoi : la préparation tient le verrou.
        model.release()
        scope.runCurrent()
        assertEquals(emptyList<String>(), steps)

        flushGate.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(listOf("suspend", "resume"), steps)
    }

    /** Relecture de #95 : un échec du comptage (SQLite) reprend la synchro, sans confirmation ni plantage. */
    @Test
    fun aFailureWhileCountingResumesTheSync() {
        unsentFails = true
        val model = AccountViewModel(session = null, signOut = controller)
        model.actions.onSignOutRequest()
        scope.advanceUntilIdle()

        assertEquals(listOf("suspend", "resume"), steps)
        assertTrue(!model.state.value.confirmingSignOut)
        model.release()
        scope.advanceUntilIdle()
        assertEquals(listOf("suspend", "resume"), steps)
    }

    /** Vue Compte quittée ou recouverte (#226) : le modèle reste, mais aucune confirmation n'attend le retour. */
    @Test
    fun leavingTheAccountNeverLeavesAConfirmationBehind() {
        val model = AccountViewModel(session = null, signOut = controller)
        model.actions.onEditName()
        model.actions.onSignOutRequest()
        scope.advanceUntilIdle()
        assertTrue(model.state.value.confirmingSignOut)
        model.leave()
        scope.advanceUntilIdle()
        assertTrue(!model.state.value.confirmingSignOut && !model.state.value.editingName)
        assertEquals(listOf("suspend", "resume"), steps)

        // Quitté pendant l'envoi de la file : la préparation finit après, sans rien ouvrir.
        flushGate = CompletableDeferred()
        model.actions.onSignOutRequest()
        scope.runCurrent()
        model.leave()
        flushGate.complete(Unit)
        scope.advanceUntilIdle()
        assertTrue(!model.state.value.confirmingSignOut)
        assertEquals(listOf("suspend", "resume", "suspend", "resume"), steps)
    }
}
