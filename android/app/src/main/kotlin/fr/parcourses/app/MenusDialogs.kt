package fr.parcourses.app

import android.content.Intent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.model.MenuBatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate

@Composable
internal fun MenuDialogs(
    state: MenusState,
    week: LocalDate,
    today: LocalDate = LocalDate.now(),
    openList: (String) -> Unit,
) {
    // Portée de l'écran, pas celle du dialogue : confirmer ferme le dialogue, ce qui annulerait l'envoi.
    val scope = rememberCoroutineScope()
    when (state.dialog) {
        "create" -> MenuCreate(state)
        "share" -> MenuShare(state)
        "period" -> MenuPeriod(state, maxOf(week, today), openList)
        "agents" -> MenuAgents(state)
    }
    state.completing?.let { MenuCompletion(state, it, scope) }
}

@Composable
private fun MenuCreate(state: MenusState) {
    var name by rememberSaveable { mutableStateOf("Menus du foyer") }
    val scope = rememberCoroutineScope()
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.dialog = null },
            title = { Text("Nouveau calendrier") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nom") })
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && name.isNotBlank(),
                    onClick = {
                        scope.launch {
                            if (
                                state.action(
                                    "calendar_create",
                                    buildJsonObject { put("name", name) },
                                ) != null
                            ) {
                                state.dialog = null
                            }
                        }
                    },
                ) {
                    Text("Créer")
                }
            },
            dismissButton = { MenuCancel(state) },
        )
    }
}

@Composable
private fun MenuShare(state: MenusState) {
    var email by rememberSaveable { mutableStateOf("") }
    var viewer by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.dialog = null },
            title = { Text("Partager les menus") },
            text = {
                LazyColumn {
                    item { MenuSharingFields(email, { email = it }, viewer, { viewer = it }) }
                    items(state.members, key = { it.text("user_id") }) { member ->
                        Text(
                            member.text("name").ifBlank { "Membre" } + " · " +
                                if (member.text("role") == "editor") "Éditeur" else "Lecteur",
                        )
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val id = member.text("user_id")
                                    // Comme iOS : retiré de la liste seulement si le serveur l'a fait.
                                    if (state.action("member_remove", buildJsonObject { put("user_id", id) }) != null) {
                                        state.members = state.members.filter { it.text("user_id") != id }
                                    }
                                }
                            },
                        ) {
                            Text("Retirer l’accès")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && email.contains("@"),
                    onClick = {
                        scope.launch {
                            if (
                                state.action(
                                    "invite",
                                    buildJsonObject {
                                        put("email", email)
                                        put("role", if (viewer) "viewer" else "editor")
                                    },
                                ) != null
                            ) {
                                state.dialog = null
                            }
                        }
                    },
                ) {
                    Text("Inviter")
                }
            },
            dismissButton = { MenuCancel(state) },
        )
    }
}

@Composable
private fun MenuPeriod(
    state: MenusState,
    firstDay: LocalDate,
    openList: (String) -> Unit,
) {
    // Jours gardés en texte ISO : enregistrables tels quels, relus à la rotation. Le début proposé vient du serveur :
    // illisible, on part de [firstDay].
    var from by rememberSaveable {
        val suggested = state.selected?.text("suggested_start").orEmpty()
        mutableStateOf((runCatching { LocalDate.parse(suggested) }.getOrNull() ?: firstDay).toString())
    }
    var until by rememberSaveable {
        mutableStateOf(LocalDate.parse(from).plusDays(MENU_WEEK_DAYS).toString())
    }
    val start = LocalDate.parse(from)
    val end = LocalDate.parse(until)
    val scope = rememberCoroutineScope()
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.dialog = null },
            title = { Text("Faire les courses") },
            text = {
                MenuPeriodFields(
                    start,
                    { day ->
                        from = day.toString()
                        until = MenuPeriodRules.clampUntil(day, end).toString()
                    },
                    end,
                    { until = it.toString() },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        scope.launch {
                            state
                                .action(
                                    "shopping_generate",
                                    buildJsonObject {
                                        put("start_date", from)
                                        put("end_date", until)
                                    },
                                )?.text("list_id")
                                ?.takeIf { it.isNotBlank() }
                                ?.let {
                                    state.dialog = null
                                    openList(it)
                                }
                        }
                    },
                    modifier = Modifier.testTag(TAG_PERIOD_CREATE),
                ) {
                    Text("Créer la liste")
                }
            },
            dismissButton = { MenuCancel(state) },
        )
    }
}

