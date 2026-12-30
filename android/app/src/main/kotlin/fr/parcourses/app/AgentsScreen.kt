package fr.parcourses.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import fr.parcourses.core.data.account.AccountState
import fr.parcourses.core.data.sync.AccountKind
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.KitchenIcons
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.designsystem.TicketDimens
import fr.parcourses.core.designsystem.isLargeText
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * « Connexion agents » (#158, #336) : connecter un agent (Claude, Grok, ChatGPT, autre), approuver une connexion lancée
 * sur un autre appareil (#333), puis les agents connectés, révocables. Sans session, la liste ne peut pas se lire :
 * elle est absente. iOS : `AgentsSheet`. [pairing] : une demande est affichée ; ses agents sont relus après elle.
 */
@Composable
internal fun AgentsScreen(
    state: MenusState,
    account: AccountState,
    links: AgentsLinks,
    onBack: () -> Unit,
    sessionLost: SessionLostActions = SessionLostActions(),
    pairing: Boolean = false,
) {
    val connected = account.kind == AccountKind.Email && !account.needsSignIn
    // Lus à l'affichage : relus aussi après une rotation, ou au retour de la création d'un jeton.
    LaunchedEffect(state, connected, pairing) { if (connected && !pairing) state.loadGrants() }
    AccountPage(stringResource(R.string.account_agents), onBack) {
        SessionLostBanner(account, sessionLost)
        if (account.kind != AccountKind.Email) {
            InfoCard {
                InfoParagraph("Connectez-vous avec votre compte e-mail pour autoriser un agent.")
                ActionRow(
                    stringResource(R.string.account_sign_in),
                    links.onSignIn,
                    Modifier.testTag(TAG_AGENTS_SIGN_IN),
                    icon = KitchenIcons.account,
                )
            }
        }
        if (state.endpoint != null) {
            InfoSection("Connecter un agent", footer = AGENTS_GUIDE_NOTE) {
                AgentClient.entries.forEach { client ->
                    LinkRow(
                        client.title,
                        { links.onClient(client) },
                        Modifier.testTag(client.testTag),
                        value = client.subtitle,
                    )
                }
            }
        }
        InfoSection(footer = AGENTS_APPROVE_NOTE) {
            LinkRow("Approuver une connexion", links.onCode, Modifier.testTag("agentsApprove"))
        }
        if (connected) ConnectedAgents(state)
    }
}

/** Une ligne par agent : ses jetons et ses connexions se retirent ensemble. */
@Composable
private fun ConnectedAgents(state: MenusState) {
    val scope = rememberCoroutineScope()
    var failure by remember(state) { mutableStateOf<String?>(null) }
    // Pendant « Réessayer », la section reste en place.
    var retrying by remember(state) { mutableStateOf(false) }
    if (!state.grantsLoaded && !state.grantsFailed && !retrying) return
    InfoSection("Agents connectés") {
        failure?.let { Announcement(it) }
        if (retrying) {
            Announcement("Chargement…")
        } else if (state.grantsFailed) {
            Announcement("Impossible de lire les agents connectés. Vérifiez la connexion.")
            ActionRow(
                stringResource(R.string.account_retry),
                {
                    scope.launch {
                        retrying = true
                        try {
                            state.loadGrants()
                        } finally {
                            retrying = false
                        }
                    }
                },
                Modifier.testTag(TAG_AGENTS_RETRY),
            )
        } else if (state.grants.isEmpty()) {
            InfoParagraph("Aucun agent connecté pour l’instant.")
        }
        state.grants.distinctBy { it.text("client_id") }.forEach { grant ->
            GrantRow(grant, enabled = !state.busy) {
                scope.launch {
                    failure = null
                    if (!state.revoke(grant.text("client_id"))) {
                        // Dit ici, là où l'action a échoué, et non dans Menus.
                        failure = state.error
                        state.error = null
                    }
                }
            }
        }
    }
}

/** Agent connecté ; « Révoquer » passe sous son texte en très grand texte. */
@Composable
private fun GrantRow(
    grant: JsonObject,
    enabled: Boolean,
    onRevoke: () -> Unit,
) {
    val name = grant.text("client_name").ifBlank { "Agent" }
    val details: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.semantics(mergeDescendants = true) {}) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = Kitchen.colors.ink)
            if (grant.text("kind") == "token") {
                AgentNote("Jeton ${grant.text("hint")}")
                AgentNote(if (grant.flag("expired")) "Expiré" else "Expire le ${agentDate(grant.text("expires_at"))}")
                val lastUsed = grant.text("last_used_at")
                AgentNote(
                    if (lastUsed.isBlank()) "Jamais utilisé" else "Dernière utilisation le ${agentDate(lastUsed)}",
                )
            }
        }
    }
    val revoke: @Composable () -> Unit = {
        TextButton(
            onClick = onRevoke,
            enabled = enabled,
            modifier =
                Modifier
                    .heightIn(min = TicketDimens.touchMin)
                    .semantics { contentDescription = "Révoquer $name" },
        ) { Text("Révoquer", color = Ticket.colors.destructive) }
    }
    val padding =
        Modifier.fillMaxWidth().padding(
            start = TicketDimens.spaceM,
            end = TicketDimens.spaceXs,
            top = 4.dp,
            bottom = 4.dp,
        )
    if (isLargeText()) {
        Column(padding) {
            details(Modifier)
            revoke()
        }
    } else {
        Row(
            padding.heightIn(min = TicketDimens.rowMin),
            horizontalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            details(Modifier.weight(1f))
            revoke()
        }
    }
}

/** Message d'échec, annoncé à son apparition. */
@Composable
private fun Announcement(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = Kitchen.colors.ink,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = TicketDimens.spaceM, vertical = 2.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

internal const val TAG_AGENTS_ENDPOINT = "menusAgentsEndpoint"
internal const val TAG_AGENTS_ENDPOINT_COPY = "agentsEndpointCopy"
internal const val TAG_AGENTS_CLAUDE_OPEN = "agentsClaudeOpen"
internal const val TAG_AGENTS_ACCOUNT_NOTICE = "agentsAccountNotice"
internal const val TAG_AGENTS_UNCONNECTED = "agentsUnconnected"
internal const val TAG_AGENTS_COPIED = "agentsCopied"
internal const val TAG_AGENTS_CREATE_TOKEN = "agentsCreateToken"
internal const val TAG_AGENTS_SIGN_IN = "agentsSignIn"
internal const val TAG_AGENTS_RETRY = "agentsRetry"

/** Les pas à pas des pages d’agent (#385). */
internal const val AGENTS_GUIDE_NOTE = "Claude, Grok et ChatGPT ont chacun leur pas à pas."

/** À quoi sert « Approuver une connexion » (#333). */
internal const val AGENTS_APPROVE_NOTE =
    "Vous connectez un agent sur un autre appareil ? Saisissez ici le code affiché sur sa page de connexion."
