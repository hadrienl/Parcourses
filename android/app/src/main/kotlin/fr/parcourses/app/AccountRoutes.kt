package fr.parcourses.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import fr.parcourses.core.data.account.AccountLink
import fr.parcourses.core.data.account.AccountLinkPhase
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.feature.lists.ListsAccountUi
import fr.parcourses.feature.lists.RootChrome
import kotlinx.coroutines.flow.StateFlow

/** Vue Compte et ses pages (#336). [sessionStuck] : clé de session illisible (#51). */
@Suppress("LongMethod") // Une entrée par page.
internal fun EntryProviderScope<NavKey>.accountEntries(
    container: AppContainer,
    navigation: AppNavigation,
    menus: MenusState,
    chrome: RootChrome,
    sessionStuck: StateFlow<Boolean>,
) {
    val sessionLost = chrome.account.sessionLostActions
    entry<Route.Account> { AccountRoute(container, navigation, sessionLost, sessionStuck) }
    entry<Route.UserConnection>(clazzContentKey = { USER_CONNECTION_ENTRY }) { key ->
        UserConnectionRoute(container, navigation, key, chrome.account, sessionStuck)
    }
    entry<Route.Agents> {
        val account by container.accountSession.state.collectAsState(container.accountSession.current)
        val pairing by container.pendingPairing.collectAsState()
        AgentsScreen(
            menus,
            account,
            AgentsLinks(
                onClient = {
                    if (navigation.current == Route.Agents) {
                        navigation.failedVideo = null
                        navigation.present(Route.AgentSteps(it))
                    }
                },
                onCode = { if (navigation.current == Route.Agents) navigation.present(Route.AgentCode) },
                onSignIn = { navigation.signIn(container) },
            ),
            onBack = { navigation.close(Route.Agents) },
            sessionLost = sessionLost,
            pairing = pairing != null,
        )
    }
    entry<Route.AgentSteps> { key ->
        val online by container.isOnline.collectAsState()
        val account by container.accountSession.state.collectAsState(container.accountSession.current)
        val pairing by container.pendingPairing.collectAsState()
        val connected = account.kind == AccountKind.Email && !account.needsSignIn
        val claude = rememberClaudeReturn(menus, connected, pairing != null)
        WithEndpoint(menus, navigation, key) { endpoint ->
            AgentStepsScreen(
                key.client,
                endpoint,
                onToken = { if (navigation.current == key) navigation.present(Route.AgentToken(key.client)) },
                onBack = { navigation.close(key) },
                video =
                    when {
                        !online -> AgentVideoStatus.Offline
                        navigation.failedVideo == key.client -> AgentVideoStatus.Failed
                        else -> AgentVideoStatus.Available
                    },
                onVideo = {
                    if (navigation.current == key) {
                        navigation.failedVideo = null
                        navigation.present(Route.AgentVideo(key.client))
                    }
                },
                claude = claude,
            )
        }
    }
    entry<Route.AgentVideo> { key ->
        val video = key.client.guide.video
        if (video == null) {
            LaunchedEffect(Unit) { navigation.close(key) }
        } else {
            AgentVideoScreen(
                key.client,
                video,
                onClose = { navigation.close(key) },
                onFailed = {
                    if (navigation.current == key) {
                        navigation.failedVideo = key.client
                        navigation.close(key)
                    }
                },
            )
        }
    }
    entry<Route.AgentToken> { key ->
        WithEndpoint(menus, navigation, key) { endpoint ->
            AgentTokenScreen(key.client, endpoint, menus, onBack = { navigation.close(key) })
        }
    }
    entry<Route.AgentCode> {
        AgentCodeScreen(
            // La racine présente la demande, par-dessus « Connexion agents ».
            onSubmit = { secret ->
                navigation.close(Route.AgentCode)
                container.offerPairing(secret)
            },
            onBack = { navigation.close(Route.AgentCode) },
        )
    }
    entry<Route.RecipeTimers> { RecipeAlarmSettingsRoute(onBack = { navigation.close(Route.RecipeTimers) }) }
    entry<Route.About> { AboutRoute(container, navigation) }
}

/** Page [route] de la vue Compte. Un double appui ne l'empile pas deux fois, ni une autre par-dessus. */
internal fun AppNavigation.openAccountPage(route: NavKey) {
    if (current == Route.Account) present(route)
}

/** Retour depuis [route] : sans effet si elle n'est déjà plus affichée (double appui). */
internal fun AppNavigation.close(route: NavKey) {
    if (current == route) back()
}

/** Page d'agent restaurée sans serveur (autre build) : elle se ferme. */
@Composable
private fun WithEndpoint(
    menus: MenusState,
    navigation: AppNavigation,
    route: NavKey,
    content: @Composable (String) -> Unit,
) {
    val endpoint = menus.endpoint
    if (endpoint == null) LaunchedEffect(Unit) { navigation.close(route) } else content(endpoint)
}

