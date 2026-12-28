package fr.parcourses.feature.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.data.sharing.AccessChange
import fr.parcourses.core.data.sharing.RoleCapabilities
import fr.parcourses.core.data.sharing.SharingDecisions
import fr.parcourses.core.designsystem.FloatingBarsScaffold
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenTheme
import fr.parcourses.core.designsystem.SwipeAction
import fr.parcourses.core.designsystem.SwipeLane
import fr.parcourses.core.designsystem.SwipeLanes
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.model.ListRole
import fr.parcourses.core.model.MenuEntry
import java.time.LocalDateTime

/** Rôle de l'écran des listes dans la racine à onglets (#212). Mêmes noms qu'iOS. */
enum class ListsRole {
    /** Onglet Aujourd'hui : en-tête du jour, menus, courses en cours, puis les listes. */
    Today,

    /** Onglet Listes : le répertoire complet. */
    Lists,
}

/** Écran Listes branché sur son [ListsViewModel]. */
@Composable
fun ListsRoute(
    viewModel: ListsViewModel,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
    role: ListsRole = ListsRole.Today,
    chrome: RootChrome = RootChrome(),
    invitations: ListsInvitationsUi = ListsInvitationsUi(),
    home: HomeUi = HomeUi(),
    onRemoved: (String) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    ListsScreen(
        state = state,
        onOpen = onOpen,
        onCreate = { name -> viewModel.create(name, onCreated = onOpen) },
        onRename = viewModel::rename,
        onDelete = { id -> viewModel.delete(id, onRemoved) },
        onDismissError = viewModel::dismissError,
        modifier = modifier,
        role = role,
        chrome = chrome,
        invitations = invitations,
        onLeave = { id -> viewModel.leave(id, onRemoved) },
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
    /** Plats cuisinés sur ce téléphone : la carte « Aujourd'hui » met en avant le suivant (#392). */
    val cooked: Set<String> = emptySet(),
    val photosReady: Boolean = true,
    val onCook: (MenuEntry) -> Unit = {},
    val onMenus: () -> Unit = {},
    val onDay: (String) -> Unit = {},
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
    /** Signaler et bloquer depuis la carte d'invitation (#173) ; `null` : pas de menu. */
    val moderation: InvitationModeration? = null,
    val onNoticeShown: () -> Unit = {},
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
 * Racine des onglets Aujourd'hui et Listes (#212) : état vide, création, renommage, suppression. Sans état propre hors
 * dialogues. [home] ne sert qu'à Aujourd'hui.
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
    role: ListsRole = ListsRole.Today,
    chrome: RootChrome = RootChrome(),
    invitations: ListsInvitationsUi = ListsInvitationsUi(),
    onLeave: (String) -> Unit = {},
    home: HomeUi = HomeUi(),
) {
    var dialog by rememberSaveable(stateSaver = ListDialogSaver) { mutableStateOf<ListDialog?>(null) }
    // Reprise de compte : la liste visée par un dialogue a changé d'identifiant ou disparu, il se ferme.
    LaunchedEffect(state.lists, state.isLoaded) {
        val target = dialog?.target
        if (state.isLoaded && target != null && state.lists.none { it.id == target }) dialog = null
    }
    val snackbar = removedListMessage(invitations.removed, invitations.onRemovedShown)
    ModerationOutcomeEffect(snackbar, invitations.state.notice, invitations.onNoticeShown)
    KitchenTheme {
        val scroll = rememberLazyListState()
        FloatingBarsScaffold(
            color = Kitchen.colors.canvas,
            scroll = scroll,
            modifier = modifier,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                Column {
                    ListsTopBar(role, chrome)
                    RootChromeBanner(chrome.account)
                }
            },
            bottomBar = { ListsCreateButton { dialog = ListDialog.Create } },
        ) { padding ->
            HomeBody(
                state = state,
                home = home.takeIf { role == ListsRole.Today },
                onOpen = onOpen,
                onDialog = { dialog = it },
                onDelete = onDelete,
                top = { InvitationsEntry(invitations) },
                onSignIn = chrome.account.run { onSignIn.takeIf { canSignIn } },
                hasInvitations = invitations.state.invitations.isNotEmpty(),
                scroll = scroll,
                bars = padding,
            )
        }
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

/** Barre du haut : sans titre sur l'accueil (l'en-tête du jour le remplace), « Mes listes » sinon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListsTopBar(
    role: ListsRole,
    chrome: RootChrome,
) {
    TopAppBar(
        colors = kitchenBarColors(),
        title = {
            if (role == ListsRole.Lists) {
                Text(
                    stringResource(R.string.lists_title),
                    style = Kitchen.Type.dishName,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
        actions = { AccountButton(chrome.account) },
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

/**
 * Ligne de « Mes listes ». Comme sur iOS, ses actions (supprimer, renommer, quitter, selon mon rôle) passent par le
 * balayage vers le début de ligne et par l'appui long, qui ouvre leur menu ; TalkBack les propose aussi, et au clavier,
 * Suppr supprime et la touche Menu ouvre le menu. Carte « Courses en cours » : [laneId] et [tag] propres, et
 * [content] à la place du nom et du sous-titre, avec ses propres marges verticales.
 */
@Composable
internal fun ListRow(
    list: ListSummary,
    shape: Shape,
    divider: Boolean,
    lanes: SwipeLanes,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onLeave: () -> Unit,
    laneId: Any = list.id,
    tag: String = "$TAG_LIST_ROW.${list.id}",
    content: (@Composable () -> Unit)? = null,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val colors = Kitchen.colors
    val subtitle = subtitle(list)
    val capabilities = SharingDecisions.roleCapabilities(list.role)
    val rowLabel = rowLabel(list, subtitle)
    val actions = listActions(capabilities, onRename, onDelete, onLeave)
    val menuLabel = stringResource(R.string.lists_row_menu)
    val vertical = if (content == null) TicketDimens.spaceXs else 0.dp
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clip(shape)
            .background(colors.card),
    ) {
        if (divider) HorizontalDivider(Modifier.padding(start = TicketDimens.spaceM), color = colors.divider)
        Box {
            SwipeLane(laneId, lanes, actions, labelColor = colors.inkMuted) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .background(colors.card)
                            .heightIn(min = 64.dp)
                            // Avant la cible de focus : la touche arrive à la ligne qui a le focus.
                            .onKeyEvent { rowKey(it, capabilities.canDeleteList, onDelete) { menuOpen = true } }
                            .combinedClickable(
                                onLongClick = {
                                    lanes.close()
                                    menuOpen = actions.isNotEmpty()
                                },
                                onLongClickLabel = menuLabel,
                                hapticFeedbackEnabled = true,
                                // Une ligne ouverte se referme d'abord, comme sur iOS.
                                onClick = { if (!lanes.close()) onOpen() },
                            ).semantics {
                                customActions =
                                    actions.map { CustomAccessibilityAction(it.label) { it.perform().let { true } } }
                            }.padding(horizontal = TicketDimens.spaceM, vertical = vertical),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (content != null) content() else ListRowText(list, subtitle, rowLabel)
                }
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

/** Nom, sous-titre et badges ; une liste partagée se lit d'un seul libellé ([rowLabel]). */
@Composable
private fun ListRowText(
    list: ListSummary,
    subtitle: String,
    rowLabel: String?,
) {
    val colors = Kitchen.colors
    val label = if (rowLabel != null) Modifier.clearAndSetSemantics { contentDescription = rowLabel } else Modifier
    Column(label) {
        Text(list.name, style = Kitchen.Type.dishName, color = colors.ink)
        Text(subtitle, style = Kitchen.Type.meta, color = colors.inkMuted)
        if (list.isShared) SharingRowBadges(list)
    }
}

/** Actions du balayage, dans l'ordre d'iOS : la première au bord de l'écran. */
@Composable
private fun listActions(
    capabilities: RoleCapabilities,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onLeave: () -> Unit,
): List<SwipeAction> {
    val colors = Kitchen.colors
    return buildList {
        if (capabilities.canDeleteList) {
            add(
                SwipeAction(
                    stringResource(R.string.lists_delete),
                    Icons.Default.Delete,
                    colors.accent,
                    colors.onAccent,
                    onDelete,
                ),
            )
        }
        if (capabilities.canRenameList) {
            add(
                SwipeAction(
                    stringResource(R.string.lists_rename),
                    Icons.Default.Edit,
                    colors.inkMuted,
                    colors.card,
                    onRename,
                ),
            )
        }
        if (capabilities.canLeave) {
            val leave = stringResource(R.string.lists_leave)
            add(SwipeAction(leave, Icons.AutoMirrored.Filled.ExitToApp, colors.accent, colors.onAccent, onLeave))
        }
    }
}

/**
 * Clavier : Suppr supprime la liste si mon rôle le permet, la touche Menu ouvre le menu. Pas le retour arrière : une
 * liste entière partirait d'une frappe destinée à un champ.
 */
private fun rowKey(
    event: KeyEvent,
    canDelete: Boolean,
    onDelete: () -> Unit,
    onMenu: () -> Unit,
): Boolean {
    if (event.type != KeyEventType.KeyUp) return false
    return when {
        canDelete && event.key == Key.Delete -> true.also { onDelete() }
        event.key == Key.Menu || (event.isShiftPressed && event.key == Key.F10) -> true.also { onMenu() }
        else -> false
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
internal const val TAG_LISTS = "lists"
internal const val TAG_LISTS_SIGN_IN = "lists-empty-sign-in"
internal const val TAG_LIST_ROW = "listRow"
internal const val TAG_NAME_FIELD = "nameField"
internal const val TAG_CONFIRM_NAME = "confirmName"
internal const val TAG_LEAVE_LIST = "leaveList"
