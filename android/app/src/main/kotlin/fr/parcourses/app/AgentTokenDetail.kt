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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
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
import java.io.Serializable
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

/**
 * Formulaire d'un jeton : calendriers à autoriser, ou nom du premier s'il n'y en a aucun (#396). Le secret ne passe ni
 * dans rememberSaveable, ni dans le cache du modèle.
 */
private class TokenForm(
    private val state: MenusState,
    client: AgentClient,
    saved: Saved? = null,
) {
    /** Saisie gardée à la rotation, sans le secret : un droit décoché le reste (#396). */
    data class Saved(
        val name: String,
        val days: Int,
        val rights: Map<String, Boolean>,
        val calendarName: String,
        val writable: Boolean,
        val sent: String?,
    ) : Serializable {
        private companion object {
            private const val serialVersionUID = 1L
        }
    }

    fun save() = Saved(name, days, HashMap(rights), first.name, first.writable, first.sent)

    var name by mutableStateOf(saved?.name ?: client.title)
    var days by mutableStateOf(saved?.days ?: DEFAULT_DAYS)
    var rights by mutableStateOf(saved?.rights.orEmpty())
    val first =
        FirstCalendar().apply {
            if (saved != null) {
                name = saved.calendarName
                writable = saved.writable
                sent = saved.sent
            }
        }

    /** Lecture des calendriers : `null` en cours, faux en échec. */
    var read by mutableStateOf<Boolean?>(null)
        private set
    var submitting by mutableStateOf(false)
        private set
    private var creating by mutableStateOf(false)
    var token by mutableStateOf<String?>(null)
        private set
    var completed by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** Calendrier créé ici : montré même si la relecture a échoué, pour ne jamais en créer un second. */
    private var created by mutableStateOf<JsonObject?>(null)

    val calendars get() = state.calendars.ifEmpty { listOfNotNull(created) }

    /** Liste connue au début de la lecture en cours. */
    private var before by mutableStateOf(calendars)

    /** Pendant une lecture, la liste reste celle d'avant : un calendrier reçu ne se montre qu'une fois coché (#402). */
    val shown get() = if (read == null) before else calendars
    val needsCalendar get() = read == true && calendars.isEmpty()

    /** Pendant la création, le champ reste : le nouveau calendrier n'apparaît qu'une fois coché. */
    val naming get() = creating || needsCalendar
    val canSubmit
        get() =
            !submitting && !state.busy && name.isNotBlank() && name.length <= TOKEN_NAME_LIMIT &&
                if (needsCalendar) first.problem == null else rights.isNotEmpty()

    init {
        // Saisie retrouvée : seul un calendrier en cours de création reste à cocher.
        if (saved == null || first.sent != null) selectSingle()
    }

    private fun selectSingle() {
        val only = calendars.singleOrNull() ?: return
        if (rights.isEmpty()) {
            rights = mapOf(only.text("id") to first.writes(only.text("name"), only.text("role") == "owner"))
            first.sent = null
        }
    }

    /** Page ouverte sans passer par un onglet : les menus n'ont peut-être jamais été lus. */
    suspend fun readCalendars() {
        before = calendars
        read = null
        message = null
        // Rotation pendant la création : elle se termine d'abord, sinon la liste serait lue vide et le nom redemandé.
        state.settled()
        val answered = state.readAgain()
        // Saisie retrouvée après un changement de compte : un calendrier de l'ancien ne pourrait plus se décocher.
        val known = rights.filterKeys { id -> !answered || calendars.any { it.text("id") == id } }
        val dropped = known.size < rights.size
        rights = known
        if (before.isEmpty() || dropped) selectSingle()
        // En dernier : la liste reçue se montre alors, déjà cochée.
        read = answered
    }

    suspend fun submit(onCreated: () -> Unit) {
        if (submitting) return
        submitting = true
        message = null
        try {
            if (!needsCalendar || createFirst()) createToken(onCreated)
        } finally {
            creating = false
            submitting = false
        }
    }

    private suspend fun createToken(onCreated: () -> Unit) {
        creating = false
        val result = state.action("token_create", tokenArguments(name, days, rights))
        if (result == null) {
            message = "Impossible de créer le jeton. Vérifiez la connexion et les droits, puis réessayez."
            // Dit ici, et non dans Menus.
            state.error = null
            return
        }
        completed = true
        onCreated()
        token = result.text("token").takeIf { it.startsWith("pcs_") }
        if (token == null) message = "Le jeton a été créé mais n’a pas pu s’afficher : révoquez-le et recommencez."
    }

    /** Vrai si le calendrier est créé et coché, et que le jeton peut partir. */
    private suspend fun createFirst(): Boolean {
        if (first.problem != null) return false
        creating = true
        val sent = first.cleanName
        first.sent = sent
        val id = state.createFirstCalendar(sent)
        if (id != null) {
            created =
                buildJsonObject {
                    put("id", id)
                    put("name", sent)
                    put("role", "owner")
                }
        } else {
            // Réponse perdue : le calendrier existe peut-être. La liste relue tranche, sinon un autre nom ferait un
            // doublon.
            readCalendars()
        }
        val found =
            calendars.singleOrNull()?.takeIf {
                it.text("id") == id || (it.text("role") == "owner" && it.text("name") == sent)
            }
        if (found != null) {
            rights = mapOf(found.text("id") to first.writable)
            first.sent = null
        } else {
            message =
                when {
                    read != true -> FirstCalendar.UNSURE
                    calendars.isEmpty() -> FirstCalendar.FAILURE
                    else -> FirstCalendar.CHANGED
                }
        }
        return found != null
    }
}

