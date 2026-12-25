package fr.parcourses.core.data.sync

import android.util.Log
import fr.parcourses.core.data.outbox.CheckPayload
import fr.parcourses.core.data.outbox.ItemDeletionPayload
import fr.parcourses.core.data.outbox.ItemFields
import fr.parcourses.core.data.outbox.OutboxCoding
import fr.parcourses.core.data.outbox.ServerClock
import fr.parcourses.core.data.outbox.VisitClosePayload
import fr.parcourses.core.data.outbox.carriesDeviceTime
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.SharingAccess
import fr.parcourses.core.database.ParcoursesDatabase
import fr.parcourses.core.database.entity.OutboxKind
import fr.parcourses.core.database.entity.syncedOnce
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.AuthRequestError
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.SharingRequestError
import fr.parcourses.core.network.dto.ListItemFields
import fr.parcourses.core.network.dto.ListItemRow
import fr.parcourses.core.network.dto.ListItemUpsert
import fr.parcourses.core.network.dto.ListSharing
import fr.parcourses.core.network.dto.ListUpsert
import fr.parcourses.core.network.dto.VisitAccess
import fr.parcourses.core.network.dto.VisitInsert
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** Ce que la synchronisation a besoin de savoir de son environnement. */
class SyncDependencies(
    val now: () -> Instant = { Clock.System.now() },
    val jitter: () -> Double = { Random.nextDouble(JITTER_MIN, JITTER_MAX) },
    val isOnline: () -> Boolean = { true },
    /**
     * Une suppression du compte est en cours (drapeau durable `account.deletion`, #68) : aucune passe, et surtout
     * aucun `ensureSession`, tant qu'elle n'est pas finie. Relu à chaque passe : il survit à la mort du processus.
     */
    val isAccountDeletionPending: () -> Boolean = { false },
    /** Type du compte de la session (`account.kind`, #87) : retenu avec le compte des données. */
    val accountKind: () -> AccountKind = { AccountKind.Anonymous },
    /** Accès d'une liste partagée changé par un autre membre (#87, lot 87.6) : message à montrer. */
    val onAccessChange: (AccessChange) -> Unit = {},
    /** Un envoi d'article vers cette liste commence ou a réussi (écho des signaux temps réel, [RecentSends]). */
    val onItemsSent: (String) -> Unit = {},
) {
    private companion object {
        const val JITTER_MIN = 0.8
        const val JITTER_MAX = 1.2
    }
}

/**
 * Vide la file puis descend les données. Une seule passe à la fois. Port de `SyncEngine` d'iOS : mêmes règles,
 * mêmes délais ([SyncRetryPolicy]). La différence est le déclencheur : ici le moteur est passif et c'est
 * WorkManager (`ListSyncWorker`) qui l'appelle ; [drain] renvoie l'instant où il faut le rappeler.
 *
 * Une erreur sans réponse exploitable (réseau, 5xx, 401) arrête la passe avec un délai global et ne consomme
 * aucun essai de l'entrée : couper le réseau ne doit jamais rapprocher une coche de l'abandon.
 *
 * Une ligne qui reçoit une erreur serveur retient d'abord toute la file, comme une panne. Passé
 * [SyncRetryPolicy.serverFailureGrace], elle est mise de côté, sans jamais passer en `FAILED`.
 *
 * Un nouveau compte déclenche [AccountRekey] avant tout envoi, puis `acknowledgeAccount`. Un stockage chiffré
 * verrouillé n'est pas une session perdue : [RemoteError.SecureStorageLocked] n'est qu'un délai.
 *
 * [suspend] arrête le moteur pendant la suppression du compte (#68) ; [SyncDependencies.isAccountDeletionPending]
 * le garde arrêté d'un lancement à l'autre tant que le drapeau existe.
 */
