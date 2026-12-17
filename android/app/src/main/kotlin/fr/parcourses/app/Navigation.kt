package fr.parcourses.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.ui.NavDisplay
import androidx.navigation3.ui.defaultPopTransitionSpec
import androidx.navigation3.ui.defaultTransitionSpec
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.feature.lists.InvitationLinkRoute
import fr.parcourses.feature.lists.InvitationLinkViewModel
import fr.parcourses.feature.lists.InvitationsViewModel
import fr.parcourses.feature.lists.ListDetailRoute
import fr.parcourses.feature.lists.ListDetailViewModel
import fr.parcourses.feature.lists.ListSharingSources
import fr.parcourses.feature.lists.ListsRole
import fr.parcourses.feature.lists.ReceivedInvitationsScreen
import fr.parcourses.feature.lists.ShareListRoute
import fr.parcourses.feature.lists.ShareListViewModel
import fr.parcourses.feature.shopping.LocalRecipeContent
import fr.parcourses.feature.shopping.ShoppingRoute
import fr.parcourses.feature.shopping.ShoppingSummaryRoute
import fr.parcourses.feature.shopping.ShoppingViewModel
import fr.parcourses.feature.shopping.live.NotificationPermissionPrompt
import fr.parcourses.feature.storepicker.StorePickerRoute
import fr.parcourses.feature.storepicker.StorePickerViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Une seule activité, une pile de routes par onglet (#212), un ViewModel par entrée. [coldStart] : l'activité démarre
 * sans état sauvegardé (ni recréation ni restauration après la mort du processus). Une entrée par route : la longueur
 * et les branches viennent de la table des écrans, pas d'une logique imbriquée.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun ParcoursesNavHost(
    container: AppContainer,
    coldStart: Boolean = false,
) {
    val navigation = rememberAppNavigation()
    // Menus partagés par l'accueil, Menus et le carnet : même calendrier choisi, mêmes données (#226).
    val accountKind by container.accountKind.kind.collectAsState()
    val accountId by container.emailAccountId.collectAsState(null)
    val switches = followAccount(accountKind, accountId, navigation)
    val menus =
        rememberMenusState(container.gateway, emailAccount = accountKind == AccountKind.Email, switches) { id ->
            container.prepareMenuList(id)
        }
    val deletion by container.accountDeletion.state.collectAsState()
    val signOutFlow = remember(container) { container.accountSignOut?.state ?: NoSignOut }
    val signOut by signOutFlow.collectAsState()
    // Rappel « à lancer la veille » : la question vient aussi de l'accueil, qui programme les rappels. Mêmes conditions
    // qu'iOS (`RootView`) : compte e-mail connecté, pas de déconnexion en cours, menus reçus.
    val rootAccount by container.accountSession.state.collectAsState(container.accountSession.current)
    val canAskReminders =
        rootAccount.kind == AccountKind.Email && !rootAccount.needsSignIn && signOut != AccountSignOutState.Running &&
            deletion != AccountDeletionState.Running
    val pendingReminders by remember(menus) {
        derivedStateOf { RecipeStart.startReminders(LocalDateTime.now(), menus.startEntries).isNotEmpty() }
    }
    RecipeStartPermissionPrompt(pending = canAskReminders && pendingReminders)
    CookingRecipe(navigation, menus)
    // Après la recette et l'écran Menus : la dernière fenêtre ouverte passe au-dessus.
    StoppedTimersDialog(menus)
    // Clé de session illisible : point sur l'onglet Compte, dont À propos propose de réinitialiser la session (#51).
    val sessionStuckFlow = remember(container) { container.sessionMaintenance?.isSessionStorageStuck ?: NotStuck }

    // Purge en échec au moins 3 fois (#129) : l'alerte de la déconnexion propose de libérer de l'espace et d'écrire.
    val blockedPurgeFlow = remember(container) { container.accountSession.blockedPurge }
    val blockedPurge by blockedPurgeFlow.collectAsState(initial = null)

    // Reprise de compte : les écrans ouverts suivent leurs nouveaux identifiants.
    LaunchedEffect(container) {
        container.remaps.collect { remap ->
            navigation.remap(remap)
        }
    }

    // Données supprimées (#68) : l'état de l'app a été recréé, la navigation repart sur Aujourd'hui, piles vidées.
    LaunchedEffect(container) {
        container.generation.collect { if (container.consumeNavigationReset()) navigation.reset(LocalDate.now()) }
    }

    // Suppression ou déconnexion (#87) en cours : les données de l'appareil vont être effacées. Le mode courses se
    // ferme, sans `closeVisit`, comme tous les écrans du compte.
    val closing = deletion == AccountDeletionState.Running || signOut == AccountSignOutState.Running
    LaunchedEffect(closing) { if (closing) navigation.closeAccountRoutes(LocalDate.now()) }

    // Choix du magasin : le collecteur est ici car cette composition ne quitte jamais l'écran (voir `storeChoices`).
    LaunchedEffect(container) {
        container.storeChoices.collect { choice -> navigation.lists.openShopping(choice) }
    }

    // Reprise au lancement d'une visite restée ouverte : une fois par processus, jamais sur une recréation. Ensuite,
    // une Live Update qui ne suit pas la visite ouverte (expirée, abandonnée) est retirée.
    LaunchedEffect(container) {
        navigation.resumeOnLaunch(container.launchResume, coldStart) { container.resumableVisit() }
        container.liveUpdates.reconcile()
    }

    // Live Update touchée : le mode courses de sa visite, si elle est encore ouverte. Collecteur toujours composé.
    LaunchedEffect(container) {
        container.shoppingLinks.collect { visitId ->
            // `linkedVisit` ne rend rien pendant une suppression des données.
            container.linkedVisit(visitId)?.let { navigation.openLinkedShopping(it) }
        }
    }

    // Lien d'invitation (#87) : carte de l'invitation pour un compte e-mail, connexion d'abord pour un anonyme.
    LaunchedEffect(container) {
        container.invitationLinkOpenings.collect {
            if (container.accountKind.kind.value == AccountKind.Email) {
                navigation.openInvitationLink()
            } else {
                container.afterSignIn = AfterSignIn.Invitation
                navigation.present(Route.SignIn)
            }
        }
    }

    // Liste retirée par un autre membre pendant qu'on la regarde : son écran montre le message, puis se ferme.
    // Liste quittée : ses écrans quittent la pile.
    LaunchedEffect(container) {
        container.sharingNotices.notices.collect { notices ->
            notices.filterIsInstance<AccessChange.Removed>().forEach { removed ->
                navigation.lists.removeAll { it is Route.ShareList && it.listId == removed.listId }
            }
        }
    }

    // Voile et messages de la suppression, par-dessus tous les écrans.
    AccountDeletionOverlay(
        deletion,
        AccountDeletionOverlayActions(
            onAcknowledge = container.accountDeletion::acknowledge,
            onRetry = { container.accountDeletion.start() },
            onCancel = { container.accountDeletion.cancel() },
        ),
        localOnly = container.isLocalOnly,
    )
    AccountSignOutOverlay(
        signOut,
        onAcknowledge = { container.accountSignOut?.acknowledge() },
        onRetry = { container.accountSignOut?.start() },
        blockedPurge = blockedPurge,
    )

    val sessionStuck by sessionStuckFlow.collectAsState()
    val chrome = rememberRootChrome(container, navigation, signOut)
    val signedOut = chrome.account.entry !is AccountEntry.Account
    // Un seul modèle : accueil, Listes, écran des invitations et pastille de l'onglet montrent les mêmes.
    val invitationsModel = invitationsViewModel(container)
    val invitations by invitationsModel.uiState.collectAsState()
    LaunchedEffect(invitations.openList) {
        invitations.openList?.let { listId ->
            invitationsModel.listOpened()
            // Réponse lente : partie ailleurs entre-temps, la personne y reste ; la liste l'attend dans Listes.
            if (navigation.showsInvitations) navigation.openAcceptedList(listId)
        }
    }
    val lists = navigation.lists
    val entries =
        entryProvider<NavKey> {
            entry<Route.Today> { TodayRoute(container, navigation, menus, invitationsModel, chrome) }
            entry<Route.Lists> { ListsTab(container, navigation, ListsRole.Lists, invitationsModel, chrome) }
            entry<Route.Menus>(clazzContentKey = { it.slot }) { key ->
                MenusRoute(
                    menus,
                    key.week,
                    signedOut,
                    chrome,
                    MenusNavigation(
                        onDay = { day -> if (navigation.current == key) navigation.openDay(day) },
                        onCook = { id -> navigation.recipe = id },
                        onOpenList = { id ->
                            if (navigation.current == key) navigation.openList(id)
                        },
                    ),
                )
            }
            entry<Route.MenuDay>(clazzContentKey = { it.slot }) { key ->
                MenuDayRoute(
                    menus,
                    key.day,
                    onBack = { navigation.stack(AppTab.Menus).popIfTop(key.slot) },
                    onCook = { id -> navigation.recipe = id },
                )
            }
            entry<Route.Recipes>(clazzContentKey = { it.slot }) {
                RecipesRoute(menus, signedOut, chrome, onCook = { id -> navigation.recipe = id })
            }
            entry<Route.About> {
                val reset: SessionResetViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer { SessionResetViewModel(sessionStuckFlow, container::resetSession) }
                            },
                    )
                val resetState by reset.state.collectAsState()
                val deletionModel = accountDeletionViewModel(container)
                val deletionState by deletionModel.state.collectAsState()
                val kind by container.accountKind.kind.collectAsState()
                AboutScreen(
                    version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    onBack = { if (navigation.current == Route.About) navigation.back() },
                    sessionReset = resetState,
                    sessionResetActions = reset.actions,
                    accountDeletion = deletionState,
                    accountDeletionActions = deletionModel.actions,
                    // Compte e-mail : « Vos données » est dans l'écran Compte (#108). Sans serveur, pas d'écran
                    // Compte : la suppression reste ici, quel que soit le drapeau `account.kind`.
                    isEmailAccount = container.gateway != null && kind == AccountKind.Email,
                )
            }
            entry<Route.Account> {
                val deletionModel = accountDeletionViewModel(container)
                val deletionState by deletionModel.state.collectAsState()
                val accountModel: AccountViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer {
                                    AccountViewModel(
                                        session = container.accountSession.takeIf { container.gateway != null },
                                        signOut = container.accountSignOut,
                                        onRetrySwitch = container::retryAccountSwitch,
                                    )
                                }
                            },
                    )
                val accountState by accountModel.state.collectAsState()
                LaunchedEffect(accountModel) { accountModel.refresh() }
                DisposableEffect(accountModel) {
                    onDispose {
                        // Pas à la rotation : l'écran est encore le dernier ouvert.
                        if (navigation.current != Route.Account) {
                            accountModel.leave()
                            deletionModel.actions.onDismiss()
                        }
                    }
                }
                AccountScreen(
                    account = accountState,
                    accountActions = accountModel.actions.copy(onSignIn = { navigation.present(Route.SignIn) }),
                    links =
                        AccountLinks(
                            signIn = container.gateway != null,
                            signInEnabled = chrome.account.entryEnabled,
                            aboutNeedsAttention = sessionStuck,
                            onAbout = navigation::openAbout,
                        ),
                    accountDeletion = deletionState,
                    accountDeletionActions = deletionModel.actions,
                )
            }
            entry<Route.SignIn> {
                val link = remember { container.newAccountLink() }
                val close = {
                    navigation.dismiss(Route.SignIn)
                    resumeAfterSignIn(container, navigation)
                }
                if (link == null) {
                    // Build sans Supabase : rien à quoi se connecter.
                    LaunchedEffect(Unit) { close() }
                } else {
                    val model: AccountLinkViewModel =
                        viewModel(factory = viewModelFactory { initializer { AccountLinkViewModel(link) } })
                    val linkState by model.state.collectAsState()
                    AccountLinkScreen(state = linkState, actions = model.actions, onClose = { close() })
                }
            }
            entry<Route.ListDetail>(clazzContentKey = { it.slot }) { key ->
                val model: ListDetailViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer {
                                    ListDetailViewModel(
                                        listId = key.listId,
                                        lists = container.lists,
                                        products = container.products,
                                        categories = container.categories,
                                        analyzer = container.analyzer,
                                        remaps = container.remaps,
                                        sharingSources =
                                            ListSharingSources(
                                                participants = { container.database.participants().observe(it) },
                                                isOnline = container.isOnline,
                                                notices = container.sharingNotices.notices,
                                                acknowledge = container.sharingNotices::acknowledge,
                                            ),
                                        quantityTip = container.quantityTip,
                                    )
                                }
                            },
                    )
                // Recettes de la liste (#181) chargées dès son ouverture en ligne, pour le magasin hors connexion.
                LaunchedEffect(key.listId) { container.listRecipes?.refresh(key.listId) }
                ListDetailRoute(
                    viewModel = model,
                    onBack = { lists.popIfTop(key.slot) },
                    onStartShopping = { listId -> lists.openStorePicker(listId) },
                    // Partager demande un compte e-mail : un anonyme se connecte d'abord, puis la feuille s'ouvre.
                    onShare =
                        { listId: String ->
                            if (container.accountKind.kind.value == AccountKind.Email) {
                                lists.openShareList(listId)
                            } else {
                                container.afterSignIn = AfterSignIn.Share(listId)
                                navigation.present(Route.SignIn)
                            }
                        }.takeIf { container.gateway != null },
                )
            }
            entry<Route.ShareList>(clazzContentKey = { it.slot }) { key ->
                val sharing = container.sharing
                if (sharing == null) {
                    LaunchedEffect(Unit) { lists.popIfTop(key.slot) }
                } else {
                    val model: ShareListViewModel =
                        viewModel(
                            factory =
                                viewModelFactory {
                                    initializer {
                                        val realtime = container.realtime
                                        ShareListViewModel(
                                            listId = key.listId,
                                            service = sharing,
                                            listName = container.lists.observeList(key.listId).map { it?.name },
                                            localRole = container.lists.observeList(key.listId).map { it?.role },
                                            reloads = realtime?.sharingReloads ?: emptyFlow(),
                                            onOpenChanged = { open ->
                                                if (open) {
                                                    realtime?.sharingSheetOpened(key.listId)
                                                } else {
                                                    realtime?.sharingSheetClosed(key.listId)
                                                }
                                            },
                                        )
                                    }
                                },
                        )
                    ShareListRoute(
                        viewModel = model,
                        onClose = { lists.popIfTop(key.slot) },
                        onLeft = { lists.closeList(key.listId) },
                    )
                }
            }
            // Acceptée, la liste s'ouvre par `invitations.openList`, plus haut.
            entry<Route.Invitations> {
                LaunchedEffect(Unit) { invitationsModel.reload() }
                ReceivedInvitationsScreen(
                    invitations,
                    invitationsModel::accept,
                    invitationsModel::decline,
                    onBack = { if (lists.lastOrNull() == Route.Invitations) lists.removeLastOrNull() },
                )
            }
            // Une entrée (et un modèle) par ouverture de lien : un second lien remplace le premier.
            entry<Route.Invitation>(clazzContentKey = { it.slot }) {
                val model: InvitationLinkViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer {
                                    InvitationLinkViewModel(
                                        token = container.pendingInvitation,
                                        service = container.sharing,
                                        accountEmail = { container.gateway?.accountEmail() },
                                    )
                                }
                            },
                    )
                val close = {
                    container.forgetInvitation()
                    if (navigation.current is Route.Invitation) navigation.overlay.removeLastOrNull()
                }
                InvitationLinkRoute(
                    viewModel = model,
                    onOpenList = { listId ->
                        container.forgetInvitation()
                        navigation.openAcceptedList(listId)
                    },
                    // « Changer de compte » : la connexion, puis l'invitation reprend avec le jeton gardé.
                    onSwitchAccount = {
                        container.afterSignIn = AfterSignIn.Invitation
                        navigation.overlay.removeAll { it is Route.Invitation }
                        navigation.present(Route.SignIn)
                    },
                    onClose = { close() },
                )
            }
            entry<Route.StorePicker>(clazzContentKey = { it.slot }) { key ->
                val model: StorePickerViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer {
                                    StorePickerViewModel(
                                        container.location,
                                        container.gateway,
                                        container.stores,
                                        container.locationPermission,
                                    )
                                }
                            },
                    )
                StorePickerRoute(
                    viewModel = model,
                    // Le mode courses reprend ce choix : voir `storeChoices`.
                    onOutcome = { outcome ->
                        lists.finishStorePicker(key.slot, outcome)?.let(container::offerStoreChoice)
                    },
                    onBack = { lists.popIfTop(key.slot) },
                )
            }
            entry<Route.Shopping>(clazzContentKey = { it.slot }) { key ->
                val model: ShoppingViewModel =
                    viewModel(
                        factory =
                            viewModelFactory {
                                initializer {
                                    ShoppingViewModel(
                                        listId = key.listId,
                                        storeId = key.storeId,
                                        deps = container.shopping,
                                        remaps = container.remaps,
                                    )
                                }
                            },
                    )
                // Feuille de recette (#181) : le composant de recette de l'app, posé sur le mode courses.
                CompositionLocalProvider(LocalRecipeContent provides shoppingRecipeContent) {
                    ShoppingRoute(
                        viewModel = model,
                        onBack = { lists.popIfTop(key.slot) },
                        onClose = { lists.popIfTop(key.slot) },
                        onFinished = { summary -> lists.finishShopping(key.slot, summary) },
                    )
                }
                // Live Update : seulement avec un magasin (une visite à suivre).
                if (key.storeId != null) {
                    NotificationPermissionPrompt(
                        container.livePreferences,
                        onGranted = container.liveUpdates::refresh,
                    )
                }
            }
            entry<Route.ShoppingSummary>(clazzContentKey = { it.slot }) { key ->
                ShoppingSummaryRoute(summary = key.summary, onClose = { lists.popIfTop(key.slot) })
            }
        }
    TabsDisplay(navigation, invitations.invitations.size, sessionStuck, entries)
}

