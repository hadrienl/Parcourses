package fr.parcourses.app

import android.content.Context
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.data.EntryAnalyzer
import fr.parcourses.core.data.account.AccountDeletion
import fr.parcourses.core.data.account.AccountDeletionFlag
import fr.parcourses.core.data.account.AccountDeletionHost
import fr.parcourses.core.data.account.AccountDeletionTiming
import fr.parcourses.core.data.account.AccountKindFlag
import fr.parcourses.core.data.account.AccountLink
import fr.parcourses.core.data.account.AccountLinkHost
import fr.parcourses.core.data.account.AccountSession
import fr.parcourses.core.data.account.AccountSignOut
import fr.parcourses.core.data.account.AccountSignOutFlag
import fr.parcourses.core.data.account.AccountSwitchFlag
import fr.parcourses.core.data.account.AccountSwitchReplay
import fr.parcourses.core.data.account.ContinueWithoutAccount
import fr.parcourses.core.data.account.DeletionGuardedGateway
import fr.parcourses.core.data.account.LocalDataPurge
import fr.parcourses.core.data.account.ObservedAccountSwitchFlag
import fr.parcourses.core.data.account.PurgeFailureCounter
import fr.parcourses.core.data.account.PurgeStep
import fr.parcourses.core.data.account.SharedPreferencesAccountDeletionFlag
import fr.parcourses.core.data.account.SharedPreferencesAccountKindFlag
import fr.parcourses.core.data.account.SharedPreferencesAccountSignOutFlag
import fr.parcourses.core.data.account.SharedPreferencesAccountSwitchFlag
import fr.parcourses.core.data.account.purgeStep
import fr.parcourses.core.data.attestation.AttestationStore
import fr.parcourses.core.data.attestation.DeviceAttestation
import fr.parcourses.core.data.attestation.SharedPreferencesAttestationStore
import fr.parcourses.core.data.moderation.ModerationRepository
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.data.moderation.ReportedProducts
import fr.parcourses.core.data.moderation.SharedPreferencesReportedProducts
import fr.parcourses.core.data.repository.CategoryRepository
import fr.parcourses.core.data.repository.GraphRepository
import fr.parcourses.core.data.repository.ListRepository
import fr.parcourses.core.data.repository.ProductRepository
import fr.parcourses.core.data.repository.RoomCategoryRepository
import fr.parcourses.core.data.repository.RoomGraphRepository
import fr.parcourses.core.data.repository.RoomListRepository
import fr.parcourses.core.data.repository.RoomProductRepository
import fr.parcourses.core.data.repository.RoomStoreRepository
import fr.parcourses.core.data.repository.RoomVisitRepository
import fr.parcourses.core.data.repository.StoreRepository
import fr.parcourses.core.data.repository.VisitRepository
import fr.parcourses.core.data.sharing.RealtimeSignals
import fr.parcourses.core.data.sharing.RecentSends
import fr.parcourses.core.data.sharing.SharingNotices
import fr.parcourses.core.data.sharing.SharingRepository
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.data.sync.IdentifierRemap
import fr.parcourses.core.data.sync.NetworkMonitor
import fr.parcourses.core.data.sync.PulledItemClassification
import fr.parcourses.core.data.sync.SharedPreferencesSyncCursors
import fr.parcourses.core.data.sync.SyncCoordinator
import fr.parcourses.core.data.sync.SyncCursors
import fr.parcourses.core.data.sync.SyncDependencies
import fr.parcourses.core.data.sync.SyncEngine
import fr.parcourses.core.data.sync.WorkManagerSyncScheduler
import fr.parcourses.core.database.ParcoursesDatabase
import fr.parcourses.core.database.ParcoursesDatabaseFactory
import fr.parcourses.core.database.open
import fr.parcourses.core.designsystem.MenuImageCache
import fr.parcourses.core.dictation.DictationCenter
import fr.parcourses.core.location.LocationProvider
import fr.parcourses.core.location.SystemLocationProvider
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.network.AuthBootstrap
import fr.parcourses.core.network.InvitationLinks
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.SessionMaintenance
import fr.parcourses.core.network.SupabaseConfig
import fr.parcourses.core.network.SupabaseGateway
import fr.parcourses.core.network.createSupabaseGateway
import fr.parcourses.feature.lists.QuantityTipMemory
import fr.parcourses.feature.lists.SharedPreferencesQuantityTipMemory
import fr.parcourses.feature.shopping.GraphSnapshotCache
import fr.parcourses.feature.shopping.ShoppingDependencies
import fr.parcourses.feature.shopping.ShoppingTimings
import fr.parcourses.feature.shopping.live.LiveUpdatePreferences
import fr.parcourses.feature.shopping.live.SharedPreferencesLiveUpdatePreferences
import fr.parcourses.feature.shopping.live.ShoppingLiveUpdates
import fr.parcourses.feature.shopping.live.SystemLiveUpdateNotifier
import fr.parcourses.feature.shopping.recipes.ListRecipesStore
import fr.parcourses.feature.shopping.recipes.RecipeTipMemory
import fr.parcourses.feature.shopping.recipes.SharedPreferencesRecipeTipMemory
import fr.parcourses.feature.storepicker.LocationPermissionMemory
import fr.parcourses.feature.storepicker.SharedPreferencesLocationPermissionMemory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/**
 * Un lien d'invitation touché, dont le jeton reste dans [AppContainer.pendingInvitation]. Comparé par identité : le
 * même lien touché deux fois compte deux fois.
 */
class InvitationLinkToOpen

/** Ce qu'un compte anonyme voulait faire avant d'être invité à se connecter (#87). */
sealed interface AfterSignIn {
    /** « Partager » sur une liste. */
    data class Share(
        val listId: String,
    ) : AfterSignIn

