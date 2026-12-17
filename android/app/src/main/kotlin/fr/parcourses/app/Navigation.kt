package fr.parcourses.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.InviteErrorKind
import fr.parcourses.core.data.sharing.SharingFailure
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.feature.lists.HomeMenusUi
import fr.parcourses.feature.lists.HomeUi
import fr.parcourses.feature.lists.InvitationLinkRoute
import fr.parcourses.feature.lists.InvitationLinkViewModel
import fr.parcourses.feature.lists.InvitationsViewModel
import fr.parcourses.feature.lists.ListDetailRoute
import fr.parcourses.feature.lists.ListDetailViewModel
import fr.parcourses.feature.lists.ListSharingSources
import fr.parcourses.feature.lists.ListsAccountUi
import fr.parcourses.feature.lists.ListsInvitationsUi
import fr.parcourses.feature.lists.ListsRoute
import fr.parcourses.feature.lists.ListsViewModel
import fr.parcourses.feature.lists.ReceivedInvitationsRoute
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
 * Une seule activité, une pile de routes, un ViewModel par entrée. [coldStart] : l'activité démarre sans état
 * sauvegardé (ni recréation ni restauration après la mort du processus). Une entrée par route : la longueur et les
 * branches viennent de la table des écrans, pas d'une logique imbriquée.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun ParcoursesNavHost(
    container: AppContainer,
    coldStart: Boolean = false,
) {
    // Recette ouverte en cuisine depuis l'accueil ou les menus (#226), par-dessus l'écran affiché.
    var cooking by remember { mutableStateOf<String?>(null) }
    val backStack = rememberNavBackStack(routeConfiguration, Route.Lists)
    // Menus partagés par l'accueil et l'écran Menus : même calendrier choisi, mêmes données (#226).
    val accountKind by container.accountKind.kind.collectAsState()
    val menus =
        rememberMenusState(container.gateway, emailAccount = accountKind == AccountKind.Email) { id ->
            container.prepareMenuList(id)
        }
    val openMenus = {
        backStack.openMenus(LocalDate.now())
        Unit
    }
    val deletion by container.accountDeletion.state.collectAsState()
    val signOutFlow = remember(container) { container.accountSignOut?.state ?: NoSignOut }
    val signOut by signOutFlow.collectAsState()
    // Rappel « à lancer la veille » : la question vient aussi de l'accueil, qui programme les rappels. Mêmes conditions
    // qu'iOS (`RootView`) : compte e-mail connecté, pas de déconnexion en cours, menus reçus.
    val rootAccount by container.accountSession.state.collectAsState(AccountState())
    val canAskReminders =
        rootAccount.kind == AccountKind.Email && !rootAccount.needsSignIn && signOut != AccountSignOutState.Running &&
            deletion != AccountDeletionState.Running
    val pendingReminders by remember(menus) {
        derivedStateOf { RecipeStart.startReminders(LocalDateTime.now(), menus.startEntries).isNotEmpty() }
    }
    RecipeStartPermissionPrompt(pending = canAskReminders && pendingReminders)
    // Recette refermée : ses coches ont pu changer « Cuisiné ».
    LaunchedEffect(cooking, menus) { if (cooking == null) menus.refreshCooked() }
    cooking?.let { id ->
        // Plat retiré du calendrier entre-temps : la feuille se ferme.
        val entry = menus.entryJson(id)
        if (entry == null) {
            LaunchedEffect(id) { cooking = null }
        } else {
            val kitchen = menus.kitchen(id, backStack.lastOrNull(), LocalDate.now()) { cooking = it }
            RecipeDetailSheet(entry, menus.progress, kitchen) { cooking = null }
        }
    }
    // Après la recette et l'écran Menus : la dernière fenêtre ouverte passe au-dessus.
    StoppedTimersDialog(menus)
    // Clé de session illisible : pastille sur À propos, qui propose de réinitialiser la session (#51).
    val sessionStuckFlow = remember(container) { container.sessionMaintenance?.isSessionStorageStuck ?: NotStuck }

    // Purge en échec au moins 3 fois (#129) : l'alerte de la déconnexion propose de libérer de l'espace et d'écrire.
    val blockedPurgeFlow = remember(container) { container.accountSession.blockedPurge }
    val blockedPurge by blockedPurgeFlow.collectAsState(initial = null)

    // Reprise de compte : les écrans ouverts suivent leurs nouveaux identifiants.
    LaunchedEffect(container) {
        container.remaps.collect { remap ->
            backStack.applyRemap(remap)
        }
    }

    // Données supprimées (#68) : l'état de l'app a été recréé, la navigation repart sur les listes, pile vidée.
    LaunchedEffect(container) {
        container.generation.collect { if (container.consumeNavigationReset()) backStack.resetToLists() }
    }

    // Suppression en cours : le mode courses se ferme, sans `closeVisit` (la visite va être effacée).
    LaunchedEffect(deletion) {
        if (deletion == AccountDeletionState.Running) {
            cooking = null
            backStack.closeMenus()
            backStack.closeShopping()
        }
    }

    // Déconnexion (#87) : même chose, les données de l'appareil vont être effacées.
    LaunchedEffect(signOut) {
        if (signOut == AccountSignOutState.Running) {
            cooking = null
            backStack.closeMenus()
            backStack.closeShopping()
        }
    }

    // Choix du magasin : le collecteur est ici car cette composition ne quitte jamais l'écran (voir `storeChoices`).
    LaunchedEffect(container) {
        container.storeChoices.collect { choice -> backStack.openShopping(choice) }
    }

    // Reprise au lancement d'une visite restée ouverte : une fois par processus, jamais sur une recréation. Ensuite,
    // une Live Update qui ne suit pas la visite ouverte (expirée, abandonnée) est retirée.
    LaunchedEffect(container) {
        backStack.resumeOnLaunch(container.launchResume, coldStart) { container.resumableVisit() }
        container.liveUpdates.reconcile()
    }

    // Live Update touchée : le mode courses de sa visite, si elle est encore ouverte. Collecteur toujours composé.
    LaunchedEffect(container) {
        container.shoppingLinks.collect { visitId ->
            // `linkedVisit` ne rend rien pendant une suppression des données.
            container.linkedVisit(visitId)?.let { backStack.openLinkedShopping(it) }
        }
    }

    // Lien d'invitation (#87) : carte de l'invitation pour un compte e-mail, connexion d'abord pour un anonyme.
    LaunchedEffect(container) {
        container.invitationLinkOpenings.collect {
            if (container.accountKind.kind.value == AccountKind.Email) {
                backStack.openInvitation()
            } else {
                container.afterSignIn = AfterSignIn.Invitation
                if (backStack.lastOrNull() != Route.SignIn) backStack.add(Route.SignIn)
            }
        }
    }

    // Liste retirée par un autre membre pendant qu'on la regarde : son écran montre le message, puis se ferme.
    // Liste quittée : ses écrans quittent la pile.
    LaunchedEffect(container) {
        container.sharingNotices.notices.collect { notices ->
            notices.filterIsInstance<AccessChange.Removed>().forEach { removed ->
                backStack.removeAll { it is Route.ShareList && it.listId == removed.listId }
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

    val openSignIn = { if (backStack.lastOrNull() != Route.SignIn) backStack.add(Route.SignIn) }
    val openAccount = { if (backStack.lastOrNull() != Route.Account) backStack.add(Route.Account) }

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators =
            listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
        entryProvider =
            entryProvider {
                entry<Route.Lists> {
                    val context = LocalContext.current
                    val model: ListsViewModel =
                        viewModel(
                            factory =
                                viewModelFactory {
                                    initializer {
                                        ListsViewModel(
                                            container.lists,
                                            container.remaps,
                                            sharing = container.sharing,
                                            sharingError = { failure -> sharingErrorText(context, failure) },
                                        )
                                    }
                                },
                        )
                    val invitationsModel: InvitationsViewModel = invitationsViewModel(container)
                    val invitations by invitationsModel.uiState.collectAsState()
                    LaunchedEffect(invitations.openList) {
                        invitations.openList?.let { listId ->
                            invitationsModel.listOpened()
                            backStack.openAcceptedList(listId)
                        }
                    }
                    val notices by container.sharingNotices.notices.collectAsState()
                    val sessionStuck by sessionStuckFlow.collectAsState()
                    val account by container.accountSession.state.collectAsState(AccountState())
                    // Pastille du bouton compte (#108) : prénom relu quand un compte e-mail ne le connaît pas encore
                    // (lancement, connexion, changement de compte). Un échec garde l'icône personne.
                    val missingName = account.kind == AccountKind.Email && account.displayName == null
                    LaunchedEffect(missingName) { if (missingName) container.accountSession.refresh() }
                    val unsentFlow = remember(container) { container.database.outbox().observeCount() }
                    val unsent by unsentFlow.collectAsState(0)
                    // Menus de l'accueil : seulement pour un compte e-mail (un anonyme n'en a pas), relus à chaque
                    // retour sur l'écran. Sans calendrier, l'accueil commence aux courses.
                    val email = container.gateway != null && account.kind == AccountKind.Email
                    val lifecycle = LocalLifecycleOwner.current.lifecycle
                    // Jour affiché, relu avec les menus : l'app laissée ouverte la nuit ne reste pas sur la veille.
                    var now by remember { mutableStateOf(LocalDateTime.now()) }
                    LaunchedEffect(email, account.email, menus, lifecycle) {
                        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                            now = LocalDateTime.now()
                            // Au retour sur l'écran, puis à chaque descente de la synchronisation.
                            if (email) container.pulls.collect { menus.reload() }
                        }
                    }
                    val home =
                        HomeUi(
                            now = now,
                            menus =
                                if (email && menus.calendars.isNotEmpty()) {
                                    HomeMenusUi(
                                        entries = menus.entries,
                                        calendarId = menus.selectedId,
                                        photosReady = menus.photosReady,
                                        onCook = { cooking = it.id },
                                        onMenus = openMenus,
                                        onDay = { day ->
                                            backStack.openMenuDay(day)
                                        },
                                        onRecipes = { backStack.openRecipes() },
                                    )
                                } else {
                                    null
                                },
                        )
                    ListsRoute(
                        viewModel = model,
                        home = home,
                        // Appui sur une liste, ou liste qui vient d'être créée : voir `openListFromLists`.
                        onOpen = { id -> backStack.openListFromLists(id) },
                        onAbout = { if (backStack.lastOrNull() != Route.About) backStack.add(Route.About) },
                        aboutNeedsAttention = sessionStuck,
                        onMenus = openMenus,
                        account = listsAccount(container, account, unsent, signOut, openSignIn, openAccount),
                        invitations =
                            ListsInvitationsUi(
                                state = invitations,
                                onAccept = invitationsModel::accept,
                                onDecline = invitationsModel::decline,
                                onOpenAll = {
                                    if (backStack.lastOrNull() !=
                                        Route.Invitations
                                    ) {
                                        backStack.add(Route.Invitations)
                                    }
                                },
                                removed = notices.firstNotNullOfOrNull { it as? AccessChange.Removed },
                                onRemovedShown = container.sharingNotices::acknowledge,
                            ),
                    )
                }
                entry<Route.Menus>(clazzContentKey = { it.slot }) { key ->
                    MenusRoute(
                        menus,
                        key.week,
                        MenusNavigation(
                            onBack = { backStack.popIfTop(key.slot) },
                            onDay = { day -> backStack.openMenuDay(day) },
                            onRecipes = { backStack.openRecipes() },
                            onCook = { id -> cooking = id },
                            onOpenList = { id -> backStack.openListFromMenus(id) },
                        ),
                    )
                }
                entry<Route.MenuDay>(clazzContentKey = { it.slot }) { key ->
                    MenuDayRoute(
                        menus,
                        key.day,
                        onBack = { backStack.popIfTop(key.slot) },
                        onCook = { id -> cooking = id },
                    )
                }
                entry<Route.Recipes>(clazzContentKey = { it.slot }) { key ->
                    RecipesRoute(
                        menus,
                        onBack = { backStack.popIfTop(key.slot) },
                        onCook = { id -> cooking = id },
                    )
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
                        onBack = { if (backStack.lastOrNull() == Route.About) backStack.removeLastOrNull() },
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
                    val kind by container.accountKind.kind.collectAsState()
                    // Un compte anonyme n'a pas d'écran Compte : déconnexion réussie, données supprimées, ou pile
                    // restaurée après coup. Retour aux listes.
                    LaunchedEffect(kind) { if (kind != AccountKind.Email) backStack.closeAccount() }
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
                                            onSignIn = openSignIn,
                                            onRetrySwitch = container::retryAccountSwitch,
                                        )
                                    }
                                },
                        )
                    val accountState by accountModel.state.collectAsState()
                    AccountScreen(
                        account = accountState,
                        accountActions = accountModel.actions,
                        onBack = { if (backStack.lastOrNull() == Route.Account) backStack.removeLastOrNull() },
                        accountDeletion = deletionState,
                        accountDeletionActions = deletionModel.actions,
                    )
                }
                entry<Route.SignIn> {
                    val link = remember { container.newAccountLink() }
                    val close = {
                        if (backStack.lastOrNull() == Route.SignIn) backStack.removeLastOrNull()
                        resumeAfterSignIn(container, backStack)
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
                        onBack = { backStack.popIfTop(key.slot) },
                        onStartShopping = { listId -> backStack.openStorePicker(listId) },
                        // Partager demande un compte e-mail : un anonyme se connecte d'abord, puis la feuille s'ouvre.
                        onShare =
                            { listId: String ->
                                if (container.accountKind.kind.value == AccountKind.Email) {
                                    backStack.openShareList(listId)
                                } else {
                                    container.afterSignIn = AfterSignIn.Share(listId)
                                    openSignIn()
                                }
                            }.takeIf { container.gateway != null },
                    )
                }
                entry<Route.ShareList>(clazzContentKey = { it.slot }) { key ->
                    val sharing = container.sharing
                    if (sharing == null) {
                        LaunchedEffect(Unit) { backStack.popIfTop(key.slot) }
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
                            onClose = { backStack.popIfTop(key.slot) },
                            onLeft = { backStack.closeList(key.listId) },
                        )
                    }
                }
                entry<Route.Invitations> {
                    val model = invitationsViewModel(container)
                    ReceivedInvitationsRoute(
                        viewModel = model,
                        onOpenList = { backStack.openAcceptedList(it) },
                        onBack = { if (backStack.lastOrNull() == Route.Invitations) backStack.removeLastOrNull() },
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
                        if (backStack.lastOrNull() is Route.Invitation) backStack.removeLastOrNull()
                    }
                    InvitationLinkRoute(
                        viewModel = model,
                        onOpenList = { listId ->
                            container.forgetInvitation()
                            backStack.openAcceptedList(listId)
                        },
                        // « Changer de compte » : la connexion, puis l'invitation reprend avec le jeton gardé.
                        onSwitchAccount = {
                            container.afterSignIn = AfterSignIn.Invitation
                            backStack.removeAll { it is Route.Invitation }
                            openSignIn()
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
                            backStack.finishStorePicker(key.slot, outcome)?.let(container::offerStoreChoice)
                        },
                        onBack = { backStack.popIfTop(key.slot) },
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
                            onBack = { backStack.popIfTop(key.slot) },
                            onClose = { backStack.popIfTop(key.slot) },
                            onFinished = { summary -> backStack.finishShopping(key.slot, summary) },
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
                    ShoppingSummaryRoute(summary = key.summary, onClose = { backStack.popIfTop(key.slot) })
                }
            },
    )
}