/**
 * Écran du sommet : la racine d'Aujourd'hui, puis la pile de l'onglet choisi, puis les écrans communs. Les piles des
 * onglets restent décorées, affichées ou non : chacune garde ses modèles, son défilement et sa saisie.
 */
@Composable
private fun TabsDisplay(
    navigation: AppNavigation,
    invitations: Int,
    accountNeedsAttention: Boolean,
    entries: (NavKey) -> NavEntry<NavKey>,
) {
    val tabs = AppTab.entries.associateWith { tab -> key(tab) { decorated(navigation.stack(tab), tab, entries) } }
    val overlay = decorated(navigation.overlay, null, entries)
    val shown =
        buildList {
            addAll(tabs.getValue(AppTab.Today))
            if (navigation.tab != AppTab.Today) addAll(tabs.getValue(navigation.tab))
            addAll(overlay)
        }
    RootTabs(navigation, invitations, accountNeedsAttention) {
        NavDisplay(
            entries = shown,
            onBack = navigation::back,
            // Changer d'onglet n'est pas un mouvement dans une pile : l'écran est remplacé sur place.
            transitionSpec = { if (switchesTab()) instant else defaultTransitionSpec<NavKey>()() },
            popTransitionSpec = { if (switchesTab()) instant else defaultPopTransitionSpec<NavKey>()() },
        )
    }
}

