package fr.parcourses.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.net.toUri
import fr.parcourses.core.designsystem.MarketModal
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * « Agents autorisés » (#158, lot 1) : connecter un agent (Claude, Codex, ChatGPT, autre), puis les agents connectés,
 * révocables. Même structure que la feuille d'iOS (`AgentsSheet`) : la marche à suivre d'un agent remplace la liste,
 * « Retour » (ou le geste retour) y ramène.
 */
@Composable
internal fun AgentsDialog(state: MenusState) {
    // Lus à l'affichage, comme le `.task` d'iOS : relus aussi après une rotation.
    LaunchedEffect(state) { state.loadGrants() }
    val endpoint = state.endpoint
    val client = state.agentClient?.takeIf { endpoint != null }
    MarketModal {
        AlertDialog(
            onDismissRequest = { if (client != null) state.agentClient = null else state.dialog = null },
            title = { Text(client?.title ?: "Agents autorisés") },
            text = {
                LazyColumn {
                    if (client != null && endpoint != null) {
                        agentSteps(client, endpoint)
                    } else {
                        agentList(state)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { state.dialog = null }) { Text("Fermer") } },
            dismissButton =
                if (client != null) {
                    { TextButton(onClick = { state.agentClient = null }) { Text("Retour") } }
                } else {
                    null
                },
        )
    }
}

private fun LazyListScope.agentList(state: MenusState) {
    if (state.endpoint != null) {
        item { AgentHeading("Connecter un agent") }
        items(AgentClient.entries, key = { it.name }) { client ->
            ListItem(
                headlineContent = { Text(client.title) },
                supportingContent = { Text(client.subtitle) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { state.agentClient = client }.testTag(client.testTag),
            )
        }
    }
    item { AgentHeading("Agents connectés") }
    if (state.grantsLoaded && state.grants.isEmpty()) {
        item { Text("Aucun agent connecté pour l’instant.") }
    }
    items(state.grants.distinctBy { it.text("client_id") }, key = { "grant." + it.text("client_id") }) { grant ->
        val scope = rememberCoroutineScope()
        Text(grant.text("client_name").ifBlank { "Agent" })
        TextButton(
            onClick = {
                scope.launch {
                    state.action("agent_revoke", buildJsonObject { put("client_id", grant.text("client_id")) })
                    state.dialog = null
                }
            },
        ) {
            Text("Révoquer")
        }
    }
}

private fun LazyListScope.agentSteps(
    client: AgentClient,
    endpoint: String,
) {
    when (client) {
        AgentClient.Claude -> {
            val url = AgentConnection.claudeURL(endpoint)
            item {
                Text(
                    "Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » " +
                        "et choisissez vos calendriers.",
                )
                val context = LocalContext.current
                Button(onClick = { context.openLink(url) }, modifier = Modifier.testTag(TAG_AGENTS_CLAUDE_OPEN)) {
                    Text("Ajouter à Claude")
                }
                ShareButton("Envoyer le lien vers mon ordinateur", url)
                AgentNote(
                    "Claude Team ou Enterprise : demandez à un propriétaire de l’organisation d’ajouter le " +
                        "connecteur, puis connectez-vous.",
                )
            }
        }

        AgentClient.Codex -> {
            val command = AgentConnection.codexCommand(endpoint)
            item {
                Text("Dans un terminal, sur la machine où tourne Codex (CLI, app ou extension) :")
                Code(command, TAG_AGENTS_CODEX_COMMAND)
                CopyButton("Copier la commande", command, "Commande copiée", TAG_AGENTS_CODEX_COPY)
                ShareButton("Partager la commande", command)
                AgentNote(
                    "Votre navigateur s’ouvre : choisissez vos calendriers dans les 5 minutes. Si le navigateur " +
                        "est sur une autre machine, lancez ensuite « codex mcp login parcourses --no-browser ».",
                )
            }
        }

        AgentClient.ChatGPT -> {
            item {
                Text(
                    "Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Add custom " +
                        "MCP server ». Collez l’adresse ci-dessous et choisissez l’authentification OAuth.",
                )
                Address(endpoint)
                AgentNote(
                    "ChatGPT Business : seuls les administrateurs ajoutent le serveur, puis le partagent aux " +
                        "membres. ChatGPT Pro : lecture seule, l’agent pourra consulter les menus sans les " +
                        "modifier. ChatGPT Free, Go et Plus ne permettent pas encore d’ajouter Parcourses.",
                )
            }
        }

        AgentClient.Other -> {
            item {
                Text("Ajoutez cette adresse comme serveur MCP distant, avec une connexion OAuth.")
                Address(endpoint)
            }
        }
    }
}

@Composable
private fun AgentHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun AgentNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall)
}

/** Commande ou adresse : chasse fixe, sélectionnable, coupée sur plusieurs lignes en grand texte. */
@Composable
private fun Code(
    text: String,
    tag: String,
) {
    SelectionContainer(Modifier.testTag(tag)) { Text(text, fontFamily = FontFamily.Monospace) }
}

@Composable
private fun Address(endpoint: String) {
    AgentHeading("Adresse MCP")
    Code(endpoint, TAG_AGENTS_ENDPOINT)
    CopyButton("Copier l’adresse", endpoint, "Adresse copiée", TAG_AGENTS_ENDPOINT_COPY)
    ShareButton("Partager l’adresse", endpoint)
}

/**
 * Copie dans le presse-papiers, sans marque « sensible » : ni lien ni commande ne portent de secret. La confirmation
 * s'affiche aussi sur Android 13+, où le système en montre déjà une, pour rester identique à iOS.
 */
@Composable
private fun CopyButton(
    label: String,
    text: String,
    done: String,
    tag: String,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by rememberSaveable(text) { mutableStateOf(false) }
    TextButton(
        onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Parcourses", text)))
                copied = true
            }
        },
        modifier = Modifier.testTag(tag),
    ) {
        Text(label)
    }
    if (copied) {
        Text(
            done,
            modifier =
                Modifier
                    .testTag(TAG_AGENTS_COPIED)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Feuille de partage d'Android, comme le `ShareLink` d'iOS. */
@Composable
private fun ShareButton(
    label: String,
    text: String,
) {
    val context = LocalContext.current
    TextButton(
        onClick = {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            context.startActivity(Intent.createChooser(send, label))
        },
    ) {
        Text(label)
    }
}

/** Lien ouvert dans le navigateur ; sans navigateur, rien ne se passe plutôt que de planter. */
private fun Context.openLink(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        // Aucun navigateur : le lien reste partageable par « Envoyer le lien vers mon ordinateur ».
    }
}

internal const val TAG_AGENTS_ENDPOINT = "menusAgentsEndpoint"
internal const val TAG_AGENTS_ENDPOINT_COPY = "agentsEndpointCopy"
internal const val TAG_AGENTS_CLAUDE_OPEN = "agentsClaudeOpen"
internal const val TAG_AGENTS_CODEX_COMMAND = "agentsCodexCommand"
internal const val TAG_AGENTS_CODEX_COPY = "agentsCodexCopy"
internal const val TAG_AGENTS_COPIED = "agentsCopied"