@Composable
private fun MenuAgents(state: MenusState) {
    val scope = rememberCoroutineScope()
    // Lus à l'affichage, comme le `.task` d'iOS : relus aussi après une rotation.
    LaunchedEffect(state) { state.loadGrants() }
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.dialog = null },
            title = { Text("Agents autorisés") },
            text = {
                LazyColumn {
                    item {
                        Text(
                            "Ajoutez le connecteur MCP Parcourses dans votre agent, puis choisissez les calendriers " +
                                "à autoriser lors de la connexion.",
                        )
                        MenuEndpoint(state.endpoint)
                    }
                    items(
                        state.grants.distinctBy { it.text("client_id") },
                        key = { it.text("client_id") },
                    ) { grant ->
                        Text(grant.text("client_name").ifBlank { "Agent" })
                        TextButton(
                            onClick = {
                                scope.launch {
                                    state.action(
                                        "agent_revoke",
                                        buildJsonObject { put("client_id", grant.text("client_id")) },
                                    )
                                    state.dialog = null
                                }
                            },
                        ) {
                            Text("Révoquer")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { state.dialog = null }) { Text("Fermer") } },
        )
    }
}

@Composable
private fun MenuCompletion(
    state: MenusState,
    batch: MenuBatch,
    scope: CoroutineScope,
) {
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.completing = null },
            title = { Text("Confirmer que les ingrédients sont disponibles ?") },
            text = {
                Text(
                    "Les plats concernés seront prêts à cuisiner. Confirmez uniquement si les ingrédients " +
                        "sont disponibles, même si certaines lignes ne sont pas cochées.",
                )
            },
            confirmButton = {
                TextButton(
                    // Une action en cours ferait refuser celle-ci : le dialogue ne se ferme que sur un envoi.
                    enabled = !state.busy,
                    onClick = {
                        state.completing = null
                        scope.launch {
                            state.action(
                                "shopping_complete",
                                buildJsonObject {
                                    put("id", batch.id)
                                    put("confirm_missing", true)
                                },
                            )
                        }
                    },
                ) {
                    Text("Oui, les achats sont terminés")
                }
            },
            dismissButton = {
                TextButton(onClick = { state.completing = null }) { Text("Annuler") }
            },
        )
    }
}

@Composable
private fun MenuCancel(state: MenusState) {
    TextButton(onClick = { state.dialog = null }) { Text("Annuler") }
}

/** Adresse MCP, sélectionnable, puis copiée ou partagée comme le `ShareLink` d'iOS (#226, écart 9). */
@Composable
private fun MenuEndpoint(endpoint: String?) {
    val context = LocalContext.current
    endpoint?.let { value ->
        SelectionContainer(Modifier.testTag(TAG_AGENTS_ENDPOINT)) { Text(value) }
        TextButton(
            onClick = {
                val send =
                    Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, value)
                context.startActivity(Intent.createChooser(send, "Adresse MCP Parcourses"))
            },
        ) {
            Text("Copier ou partager l’adresse MCP")
        }
    }
}

@Composable
private fun MenuSharingFields(
    email: String,
    onEmail: (String) -> Unit,
    viewer: Boolean,
    onViewer: (Boolean) -> Unit,
) {
    // Comme iOS : clavier d'adresse, sans majuscule automatique (#226, écart 8).
    OutlinedTextField(
        value = email,
        onValueChange = onEmail,
        label = { Text("Adresse e-mail") },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Email,
            ),
        modifier = Modifier.testTag(TAG_SHARE_EMAIL),
    )
    // « Rôle » : Éditeur ou Lecteur, comme le `Picker` d'iOS ; chaque choix porte son nom.
    Text("Rôle", modifier = Modifier.semantics { heading() })
    SingleChoiceSegmentedButtonRow {
        listOf(false to "Éditeur", true to "Lecteur").forEachIndexed { index, (isViewer, label) ->
            SegmentedButton(
                selected = viewer == isViewer,
                onClick = { onViewer(isViewer) },
                shape = SegmentedButtonDefaults.itemShape(index, count = 2),
            ) { Text(label) }
        }
    }
    Text(
        "L’invitation apparaîtra dans les menus de cette personne " +
            "après connexion avec son compte e-mail.",
    )
}

internal const val TAG_PERIOD_CREATE = "menusPeriodCreate"
internal const val TAG_SHARE_EMAIL = "menusShareEmail"
internal const val TAG_AGENTS_ENDPOINT = "menusAgentsEndpoint"