@Suppress("TooManyFunctions", "LargeClass")
class SyncEngine(
    private val gateway: RemoteGateway,
    private val db: ParcoursesDatabase,
    private val cursors: SyncCursors,
    private val classify: (String) -> PulledItemClassification,
    private val dependencies: SyncDependencies = SyncDependencies(),
) : SharingAccess {
    private val store = SyncStore(db)
    private val rekey = AccountRekey(db)
    private val reconciliation = OutboxReconciliation(db)
    private val passLock = Mutex()
    private val remapHistory = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Anciens identifiants vers nouveaux depuis le lancement, tous les rekeys cumulés (chaque ancien identifiant
     * mène à l'identifiant courant). Un flux avec état : un écran ouvert après un rekey fait en arrière-plan
     * reçoit tout de même la correspondance. En mémoire seulement : après la mort du processus, la pile de navigation
     * restaurée garde les anciens identifiants, et un écran Liste rouvert sur l'un d'eux affiche « Liste introuvable »
     * (#54). L'écran Listes, lui, montre les listes sous leurs nouveaux identifiants.
     */
    val remaps: Flow<IdentifierRemap> = remapHistory.map { IdentifierRemap(it) }

    private val completedPulls = MutableStateFlow(0)

    /**
     * Augmente à chaque descente réussie, reprise de compte comprise : ce que Room ne porte pas (les menus) est relu,
     * comme à `syncDidChangeData` sur iOS.
     */
    val pulls: StateFlow<Int> = completedPulls.asStateFlow()

    /**
     * Une passe a été demandée pendant ou après la dernière : l'appelant doit relancer [drain]. Jamais pendant un
     * arrêt : le worker ne doit pas se rappeler en boucle ; la demande reste notée pour la reprise.
     */
    val hasPendingRun: Boolean get() = isRunRequested.get() && !isStopped

    /** Arrêté par [suspend], ou suppression du compte en cours (drapeau durable). */
    private val isStopped: Boolean get() = isSuspended || dependencies.isAccountDeletionPending()

    @Volatile
    private var isSuspended = false

    private val waitingForSession = MutableStateFlow(false)

    /**
     * Pas de session valide : seule une passe forcée (`pull`) tente d'en retrouver une. Pour un compte e-mail, aucune
     * n'est recréée (vecteur `009`) : l'app propose de se reconnecter.
     */
    val waitsForSession: StateFlow<Boolean> = waitingForSession.asStateFlow()

    var isWaitingForSession: Boolean
        get() = waitingForSession.value
        private set(value) {
            waitingForSession.value = value
        }

    /** Dernière reprise de compte : le compte repris et le nombre de listes renvoyées (message « Bon retour »). */
    @Volatile
    private var lastRekey: Pair<Uuid, Int>? = null

    // Demandes posées de n'importe quel thread, lues par la boucle de passes.
    private val isRunRequested = AtomicBoolean(false)
    private val isPullRequested = AtomicBoolean(false)

    // Le reste n'est touché que sous [passLock].
    private var isServerOutageSuspected = false
    private var needsAccountRecovery = false
    private var needsReconciliation = true
    private var transientFailures = 0
    private var backoffUntil: Instant? = null
    private var pullBackoffUntil: Instant? = null
    private var lastPull: Instant? = null
    private var resolutionBackoffUntil: Instant? = null
    private var fullReconcileNotBefore: Instant? = null
    private var reconciledThisPass = false

    /**
     * Arrête le moteur (suppression du compte, #68) : plus aucune passe ne démarre, et l'appel ne rend la main qu'une
     * fois la passe en cours finie. Les demandes reçues entre-temps restent notées pour [resume].
     */
    suspend fun suspend() {
        isSuspended = true
        // La passe en cours tient le verrou : l'obtenir, c'est attendre sa fin.
        passLock.withLock {}
    }

    /**
     * Reprise après [suspend], ou une session valide est peut-être revenue : la passe suivante descend. Sans effet
     * tant qu'une suppression du compte est en cours ([SyncDependencies.isAccountDeletionPending]).
     */
    fun resume() {
        isSuspended = false
        isWaitingForSession = false
        request(pull = true)
    }

    /**
     * Juste après une connexion par code (`AccountLink`) : reprend tout de suite les données locales pour le compte de
     * la session s'il a changé ([AccountRekey]). Renvoie le nombre de listes ajoutées au compte [expected] (0 si rien
     * n'était à reprendre), `null` si la reprise n'a pas pu se faire maintenant : la synchronisation la refera.
     */
    suspend fun adoptSessionAccount(expected: Uuid): Int? {
        if (isStopped) return null
        return passLock.withLock {
            isWaitingForSession = false
            when (prepareAccount()) {
                AccountState.Stopped -> null
                AccountState.Recovered, AccountState.Ready -> lastRekey?.takeIf { it.first == expected }?.second ?: 0
            }
        }
    }

    /**
     * Accès d'une liste à revoir (#87 §6.4, rôle abaissé, accès retiré) : `list_sharing` est relu. Refus (`not
     * allowed`) : la liste quitte l'appareil. Sinon le rôle et les personnes sont mis à jour, les entrées en attente de
     * la liste sont jetées (sauf, sur une liste à soi, celles des articles jamais envoyés) et ses articles rechargés
     * entièrement. Un passage en lecture seule est signalé ([SyncDependencies.onAccessChange]).
     */
    suspend fun refreshAccess(listId: String) {
        passLock.withLock { refreshAccessLocked(listId) }
    }

    override suspend fun applySharing(sharing: ListSharing) {
        passLock.withLock {
            val listId = sharing.listId.toString()
            // Abaissement : les articles du serveur sont lus avant d'écrire le rôle. Une panne réseau ne laisse pas un
            // rôle « lecteur » sans entrées jetées ni message : l'abaissement sera revu à la lecture suivante.
            val downgrade =
                sharing.role == ListRole.Viewer && store.list(listId)?.role?.let { it != ListRole.Viewer } == true
            val rows = if (downgrade) gateway.fetchItems(sharing.listId) else null
            val change = store.applySharing(sharing) ?: return@withLock
            roleChanged(change, sharing.owner.displayName, serverItems = rows)
        }
    }

    /**
     * Sous le verrou : une descente déclenchée par le signal de ce départ ne voit pas la liste disparaître du serveur
     * avant qu'elle ne quitte l'appareil (elle la donnerait pour « retirée par un autre membre »).
     */
    override suspend fun leaveList(listId: String) {
        passLock.withLock {
            gateway.removeMember(parse(listId), gateway.currentAccountId())
            store.removeLists(listOf(listId))
        }
    }

    /** Note qu'une passe est due. `pull` : lancement, premier plan, retour du réseau ; lève aussi le délai. */
    fun request(pull: Boolean = false) {
        isRunRequested.set(true)
        if (pull) isPullRequested.set(true)
    }

    /**
     * Passes jusqu'à ce qu'il n'y ait plus rien de demandé. Renvoie l'instant où rappeler le moteur (entrée
     * différée, délai d'erreur, descente à refaire), `null` s'il n'y a rien à attendre.
     */
    suspend fun drain(pull: Boolean = false): Instant? {
        request(pull)
        if (isStopped) return null
        return passLock.withLock {
            try {
                // L'arrêt est testé avant de consommer la demande : elle reste due pour la reprise.
                while (!isStopped && isRunRequested.getAndSet(false) && currentCoroutineContext().isActive) {
                    pass(pull = isPullRequested.getAndSet(false))
                }
            } catch (e: CancellationException) {
                // Une passe interrompue n'est pas perdue : la prochaine reprend.
                isRunRequested.set(true)
                throw e
            }
            nextWake()
        }
    }

    // region Passe

    @Suppress("CyclomaticComplexMethod", "ReturnCount") // port d'iOS : un cas par état, gardes de sortie anticipée
    private suspend fun pass(pull: Boolean) {
        var pullDue = pull
        reconciledThisPass = false
        reconcileQueueIfNeeded()
        // Une descente demandée reste due si la passe s'arrête avant elle.
        if (!dependencies.isOnline()) return deferPull(pullDue)
        if (isWaitingForSession) {
            // Seule une passe forcée (premier plan, réseau) tente de retrouver une session.
            if (!pullDue) return
            if (!restoreSession()) return deferPull(true)
        }
        if (backoffUntil?.let { it > dependencies.now() } == true) return deferPull(pullDue)
        when (prepareAccount()) {
            AccountState.Stopped -> return deferPull(pullDue)
            AccountState.Recovered -> pullDue = true
            AccountState.Ready -> Unit
        }
        // Avant l'envoi : l'article et ses coches en file partent avec leur produit.
        resolveProducts()
        // Curseur des suppressions trop vieux : les articles supprimés ailleurs sont retirés avant qu'un envoi les
        // touche.
        if (!reconcileBeforeSend()) return deferPull(pullDue)
        val sent = sendQueue() ?: return deferPull(pullDue)
        transientFailures = 0
        backoffUntil = null
        val now = dependencies.now()
        val isPullDue = sent > 0 && (lastPull?.let { now - it >= SyncRetryPolicy.pullAfterSendInterval } ?: true)
        if (!pullDue && !isPullDue) return
        if (pullBackoffUntil?.let { it > now } == true) isPullRequested.set(true) else pullAll(now)
    }

    private fun deferPull(pull: Boolean) {
        if (pull) isPullRequested.set(true)
    }

    /**
     * Au lancement, avant tout envoi : une donnée `PENDING` sans entrée active reçoit la sienne. Purement local,
     * donc aussi hors ligne. Un échec local laisse l'indicateur levé : la passe suivante recommence.
     */
    private suspend fun reconcileQueueIfNeeded() {
        if (needsReconciliation && reconcileQueue()) needsReconciliation = false
    }

    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun reconcileQueue(): Boolean =
        try {
            val queued = reconciliation.run(dependencies.now())
            if (queued > 0) Log.i(TAG, "File réconciliée : $queued entrée(s) ajoutée(s)")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Réconciliation impossible : ${e.javaClass.simpleName}")
            false
        }

    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun restoreSession(): Boolean =
        try {
            // Suppression du compte commencée pendant la passe : aucun compte ne doit naître maintenant.
            if (isStopped) return false
            gateway.ensureSession(null)
            isWaitingForSession = false
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stop(e)
            false
        }

    private enum class AccountState { Ready, Recovered, Stopped }

    /**
     * Les données locales correspondent-elles au compte de la session ? Le curseur couvre un stockage de session
     * vidé, où la passerelle n'a plus de dernier compte à comparer.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught") // port d'iOS : gardes, pannes en délais
    private suspend fun prepareAccount(): AccountState {
        try {
            if (!needsAccountRecovery) {
                val id = gateway.currentAccountId()
                val known = cursors.accountId
                if (known != null && known != id) {
                    needsAccountRecovery = true
                } else {
                    cursors.accountId = id
                    cursors.accountKind = dependencies.accountKind()
                    return AccountState.Ready
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RemoteError.AccountChanged) {
            needsAccountRecovery = true
        } catch (e: Exception) {
            stop(e)
            return AccountState.Stopped
        }
        return recoverAccount()
    }

    /**
     * Ordre important pour la reprise après un arrêt : tant que `acknowledgeAccount` n'a pas écrit, chaque requête
     * lève [RemoteError.AccountChanged], rien ne part, et l'opération recommence depuis le début. Le seul chemin
     * qui acquitte le compte est celui-ci, après la réidentification : il n'y a pas de « annuler ».
     */
    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun recoverAccount(): AccountState =
        try {
            // D'abord le compte : sans session établie (stockage verrouillé compris), on ne touche à rien.
            val id = gateway.sessionAccountId()
            // Un ancien compte e-mail n'est jamais repris : seul un ancien compte anonyme l'est (#87).
            val result =
                rekey.run(
                    dependencies.now(),
                    previousAccountId = cursors.accountId?.toString(),
                    previousWasEmail = cursors.accountKind == AccountKind.Email,
                )
            val remap = result.remap
            remapHistory.update { old -> old.mapValues { remap[it.value] } + remap.identifiers }
            cursors.lists = null
            cursors.items = null
            // Nouveau compte, nouveaux plafonds du jour : les articles sans produit repartent.
            cursors.resolutionAttempts = emptyMap()
            // Sans curseur : les suppressions sont réconciliées en entier pour le nouveau compte (vecteur `007`), sans
            // attendre l'échéance fixée pour l'ancien faute d'heure du serveur.
            cursors.tombstones = null
            fullReconcileNotBefore = null
            cursors.accountId = id
            cursors.accountKind = dependencies.accountKind()
            lastRekey = id to result.resentLists
            gateway.acknowledgeAccount(id)
            needsAccountRecovery = false
            isWaitingForSession = false
            lastPull = null
            pullBackoffUntil = null
            Log.i(TAG, "Données locales réidentifiées pour un nouveau compte")
            AccountState.Recovered
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            needsAccountRecovery = true
            stop(e, recovering = true)
            AccountState.Stopped
        }

    /** Classe une erreur de session ou de transport. */
    private fun stop(
        error: Throwable,
        recovering: Boolean = false,
    ): Next {
        when (error) {
            is RemoteError.AccountChanged -> {
                needsAccountRecovery = true
                isWaitingForSession = false
                // Pendant la reprise, une nouvelle erreur attend le délai : pas de boucle serrée.
                if (recovering) registerTransientFailure() else isRunRequested.set(true)
            }

            is RemoteError.Unauthorized -> {
                isWaitingForSession = true
            }

            else -> {
                registerTransientFailure()
            }
        }
        return Next.Stop
    }

    /** `null` si le serveur confirme la session. Une session perdue ne doit jamais produire de `FAILED`. */
    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun confirmSession(): Next? =
        try {
            gateway.verifySession()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stop(e)
        }

    private fun registerTransientFailure() {
        transientFailures += 1
        backoffUntil = dependencies.now() + SyncRetryPolicy.delay(transientFailures, dependencies.jitter())
    }

    // endregion

    // region Envoi

    private enum class Next { Proceed, Stop }

    /** Nombre de lots envoyés, `null` si la passe s'est arrêtée sur une erreur passagère. */
    @Suppress("ReturnCount", "TooGenericExceptionCaught") // port d'iOS : gardes, pannes en délais
    private suspend fun sendQueue(): Int? {
        var sent = 0
        val singleChecks = mutableSetOf<String>()
        try {
            while (currentCoroutineContext().isActive) {
                val work = store.nextWork(dependencies.now(), singleChecks) ?: return sent
                try {
                    // Décodé ici : une charge illisible finit en `Rejected("payload")`, sans bloquer la file.
                    val itemsOf = itemListOf(work)
                    // Avant et après l'envoi : l'écho du signal `items` peut arriver avant la réponse.
                    itemsOf?.let(dependencies.onItemsSent)
                    send(work)
                    itemsOf?.let(dependencies.onItemsSent)
                    store.complete(work)
                    isWaitingForSession = false
                    releaseParkedIfRecovered()
                    sent += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Charge utile illisible : `readPayload` l'a déjà traduite en `Rejected("payload")`.
                    val remote = e as? RemoteError ?: RemoteError.Unexpected(e)
                    if (handle(remote, work, singleChecks) == Next.Stop) return null
                }
            }
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Écriture locale impossible : la file reste telle quelle, on réessaiera.
            Log.e(TAG, "Passe interrompue : ${e.javaClass.simpleName}")
            registerTransientFailure()
            return null
        }
    }

    private suspend fun send(work: OutboxWork) {
        val payload = work.payloads.first()
        when (work.kind) {
            OutboxKind.UpsertList -> {
                gateway.saveList(decode(ListUpsert.serializer(), payload))
            }

            OutboxKind.DeleteList -> {
                gateway.deleteList(readPayload { parse(work.entityId) })
            }

            OutboxKind.UpsertItem -> {
                sendItem(work, decode(ListItemUpsert.serializer(), payload))
            }

            OutboxKind.DeleteItem -> {
                val deletion = decode(ItemDeletionPayload.serializer(), payload)
                val itemId = readPayload { parse(work.entityId) }
                val listId = readPayload { parse(deletion.listId) }.toString()
                // Jamais arrivé au serveur : aucune ligne à supprimer, rien d'ambigu.
                if (!gateway.deleteItem(itemId) && deletion.isOnServer) resolveZeroRow(itemId, listId)
            }

            OutboxKind.CreateVisit -> {
                gateway.createVisit(decode(VisitInsert.serializer(), payload))
            }

            OutboxKind.InsertChecks -> {
                val uploads =
                    readPayload { work.payloads.mapNotNull { decode(CheckPayload.serializer(), it).upload() } }
                if (uploads.size != work.payloads.size) throw RemoteError.Rejected("check-without-target")
                gateway.insertChecks(uploads)
            }

            OutboxKind.CloseVisit -> {
                val close = decode(VisitClosePayload.serializer(), payload)
                gateway.closeVisit(readPayload { parse(close.visitId) }, close.endedAt)
            }
        }
    }

    private fun parse(id: String) = Uuid.parse(id)

    /**
     * Charge de la file : un JSON illisible, mais aussi un UUID ou une date malformés (`IllegalArgumentException`,
     * dont `SerializationException` hérite), donnent `Rejected("payload")`. La rejouer ne changerait rien : l'entrée
     * passe en `FAILED` sans retenir les suivantes (#120).
     */
    private inline fun <T> readPayload(read: () -> T): T =
        try {
            read()
        } catch (e: IllegalArgumentException) {
            throw RemoteError.Rejected("payload", e)
        }

    private fun <T> decode(
        serializer: KSerializer<T>,
        payload: ByteArray,
    ): T = readPayload { OutboxCoding.decode(serializer, payload) }

    /** Liste d'un envoi d'article (ajout, modification, coche, suppression) ; `null` pour le reste. */
    private fun itemListOf(work: OutboxWork): String? =
        when (work.kind) {
            OutboxKind.UpsertItem -> decode(ListItemUpsert.serializer(), work.payloads.first()).listId.toString()
            OutboxKind.DeleteItem -> decode(ItemDeletionPayload.serializer(), work.payloads.first()).listId
            else -> null
        }

    /**
     * Article (#87 §6.4, vecteur `001`) : insertion complète s'il n'a jamais atteint le serveur, sinon mise à jour des
     * seuls champs modifiés, sans repli sur l'insertion. Une entrée d'avant la version 2 de la base garde l'ancien
     * envoi (tous les champs, puis insertion si aucune ligne).
     */
    private suspend fun sendItem(
        work: OutboxWork,
        row: ListItemUpsert,
    ) {
        val fields = work.changedFields
        if (fields == null) {
            // Entrée d'avant la version 2 : tout, puis insertion si aucune ligne (seul repli sur l'insertion).
            val all = ListItemFields(row, ListItemFields.LEGACY)
            if (!gateway.updateItem(row.id, all) &&
                !gateway.insertItem(row)
            ) {
                resolveZeroRow(row.id, row.listId.toString())
            }
            return
        }
        val isOnServer = store.item(work.entityId)?.isOnServer ?: false
        val changed = ItemFields.decode(fields)
        when (val request = SyncDecisions.itemSaveRequest(isOnServer, changed)) {
            ItemSaveRequest.Insert -> {
                // Rien d'inséré : l'article est déjà sur le serveur (réponse d'une insertion perdue). Ses champs
                // partent en mise à jour, sinon une coche faite depuis n'arriverait jamais ; 0 ligne suit le chemin
                // habituel. Un rayon jamais choisi ici (#186) n'est pas envoyé : un autre membre a pu en choisir un
                // depuis. Si le mot a changé, le serveur efface lui-même l'ancien choix. Limite connue : un choix
                // recopié à l'ajout (mot déjà rangé) part, lui, et l'emporte sur celui fait ailleurs entre-temps.
                val silent = if (row.chosenCategorySlug == null) CHOICE_FIELDS else emptySet()
                val columns = changed.ifEmpty { ListItemFields.ALL } - silent
                if (!gateway.insertItem(row) && columns.isNotEmpty()) patch(row, columns)
            }

            is ItemSaveRequest.Patch -> {
                patch(row, request.fields)
            }

            ItemSaveRequest.None -> {
                Unit
            }
        }
    }

    private suspend fun patch(
        row: ListItemUpsert,
        columns: List<String>,
    ) {
        // Champs inconnus (`changedFields` corrompu) : `Rejected("payload")` avant l'appel, pas un rejeu sans fin.
        val fields = readPayload { ListItemFields(row, columns) }
        if (!gateway.updateItem(row.id, fields)) resolveZeroRow(row.id, row.listId.toString())
    }

    /**
     * Mise à jour ou suppression sans ligne (vecteur `003`) : la pierre tombale dit si l'article a été supprimé
     * ailleurs (il quitte l'appareil, son entrée aussi, sans réessayer) ; sinon l'accès a changé ([refreshAccess]).
     */
    private suspend fun resolveZeroRow(
        itemId: Uuid,
        listId: String,
    ) {
        val tombstoned = gateway.fetchTombstones(listOf(itemId)).any { it.id == itemId }
        val owner = store.list(listId)?.ownerId
        val owned = owner == null || owner == cursors.accountId?.toString()
        when (SyncDecisions.zeroRowOutcome(tombstoned, owned)) {
            ZeroRowOutcome.DeletedElsewhere -> {
                Log.i(TAG, "Article supprimé ailleurs : modification abandonnée")
                // Seule cette entrée part (avec l'article), les autres de la liste restent.
                store.merge(tombstones = listOf(itemId.toString()))
            }

            ZeroRowOutcome.AccessLost -> {
                refreshAccessLocked(listId)
            }
        }
    }

    /** Sous [passLock]. Voir [refreshAccess]. */
    private suspend fun refreshAccessLocked(listId: String) {
        val list = store.list(listId)
        val sharing =
            try {
                gateway.listSharing(parse(listId))
            } catch (_: RemoteError.Forbidden) {
                null
            }
        if (sharing == null) {
            store.removeLists(listOf(listId))
            if (list != null && !isMine(list.ownerId)) notify(AccessChange.Removed(listId, list.name))
            Log.i(TAG, "Liste retirée : accès perdu")
            return
        }
        val change = store.applySharing(sharing)
        var lost = 0
        // Liste à soi : ses articles jamais envoyés restent, avec leurs entrées (ils partiront ensuite).
        val mine = sharing.role == ListRole.Owner
        store.replaceItems(listId, gateway.fetchItems(parse(listId)), classify, keepUnsent = mine) { lost = it }
        // Rôle inchangé mais déjà lecteur : des modifications faites avant l'abaissement viennent d'être jetées.
        roleChanged(
            change ?: RoleChange(listId, sharing.role, sharing.role),
            sharing.owner.displayName,
            alreadyDropped = lost,
            reloaded = true,
        )
        Log.i(TAG, "Liste rechargée après un refus d'écriture")
    }

    /**
     * Seul endroit où un changement de mon rôle est traité, qu'il vienne de la descente, de la feuille « Partager » ou
     * de [refreshAccess] (sous [passLock]). Passage en lecture seule : les entrées en attente de la liste sont jetées
     * et ses articles rechargés (sauf s'ils l'ont déjà été, [reloaded], avec [alreadyDropped] entrées jetées), puis
     * **un** message avec leur nombre. Retour à la modification : un message aussi.
     */
    private suspend fun roleChanged(
        change: RoleChange,
        ownerName: String?,
        alreadyDropped: Int = 0,
        reloaded: Boolean = false,
        serverItems: List<ListItemRow>? = null,
    ) {
        var dropped = alreadyDropped
        try {
            if (change.to == ListRole.Viewer && change.from != ListRole.Viewer && !reloaded) {
                val rows = serverItems ?: gateway.fetchItems(parse(change.listId))
                store.replaceItems(change.listId, rows, classify) {
                    dropped += it
                }
            }
        } finally {
            // Le rôle est déjà écrit : le message part même si le rechargement échoue (#120), sans quoi la descente
            // suivante, qui voit le même rôle, ne l'afficherait jamais. Les entrées restantes de la liste seront jetées
            // à leur envoi (`refreshAccess`), qui met le nombre à jour.
            announce(change, ownerName, dropped)
        }
    }

    /** Message d'un changement de mon rôle, sans rien recharger : [dropped] modifications jetées. */
    private fun announce(
        change: RoleChange,
        ownerName: String?,
        dropped: Int = 0,
    ) {
        when {
            change.to == ListRole.Viewer -> {
                if (change.from != ListRole.Viewer || dropped > 0) {
                    notify(AccessChange.Downgraded(change.listId, ownerName, dropped))
                }
            }

            change.from == ListRole.Viewer -> {
                notify(AccessChange.Upgraded(change.listId, ownerName))
            }
        }
    }

    /** `ownerId` nul : liste jamais descendue, donc à soi. */
    private fun isMine(ownerId: String?): Boolean = ownerId == null || ownerId == cursors.accountId?.toString()

    private fun notify(change: AccessChange) {
        dependencies.onAccessChange(change)
    }

    private suspend fun releaseParkedIfRecovered() {
        if (!isServerOutageSuspected) return
        isServerOutageSuspected = false
        store.releaseParked(dependencies.now())
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun handle(
        error: RemoteError,
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Next =
        when (error) {
            is RemoteError.AccountChanged, is RemoteError.Unauthorized, is RemoteError.Network,
            is RemoteError.SecureStorageLocked,
            -> {
                stop(error)
            }

            is RemoteError.Unexpected -> {
                handleServerFailure(error, work, singleChecks)
            }

            is RemoteError.Server -> {
                if (error.isCappedClientFailure) {
                    retryCapped(error, work, singleChecks)
                } else {
                    handleServerFailure(error, work, singleChecks)
                }
            }

            is RemoteError.DependencyMissing -> {
                retryCapped(error, work, singleChecks)
            }

            is RemoteError.UnknownCategory -> {
                handleUnknownCategory(error, work, singleChecks)
            }

            is RemoteError.Forbidden -> {
                handleForbidden(work)
            }

            is RemoteError.Constraint, is RemoteError.Rejected, is AuthRequestError, is SharingRequestError -> {
                handleRefusal(error, work, singleChecks)
            }
        }

    private suspend fun handleUnknownCategory(
        error: RemoteError,
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Next {
        if (split(work, singleChecks)) return Next.Proceed
        val delay = SyncRetryPolicy.unknownCategoryDelay * dependencies.jitter()
        store.postpone(work, work.attempts + 1, dependencies.now() + delay, error.toString())
        return Next.Proceed
    }

    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun handleRefusal(
        error: RemoteError,
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Next {
        if (error is RemoteError.Constraint && error.code == CLOCK_CONSTRAINT && work.kind.carriesDeviceTime) {
            when (correctClock(work)) {
                ClockOutcome.Corrected -> {
                    return Next.Proceed
                }

                ClockOutcome.Stopped -> {
                    return Next.Stop
                }

                ClockOutcome.NoServerTime -> {
                    // Rien ne prouve que la ligne soit fautive : de côté, sans essai consommé, jamais `FAILED`.
                    val delay = SyncRetryPolicy.parkedRetryDelay * dependencies.jitter()
                    store.postpone(work, work.attempts, dependencies.now() + delay, "$error, heure du serveur inconnue")
                    return Next.Proceed
                }

                ClockOutcome.NotAhead -> {
                    Unit
                }
            }
        }
        if (split(work, singleChecks)) return Next.Proceed
        failDefinitively(work, error.toString())
        return Next.Proceed
    }

    /**
     * La panne retient la file jusqu'à la fin du délai : une panne générale ne doit rien mettre de côté trop tôt.
     * Le départ de la panne n'est effacé que par un succès : une ligne déjà mise de côté y retourne dès son échec.
     */
    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun handleServerFailure(
        error: RemoteError,
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Next {
        val now = dependencies.now()
        val since = store.markServerFailure(work, now, error.toString())
        if (now - since < SyncRetryPolicy.serverFailureGrace) {
            isServerOutageSuspected = true
            return stop(error)
        }
        if (split(work, singleChecks)) return Next.Proceed
        val delay = SyncRetryPolicy.parkedRetryDelay * dependencies.jitter()
        store.postpone(work, work.attempts, now + delay, error.toString())
        Log.i(TAG, "Entrée mise de côté (${work.kind.raw})")
        return Next.Proceed
    }

    private enum class ClockOutcome { Corrected, NotAhead, NoServerTime, Stopped }

    /**
     * `23514` : seul un horodatage trop loin dans le futur se corrige. Tout le lot d'un coup, sans essai consommé :
     * la date renvoyée n'est jamais après l'heure du serveur, le prochain refus éventuel a donc une autre cause.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught") // port d'iOS : gardes, pannes en délais
    private suspend fun correctClock(work: OutboxWork): ClockOutcome {
        val serverNow =
            try {
                gateway.serverDate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                stop(e)
                return ClockOutcome.Stopped
            } ?: return ClockOutcome.NoServerTime
        val clock = ServerClock(serverNow = serverNow, deviceNow = dependencies.now())
        return if (store.correctClock(work, clock)) ClockOutcome.Corrected else ClockOutcome.NotAhead
    }

    private suspend fun retryCapped(
        error: RemoteError,
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Next {
        if (split(work, singleChecks)) return Next.Proceed
        return capAttempts(error, work, SyncRetryPolicy.MAX_DEPENDENCY_ATTEMPTS)
    }

    /** Compte un refus sur tout le lot : abandon au plafond, délai croissant sinon. */
    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun capAttempts(
        error: RemoteError,
        work: OutboxWork,
        limit: Int,
    ): Next {
        val attempts = work.attempts + 1
        if (attempts >= limit) {
            confirmSession()?.let { return it }
            failDefinitively(work, "$error, plafond atteint")
            return Next.Proceed
        }
        val delay = SyncRetryPolicy.delay(attempts, dependencies.jitter())
        store.postpone(work, attempts, dependencies.now() + delay, error.toString())
        return Next.Proceed
    }

    /** Un lot refusé pour une raison propre à une ligne repart ligne à ligne, sans consommer d'essai. */
    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private fun split(
        work: OutboxWork,
        singleChecks: MutableSet<String>,
    ): Boolean {
        if (work.kind != OutboxKind.InsertChecks || work.entryIds.size <= 1) return false
        val first =
            runCatching { OutboxCoding.decode(CheckPayload.serializer(), work.payloads[0]) }.getOrNull() ?: return false
        singleChecks += first.visitId
        return true
    }

    private suspend fun failDefinitively(
        work: OutboxWork,
        reason: String,
    ) {
        if (work.kind == OutboxKind.CreateVisit) store.failVisit(work.entityId, reason) else store.fail(work, reason)
    }

    /** `42501` ne signifie pas la même chose selon l'entrée. */
    private suspend fun handleForbidden(work: OutboxWork): Next =
        when (work.kind) {
            OutboxKind.CreateVisit -> handleForbiddenVisit(work)
            OutboxKind.InsertChecks -> handleForbiddenChecks(work)
            OutboxKind.UpsertItem -> handleForbiddenItem(work)
            else -> failForbidden(work)
        }

    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun handleForbiddenVisit(work: OutboxWork): Next {
        if (waitForList(work)) return Next.Proceed
        // Liste supprimée entre-temps : la visite reste utile au graphe, on la renvoie sans liste.
        val row = OutboxCoding.decode(VisitInsert.serializer(), work.payloads[0])
        if (row.listId != null) {
            store.removeListFromCreation(work)
            return Next.Proceed
        }
        confirmSession()?.let { return it }
        store.failVisit(work.entityId, "42501 sur une visite sans liste")
        return Next.Proceed
    }

    /**
     * Insertion d'un article refusée en `42501` (vecteur `004`) : liste pas encore arrivée au serveur, attendre ;
     * liste d'un autre propriétaire, revoir l'accès ; liste à soi déjà synchronisée, abandon (la réconciliation de la
     * file la rendra si la liste repart).
     */
    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun handleForbiddenItem(work: OutboxWork): Next {
        val row = runCatching { OutboxCoding.decode(ListItemUpsert.serializer(), work.payloads[0]) }.getOrNull()
        val list = row?.let { store.list(it.listId.toString()) } ?: return failForbidden(work)
        val me = cursors.accountId?.toString()
        val owned = list.ownerId == null || list.ownerId == me
        return when (SyncDecisions.insertRefusedOutcome(list.syncedOnce, owned)) {
            InsertRefusedOutcome.WaitForList -> {
                if (waitForList(work)) Next.Proceed else failForbidden(work)
            }

            InsertRefusedOutcome.Reconcile -> {
                // Comme avant : abandon ; la descente qui suit dira si la liste existe encore.
                isPullRequested.set(true)
                failForbidden(work)
            }

            InsertRefusedOutcome.RefreshAccess -> {
                try {
                    refreshAccessLocked(list.id)
                    Next.Proceed
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    stop(e)
                }
            }
        }
    }

    private suspend fun failForbidden(work: OutboxWork): Next {
        confirmSession()?.let { return it }
        store.fail(work, OutboxReconciliation.FORBIDDEN_REASON)
        return Next.Proceed
    }

    /**
     * `42501` sur un article dont la liste n'est pas encore arrivée au serveur : la RLS ne voit pas la liste, ce
     * n'est pas un refus de l'article (ni de la visite). Il attend la liste, sans essai consommé ; la liste est
     * remise en file si elle n'y est plus. Faux si la liste est reçue (ou abandonnée) : le refus est alors bien
     * celui de l'article.
     */
    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun waitForList(work: OutboxWork): Boolean {
        val listId = store.unsentListId(work) ?: return false
        if (!reconcileQueue()) return false
        val delay = SyncRetryPolicy.listWaitDelay * dependencies.jitter()
        store.postpone(
            work,
            work.attempts,
            dependencies.now() + delay,
            "${OutboxReconciliation.FORBIDDEN_REASON}, liste $listId pas encore reçue",
        )
        return true
    }

    /**
     * Visite close et à nous : coche « reçue » (contrat hors ligne). Visite invisible : elle vient d'un autre
     * compte et les coches ne sont arrivées nulle part : elles restent en local en `FAILED`, jamais marquées
     * reçues. Ne pas mettre toute la file en pause : une seule visite la bloquerait pour toujours.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught") // port d'iOS : gardes, pannes en délais
    private suspend fun handleForbiddenChecks(work: OutboxWork): Next {
        val first = OutboxCoding.decode(CheckPayload.serializer(), work.payloads[0])
        val access =
            try {
                gateway.visitAccess(parse(first.visitId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return stop(e)
            }
        when (access) {
            VisitAccess.Closed -> {
                Log.i(TAG, "Coche tardive considérée comme reçue : visite déjà close")
                store.complete(work)
            }

            VisitAccess.NotVisible -> {
                confirmSession()?.let { return it }
                store.failVisit(first.visitId, "visite invisible pour ce compte")
            }

            // Inexplicable d'après la RLS : ni perdue tout de suite, ni rejouée sans fin. Le refus porte sur la
            // visite, pas sur une ligne : découper le lot n'y changerait rien.
            VisitAccess.Open -> {
                return capAttempts(RemoteError.Forbidden(), work, SyncRetryPolicy.MAX_DEPENDENCY_ATTEMPTS)
            }
        }
        return Next.Proceed
    }

    // endregion

    // region Produits

    /**
     * Donne un produit partagé aux articles saisis librement (apprentissage sans catalogue). Un échec ne retient
     * jamais la file : la résolution attend seule, et l'envoi décide du délai global s'il échoue aussi.
     */
    @Suppress("LoopWithTooManyJumpStatements", "TooGenericExceptionCaught") // une garde par cas, pannes en délais
    private suspend fun resolveProducts() {
        val now = dependencies.now()
        if (resolutionBackoffUntil?.let { it > now } == true) return
        // Essais déjà faits (#47), gardés sur l'appareil : un article sans produit en retour (plafond du jour,
        // catégorie ou libellé refusés) attend un jour, même après un redémarrage. Libellé ou catégorie modifiés : il
        // repart.
        val stored = cursors.resolutionAttempts
        val attempts = stored.filterValues { now - it.at < SyncRetryPolicy.resolutionAttemptInterval }.toMutableMap()
        if (attempts.size != stored.size) cursors.resolutionAttempts = attempts.toMap()
        try {
            while (currentCoroutineContext().isActive) {
                val candidates =
                    store.productCandidates(
                        attempts.mapValues { it.value.fingerprint },
                        SyncRetryPolicy.MAX_RESOLUTION_BATCH,
                    )
                if (candidates.isEmpty()) break
                val rows = gateway.resolveProducts(candidates.map { it.request })
                if (rows.size != candidates.size) throw RemoteError.Unexpected()
                candidates.forEach { attempts[it.itemId] = ResolutionAttempt(it.fingerprint, now) }
                cursors.resolutionAttempts = attempts.toMap()
                val matches = candidates.zip(rows).mapNotNull { (candidate, row) -> ProductMatch.of(candidate, row) }
                if (matches.isEmpty()) continue
                if (ProductResolution.apply(db, matches, now)) Log.d(TAG, "Produits résolus : ${matches.size}")
            }
            resolutionBackoffUntil = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "Résolution des produits reportée : ${e.javaClass.simpleName}")
            val delay = SyncRetryPolicy.resolutionDelay(e)
            resolutionBackoffUntil = now + delay * dependencies.jitter()
        }
    }

    // endregion

    // region Descente

    @Suppress("TooGenericExceptionCaught") // port d'iOS : toute panne devient un délai (annulation relancée)
    private suspend fun pullAll(now: Instant) {
        try {
            val me = cursors.accountId?.toString()
            val before = store.lists().associateBy { it.id }
            // Listes disparues (supprimées ailleurs, accès retiré) et listes nouvellement accessibles (vecteur `005`).
            val plan = store.reconcile(gateway.accessibleListIds().map { it.toString() })
            // Une liste d'un autre qui disparaît : « n'est plus partagée avec vous ».
            plan.remove.mapNotNull(before::get).filterNot { isMine(it.ownerId) }.forEach {
                notify(AccessChange.Removed(it.id, it.name))
            }
            // Une liste nouvellement accessible a pu changer avant le curseur : toutes les listes sont relues.
            val lists = gateway.fetchLists(if (plan.fetchFully.isEmpty()) cursors.lists else null)
            val items = gateway.fetchItems(cursors.items)
            val listsMerge = store.mergeLists(lists, me)
            val itemsMerge = store.mergeItems(items, classify)
            // Ses articles aussi, sans curseur : ils ne viendraient jamais sinon.
            for (id in plan.fetchFully) store.mergeItems(gateway.fetchItems(parse(id)), classify)
            cursors.lists = later(cursors.lists, listsMerge.cursor)
            cursors.items = later(cursors.items, itemsMerge.cursor)
            pullParticipants(me)
            pullTombstones(now)
            if (cursors.catalog?.let { now - it >= SyncRetryPolicy.catalogInterval } != false) {
                val categories = gateway.fetchCategories()
                store.applyCategories(categories)
                pullCatalog(now, catalogReadable = categories.isNotEmpty())
                cursors.catalog = now
            }
            lastPull = now
            pullBackoffUntil = null
            releaseParkedIfRecovered()
            isWaitingForSession = false
            completedPulls.update { it + 1 }
        } catch (e: CancellationException) {
            isPullRequested.set(true)
            throw e
        } catch (e: Exception) {
            isPullRequested.set(true)
            Log.i(TAG, "Descente reportée : ${e.javaClass.simpleName}")
            when (e) {
                is RemoteError.AccountChanged, is RemoteError.Unauthorized -> stop(e)

                // N'arrête pas l'envoi : seul un nouvel essai de descente attend.
                else -> pullBackoffUntil = now + SyncRetryPolicy.pullRetryInterval
            }
        }
    }

    /**
     * Personnes des listes partagées et mon rôle (#87, lot 87.6) : compte e-mail seulement (un anonyme ne partage ni
     * ne rejoint). Un rôle changé sur une liste déjà partagée est signalé.
     */
    @Suppress("TooGenericExceptionCaught") // toute panne, annulation comprise, est relancée après la boucle
    private suspend fun pullParticipants(me: String?) {
        if (dependencies.accountKind() != AccountKind.Email) {
            store.replaceParticipants(emptyList(), emptyList(), me)
            return
        }
        val members = gateway.fetchListMembers()
        val people =
            (members.map { it.userId.toString() } + store.lists().mapNotNull { it.ownerId })
                .distinct()
        val profiles = gateway.fetchProfiles(people.map(::parse))
        val names = profiles.associate { it.userId.toString() to it.displayName }
        val owners = store.lists().associate { it.id to it.ownerId }
        // Tous les rôles sont déjà écrits : une panne sur une liste, ou une annulation (WorkManager arrête la passe
        // à la coupure du réseau), n'empêche pas d'annoncer les autres, sans plus rien recharger. La première est
        // relancée ensuite : la descente sera reprise.
        var failure: Exception? = null
        for (change in store.replaceParticipants(members, profiles, me)) {
            val ownerName = owners[change.listId]?.let(names::get)
            if (failure != null) {
                announce(change, ownerName)
                continue
            }
            try {
                roleChanged(change, ownerName)
            } catch (e: Exception) {
                // L'annulation aussi : la suite de la boucle ne suspend plus, elle est relancée juste après.
                failure = e
            }
        }
        failure?.let { throw it }
    }

    /**
     * Suppressions faites ailleurs (vecteurs `006` et `007`) : pierres tombales depuis le curseur, ou, sans curseur
     * récent, liste des articles de chaque liste synchronisée. Le curseur prend alors l'heure du serveur.
     */
    private suspend fun pullTombstones(now: Instant) {
        when (SyncDecisions.tombstonePullMode(cursors.tombstones, now)) {
            TombstonePullMode.Incremental -> {
                val rows = gateway.fetchTombstones(after = cursors.tombstones)
                store.merge(tombstones = rows.map { it.id.toString() })
                cursors.tombstones = later(cursors.tombstones, rows.maxOfOrNull { it.deletedAt })
            }

            TombstonePullMode.FullReconcile -> {
                // Une seule par passe, et pas avant l'échéance fixée faute d'heure du serveur.
                if (mayReconcileAllItems()) reconcileAllItems()
            }
        }
    }

    /**
     * Réconciliation complète des articles (vecteur `007`). L'heure du serveur est lue avant la liste des articles :
     * une suppression faite entre-temps sera relue (recouvrement). Sans elle, le curseur reste nul et la passe suivante
     * réconcilie encore en entier.
     */
    private fun mayReconcileAllItems(): Boolean =
        !reconciledThisPass && fullReconcileNotBefore?.let { it > dependencies.now() } != true

    private suspend fun reconcileAllItems() {
        reconciledThisPass = true
        val serverNow = gateway.serverDate()
        // Sans heure du serveur, le curseur reste nul : la suivante, avant l'envoi, attend une heure.
        fullReconcileNotBefore = if (serverNow == null) dependencies.now() + FULL_RECONCILE_SPACING else null
        for (listId in store.syncedListIds()) {
            store.reconcileItems(listId, gateway.fetchItemIds(parse(listId)).map { it.toString() })
        }
        cursors.tombstones = serverNow
    }

    /** Avant l'envoi, si le curseur des suppressions est trop vieux (README des vecteurs). Faux : la passe s'arrête. */
    @Suppress("TooGenericExceptionCaught", "ReturnCount") // pannes en délais ; une garde par cas
    private suspend fun reconcileBeforeSend(): Boolean {
        if (SyncDecisions.tombstonePullMode(cursors.tombstones, dependencies.now()) !=
            TombstonePullMode.FullReconcile
        ) {
            return true
        }
        // Rien de synchronisé (premier passage, reprise de compte) : la descente posera le curseur. Dernière
        // réconciliation sans heure du serveur : pas avant chaque passe.
        if (store.syncedListIds().isEmpty() || !mayReconcileAllItems()) return true
        return try {
            reconcileAllItems()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "Réconciliation des suppressions reportée : ${e.javaClass.simpleName}")
            stop(e)
            false
        }
    }

    private fun later(
        first: Instant?,
        second: Instant?,
    ): Instant? = listOfNotNull(first, second).maxOrNull()

    /**
     * Produits publiés (#47) : depuis le curseur, puis retrait des produits dépubliés depuis le leur (#138), ou le
     * catalogue entier une fois par semaine et tant qu'il n'y a pas de curseur. Le catalogue entier exclut déjà les
     * produits dépubliés (ils ne sont plus lisibles) : il ne lit pas les dépublications et laisse leur curseur.
     */
    private suspend fun pullCatalog(
        now: Instant,
        catalogReadable: Boolean,
    ) {
        val since = cursors.catalogPublished
        val full = cursors.catalogFull
        val recentFull = full != null && now >= full && now - full < SyncRetryPolicy.catalogFullInterval
        // Cache vide (purge locale interrompue, #129) : rien à compléter, le catalogue est relu en entier.
        val incremental = catalogReadable && recentFull && store.hasProducts()
        if (since != null && incremental) {
            val rows = gateway.fetchProducts(publishedSince = since)
            store.mergeProducts(rows)
            cursors.catalogPublished = later(since, rows.mapNotNull { it.publishedAt }.maxOrNull())
            // Après la fusion : un produit publié puis dépublié dans la fenêtre quitte le cache.
            val unpublishedSince = cursors.catalogUnpublished
            val unpublished = gateway.fetchUnpublishedProducts(since = unpublishedSince)
            store.removeProducts(unpublished.map { it.id })
            cursors.catalogUnpublished = later(unpublishedSince, unpublished.maxOfOrNull { it.unpublishedAt })
        } else {
            // Catégories reçues : le catalogue est lisible, et une liste de produits vide veut dire « aucun produit
            // publié » (#69). Elle vide alors le cache, noms d'autres comptes téléchargés avant compris.
            val rows = gateway.fetchProducts()
            store.replaceProducts(rows, catalogReadable)
            cursors.catalogPublished = rows.mapNotNull { it.publishedAt }.maxOrNull()
            cursors.catalogFull = now
        }
    }

    // endregion

    // region Réveil

    /** Quand rappeler le moteur : prochaine entrée différée, délai d'erreur, descente à refaire. */
    @Suppress("ReturnCount") // port d'iOS : gardes de sortie anticipée
    private suspend fun nextWake(): Instant? {
        if (isStopped || !dependencies.isOnline() || isWaitingForSession) return null
        val date = dependencies.now()
        // Demande notée après la dernière lecture de la boucle : un rappel immédiat la couvre.
        if (isRunRequested.get()) return date
        // Une entrée déjà échue et libre compte : la passe a pu s'arrêter avant elle.
        val next = if (store.nextWork(date) != null) date else store.nextDueDate(date)
        val pullDate = if (isPullRequested.get()) (pullBackoffUntil ?: date) else null
        var target = listOfNotNull(next, pullDate).minOrNull()
        backoffUntil?.let { target = maxOf(target ?: it, it) }
        return target
    }

    // endregion

    private companion object {
        /** Rayon choisi à la main (#186) : son slug et son heure vont ensemble. */
        val CHOICE_FIELDS = setOf(ListItemFields.CHOSEN_CATEGORY_AT, ListItemFields.CHOSEN_CATEGORY_SLUG)

        const val TAG = "SyncEngine"
        const val CLOCK_CONSTRAINT = "23514"

        /** Réconciliations complètes avant l'envoi, sans heure du serveur : au plus une par heure. */
        val FULL_RECONCILE_SPACING = 1.hours
    }
}
