package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.SharingDecisions
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.model.MenuEntry
import java.time.LocalDateTime

/** Écran Listes branché sur son [ListsViewModel]. */
@Composable
fun ListsRoute(
    viewModel: ListsViewModel,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    onAbout: (() -> Unit)? = null,
    onMenus: (() -> Unit)? = null,
    aboutNeedsAttention: Boolean = false,
    account: ListsAccountUi = ListsAccountUi(),
    invitations: ListsInvitationsUi = ListsInvitationsUi(),
    home: HomeUi = HomeUi(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ListsScreen(
        state = state,
        onOpen = onOpen,
        onCreate = { name -> viewModel.create(name, onCreated = onOpen) },
        onRename = viewModel::rename,
        onDelete = viewModel::delete,
        onDismissError = viewModel::dismissError,
        modifier = modifier,
        onAbout = onAbout,
        onMenus = onMenus,
        aboutNeedsAttention = aboutNeedsAttention,
        account = account,
        invitations = invitations,
        onLeave = viewModel::leave,
        home = home,
    )
}

/**
 * Accueil « Aujourd'hui » (#202 ; Android #226) : en-tête du jour, menus, courses en cours, puis « Mes listes ».
 * [now] : heure de l'affichage, fixée par les tests (`null` : maintenant). [menus] : menus d'un compte e-mail qui a au
 * moins un calendrier ; `null` sinon, et l'accueil commence aux courses.
 */
@Immutable
data class HomeUi(
    val now: LocalDateTime? = null,
    val menus: HomeMenusUi? = null,
)

/**
 * Menus vus de l'accueil : plats du calendrier choisi et renvois vers la recette, les menus et un jour. Tant que
 * [photosReady] est faux, les vignettes montrent l'illustration sans photo : rien n'est décodé sur le fil principal.
 */
@Immutable
data class HomeMenusUi(
    val entries: List<MenuEntry>,
    val calendarId: String?,
    val photosReady: Boolean = true,
    val onCook: (MenuEntry) -> Unit = {},
    val onMenus: () -> Unit = {},
    val onDay: (String) -> Unit = {},
    val onRecipes: () -> Unit = {},
)

/**
 * Partage vu de « Mes listes » (#87, lot 87.6) : invitations reçues, et [removed], une liste qui n'est plus partagée
 * avec moi (message bref, puis [onRemovedShown]).
 */
@Immutable
data class ListsInvitationsUi(
    val state: InvitationsUiState = InvitationsUiState(),
    val onAccept: (fr.parcourses.core.network.dto.ReceivedInvitation) -> Unit = {},
    val onDecline: (fr.parcourses.core.network.dto.ReceivedInvitation) -> Unit = {},
    val onOpenAll: () -> Unit = {},
    val removed: AccessChange.Removed? = null,
    val onRemovedShown: (AccessChange.Removed) -> Unit = {},
)

/** Dialogue ouvert sur l'écran Listes. */
internal sealed interface ListDialog {
    data object Create : ListDialog

    data class Rename(
        val list: ListSummary,
    ) : ListDialog

    /** « Quitter la liste » d'un membre (#87). */
    data class Leave(
        val list: ListSummary,
    ) : ListDialog

    /** Liste visée, `null` pour une création. */
    val target: String?
        get() =
            when (this) {
                Create -> null
                is Rename -> list.id
                is Leave -> list.id
            }
}

private val ListDialogSaver =
    Saver<ListDialog?, List<Any?>>(
        save = { dialog ->
            when (dialog) {
                null -> emptyList()
                ListDialog.Create -> listOf("create")
                is ListDialog.Rename -> listOf("rename") + dialog.list.toSaved()
                is ListDialog.Leave -> listOf("leave") + dialog.list.toSaved()
            }
        },
        restore = { saved ->
            when (saved.firstOrNull()) {
                "create" -> ListDialog.Create
                "rename" -> ListDialog.Rename(saved.toList())
                "leave" -> ListDialog.Leave(saved.toList())
                else -> null
            }
        },
    )

private fun ListSummary.toSaved(): List<Any?> = listOf(id, name, remaining, total, role.wireName, ArrayList(sharedWith))

// Une liste sauvegardée : le type du dialogue, puis ses quatre champs.
private const val SAVED_ID = 1
private const val SAVED_NAME = 2
private const val SAVED_REMAINING = 3
private const val SAVED_TOTAL = 4
private const val SAVED_ROLE = 5
private const val SAVED_SHARED_WITH = 6

@Suppress("UNCHECKED_CAST") // écrit par `toSaved` juste au-dessus
private fun List<Any?>.toList(): ListSummary =
    ListSummary(
        this[SAVED_ID] as String,
        this[SAVED_NAME] as String,
        this[SAVED_REMAINING] as Int,
        this[SAVED_TOTAL] as Int,
        ListRole.fromWire(getOrNull(SAVED_ROLE) as? String) ?: ListRole.Owner,
        (getOrNull(SAVED_SHARED_WITH) as? List<String?>).orEmpty(),
    )

/**
 * Écran Listes : état vide, création, renommage, suppression. Sans état propre hors dialogues. [onAbout] ouvre
 * « À propos » (attribution des données et confidentialité).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen(
    state: ListsUiState,
    onOpen: (String) -> Unit,
    onCreate: (String) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onDelete: (String) -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
    onAbout: (() -> Unit)? = null,
    onMenus: (() -> Unit)? = null,
    aboutNeedsAttention: Boolean = false,
    account: ListsAccountUi = ListsAccountUi(),
    invitations: ListsInvitationsUi = ListsInvitationsUi(),
    onLeave: (String) -> Unit = {},
    home: HomeUi = HomeUi(),
) {
    var dialog by rememberSaveable(stateSaver = ListDialogSaver) { mutableStateOf<ListDialog?>(null) }
    var confirmingAnonymous by rememberSaveable { mutableStateOf(false) }
    // Reprise de compte : la liste visée par un dialogue a changé d'identifiant ou disparu, il se ferme.
    LaunchedEffect(state.lists, state.isLoaded) {
        val target = dialog?.target
        if (state.isLoaded && target != null && state.lists.none { it.id == target }) dialog = null
    }
    val snackbar = removedListMessage(invitations.removed, invitations.onRemovedShown)
    KitchenTheme {
        Scaffold(
            modifier = modifier,
            containerColor = Kitchen.colors.canvas,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = { ListsTopBar(onAbout, aboutNeedsAttention, account, onMenus) },
            bottomBar = { ListsCreateButton { dialog = ListDialog.Create } },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (account.needsSignIn) {
                    SessionLostBanner(onReconnect = account.onSignIn, onAnonymous = { confirmingAnonymous = true })
                }
                HomeBody(
                    state = state,
                    home = home,
                    onOpen = onOpen,
                    onDialog = { dialog = it },
                    onDelete = onDelete,
                    top = { InvitationsEntry(invitations) },
                    canSignIn = account.canSignIn,
                    hasInvitations = invitations.state.invitations.isNotEmpty(),
                )
            }
        }
    }
    if (confirmingAnonymous && account.needsSignIn) {
        ContinueWithoutAccountDialog(
            unsentChanges = account.unsentChanges,
            onConfirm = {
                confirmingAnonymous = false
                account.onContinueWithoutAccount()
            },
            onDismiss = { confirmingAnonymous = false },
        )
    }
    ListDialogs(
        dialog = dialog,
        onClose = { dialog = null },
        onCreate = onCreate,
        onRename = onRename,
        onLeave = onLeave,
    )
    state.errorDetail?.let { ErrorDialog(it, onDismissError) }
}

/** Barre du haut de l'accueil : sans titre (l'en-tête du jour le remplace), compte, menus et À propos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListsTopBar(
    onAbout: (() -> Unit)?,
    needsAttention: Boolean,
    account: ListsAccountUi,
    onMenus: (() -> Unit)?,
) {
    val colors = Kitchen.colors
    TopAppBar(
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = colors.canvas,
                actionIconContentColor = colors.ink,
            ),
        title = {},
        actions = {
            // Toujours visible avec un serveur (#108), avant ⓘ.
            AccountButton(account)
            if (onMenus != null) {
                IconButton(onClick = onMenus, modifier = Modifier.testTag(TAG_MENUS_BUTTON)) {
                    Icon(Icons.Outlined.DateRange, contentDescription = stringResource(R.string.home_menus))
                }
            }
            if (onAbout != null) {
                IconButton(onClick = onAbout, modifier = Modifier.testTag(TAG_ABOUT)) {
                    // Pastille : À propos propose une action (session illisible, #51).
                    val label =
                        stringResource(if (needsAttention) R.string.lists_about_attention else R.string.lists_about)
                    BadgedBox(badge = { if (needsAttention) Badge(Modifier.testTag(TAG_ABOUT_BADGE)) }) {
                        Icon(Icons.Outlined.Info, contentDescription = label)
                    }
                }
            }
        },
    )
}

@Composable
private fun ListDialogs(
    dialog: ListDialog?,
    onClose: () -> Unit,
    onCreate: (String) -> Unit,
    onRename: (id: String, name: String) -> Unit,
    onLeave: (String) -> Unit,
) {
    when (val current = dialog) {
        ListDialog.Create -> {
            NameDialog(
                title = stringResource(R.string.lists_new),
                confirmLabel = stringResource(R.string.lists_create),
                initialName = "",
                onConfirm = {
                    onClose()
                    onCreate(it)
                },
                onDismiss = { onClose() },
            )
        }

        is ListDialog.Rename -> {
            NameDialog(
                title = stringResource(R.string.lists_rename_title),
                confirmLabel = stringResource(R.string.lists_rename),
                initialName = current.list.name,
                onConfirm = {
                    onClose()
                    onRename(current.list.id, it)
                },
                onDismiss = { onClose() },
            )
        }

        is ListDialog.Leave -> {
            LeaveListDialog(current.list, onClose, onLeave)
        }

        null -> {
            Unit
        }
    }
}

@Composable
internal fun ListRow(
    list: ListSummary,
    shape: Shape,
    divider: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onLeave: () -> Unit,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val colors = Kitchen.colors
    val subtitle = subtitle(list)
    val capabilities = SharingDecisions.roleCapabilities(list.role)
    val rowLabel = rowLabel(list, subtitle)
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("$TAG_LIST_ROW.${list.id}")
            .clip(shape)
            .background(colors.card),
    ) {
        if (divider) HorizontalDivider(Modifier.padding(start = TicketDimens.spaceM), color = colors.divider)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .clickable(onClick = onOpen)
                    .padding(start = TicketDimens.spaceM),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(vertical = TicketDimens.spaceXs)
                    .then(
                        if (rowLabel != null) {
                            Modifier.clearAndSetSemantics { contentDescription = rowLabel }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Text(list.name, style = Kitchen.Type.dishName, color = colors.ink)
                Text(subtitle, style = Kitchen.Type.meta, color = colors.inkMuted)
                if (list.isShared) SharingRowBadges(list)
            }
            Box {
                val actions = stringResource(R.string.lists_more_actions, list.name)
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.semantics { contentDescription = actions },
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = null, tint = colors.inkMuted)
                }
                ListRowMenu(
                    expanded = menuOpen,
                    capabilities = capabilities,
                    onDismiss = { menuOpen = false },
                    onRename = onRename,
                    onDelete = onDelete,
                    onLeave = onLeave,
                )
            }
        }
    }
}

@Composable
private fun subtitle(list: ListSummary): String =
    when {
        list.total == 0 -> stringResource(R.string.lists_subtitle_empty)
        list.remaining == 0 -> stringResource(R.string.lists_subtitle_done)
        else -> pluralStringResource(R.plurals.lists_subtitle_remaining, list.remaining, list.remaining)
    }

internal const val TAG_NEW_LIST = "newList"
internal const val TAG_SIGN_IN = "lists-sign-in"
internal const val TAG_ABOUT = "about"
internal const val TAG_ABOUT_BADGE = "about-badge"
internal const val TAG_LISTS = "lists"
internal const val TAG_LIST_ROW = "listRow"
internal const val TAG_MENUS_BUTTON = "menusCalendar"
internal const val TAG_NAME_FIELD = "nameField"
internal const val TAG_CONFIRM_NAME = "confirmName"
internal const val TAG_LEAVE_LIST = "leaveList"