/**
 * Compte, vu de l'écran Listes : bouton compte toujours visible avec un serveur (#108), « Se connecter » ou pastille.
 * Déconnexion en attente de purge : le bouton reste, désactivé, et seul « Réessayer » est proposé (voile de la
 * déconnexion) ; se reconnecter ouvrirait un compte que la purge effacerait.
 */
@Suppress("LongParameterList") // Les sources de l'écran Listes, sans état propre.
private fun listsAccount(
    container: AppContainer,
    account: AccountState,
    unsent: Int,
    signOut: AccountSignOutState,
    openSignIn: () -> Unit,
    openAccount: () -> Unit,
): ListsAccountUi {
    val free = signOut == AccountSignOutState.Idle
    return ListsAccountUi(
        entry = AccountEntry.of(account.kind, account.displayName).takeIf { container.gateway != null },
        displayName = account.displayName,
        entryEnabled = free,
        needsSignIn = account.needsSignIn && free,
        unsentChanges = unsent,
        onSignIn = openSignIn,
        onAccount = openAccount,
        onContinueWithoutAccount = container::continueWithoutAccount,
    )
}

/** « Vos données » (#68) : dans À propos pour un compte anonyme, dans l'écran Compte pour un compte e-mail. */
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
    backStack: MutableList<NavKey>,
) {
    val pending = container.afterSignIn ?: return
    container.afterSignIn = null
    if (container.accountKind.kind.value != AccountKind.Email) return
    when (pending) {
        is AfterSignIn.Share -> backStack.openShareList(pending.listId)
        AfterSignIn.Invitation -> if (container.pendingInvitation != null) backStack.openInvitation()
    }
}

/** Texte d'un échec du partage hors de sa feuille (« Quitter la liste » depuis « Mes listes »). */
private fun sharingErrorText(
    context: Context,
    failure: SharingFailure,
): String =
    context.getString(
        when (failure.kind) {
            InviteErrorKind.Offline -> fr.parcourses.feature.lists.R.string.share_offline
            InviteErrorKind.SignInRequired -> fr.parcourses.feature.lists.R.string.err_sign_in
            else -> fr.parcourses.feature.lists.R.string.share_error
        },
    )

/** Sans Supabase, pas de session : rien à réinitialiser. */
private val NotStuck: StateFlow<Boolean> = MutableStateFlow(false)

/** Sans Supabase, pas de compte e-mail : rien à déconnecter. */
private val NoSignOut: StateFlow<AccountSignOutState> = MutableStateFlow(AccountSignOutState.Idle)
