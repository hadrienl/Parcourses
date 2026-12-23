package fr.parcourses.app

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import fr.parcourses.core.designsystem.TicketDimens
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun agentDate(value: String): String =
    runCatching {
        LocalDate
            .parse(
                value.substringBefore('T').substringBefore(' '),
            ).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.FRANCE))
    }.getOrDefault("—")

/** Le secret ne passe ni dans rememberSaveable, ni dans le cache du modèle. */
@Composable
internal fun AgentTokenDetail(
    client: AgentClient,
    endpoint: String,
    state: MenusState,
    onCreated: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(client.title) }
    var days by remember { mutableStateOf(DEFAULT_DAYS) }
    // Page ouverte sans passer par un onglet : les menus n'ont peut-être jamais été lus. Leur arrivée fait le choix.
    var rights by remember(state.hasSnapshot) {
        mutableStateOf(state.calendars.singleOrNull()?.let { mapOf(it.text("id") to false) } ?: emptyMap())
    }
    var token by remember { mutableStateOf<String?>(null) }
    var completed by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val secret = token
    if (secret != null) {
        TokenResult(client, endpoint, secret)
    } else if (!completed) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Nom du jeton") },
            modifier = Modifier.testTag("agentsTokenName"),
            singleLine = true,
        )
        if (client == AgentClient.Claude) {
            AgentNote("Déconseillé sur Claude Team ou Enterprise : la clé serait partagée par toute l’organisation.")
        }
        TokenCalendars(state, rights) { rights = it }
        AgentFavoritesNote()
        TokenDuration(days) { days = it }
        Button(
            onClick = {
                scope.launch {
                    message = null
                    val result = state.action("token_create", tokenArguments(name, days, rights))
                    if (result == null) {
                        message = "Impossible de créer le jeton. Vérifiez la connexion et les droits, puis réessayez."
                        // Dit ici, et non dans Menus.
                        state.error = null
                    } else {
                        completed = true
                        onCreated()
                        token = result.text("token").takeIf { it.startsWith("pcs_") }
                        if (token == null) {
                            message = "Le jeton a été créé mais n’a pas pu s’afficher : révoquez-le et recommencez."
                        }
                    }
                }
            },
            enabled = !state.busy && name.isNotBlank() && name.length <= 60 && rights.isNotEmpty(),
            modifier = Modifier.testTag("agentsTokenSubmit"),
        ) { Text("Créer le jeton") }
    }
    message?.let { AgentNote(it) }
}

/** Calendriers à autoriser, lus ici : aucun onglet ne l'a peut-être fait avant cette page. */
@Composable
private fun TokenCalendars(
    state: MenusState,
    rights: Map<String, Boolean>,
    onChange: (Map<String, Boolean>) -> Unit,
) {
    var reading by remember(state) { mutableStateOf(true) }
    LaunchedEffect(state, reading) {
        if (reading) {
            state.reload()
            reading = false
        }
    }
    AgentHeading("Calendriers")
    when {
        state.calendars.isNotEmpty() -> state.calendars.forEach { CalendarRights(it, rights, onChange) }
        state.hasSnapshot -> Text("Créez d’abord un calendrier.")
        reading -> AgentNote("Chargement…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        else -> CalendarsUnread { reading = true }
    }
}

/** Calendriers illisibles : ce n'est pas « aucun calendrier ». */
@Composable
private fun CalendarsUnread(onRetry: () -> Unit) {
    AgentNote(
        "Calendriers indisponibles. Vérifiez la connexion et utilisez un compte e-mail.",
        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    TextButton(onRetry, Modifier.testTag(TAG_AGENTS_CALENDARS_RETRY)) { Text(stringResource(R.string.account_retry)) }
}

internal const val TAG_AGENTS_CALENDARS_RETRY = "agentsCalendarsRetry"

/**
 * Lecture des favoris par tout agent connecté (#320) : annoncée à la création d'un jeton et à l'approbation d'une
 * connexion, sans choix à part. Même texte et même nom qu'iOS.
 */
internal object AgentFavoritesText {
    const val NOTE = "Dans tous les cas, l’agent pourra lire toutes vos recettes favorites, sans les modifier."
}

@Composable
internal fun AgentFavoritesNote() {
    AgentNote(AgentFavoritesText.NOTE, Modifier.testTag(TAG_AGENTS_FAVORITES_NOTE))
}

internal const val TAG_AGENTS_FAVORITES_NOTE = "agentsFavoritesNote"
private const val MONTH_DAYS = 30
private const val DEFAULT_DAYS = 90
private const val YEAR_DAYS = 365

@Composable
private fun TokenDuration(
    days: Int,
    onChange: (Int) -> Unit,
) {
    AgentHeading("Durée")
    listOf(MONTH_DAYS to "30 jours", DEFAULT_DAYS to "90 jours", YEAR_DAYS to "1 an").forEach { (duration, title) ->
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .selectable(selected = days == duration, role = Role.RadioButton, onClick = { onChange(duration) }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = days == duration, onClick = null)
            Text(title)
        }
    }
}

@Composable
private fun CalendarRights(
    calendar: JsonObject,
    rights: Map<String, Boolean>,
    onChange: (Map<String, Boolean>) -> Unit,
) {
    val id = calendar.text("id")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = TicketDimens.touchMin)
            .toggleable(value = id in rights, role = Role.Checkbox, onValueChange = {
                onChange(if (it) rights + (id to false) else rights - id)
            }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = id in rights, onCheckedChange = null)
        Text(calendar.text("name"))
    }
    if (id in rights && calendar.text("role") in listOf("owner", "editor")) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = TicketDimens.touchMin)
                .toggleable(value = rights[id] == true, role = Role.Checkbox, onValueChange = {
                    onChange(rights + (id to it))
                }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = rights[id] == true, onCheckedChange = null)
            Text("Autoriser l’écriture")
        }
    }
}

private fun tokenArguments(
    name: String,
    days: Int,
    rights: Map<String, Boolean>,
) = buildJsonObject {
    put("name", name)
    put("days", days)
    putJsonArray("calendars") {
        rights.forEach { (id, writable) ->
            add(
                buildJsonObject {
                    put("id", id)
                    put("writable", writable)
                },
            )
        }
    }
}

@Composable
private fun TokenResult(
    client: AgentClient,
    endpoint: String,
    token: String,
) {
    AgentNote(
        "Ce jeton donne accès à vos menus comme vous l’avez choisi. Ne le partagez pas ; il ne sera plus affiché.",
    )
    Secret(token, "Copier le jeton")
    AgentHeading("Adresse MCP")
    SelectionContainer { Text(endpoint) }
    ShareButton("Partager l’adresse", endpoint)
    if (client == AgentClient.Claude) {
        AgentNote("Dans Claude, choisissez « API key », collez le jeton et sélectionnez « Authorization: Bearer ».")
        ShareButton("Envoyer le lien vers mon ordinateur", AgentConnection.claudeURL(endpoint))
    } else {
        Secret("Authorization: Bearer $token", "Copier l’en-tête")
    }
}

@Composable
private fun Secret(
    text: String,
    label: String,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    Text(text, fontFamily = FontFamily.Monospace)
    TextButton(onClick = {
        scope.launch {
            val clip = ClipData.newPlainText("Parcourses", text)
            clip.description.extras =
                PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
            clipboard.setClipEntry(ClipEntry(clip))
            copied = true
        }
    }) { Text(label) }
    ShareButton("Partager", text)
    if (copied) AgentNote("Copié")
}