private val ListsAccountUi.sessionLostActions
    get() = SessionLostActions(unsentChanges, onSignIn, onContinueWithoutAccount)

@Composable
private fun accountViewModel(container: AppContainer): AccountViewModel =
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

@Composable
internal fun AccountRoute(
    container: AppContainer,
    navigation: AppNavigation,
    sessionLost: SessionLostActions,
    sessionStuck: StateFlow<Boolean>,
) {
    val account = accountViewModel(container)
    val state by account.state.collectAsState()
    LaunchedEffect(account) { account.refresh() }
    val reset: SessionResetViewModel =
        viewModel(
            factory = viewModelFactory { initializer { SessionResetViewModel(sessionStuck, container::resetSession) } },
        )
    val resetState by reset.state.collectAsState()
    OnLeave(navigation, Route.Account) { reset.actions.onDismiss() }
    AccountScreen(
        state,
        AccountLinks(
            server = container.gateway != null,
            onUserConnection = { if (navigation.current == Route.Account) navigation.openUserConnection(container) },
            onAgents = { navigation.openAccountPage(Route.Agents) },
            onRecipeTimers = { navigation.openAccountPage(Route.RecipeTimers) },
            onAbout = { navigation.openAccountPage(Route.About) },
        ),
        onBack = { navigation.close(Route.Account) },
        onRetrySwitch = account.actions.onRetrySwitch,
        sessionLost = sessionLost,
        sessionReset = resetState,
        sessionResetActions = reset.actions,
    )
}

@Composable
private fun UserConnectionRoute(
    container: AppContainer,
    navigation: AppNavigation,
    route: Route.UserConnection,
    root: ListsAccountUi,
    sessionStuck: StateFlow<Boolean>,
) {
    val account = accountViewModel(container)
    val state by account.state.collectAsState()
    LaunchedEffect(account) { account.refresh() }
    val deletion = accountDeletionViewModel(container)
    val deletionState by deletion.state.collectAsState()
    LaunchedEffect(deletion, state.account) { deletion.refreshScope() }
    val stuck by sessionStuck.collectAsState()
    OnLeave(navigation, route) {
        account.leave()
        deletion.actions.onDismiss()
    }
    UserConnectionScreen(
        state,
        account.actions,
        onBack = { if (navigation.current is Route.UserConnection) navigation.back(container) },
        form = userConnectionForm(container, navigation, route.context, root.entryEnabled),
        sessionLost = root.sessionLostActions,
        sessionStuck = stuck,
        accountDeletion = deletionState,
        accountDeletionActions = deletion.actions,
    )
}

/**
 * Formulaire d'un compte anonyme ; `null` avec un compte e-mail, ou sans serveur. Le compte devient un compte e-mail
 * dès le code accepté : le formulaire reste jusqu'à la fin du rapprochement.
 */
@Composable
private fun userConnectionForm(
    container: AppContainer,
    navigation: AppNavigation,
    context: SignInContext,
    enabled: Boolean,
): UserConnectionForm? {
    val kind by container.accountKind.kind.collectAsState()
    var started by rememberSaveable { mutableStateOf(false) }
    val anonymous = kind != AccountKind.Email
    LaunchedEffect(anonymous) { if (anonymous) started = true }
    val link = remember { container.newAccountLink() }
    if (link == null || !(anonymous || started)) return null
    return linkForm(link, container, navigation, context, enabled).takeIf {
        anonymous || it.state.link.phase != AccountLinkPhase.EnterEmail
    }
}

@Composable
private fun linkForm(
    link: AccountLink,
    container: AppContainer,
    navigation: AppNavigation,
    context: SignInContext,
    enabled: Boolean,
): UserConnectionForm {
    val model: AccountLinkViewModel =
        viewModel(factory = viewModelFactory { initializer { AccountLinkViewModel(link) } })
    val state by model.state.collectAsState()
    val invitation by container.pendingInvitation.collectAsState()
    var typed by remember { mutableStateOf(false) }
    val underWay = state.link.phase != AccountLinkPhase.EnterEmail
    DisposableEffect(typed, underWay) {
        navigation.holdsUserConnection = typed || underWay
        onDispose { navigation.holdsUserConnection = false }
    }
    return UserConnectionForm(
        state,
        model.actions,
        context,
        // Processus relancé : la route est restaurée, pas le jeton.
        invitationLost = invitation == null,
        enabled = enabled,
        onTyped = { typed = it },
        onDone = { navigation.closeSignIn(container) },
        onShowLists = { navigation.closeSignIn(container, showsLists = true) },
    )
}

/** Une seule page, quelle que soit sa raison : modèle et étape du code restent. */
private const val USER_CONNECTION_ENTRY = "user-connection"