@Composable
internal fun AgentTokenDetail(
    client: AgentClient,
    endpoint: String,
    state: MenusState,
    onCreated: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val saver = Saver<TokenForm, TokenForm.Saved>(save = { it.save() }, restore = { TokenForm(state, client, it) })
    val form = rememberSaveable(state, client, saver = saver) { TokenForm(state, client) }
    LaunchedEffect(form) { form.readCalendars() }
    val secret = form.token
    if (secret != null) {
        TokenResult(client, endpoint, secret)
    } else if (!form.completed) {
        OutlinedTextField(
            value = form.name,
            onValueChange = { form.name = it },
            label = { Text("Nom du jeton") },
            modifier = Modifier.testTag("agentsTokenName"),
            singleLine = true,
        )
        if (client == AgentClient.Claude) {
            AgentNote("Déconseillé sur Claude Team ou Enterprise : la clé serait partagée par toute l’organisation.")
        }
        TokenCalendars(form) { scope.launch { form.readCalendars() } }
        AgentFavoritesNote()
        TokenDuration(form.days) { form.days = it }
        Button(
            onClick = { scope.launch { form.submit(onCreated) } },
            enabled = form.canSubmit,
            modifier = Modifier.testTag("agentsTokenSubmit"),
        ) { Text("Créer le jeton") }
    }
    form.message?.let { AgentNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}

/** Calendriers à autoriser, lus ici : aucun onglet ne l'a peut-être fait avant cette page. */
@Composable
private fun TokenCalendars(
    form: TokenForm,
    onRetry: () -> Unit,
) {
    AgentHeading("Calendriers")
    when {
        form.naming -> {
            FirstCalendarName(form.first, enabled = !form.submitting)
            WriteRight(form.first.writable, Modifier.testTag(TAG_FIRST_CALENDAR_WRITE), !form.submitting) {
                form.first.writable = it
            }
        }

        form.shown.isNotEmpty() -> {
            form.shown.forEach { calendar -> CalendarRights(calendar, form.rights) { form.rights = it } }
        }

        form.read == null -> {
            AgentNote("Chargement…", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }

        else -> {
            CalendarsUnread(onRetry)
        }
    }
}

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
private const val TOKEN_NAME_LIMIT = 60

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
        WriteRight(rights[id] == true) { onChange(rights + (id to it)) }
    }
}

@Composable
private fun WriteRight(
    writable: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = TicketDimens.touchMin)
            .toggleable(value = writable, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = writable, onCheckedChange = null, enabled = enabled)
        Text("Autoriser l’écriture")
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