@Composable
private fun decorated(
    stack: List<NavKey>,
    tab: AppTab?,
    entries: (NavKey) -> NavEntry<NavKey>,
): List<NavEntry<NavKey>> =
    rememberDecoratedNavEntries(
        stack,
        listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
    ) { key ->
        val entry = entries(key)
        val metadata = if (tab == null) entry.metadata else entry.metadata + (TAB_OF_ENTRY to tab)
        NavEntry(key, entry.contentKey, metadata) { entry.Content() }
    }

private fun AnimatedContentTransitionScope<Scene<NavKey>>.switchesTab(): Boolean {
    val from = initialState.entries.last().metadata[TAB_OF_ENTRY]
    val to = targetState.entries.last().metadata[TAB_OF_ENTRY]
    return from != null && to != null && from != to
}

private val instant get() = EnterTransition.None togetherWith ExitTransition.None
private const val TAB_OF_ENTRY = "tab"

/** « Vos données » (#68) : dans À propos pour un compte anonyme, dans l'onglet Compte pour un compte e-mail. */
@Composable
private fun accountDeletionViewModel(container: AppContainer): AccountDeletionViewModel =
    viewModel(
        factory =
            viewModelFactory {
                initializer {
                    AccountDeletionViewModel(
                        deletion = container.accountDeletion.state,
                        hasOpenVisit = { container.visits.openVisit() != null },
                        start = container.accountDeletion::start,
                        localOnly = container.isLocalOnly,
                    )
                }
            },
    )

