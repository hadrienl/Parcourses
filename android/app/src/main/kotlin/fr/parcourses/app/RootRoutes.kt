package fr.parcourses.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.NavKey
import fr.parcourses.core.data.account.AccountEntry
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.InviteErrorKind
import fr.parcourses.core.data.sharing.SharingFailure
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.feature.lists.HomeMenusUi
import fr.parcourses.feature.lists.HomeUi
import fr.parcourses.feature.lists.InvitationsViewModel
import fr.parcourses.feature.lists.ListsAccountUi
import fr.parcourses.feature.lists.ListsInvitationsUi
import fr.parcourses.feature.lists.ListsRole
import fr.parcourses.feature.lists.ListsRoute
import fr.parcourses.feature.lists.ListsViewModel
import fr.parcourses.feature.lists.RootChrome
import java.time.LocalDate
import java.time.LocalDateTime

// Racines des onglets Aujourd'hui et Listes, et ce que les racines partagent (#212).

/** Aujourd'hui : en-tête du jour, menus, courses en cours et listes. Tout s'ouvre dans l'onglet concerné. */
@Composable
internal fun TodayRoute(
    container: AppContainer,
    navigation: AppNavigation,
    menus: MenusState,
    invitations: InvitationsViewModel,
    chrome: RootChrome,
) {
    val email = chrome.account.entry is AccountEntry.Account
    // Menus d'un compte e-mail (un anonyme n'en a pas), relus à chaque retour sur l'écran. Jour affiché relu avec eux :
    // l'app laissée ouverte la nuit ne reste pas sur la veille. Autre compte : [menus] est neuf, la relecture repart.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(email, menus, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            now = LocalDateTime.now()
            // Au retour sur l'écran, puis à chaque descente de la synchronisation.
            if (email) container.pulls.collect { menus.reload() }
        }
    }
    // Double appui : le second arrive quand l'accueil n'est déjà plus affiché.
    val ifShown = { open: () -> Unit -> if (navigation.current == Route.Today) open() }
    val home =
        HomeMenusUi(
            entries = menus.entries,
            calendarId = menus.selectedId,
            cooked = menus.cooked,
            photosReady = menus.photosReady,
            onCook = { ifShown { navigation.cook(it) } },
            onMenus = { ifShown { navigation.openWeek(LocalDate.now()) } },
            onDay = { day -> ifShown { navigation.openDay(day) } },
        ).takeIf { email && menus.calendars.isNotEmpty() }
    ListsTab(container, navigation, ListsRole.Today, invitations, chrome, HomeUi(now = now, menus = home))
}

/** Liste des listes, sous l'accueil ou seule dans l'onglet Listes ([role]). Une liste s'ouvre dans l'onglet Listes. */
@Composable
internal fun ListsTab(
    container: AppContainer,
    navigation: AppNavigation,
    role: ListsRole,
    invitations: InvitationsViewModel,
    chrome: RootChrome,
    home: HomeUi = HomeUi(),
) {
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
    val received by invitations.uiState.collectAsState()
    val notices by container.sharingNotices.notices.collectAsState()
    val root: NavKey = if (role == ListsRole.Today) Route.Today else Route.Lists
    // Seulement depuis sa racine : un double appui, ou une liste créée après qu'on a quitté l'écran, n'ouvre rien
    // (#54).
    val ifShown = { open: () -> Unit -> if (navigation.current == root) open() }
    ListsRoute(
        viewModel = model,
        role = role,
        home = home,
        chrome = chrome,
        onOpen = { id -> ifShown { navigation.openList(id) } },
        // Supprimée depuis Aujourd'hui, la liste peut être ouverte dans Listes.
        onRemoved = { id -> navigation.lists.closeList(id) },
        invitations =
            ListsInvitationsUi(
                state = received,
                onAccept = invitations::accept,
                onDecline = invitations::decline,
                onOpenAll = { ifShown { navigation.openInvitations() } },
                removed = notices.firstNotNullOfOrNull { it as? AccessChange.Removed },
                onRemovedShown = container.sharingNotices::acknowledge,
                moderation = invitations.moderationActions,
                onNoticeShown = invitations::noticeShown,
            ),
    )
}

/**
 * Pastille du compte, en tête des quatre racines : elle ouvre la vue Compte, avec ou sans compte e-mail ou serveur,
 * car « À propos » n'est que là. [sessionStuck] : elle porte un point (#51). Déconnexion en attente de purge : les
 * boutons de connexion sont désactivés ; se reconnecter ouvrirait un compte que la purge effacerait.
 */
@Composable
internal fun rememberRootChrome(
    container: AppContainer,
    navigation: AppNavigation,
    signOut: AccountSignOutState,
    sessionStuck: Boolean,
): RootChrome {
    val account by container.accountSession.state.collectAsState(container.accountSession.current)
    // Prénom relu quand un compte e-mail ne le connaît pas encore (lancement, connexion, changement de compte). Un
    // échec garde l'icône personne.
    val missingName = account.kind == AccountKind.Email && account.displayName == null
    LaunchedEffect(missingName) { if (missingName) container.accountSession.refresh() }
    val unsentFlow = remember(container) { container.database.outbox().observeCount() }
    val unsent by unsentFlow.collectAsState(0)
    val free = signOut == AccountSignOutState.Idle
    return RootChrome(
        account =
            ListsAccountUi(
                entry = AccountEntry.of(account.kind, account.displayName).takeIf { container.gateway != null },
                displayName = account.displayName,
                entryEnabled = free,
                needsSignIn = account.needsSignIn && free,
                suspended = account.suspended,
                needsAttention = sessionStuck,
                unsentChanges = unsent,
                onSignIn = { navigation.signIn(container) },
                onAccount = navigation::openAccount,
                onContinueWithoutAccount = container::continueWithoutAccount,
            ),
    )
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
