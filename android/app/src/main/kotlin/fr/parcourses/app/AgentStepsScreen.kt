package fr.parcourses.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.launch

/** Marche à suivre de [client] ; son titre est celui de la page. */
@Composable
internal fun AgentStepsScreen(
    client: AgentClient,
    endpoint: String,
    onToken: () -> Unit,
    onBack: () -> Unit,
) = AccountPage(client.title, onBack) {
    when (client) {
        AgentClient.Claude -> {
            val url = AgentConnection.claudeURL(endpoint)
            val context = LocalContext.current
            InfoCard {
                InfoParagraph(
                    "Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » " +
                        "et choisissez vos calendriers.",
                )
            }
            InfoSection(
                footer =
                    "Claude Team ou Enterprise : demandez à un propriétaire de l’organisation d’ajouter le " +
                        "connecteur, puis connectez-vous.",
            ) {
                ActionRow("Ajouter à Claude", { context.openLink(url) }, Modifier.testTag(TAG_AGENTS_CLAUDE_OPEN))
                ShareRow("Envoyer le lien vers mon ordinateur", url)
                LinkRow("Utiliser un jeton à la place", onToken, Modifier.testTag(TAG_AGENTS_CREATE_TOKEN))
            }
        }

        AgentClient.Grok -> {
            InfoCard {
                InfoParagraph(
                    "Sur grok.com/connectors : « New Connector », puis « Custom ». Collez l’adresse ci-dessous, puis " +
                        "connectez-vous à Parcourses et choisissez vos calendriers.",
                )
            }
            AddressSection(
                endpoint,
                "Grok Business ou Enterprise : un administrateur de l’équipe doit d’abord ajouter le connecteur.",
            )
        }

        AgentClient.ChatGPT -> {
            InfoCard {
                InfoParagraph(
                    "Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Add custom " +
                        "MCP server ». Collez l’adresse ci-dessous et choisissez l’authentification OAuth.",
                )
            }
            AddressSection(
                endpoint,
                "ChatGPT Business : seuls les administrateurs ajoutent le serveur, puis le partagent aux " +
                    "membres. ChatGPT Pro : lecture seule, l’agent pourra consulter les menus sans les " +
                    "modifier. ChatGPT Free, Go et Plus ne permettent pas encore d’ajouter Parcourses.",
            )
        }

        AgentClient.Other -> {
            InfoCard { InfoParagraph("Ajoutez cette adresse comme serveur MCP distant, avec une connexion OAuth.") }
            AddressSection(endpoint)
            InfoCard { LinkRow("Créer un jeton", onToken, Modifier.testTag(TAG_AGENTS_CREATE_TOKEN)) }
        }
    }
}

/** Création d'un jeton pour [client]. Le jeton créé n'est montré qu'ici : quitter la page l'oublie. */
@Composable
internal fun AgentTokenScreen(
    client: AgentClient,
    endpoint: String,
    state: MenusState,
    onBack: () -> Unit,
) {
    var created by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    // Créé en bas du formulaire : sans remonter, le jeton resterait caché sous la barre du haut.
    LaunchedEffect(created) { if (created) scroll.scrollTo(0) }
    AccountPage(if (created) "Jeton créé" else "Créer un jeton", onBack, scroll = scroll) {
        InfoCard {
            Column(
                Modifier.padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
                verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceXs),
            ) { AgentTokenDetail(client, endpoint, state) { created = true } }
        }
    }
}

/** « Saisir un code » : approuver une connexion lancée sur un autre appareil. */
@Composable
internal fun AgentCodeScreen(
    onSubmit: (PairingSecret) -> Unit,
    onBack: () -> Unit,
) = AccountPage("Saisir un code", onBack) {
    InfoSection(footer = "Le code est affiché par la page de connexion ouverte par votre agent.") {
        Column(
            Modifier.padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs),
            verticalArrangement = Arrangement.spacedBy(TicketDimens.spaceS),
        ) { PairingCodeEntry(onSubmit) }
    }
}

@Composable
internal fun AgentHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
internal fun AgentNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall)
}

/** Adresse du serveur MCP : chasse fixe, sélectionnable, coupée sur plusieurs lignes en grand texte. */
@Composable
private fun AddressSection(
    endpoint: String,
    note: String? = null,
) = InfoSection("Adresse MCP", footer = note) {
    SelectionContainer {
        Text(
            endpoint,
            fontFamily = FontFamily.Monospace,
            color = Kitchen.colors.ink,
            modifier =
                Modifier
                    .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
                    .testTag(TAG_AGENTS_ENDPOINT),
        )
    }
    CopyRow("Copier l’adresse", endpoint, "Adresse copiée", TAG_AGENTS_ENDPOINT_COPY)
    ShareRow("Partager l’adresse", endpoint)
}

/**
 * Copie dans le presse-papiers, sans marque « sensible » : ni lien ni adresse ne portent de secret. La confirmation
 * s'affiche aussi sur Android 13+, où le système en montre déjà une, pour rester identique à iOS.
 */
@Composable
private fun CopyRow(
    label: String,
    text: String,
    done: String,
    tag: String,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by rememberSaveable(text) { mutableStateOf(false) }
    ActionRow(
        label,
        onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Parcourses", text)))
                copied = true
            }
        },
        modifier = Modifier.testTag(tag),
    )
    if (copied) {
        Text(
            done,
            color = Kitchen.colors.ink,
            modifier =
                Modifier
                    .padding(horizontal = TicketDimens.spaceM, vertical = TicketDimens.spaceXs)
                    .testTag(TAG_AGENTS_COPIED)
                    .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Feuille de partage d'Android, comme le `ShareLink` d'iOS. */
@Composable
internal fun ShareButton(
    label: String,
    text: String,
) {
    val context = LocalContext.current
    TextButton(onClick = { context.share(label, text) }) { Text(label) }
}

@Composable
private fun ShareRow(
    label: String,
    text: String,
) {
    val context = LocalContext.current
    ActionRow(label, onClick = { context.share(label, text) })
}

private fun Context.share(
    label: String,
    text: String,
) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, label))
}

/** Lien ouvert dans le navigateur ; sans navigateur, rien ne se passe plutôt que de planter. */
private fun Context.openLink(url: String) {
    try {
        // Résout un navigateur généraliste, en évitant les App Links de Claude.
        val browser =
            Intent(
                Intent.ACTION_VIEW,
                "https://example.invalid".toUri(),
            ).addCategory(Intent.CATEGORY_BROWSABLE)
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply { selector = browser }
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // Aucun navigateur : le lien reste partageable par « Envoyer le lien vers mon ordinateur ».
    }
}