/** Invitations reçues : relues à l'ouverture, après une connexion et sur un signal `invitations`. */
@Composable
private fun invitationsViewModel(container: AppContainer): InvitationsViewModel =
    viewModel(
        factory =
            viewModelFactory {
                initializer {
                    InvitationsViewModel(
                        service = container.sharing,
                        isEmailAccount = container.accountKind.kind.map { it == AccountKind.Email },
                        reloads = container.realtime?.invitationReloads ?: emptyFlow(),
                    )
                }
            },
    )

/**
 * Après « Se connecter » : l'action qu'un compte anonyme avait demandée reprend si la connexion a abouti (compte
 * e-mail) ; sinon elle est oubliée.
 */
private fun resumeAfterSignIn(
    container: AppContainer,
    navigation: AppNavigation,
) {
    val pending = container.afterSignIn ?: return
    container.afterSignIn = null
    if (container.accountKind.kind.value != AccountKind.Email) return
    when (pending) {
        is AfterSignIn.Share -> navigation.lists.openShareList(pending.listId)
        AfterSignIn.Invitation -> if (container.pendingInvitation != null) navigation.openInvitationLink()
    }
}

/** Sans Supabase, pas de session : rien à réinitialiser. */
private val NotStuck: StateFlow<Boolean> = MutableStateFlow(false)

/** Sans Supabase, pas de compte e-mail : rien à déconnecter. */
private val NoSignOut: StateFlow<AccountSignOutState> = MutableStateFlow(AccountSignOutState.Idle)