    /** Un lien d'invitation, dont le jeton reste dans [AppContainer.pendingInvitation]. */
    data object Invitation : AfterSignIn
}

/** Visite ouverte que l'app rouvre au lancement. */
data class ResumableVisit(
    val listId: String,
    val storeId: String,
    val visitId: String,
)

/**
 * Racine de l'injection, à la main (une seule instance par processus). Tout est créé à la demande : rien
 * n'ouvre la base ni le réseau avant le premier usage. Sans configuration Supabase, [engine] est `null` et l'app
 * reste entièrement locale (la file d'envoi se remplit, rien ne part).
 */
@Suppress("TooManyFunctions")
class AppContainer(
    private val context: Context,
    private val config: SupabaseConfig? =
        SupabaseConfig.create(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY),
    /** Serveur à la place de Supabase, pour les tests du parcours complet. */
    private val remote: RemoteGateway? = null,
    /** Délais de la suppression du compte ; les tests les allongent. */
    private val deletionTiming: AccountDeletionTiming = AccountDeletionTiming(),
    /** Ouverture de la base : celle de l'app, ou une base en mémoire pour les tests. */
    private val openDatabase: (Context) -> ParcoursesDatabase = { ParcoursesDatabaseFactory.create(it, IO) },
) {
    val database: ParcoursesDatabase by lazy { openDatabase(context) }

    /** Ouverture de la base, une fois par processus : les écrans et les travaux de fond l'attendent (#226). */
    val storage = LocalStorage { withContext(IO) { database.open() } }

    /** « Réessayer » de l'écran d'échec : le lancement, resté en attente dans [start], reprend si la base s'ouvre. */
    fun retryStorage() {
        maintenanceScope.launch { storage.retry() }
    }

    /** Drapeau durable de « Supprimer mes données » (#68) : tant qu'il existe, ni synchronisation ni compte créé. */
    val deletionFlag: AccountDeletionFlag by lazy { SharedPreferencesAccountDeletionFlag(context) }

    /** Drapeau durable de « Se déconnecter » (#87) : la purge est rejouée au lancement tant qu'il existe. */
    val signOutFlag: AccountSignOutFlag by lazy { SharedPreferencesAccountSignOutFlag(context) }

    /**
     * Drapeau durable `account.switch` (#87) : changement de compte e-mail en cours, rejoué au lancement. Effacé par
     * n'importe quel chemin, il remet à 0 le compteur des rejeux en échec (#129).
     */
    val switchFlag: AccountSwitchFlag by lazy {
        ObservedAccountSwitchFlag(SharedPreferencesAccountSwitchFlag(context)) { accountSession.switchFlagCleared() }
    }

    /** Drapeau durable `account.kind` (#87) : un compte e-mail sans session attend la reconnexion. */
    val accountKind: AccountKindFlag by lazy { SharedPreferencesAccountKindFlag(context) }

    /**
     * Liens d'invitation (#87) : hôte https de la configuration de build (`parcourses.invitationHost`,
     * `parcourses.hadrien.eu` par défaut, celui des App Links du lot 87.7). Vide : seul `parcourses://` est reconnu.
     */
    val invitationLinks: InvitationLinks = InvitationLinks(BuildConfig.INVITATION_HOST)

    private val supabase: SupabaseGateway? by lazy {
        config?.let {
            createSupabaseGateway(
                context,
                it,
                invitationLinks,
            )
        }
    }

    /**
     * Toute l'app passe par la garde : aucun `ensureSession` pendant une suppression du compte, et jamais de compte
     * anonyme recréé pour un compte e-mail (#87).
     */
    val gateway: RemoteGateway? by lazy {
        (remote ?: supabase)?.let { DeletionGuardedGateway(it, deletionFlag, accountKind, signOutFlag) }
    }

    /** État de l'attestation d'appareil (#137), par compte : effacé par la purge locale. */
    private val attestationStore: AttestationStore by lazy { SharedPreferencesAttestationStore(context) }

    /**
     * Attestation d'appareil (#137) : `null` sans Supabase. Hors de la garde de [gateway] (elle ne crée jamais de
     * compte), mais muette pendant une suppression, une déconnexion ou un changement de compte.
     */
    private val deviceAttestation: DeviceAttestation? by lazy {
        supabase?.let { remote ->
            DeviceAttestation(
                gateway = remote,
                tokens = PlayIntegrityTokenSource(context),
                store = attestationStore,
                isAccountBusy = { deletionFlag.isPending || signOutFlag.isPending || switchFlag.isPending },
            )
        }
    }

    /** Entretien de la session (écran À propos) : `null` sans configuration Supabase. */
    val sessionMaintenance: SessionMaintenance? get() = supabase

    val scheduler by lazy { WorkManagerSyncScheduler(context) }

    /** Réseau observable (bandeau hors ligne d'une liste partagée). */
    val isOnline: StateFlow<Boolean> get() = networkMonitor.onlineState

    private val networkMonitor by lazy { NetworkMonitor(context, onReturn = { coordinator?.requestSync(pull = true) }) }
    private val networkStarted = AtomicBoolean(false)

    private val cursors: SyncCursors by lazy { SharedPreferencesSyncCursors(context) }

    /**
     * Tout ce qui garde un état en mémoire lié au compte : le moteur (curseurs en cours, `remapHistory`, délais), son
     * coordinateur, la Live Update (`current`, `posted`) et le mode courses qui la porte. [reset] les recrée.
     */
    private inner class Session {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        val engine: SyncEngine? by lazy {
            gateway?.let { remote ->
                SyncEngine(
                    gateway = remote,
                    db = database,
                    cursors = cursors,
                    classify = pulledItemClassifier(),
                    dependencies =
                        SyncDependencies(
                            isOnline = { networkMonitor.isOnline },
                            // Suppression du compte (#68) ou déconnexion (#87) en cours : aucune passe.
                            isAccountDeletionPending = {
                                deletionFlag.isPending || signOutFlag.isPending || switchFlag.isPending
                            },
                            accountKind = { accountKind.kind.value },
                            // Liste retirée, accès abaissé ou remonté par un autre membre (#87, lot 87.6).
                            onAccessChange = sharingNotices::post,
                            onItemsSent = recentSends::record,
                        ),
                )
            }
        }

        val coordinator: SyncCoordinator? by lazy { engine?.let { SyncCoordinator(it, scheduler) } }

        val liveUpdates: ShoppingLiveUpdates by lazy {
            ShoppingLiveUpdates(
                notifier = notifier,
                visits = visits,
                lists = lists,
                analyzer = analyzer,
                preferences = livePreferences,
                scope = scope,
                remaps = remaps,
            )
        }

        val shopping: ShoppingDependencies by lazy {
            ShoppingDependencies(
                lists,
                visits,
                stores,
                categories,
                analyzer,
                GraphSnapshotCache(graphs, gateway),
                liveUpdates,
                // Liste partagée (#87, lot 87.6) : qui a coché quoi, et l'accès perdu qui arrête les courses.
                participants = { listId -> database.participants().get(listId) },
                accessNotices = sharingNotices.notices,
                rolesReady = ::awaitRolesRepaired,
                recipes = listRecipes,
                recipeTip = recipeTip,
            )
        }

        fun close() = scope.cancel()
    }

    @Volatile
    private var session = Session()

    /** Augmente à chaque [reset] : la navigation et les flux qui suivent le moteur courant s'y abonnent. */
    private val sessionGeneration = MutableStateFlow(0)
    val generation: StateFlow<Int> = sessionGeneration.asStateFlow()

    private val navigationReset = AtomicBoolean(false)

    val engine: SyncEngine? get() = session.engine

    val coordinator: SyncCoordinator? get() = session.coordinator

    /**
     * Reprises de compte du moteur courant, y compris après un [reset] : les écrans et la Live Update s'abonnent ici
     * une fois pour toutes.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val remaps: Flow<IdentifierRemap> = sessionGeneration.flatMapLatest { session.engine?.remaps ?: emptyFlow() }

    /** Descentes réussies du moteur courant, y compris après un [reset] : l'accueil relit alors les menus (#226). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val pulls: Flow<Int> = sessionGeneration.flatMapLatest { session.engine?.pulls ?: flowOf(0) }

    /** Session perdue du moteur courant, y compris après un [reset]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val waitsForSession: Flow<Boolean> =
        sessionGeneration.flatMapLatest { session.engine?.waitsForSession ?: flowOf(false) }

    /** Compte de l'appareil pour les écrans (#87) : type, adresse, prénom, session perdue. */
    val accountSession: AccountSession by lazy {
        // Le compteur lit le vrai drapeau `account.switch` à chaque échec (#129).
        AccountSession(
            gateway,
            accountKind,
            waitsForSession,
            PurgeFailureCounter { switchFlag.isPending },
            sessionMaintenance?.isAccountSuspended ?: MutableStateFlow(false),
        )
    }

    private val sessionChanges = MutableStateFlow(0)

    /** Identifiant du compte e-mail, pour les écrans qui changent avec lui (menus). Lu sur l'appareil. */
    val emailAccountId: Flow<String?> by lazy {
        emailAccountIds(accountKind.kind, sessionChanges) {
            try {
                gateway?.storedSessionAccount()?.accountId?.toString()
            } catch (e: RemoteError) {
                Log.i(TAG, "Compte de la session non lu : ${e.message}")
                null
            }
        }
    }

    /** Une liaison par écran de connexion ; `null` sans Supabase. */
    fun newAccountLink(): AccountLink? =
        gateway?.let { remote ->
            AccountLink(
                remote,
                accountKind,
                LinkHost(),
                isOnline = { networkMonitor.isOnline },
                switchFlag = switchFlag,
                accountLock = accountLock,
            )
        }

    /** Ce que la liaison demande à la synchronisation : reprise immédiate des données, puis descente. */
    private inner class LinkHost : AccountLinkHost {
        override suspend fun adoptAccount(expected: Uuid): Int? = engine?.adoptSessionAccount(expected)

        override fun sessionDidChange() {
            // Connexion réussie, même avec la même adresse : la demande d'agent mise de côté revient (#305).
            pairingHeldFor.value = null
            accountSession.forget()
            notifySessionChange()
        }

        override suspend fun suspendSync() {
            coordinator?.suspend()
        }

        // Comme `DeletionHost.resumeSync` : Live Update, travail périodique, moteur relancé avec une descente.
        override fun resumeSync() = DeletionHost().resumeSync()

        override suspend fun dataAccount(): Uuid? = withContext(IO) { cursors.accountId }

        override suspend fun pendingChanges(): Int = database.outbox().all().size

        override suspend fun adoptDataAccount(account: Uuid) =
            withContext(IO) { cursors.adopt(account, AccountKind.Email) }

        override suspend fun purgeLocalData() {
            val host = DeletionHost()
            host.endShopping()
            purge.run()
            // Pas de `reset()` : l'écran de connexion reste ouvert. Le moteur, arrêté, relit les curseurs effacés.
            host.clearLocalState()
        }
    }

    /** Une nouvelle entrée de file réveille la synchronisation. */
    val lists: ListRepository by lazy { RoomListRepository(database, onEnqueue = { coordinator?.requestSync() }) }
    val products: ProductRepository by lazy { RoomProductRepository(database) }
    val categories: CategoryRepository by lazy { RoomCategoryRepository(database) }
    val analyzer: EntryAnalyzer by lazy { EntryAnalyzer() }

    /** Dictée des articles (#166) : un moteur pour l'app, qui survit à une suppression de compte. */
    val dictation: DictationCenter by lazy { DictationCenter.live(context) }
    val stores: StoreRepository by lazy { RoomStoreRepository(database) }

    /** Position ponctuelle : Google Play Services, sinon le gestionnaire du système (API 30+). */
    val location: LocationProvider by lazy { SystemLocationProvider(context) }

    /** Refus définitif de la localisation, retenu d'une ouverture du choix du magasin à l'autre. */
    val locationPermission: LocationPermissionMemory by lazy { SharedPreferencesLocationPermissionMemory(context) }

    /** Astuce « Un doute sur un ingrédient ? » du mode courses (#181) : vue une fois par appareil. */
    val recipeTip: RecipeTipMemory by lazy { SharedPreferencesRecipeTipMemory(context) }

    /**
     * Recettes des articles d'une liste (#181) : cache par compte et par liste dans `filesDir/list-recipes`, vidé avec
     * le cache des menus. `null` sans Supabase.
     */
    val listRecipes: ListRecipesStore? by lazy {
        gateway?.let { remote ->
            listRecipesStore(
                filesDir = context.filesDir,
                cursors = cursors,
                menus = context.getSharedPreferences("menus", 0),
                fetch = { listId -> remote.menusRequest("list_recipes", buildJsonObject { put("list_id", listId) }) },
                onChange = { account, loaded -> menuImages?.listRecipesChanged(account, loaded) },
            )
        }
    }

    /** Photos privées des recettes (#182), vidées avec le cache des menus. `null` sans Supabase. */
    internal val menuImages: MenuImageAccess? by lazy {
        gateway?.let { remote ->
            MenuImageAccess(
                MenuImageCache(
                    root = File(context.filesDir, MENU_IMAGES_DIR),
                    scope = maintenanceScope,
                    // Compte en train de se fermer : une relecture des menus ne rouvre pas son cache après la purge.
                    isClosed = { signOutFlag.isPending || deletionFlag.isPending },
                    download = remote::menuImageOrNull,
                ),
                menus = context.getSharedPreferences("menus", 0),
                listRecipes = File(context.filesDir, LIST_RECIPES_DIR),
            )
        }
    }

    /** Menus relus sans écran, pour les rappels « à lancer la veille » (#230). `null` sans Supabase. */
    internal val startMenus: RecipeStartMenus? by lazy {
        gateway?.let { remote ->
            RecipeStartMenus(
                remote,
                cache = context.getSharedPreferences("menus", 0),
                isAccountOpen = {
                    accountKind.kind.value == AccountKind.Email &&
                        !deletionFlag.isPending && !signOutFlag.isPending && !switchFlag.isPending
                },
            )
        }
    }

    /**
     * Compte e-mail : rappels de veille tenus à jour quel que soit l'écran ouvert, puis en arrière-plan (#230).
     * [readNow] : relecture tout de suite. Inutile dans un processus réveillé par un travail de fond, qui fait la
     * sienne.
     */
    private fun refreshStartReminders(readNow: Boolean) {
        if (gateway == null || accountKind.kind.value != AccountKind.Email) return
        RecipeStartRefresh.start(context, readNow)
    }

    private val isProcessStarted: Boolean
        get() =
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)

    /** Réglage « Couleurs du mois » (#285). */
    internal val monthlyColors by lazy { MonthlyColors(context) }

    /** Astuce « Maintiens un article pour changer sa quantité » (#110) : vue une fois par appareil. */
    val quantityTip: QuantityTipMemory by lazy { SharedPreferencesQuantityTipMemory(context) }

    val visits: VisitRepository by lazy { RoomVisitRepository(database, onEnqueue = { coordinator?.requestSync() }) }
    val graphs: GraphRepository by lazy { RoomGraphRepository(database) }

    /** Tout ce que le mode courses lit et écrit (instantané du graphe compris). */
    val shopping: ShoppingDependencies get() = session.shopping

    val livePreferences: LiveUpdatePreferences by lazy { SharedPreferencesLiveUpdatePreferences(context) }

    private val notifier by lazy { SystemLiveUpdateNotifier(context) }

    /**
     * Live Update du mode courses : **une seule instance** à la fois, pour l'écran comme pour le receiver. Recréée
     * par [reset] après une suppression des données.
     */
    val liveUpdates: ShoppingLiveUpdates get() = session.liveUpdates

    private val deepLinks = Channel<String>(Channel.BUFFERED)

    /** Visites demandées par la Live Update (`parcourses://shopping/<id>`) : un seul collecteur, toujours composé. */
    val shoppingLinks: Flow<String> = deepLinks.receiveAsFlow()

    fun offerShoppingLink(visitId: String) {
        deepLinks.trySend(visitId)
    }

    /**
     * Visite à rouvrir pour un lien de la Live Update : seulement si c'est la visite ouverte et encore active (mêmes
     * règles qu'au lancement, voir [resumableVisit]). Sinon la notification, périmée, est retirée.
     */
    suspend fun linkedVisit(visitId: String): ResumableVisit? {
        // Suppression des données en cours : aucun mode courses ne se rouvre.
        if (accountDeletion.state.value != AccountDeletionState.Idle) return null
        val visit = resumableVisit()
        liveUpdates.reconcile()
        return visit?.takeIf { it.visitId == visitId }
    }

    private val storeChoiceEvents = StoreChoiceEvents()

    /** Choix de magasin à consommation unique : voir [StoreChoiceEvents] pour le contrat du collecteur. */
    val storeChoices: Flow<StoreChoice> get() = storeChoiceEvents.choices

    fun offerStoreChoice(choice: StoreChoice) = storeChoiceEvents.offer(choice)

    /** Reprise de la visite ouverte : une fois par processus, au lancement à froid (voir [LaunchResume]). */
    val launchResume = LaunchResume()

    /**
     * Visite ouverte à reprendre au lancement, vérifiée. Sa liste a pu disparaître ou passer en lecture seule, ou elle
     * est restée sans coche depuis plus de [expiry] : elle est alors abandonnée (close à sa dernière coche, supprimée
     * si elle n'en a aucune et n'est jamais partie, ses introuvables remis à acheter : voir
     * `VisitRepository.abandonVisit`) et rien n'est rouvert.
     * L'abandon ne lève rien sur une visite disparue entre-temps (reprise de compte) : le lancement ne plante pas,
     * et une visite redevenue active entre la lecture et l'abandon reste ouverte.
     */
    suspend fun resumableVisit(expiry: Duration = ShoppingTimings().expiry): ResumableVisit? {
        // Suppression interrompue : la visite va être effacée, elle n'est pas rouverte (ni abandonnée vers le serveur).
        // Le drapeau est lu sur le disque : jamais sur le fil principal, d'où vient la reprise au lancement.
        val pending = withContext(IO) { deletionFlag.isPending }
        // Rôles d'avant la version 3 réparés d'abord : une de mes listes n'est pas prise pour une liste en lecture.
        awaitRolesRepaired()
        val visit = (if (pending) null else visits.openVisit()) ?: return null
        val now = Clock.System.now()
        val last = visits.lastActivity(visit.id) ?: visit.startedAt
        val list = lists.list(visit.listId)
        // Liste passée en lecture seule (#87, Q5) : pas de mode courses, la visite est abandonnée comme sans liste.
        val listUsable = list != null && list.role != ListRole.Viewer
        val usable = listUsable && now - last < expiry
        // Liste disparue ou en lecture seule : abandon sans condition. Sinon seulement si la visite est encore
        // périmée dans la transaction.
        if (!usable) visits.abandonVisit(visit.id, now, staleAfter = if (listUsable) expiry else Duration.ZERO)
        return if (usable) ResumableVisit(visit.listId, visit.storeId, visit.id) else null
    }

    /**
     * Lancement : la base d'abord. Tant qu'elle ne s'ouvre pas, rien d'autre ne démarre (ni connexion, ni
     * synchronisation, ni reprise d'une suppression).
     */
    fun start(scope: CoroutineScope) {
        scope.launch {
            storage.open()
            storage.awaitReady()
            startReady(scope)
        }
    }

    /**
     * Catégories, connexion anonyme, puis synchronisation (en tâche de fond). Si une suppression des données a été
     * interrompue (drapeau présent), ni synchronisation ni connexion : elle reprend d'abord.
     */
    private fun startReady(scope: CoroutineScope) {
        // Une liste retirée qui revient (réinvitation acceptée) n'a plus de message « n'est plus partagée ».
        scope.launch {
            lists.observeSummaries().collect { all ->
                val present = all.map { it.id }.toSet()
                sharingNotices.listsPresent(present)
                // Recettes des listes (#181) : une liste qui quitte l'appareil perd son cache.
                listRecipes?.prune(present)
            }
        }
        scope.launch {
            categories.seedIfNeeded()
            awaitRolesRepaired()
            if (gateway != null) startNetworkMonitor()
            // Déconnexion interrompue (#87) : la purge reprend, voile affiché.
            val resumes = accountDeletion.resumeAtLaunch() || accountSignOut?.resumeAtLaunch() == true
            // Après la reprise, déjà visible dans son état : un lien ne passe pas entre les deux (#311).
            launchOperationsChecked.value = true
            if (resumes) return@launch
            // Une Live Update restée d'un lancement précédent ne survit que si sa visite est encore ouverte.
            liveUpdates.reconcile()
            gateway?.let { remote ->
                withContext(IO) { inferAccountKind(remote) }
                replayAccountSwitch()
                coordinator?.start()
                // Un échec n'empêche rien : tout est local et la file attend.
                val signedIn = AuthBootstrap.signIn(remote)
                // Preuve d'appareil (#137) : une tentative par lancement, à part, sans rien attendre ni afficher.
                if (signedIn) scope.launch(IO) { deviceAttestation?.runOnce() }
                notifySessionChange()
            }
        }
    }

    /**
     * Rôles d'une base d'avant la version 3 (#87) : mes listes à moi, celles des autres en lecture seule. Une fois par
     * processus ; la reprise d'une visite et le mode courses l'attendent. Un échec n'empêche rien : la descente
     * suivante dira les rôles.
     */
    private val rolesRepair: Deferred<Unit> by lazy {
        maintenanceScope.async {
            runCatching {
                val me = withContext(IO) { cursors.accountId } ?: return@runCatching
                database.lists().repairRoles(me.toString())
            }.onFailure { if (it is CancellationException) throw it }
            Unit
        }
    }

    suspend fun awaitRolesRepaired() = rolesRepair.await()

    private fun startNetworkMonitor() {
        if (networkStarted.compareAndSet(false, true)) networkMonitor.start()
    }

    /** Suites réseau des actions d'entretien : elles survivent à l'écran qui les a lancées. */
    private val maintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** « Supprimer mes données » (#68 §5.3) : voir [AccountDeletion]. */
    val accountDeletion: AccountDeletionController by lazy {
        AccountDeletionController(
            AccountDeletion(
                gateway = gateway,
                flag = deletionFlag,
                purge = purge,
                host = DeletionHost(),
                isOnline = { networkMonitor.isOnline },
                timing = deletionTiming,
                accountKind = { accountKind.kind.value },
                isSessionStorageStuck = { sessionMaintenance?.isSessionStorageStuck?.value == true },
                // Compte e-mail seulement : après « Continuer sans compte », le nouveau compte n'est pas suspendu.
                isAccountSuspended = { accountSession.current.suspended },
            ),
            maintenanceScope,
        )
    }

    /** Purge locale (#68), commune à la suppression et à la déconnexion : `account.kind` et attestation compris. */
    private val purge by lazy {
        LocalDataPurge(
            database,
            cursors,
            accountKind = accountKind,
            switchFlag = switchFlag,
            attestation = attestationStore,
            purgeMenus = {
                RecipeStepNotifications(context).clearMenus()
                menuImages?.cache?.purge()
                RecipePhotoStore.purge(context)
                // Rappels « à lancer la veille » (#225) : ils nommaient les plats de ce compte.
                RecipeStartRefresh.cancelAll(context)
                RecipeStartReminders.purge(context)
                // Rappels après une recette (#235) : ceux déjà programmés ne diraient plus rien, menus effacés.
                RecipeFavoriteReminders.purge(context)
                // Recettes des listes (#181) : rangées avec les menus, effacées avec eux.
                val recipesCleared =
                    File(context.filesDir, LIST_RECIPES_DIR).let {
                        !it.exists() ||
                            it.deleteRecursively()
                    }
                check(recipesCleared) { "Le cache des recettes des listes n’a pas pu être effacé." }
            },
            reportedProducts = reportedProducts,
        )
    }

    /** « Se déconnecter » (#87 §2.4) : `null` sans Supabase. */
    val accountSignOut: AccountSignOutController? by lazy {
        gateway?.let { remote ->
            AccountSignOutController(
                AccountSignOut(
                    gateway = remote,
                    purge = purge,
                    host = DeletionHost(),
                    flag = signOutFlag,
                    isOnline = { networkMonitor.isOnline },
                    flush = { engine?.drain() },
                    // `PENDING` et `FAILED` : toute entrée encore là sera perdue.
                    unsent = { database.outbox().all().size },
                    failures = accountSession,
                ),
                maintenanceScope,
            )
        }
    }

    /**
     * « Continuer sans compte » (compte e-mail sans session, confirmé) : compte anonyme neuf, puis la synchronisation
     * reprend les données de l'appareil (les listes partagées avec soi en partent, `AccountRekey`).
     */
    fun continueWithoutAccount() {
        val remote = gateway ?: return
        maintenanceScope.launch {
            // Toute panne (purge, SQLite, réseau) reprend la synchronisation, sans planter ce scope.
            ContinueWithoutAccount(remote, purge, DeletionHost(), forget = accountSession::forget).run()
        }
    }

    /** `account.kind` absent (installation d'avant #87) avec une session non anonyme : compte e-mail. */
    private suspend fun inferAccountKind(remote: RemoteGateway) {
        if (accountKind.isSet) return
        val email = runCatching { remote.accountEmail() }.getOrNull()
        if (email != null) accountKind.write(AccountKind.Email)
    }

    /** Verrou de compte : reprise d'un changement de compte et vérification d'un code ne se chevauchent jamais. */
    private val accountLock = Mutex()

    /** Reprise d'un changement de compte e-mail interrompu (`account.switch`) : voir [AccountSwitchReplay]. */
    private val switchReplay: AccountSwitchReplay? by lazy {
        gateway?.let { remote ->
            AccountSwitchReplay(remote, switchFlag, cursors, accountKind, accountLock, failures = accountSession) {
                withTimeoutOrNull(LIVE_UPDATE_BUDGET) { liveUpdates.endAll().await() }
                purge.run()
                purgeStep(PurgeStep.Preferences) { livePreferences.clear() }
            }
        }
    }

    /** Vrai si plus rien n'est à reprendre. Lit et écrit le disque : jamais sur le fil principal. */
    internal suspend fun replayAccountSwitch(): Boolean = withContext(IO) { switchReplay?.run() ?: true }

    /**
     * « Réessayer » du bandeau « Changement de compte inachevé » (#129) : le rejeu, puis la synchronisation s'il
     * aboutit. Le bandeau disparaît avec le compteur, remis à 0 par la réussite. Un second appui pendant le rejeu est
     * ignoré : un seul geste ne compte qu'un échec.
     */
    fun retryAccountSwitch() {
        if (gateway == null || !retryingSwitch.compareAndSet(false, true)) return
        maintenanceScope.launch {
            try {
                if (replayAccountSwitch()) notifySessionChange()
            } finally {
                retryingSwitch.set(false)
            }
        }
    }

    private val retryingSwitch = AtomicBoolean(false)

    /** Build sans Supabase : la suppression ne purge que l'appareil (§5.7). */
    val isLocalOnly: Boolean get() = config == null

    /**
     * Recrée tout ce qui a un état en mémoire ([Session]) et demande à la navigation de repartir sur les listes, pile
     * vidée. Le moteur et la Live Update d'avant sont arrêtés pour de bon.
     */
    fun reset() {
        val old = session
        session = Session()
        navigationReset.set(true)
        sessionGeneration.update { it + 1 }
        old.close()
    }

    /** `true` une fois après chaque [reset] : la navigation vide alors sa pile. */
    fun consumeNavigationReset(): Boolean = navigationReset.getAndSet(false)

    /** Ce que la suppression demande à l'app, étape par étape. */
    private inner class DeletionHost : AccountDeletionHost {
        override suspend fun suspendSync() {
            // Sans Supabase, ni moteur ni travaux.
            coordinator?.suspend()
        }

        override suspend fun endShopping() {
            // Le mode courses se ferme dans la navigation (voile affiché), sans `closeVisit` : la visite sera effacée.
            val ended = withTimeoutOrNull(LIVE_UPDATE_BUDGET) { liveUpdates.endAll().await() }
            // Boucle de la Live Update bloquée : la notification part quand même.
            if (ended == null) notifier.cancel()
        }

        override suspend fun clearLocalState() {
            // Base vidée : une notification reposée entre-temps part, puis les préférences. Un échec lève (doute).
            notifier.cancel()
            livePreferences.clear()
            sharingNotices.clear()
        }

        override fun resumeSync() {
            liveUpdates.resume()
            // `sessionDidChange` relance le moteur (`SyncEngine.resume`) puis une passe avec descente.
            coordinator?.start()
            notifySessionChange()
        }

        override suspend fun rebuild() {
            reset()
            // La nouvelle instance retire toute notification sans visite ouverte (il n'y en a plus).
            liveUpdates.reconcile()
            coordinator?.start()
            notifySessionChange()
        }
    }

    /**
     * « Réinitialiser la session » : session oubliée, puis, en tâche de fond, nouveau compte anonyme et
     * synchronisation, qui réidentifie les données locales pour ce compte (voir [SessionMaintenance.resetSession]).
     * @return `false` si la clé s'ouvre de nouveau : rien n'a été oublié.
     * @throws fr.parcourses.core.network.RemoteError si la session n'a pas pu être oubliée.
     */
    suspend fun resetSession(): Boolean {
        val reset = sessionMaintenance?.resetSession() == true
        if (reset) {
            maintenanceScope.launch {
                // Hors ligne, la connexion échoue sans bruit : la synchronisation la retentera.
                gateway?.let { AuthBootstrap.signIn(it) }
                notifySessionChange()
            }
        }
        return reset
    }

    /**
     * La session a changé (connexion, déconnexion, compte recréé) : le moteur reprend avec une descente, et le canal
     * temps réel est rouvert pour le compte de la nouvelle session.
     */
    private fun notifySessionChange() {
        sessionChanges.update { it + 1 }
        coordinator?.sessionDidChange()
        realtime?.sessionChanged()
        refreshStartReminders(readNow = isProcessStarted)
    }

    // region Partage (#87, lot 87.6)

    /** Messages d'accès à montrer (liste retirée, lecture seule), en mémoire. */
    val sharingNotices = SharingNotices()

    /** Envois d'articles récents : l'écho de ses propres écritures ne relance pas de descente (#87 §6.2). */
    private val recentSends = RecentSends()

    /** Produits du catalogue signalés depuis cet appareil (#173) : masqués des suggestions. */
    private val reportedProducts: ReportedProducts by lazy { SharedPreferencesReportedProducts(context) }

    /** Signaler et bloquer (#173) : réseau exigé, rien en file ; `null` sans Supabase. */
    val moderation: ModerationService? by lazy {
        gateway?.let { remote ->
            ModerationRepository(
                remote,
                reportedProducts,
                isOnline = { networkMonitor.isOnline },
                // Après un blocage : les listes quittées partent de l'appareil avant que l'écran ne change.
                pull = { engine?.drain(pull = true) },
                forgetList = { engine?.forgetList(it) },
                listsOwnedBy = { database.lists().sharedBy(it) },
            )
        }
    }

    /** Partage d'une liste : réseau exigé, rien en file ; `null` sans Supabase. */
    val sharing: SharingRepository? by lazy {
        gateway?.let { remote ->
            SharingRepository(
                remote,
                database,
                isOnline = { networkMonitor.isOnline },
                // Accès gagné : la liste est descendue entièrement avant d'être ouverte.
                pull = { engine?.drain(pull = true) },
                access = { engine },
                scope = maintenanceScope,
            )
        }
    }

    /**
     * Signaux temps réel (#87 §6.2) : canal `user:<uid>` d'un compte e-mail, ouvert au premier plan seulement
     * (`ProcessLifecycleOwner`, voir [ParcoursesApp]). Un signal demande une descente ; les écrans du partage
     * s'abonnent à ses relectures.
     */
    val realtime: RealtimeSignals? by lazy {
        val source = supabase ?: return@lazy null
        val remote = gateway ?: return@lazy null
        RealtimeSignals(
            source = source,
            accountId = { remote.currentAccountId() },
            accountKind = accountKind.kind,
            requestPull = { coordinator?.requestSync(pull = true) },
            scope = maintenanceScope,
            isEcho = recentSends::isEcho,
        )
    }

    /** Connexion d'agent à approuver (#158, lot 2), gardée pendant une connexion ou un changement de compte. */
    val pendingPairing = MutableStateFlow<PairingSecret?>(null)

    /** Compte pour lequel le dialogue est mis de côté (vide : sans compte e-mail) ; `null` : à montrer. */
    val pairingHeldFor = MutableStateFlow<String?>(null)

    /**
     * Lien ouvert ou code saisi : la demande est montrée, même déjà mise de côté. La même demande garde son état (une
     * décision prise reste affichée) ; en échec ou sans compte, elle est relue.
     */
    fun offerPairing(secret: PairingSecret) {
        val state = pairingState?.second
        if (state?.secret == secret) state.retry() else pairingState = null
        pairingHeldFor.value = null
        pendingPairing.value = secret
    }

    /** État du dialogue, gardé ici pour survivre à une recréation de l'activité (rotation). */
    private var pairingState: Pair<String?, PairingState>? = null

    internal fun pairingState(
        secret: PairingSecret,
        accountEmail: String?,
    ): PairingState {
        pairingState?.let { (email, state) ->
            if (state.secret != secret || (email != null && email != accountEmail)) return@let
            // Adresse relue après la connexion : même compte, la demande et ses cases restent.
            if (email != accountEmail) {
                pairingState = accountEmail to state
                state.retry()
            }
            return state
        }
        return PairingState(secret, gateway).also { pairingState = accountEmail to it }
    }

    /** Dialogue mis de côté jusqu'à une connexion ou un changement de compte : la demande sera reprise de zéro. */
    fun holdPairing(accountEmail: String?) {
        pairingState = null
        pairingHeldFor.value = accountEmail.orEmpty()
    }

    fun closePairing() {
        pairingState = null
        pendingPairing.value = null
    }

    /** Notification de recette touchée (#243), en attente d'être ouverte. */
    internal val recipeNotifications = RecipeNotificationRouter()

    /** Jeton d'une invitation ouverte par son lien : en mémoire seulement, jamais écrit sur le disque (#87 §1.3). */
    val pendingInvitation: StateFlow<String?> get() = invitationToken
    private val invitationToken = MutableStateFlow<String?>(null)

    /**
     * Lien d'invitation reçu par l'activité et pas encore ouvert ; un second le remplace. Gardé jusqu'à
     * [claimInvitationLink] : une rotation pendant l'attente ([awaitAccountIdle]) ne le perd pas (#311).
     */
    val invitationLinkToOpen: StateFlow<InvitationLinkToOpen?> get() = linkToOpen
    private val linkToOpen = MutableStateFlow<InvitationLinkToOpen?>(null)

    fun offerInvitation(token: String) {
        invitationToken.value = token
        linkToOpen.value = InvitationLinkToOpen()
    }

    /** Vrai pour un seul appelant : à lui d'ouvrir [link]. Faux s'il est déjà ouvert, ou remplacé par un autre. */
    fun claimInvitationLink(link: InvitationLinkToOpen): Boolean = linkToOpen.compareAndSet(link, null)

    /** Le lancement a repris la suppression ou la déconnexion interrompue, s'il y en avait une. */
    private val launchOperationsChecked = MutableStateFlow(false)

    /**
     * Attend qu'aucune suppression ni déconnexion ne tourne, reprise au lancement comprise, et que son message soit
     * lu (#311) : elle vide la navigation, et une carte ouverte avant la fin disparaîtrait. Même attente qu'iOS
     * (#248), sauf pendant la confirmation d'avant l'opération : le lien s'ouvre alors tout de suite.
     */
    suspend fun awaitAccountIdle() {
        val signOut = accountSignOut?.state ?: flowOf(AccountSignOutState.Idle)
        combine(launchOperationsChecked, accountDeletion.state, signOut) { checked, deletion, signingOut ->
            checked && deletion == AccountDeletionState.Idle && signingOut == AccountSignOutState.Idle
        }.first { it }
    }

    /** L'invitation a été traitée (acceptée, refusée, fermée) : le jeton est oublié. */
    fun forgetInvitation() {
        invitationToken.value = null
    }

    /** Action demandée par un compte anonyme, reprise après la connexion (#87 §1.1) : en mémoire seulement. */
    @Volatile
    var afterSignIn: AfterSignIn? = null

    // endregion

    /** Premier plan de l'activité (lancement, retour, rotation) : une passe avec descente. */
    suspend fun prepareMenuList(id: String) {
        coordinator?.requestSync(pull = true)
        kotlinx.coroutines.withTimeout(kotlin.time.Duration.parse("15s")) {
            lists.observeList(id).first { it != null }
        }
    }

    fun onForeground() {
        // Base pas encore ouverte : le lancement demandera lui-même une descente.
        if (!storage.isReady) return
        coordinator?.requestSync(pull = true)
        // Appelé par `onStart` de l'activité, avant que le processus ne soit compté au premier plan.
        refreshStartReminders(readNow = true)
    }

    /** Vrai après un premier passage du processus en arrière-plan, comme `AppModel.hasEnteredBackground` sur iOS. */
    @Volatile
    private var hasEnteredBackground = false

    /** Le processus passe en arrière-plan : la prochaine mise au premier plan est un vrai retour. */
    fun onBackground() {
        hasEnteredBackground = true
    }

    /**
     * Retour du processus au premier plan : un changement de compte e-mail pas encore repris (session illisible ou
     * purge en échec) est rejoué. Jamais au lancement, que [start] rejoue déjà, ni à une rotation : chaque rejeu en
     * échec compte dans `purgeFailureCount` (#129), un seul par retour.
     */
    fun onProcessForeground() {
        if (gateway == null || !hasEnteredBackground) return
        maintenanceScope.launch {
            // Drapeau lu hors du fil principal ; la reprise attend une vérification de code en cours (verrou).
            val pending = withContext(IO) { switchFlag.isPending }
            if (pending && replayAccountSwitch()) notifySessionChange()
        }
    }

    private fun pulledItemClassifier(): (String) -> PulledItemClassification {
        val classifier = CategoryClassifier()
        return { label -> classifier.classify(label).let { PulledItemClassification(it.normalized, it.categoryId) } }
    }

    private companion object {
        const val TAG = "AppContainer"
        val LIVE_UPDATE_BUDGET = 3.seconds
    }
}
