package fr.parcourses.app

import android.app.Application
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import fr.parcourses.core.data.account.AccountDeletion
import fr.parcourses.core.data.account.AccountDeletionError
import fr.parcourses.core.data.account.AccountDeletionFlag
import fr.parcourses.core.data.account.AccountDeletionHost
import fr.parcourses.core.data.account.AccountDeletionMarker
import fr.parcourses.core.data.account.AccountDeletionPhase
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.account.InMemoryAccountDeletionFlag
import fr.parcourses.core.data.account.InMemoryAccountKindFlag
import fr.parcourses.core.data.account.LocalDataPurge
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.data.sync.InMemorySyncCursors
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.StoredSessionAccount
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.uuid.Uuid

/** Confirmation et états de « Supprimer mes données » (#68) : rien sans confirmation, une seule suppression. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AccountDeletionViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        scope.cancel()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val deletion = MutableStateFlow<AccountDeletionState>(AccountDeletionState.Idle)
    private var starts = 0
    private var visitOpen = false

    private fun model(localOnly: Boolean = false) =
        AccountDeletionViewModel(
            deletion = deletion,
            hasOpenVisit = { visitOpen },
            start = { deviceOnly ->
                starts++
                startedDeviceOnly = deviceOnly
                deletion.value = AccountDeletionState.Running
                true
            },
            localOnly = localOnly,
            isDeviceOnly = { suspended },
        )

    /** La page dit la portée avant toute confirmation. */
    @Test
    fun thePageShowsTheScopeOnceRead() {
        suspended = true
        val model = model()
        assertFalse(model.state.value.deviceOnly)
        runBlocking { model.refreshScope() }
        assertTrue(model.state.value.deviceOnly)
        assertFalse(model.state.value.confirming)
    }

    private var suspended = false
    private var startedDeviceOnly = false

    /** #336 : la suppression a la portée lue dans la confirmation, même si le compte change d'état entre-temps. */
    @Test
    fun theDeletionKeepsTheScopeShownInTheConfirmation() {
        suspended = true
        val model = model()
        model.actions.onRequest()
        assertTrue(model.state.value.deviceOnly)
        suspended = false
        runBlocking { model.refreshScope() }
        assertTrue(model.state.value.deviceOnly)
        model.actions.onConfirm()
        assertTrue(startedDeviceOnly)
    }

    /**
     * #336 : l'appareil seul si le compte est suspendu ou n'a plus de session enregistrée. Un refus passager, session
     * présente, ou un stockage illisible gardent la suppression ordinaire, qui interroge le serveur.
     */
    @Test
    fun onlyASuspensionOrAMissingSessionLimitsTheDeletionToTheDevice() =
        runBlocking {
            val lost = AccountState(AccountKind.Email, email = "lea@exemple.fr", needsSignIn = true)
            val withSession = gateway { StoredSessionAccount(Uuid.random(), "lea@exemple.fr") }
            assertFalse(deletesDeviceOnly(lost, withSession))
            assertTrue(deletesDeviceOnly(lost.copy(suspended = true), withSession))
            assertTrue(deletesDeviceOnly(lost, gateway { null }))
            assertFalse(deletesDeviceOnly(lost, gateway { throw RemoteError.SecureStorageLocked() }))
            assertFalse(deletesDeviceOnly(AccountState(AccountKind.Anonymous), gateway { null }))
            assertFalse(deletesDeviceOnly(lost, gateway = null))
        }

    private fun gateway(session: () -> StoredSessionAccount?): RemoteGateway =
        object : RemoteGateway by unreachable() {
            override suspend fun storedSessionAccount() = session()
        }

    @Test
    fun nothingStartsWithoutConfirmation() {
        val model = model()
        model.actions.onRequest()
        assertTrue(model.state.value.confirming)
        model.actions.onDismiss()
        assertFalse(model.state.value.confirming)
        assertEquals(0, starts)
    }

    @Test
    fun aDoubleTapStartsASingleDeletion() {
        val model = model()
        model.actions.onRequest()
        model.actions.onRequest()
        model.actions.onConfirm()
        model.actions.onConfirm()
        assertEquals(1, starts)
        assertTrue(model.state.value.running)
        assertFalse(model.state.value.confirming)
        // Pendant la suppression, le bouton ne rouvre pas la confirmation.
        model.actions.onRequest()
        assertFalse(model.state.value.confirming)
    }

    @Test
    fun theConfirmationWarnsWhenAVisitIsOpen() {
        visitOpen = true
        val model = model()
        model.actions.onRequest()
        assertTrue(model.state.value.visitOpen)
    }

    @Test
    fun anUnreadableVisitStillOpensTheConfirmation() {
        val model =
            AccountDeletionViewModel(
                deletion = deletion,
                hasOpenVisit = { error("base illisible") },
                start = { true },
                localOnly = false,
            )
        model.actions.onRequest()
        assertTrue(model.state.value.confirming)
        assertFalse(model.state.value.visitOpen)
    }

    /**
     * Onglet quitté pendant la lecture de la visite : la confirmation ne s'ouvre pas au retour, et se redemande. Fil
     * principal à file d'attente, comme dans l'app : l'annulation n'y est traitée qu'après le départ.
     */
    @Test
    fun leavingDuringTheReadOpensNothing() {
        val main = StandardTestDispatcher()
        Dispatchers.setMain(main)
        val read = CompletableDeferred<Boolean>()
        val model = AccountDeletionViewModel(deletion, { read.await() }, { true }, localOnly = false)
        model.actions.onRequest()
        main.scheduler.runCurrent()
        model.actions.onDismiss()
        main.scheduler.runCurrent()
        read.complete(true)
        main.scheduler.runCurrent()
        assertFalse(model.state.value.confirming)
        model.actions.onRequest()
        main.scheduler.runCurrent()
        assertTrue(model.state.value.confirming)
    }

    @Test
    fun aBuildWithoutServerSaysSo() {
        assertTrue(model(localOnly = true).state.value.localOnly)
        assertFalse(model().state.value.localOnly)
    }

    // region Contrôleur

    private val db =
        ParcoursesDatabaseFactory.createInMemory(
            RuntimeEnvironment.getApplication(),
            Dispatchers.IO,
            AndroidSQLiteDriver(),
        )

    @After
    fun closeDatabase() = db.close()

    private class Host : AccountDeletionHost {
        var gate: CompletableDeferred<Unit>? = null
        var rebuilds = 0

        override suspend fun suspendSync() {
            gate?.await()
        }

        override suspend fun endShopping() = Unit

        override suspend fun clearLocalState() = Unit

        override fun resumeSync() = Unit

        override suspend fun rebuild() {
            rebuilds++
        }
    }

    private fun controller(
        host: Host,
        flag: InMemoryAccountDeletionFlag = InMemoryAccountDeletionFlag(),
    ) = AccountDeletionController(
        AccountDeletion(null, flag, LocalDataPurge(db, InMemorySyncCursors()), host, isOnline = { true }),
        scope,
    )

    @Test
    fun theControllerRunsOneDeletionAtATimeThenReportsIt() =
        runBlocking {
            val host = Host().apply { gate = CompletableDeferred() }
            val controller = controller(host)

            assertTrue(controller.start())
            assertEquals(AccountDeletionState.Running, controller.state.value)
            assertFalse(controller.start())
            // Le voile reste : le message ne se ferme pas pendant la suppression.
            controller.acknowledge()
            assertEquals(AccountDeletionState.Running, controller.state.value)

            host.gate?.complete(Unit)
            withTimeout(5_000) { controller.state.first { it == AccountDeletionState.Done } }
            assertEquals(1, host.rebuilds)
            controller.acknowledge()
            assertEquals(AccountDeletionState.Idle, controller.state.value)
        }

    /** #336 : le drapeau ne s'écrit pas (disque plein) ; l'échec garde la portée, que « Réessayer » reprend. */
    @Test
    fun aFailureBeforeTheFlagKeepsTheDeviceOnlyScope() =
        runBlocking {
            val broken =
                object : AccountDeletionFlag by InMemoryAccountDeletionFlag() {
                    override fun write(marker: AccountDeletionMarker): Unit = error("disque plein")
                }
            val purge = LocalDataPurge(db, InMemorySyncCursors())
            val controller = AccountDeletionController(AccountDeletion(null, broken, purge, Host(), { true }), scope)
            controller.start(deviceOnly = true)
            val failed = AccountDeletionState.Failed(AccountDeletionError.Unknown, deviceOnly = true)
            assertEquals(failed, withTimeout(5_000) { controller.state.first { it is AccountDeletionState.Failed } })
        }

    @Test
    fun aDeletionInterruptedByTheProcessResumesAtLaunch() =
        runBlocking {
            val flag = InMemoryAccountDeletionFlag()
            val host = Host()
            assertFalse(controller(host, flag).resumeAtLaunch())

            flag.write(AccountDeletionMarker(AccountDeletionPhase.Requested, null))
            host.gate = CompletableDeferred()
            val controller = controller(host, flag)
            assertTrue(controller.resumeAtLaunch())
            // Suppression déjà en cours : le lancement ne doit toujours rien démarrer d'autre.
            assertTrue(controller.resumeAtLaunch())
            host.gate?.complete(Unit)
            withTimeout(5_000) { controller.state.first { it == AccountDeletionState.Done } }
            assertFalse(flag.isPending)
        }

    @Test
    fun offlineTheMessageStaysUntilDismissedAndNothingIsTouched() =
        runBlocking {
            val flag = InMemoryAccountDeletionFlag()
            // Aucune méthode de la passerelle ne doit être appelée : hors ligne, rien ne part.
            val gateway =
                java.lang.reflect.Proxy.newProxyInstance(
                    RemoteGateway::class.java.classLoader,
                    arrayOf(RemoteGateway::class.java),
                ) { _, method, _ -> throw UnsupportedOperationException(method.name) } as RemoteGateway
            val controller =
                AccountDeletionController(
                    AccountDeletion(
                        gateway,
                        flag,
                        LocalDataPurge(db, InMemorySyncCursors()),
                        Host(),
                        isOnline = { false },
                    ),
                    scope,
                )

            controller.start()
            val failed = AccountDeletionState.Failed(AccountDeletionError.Offline)
            withTimeout(5_000) { controller.state.first { it == failed } }
            assertFalse(flag.isPending)

            controller.acknowledge()
            assertEquals(AccountDeletionState.Idle, controller.state.value)
        }

    private suspend fun deletedFromDevice(kind: AccountKind): AccountDeletionState {
        val kindFlag = InMemoryAccountKindFlag().apply { write(kind) }
        val controller =
            AccountDeletionController(
                AccountDeletion(
                    gatewayWithoutSession(),
                    InMemoryAccountDeletionFlag(),
                    LocalDataPurge(db, InMemorySyncCursors(), accountKind = kindFlag),
                    Host(),
                    isOnline = { true },
                    accountKind = { kindFlag.kind.value },
                ),
                scope,
            )
        assertTrue(controller.start())
        val done = withTimeout(5_000) { controller.state.first { it is AccountDeletionState.DoneLocally } }
        // La purge a effacé le drapeau : le type du compte a été noté avant, dans le drapeau de suppression (#122).
        assertEquals(AccountKind.Anonymous, kindFlag.kind.value)
        return done
    }

    @Test
    fun anEmailAccountOutOfReachIsToldToWriteToUs() =
        runBlocking {
            assertEquals(AccountDeletionState.DoneLocally(emailAccount = true), deletedFromDevice(AccountKind.Email))
        }

    @Test
    fun anAnonymousAccountOutOfReachIsLeftToTheInactivityPurge() =
        runBlocking {
            assertEquals(
                AccountDeletionState.DoneLocally(emailAccount = false),
                deletedFromDevice(AccountKind.Anonymous),
            )
        }

    /**
     * Reprise au lancement d'une suppression d'un compte e-mail dont la purge a déjà effacé `account.kind` (#122) : le
     * message reste celui d'un compte e-mail, lu dans le drapeau de suppression.
     */
    @Test
    fun aResumedDeletionOfAnEmailAccountKeepsItsMessage() =
        runBlocking {
            val flag = InMemoryAccountDeletionFlag()
            flag.write(
                AccountDeletionMarker(
                    AccountDeletionPhase.Requested,
                    "00000000-0000-0000-0000-000000000001",
                    accountKind = AccountKind.Email,
                ),
            )
            // `account.kind` déjà purgé : il dit « anonyme ».
            val kindFlag = InMemoryAccountKindFlag()
            val controller =
                AccountDeletionController(
                    AccountDeletion(
                        gatewayWithoutSession(),
                        flag,
                        LocalDataPurge(db, InMemorySyncCursors(), accountKind = kindFlag),
                        Host(),
                        isOnline = { true },
                        accountKind = { kindFlag.kind.value },
                    ),
                    scope,
                )

            assertTrue(controller.resumeAtLaunch())
            val done = withTimeout(5_000) { controller.state.first { it is AccountDeletionState.DoneLocally } }
            assertEquals(AccountDeletionState.DoneLocally(emailAccount = true), done)
            assertFalse(flag.isPending)
        }

    // endregion
}
