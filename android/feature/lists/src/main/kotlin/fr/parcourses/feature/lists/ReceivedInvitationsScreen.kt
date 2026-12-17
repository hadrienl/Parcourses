package fr.parcourses.feature.lists

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.parcourses.core.designsystem.ListSurface
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.network.dto.ReceivedInvitation

// Invitations reçues (#87 §9.5, maquette §5) et invitation d'un compte anonyme.

/**
 * « Invitations (n) » : une carte par invitation, tirer pour relire. [accountEmail] : adresse citée quand il n'y en a
 * aucune.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceivedInvitationsScreen(
    state: InvitationsUiState,
    onAccept: (ReceivedInvitation) -> Unit,
    onDecline: (ReceivedInvitation) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onRefresh: () -> Unit = {},
    accountEmail: String? = null,
) {
    ListSurface {
        val count = state.invitations.size
        val title =
            if (count == 0) {
                stringResource(R.string.inv_title)
            } else {
                pluralStringResource(R.plurals.inv_entry, count, count)
            }
        Scaffold(
            modifier = modifier,
            containerColor = Ticket.colors.desk,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Ticket.colors.desk),
                    title = { Text(title, modifier = Modifier.semantics { heading() }) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.sharing_close))
                        }
                    },
                )
            },
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = state.refreshing || (state.loading && !state.isLoaded),
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TicketDimens.spaceL)) {
                    items(state.invitations, key = { it.id.toString() }) { invitation ->
                        InvitationItem(invitation, state, onAccept, onDecline, stringResource(R.string.inv_sheet))
                    }
                    if (count == 0 && state.isLoaded) item { NoInvitation(accountEmail) }
                    if (count == 0 && !state.isLoaded && !state.loading) item { UnreadInvitations(onRefresh) }
                }
            }
        }
    }
}

/** Aucune invitation : celle qu'on attend vise peut-être une autre adresse. Mêmes textes qu'iOS. */
@Composable
private fun NoInvitation(email: String?) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(TicketDimens.spaceM)
            .semantics(mergeDescendants = true) {}
            .testTag(TAG_INVITATIONS_EMPTY),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
    ) {
        Text(
            if (email == null) stringResource(R.string.inv_none) else stringResource(R.string.inv_none_for, email),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
            color = Ticket.colors.ink,
        )
        Text(
            stringResource(R.string.inv_none_body),
            style = MaterialTheme.typography.bodyMedium,
            color = Ticket.colors.inkMuted,
        )
    }
}

/** Aucune lecture n'a abouti : on ne dit pas « aucune invitation ». */
@Composable
private fun UnreadInvitations(onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(TicketDimens.spaceM).testTag(TAG_INVITATIONS_UNREAD),
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Text(
            stringResource(R.string.inv_unread),
            style = MaterialTheme.typography.bodyLarge,
            color = Ticket.colors.ink,
        )
        FilledTonalButton(onClick = onRetry, modifier = Modifier.heightIn(min = TicketDimens.touchMin)) {
            Text(stringResource(R.string.sharing_retry))
        }
    }
}

internal const val TAG_INVITATIONS_EMPTY = "invitations-empty"
internal const val TAG_INVITATIONS_UNREAD = "invitations-unread"

/** Compte anonyme, « Mes listes » : l'invitation se retrouve après la connexion avec l'adresse qui l'a reçue. */
@Composable
internal fun AnonymousInvitationHint(onSignIn: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(TicketDimens.spaceL).testTag(TAG_INVITATION_ANON),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
    ) {
        Icon(
            Icons.Default.Email,
            contentDescription = null,
            tint = Ticket.colors.inkMuted,
            modifier = Modifier.size(32.dp),
        )
        Text(
            stringResource(R.string.inv_anon_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = Ticket.colors.ink,
            textAlign = TextAlign.Center,
        )
        FilledTonalButton(onClick = onSignIn, modifier = Modifier.heightIn(min = TicketDimens.touchMin)) {
            Text(stringResource(R.string.lists_sign_in))
        }
    }
}
