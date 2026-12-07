package fr.parcourses.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.Locale

@Composable
internal fun MenuDialogs(
    state: MenusState,
    openList: (String) -> Unit,
) {
    when (state.dialog) {
        "create" -> MenuCreate(state)
        "share" -> MenuShare(state)
        "period" -> MenuPeriod(state, openList)
        "agents" -> MenuAgents(state)
    }
    state.completing?.let { MenuCompletion(state, it) }
}

@Composable
private fun MenuCreate(state: MenusState) {
    var name by remember { mutableStateOf("Menus du foyer") }
    val scope = rememberCoroutineScope()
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

@Composable
private fun MenuShare(state: MenusState) {
    var email by remember { mutableStateOf("") }
    var viewer by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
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
                                state.action(
                                    "member_remove",
                                    buildJsonObject { put("user_id", member.text("user_id")) },
                                )
                                state.members = state.action("sharing")?.rows("members").orEmpty()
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

@Composable
private fun MenuPeriod(
    state: MenusState,
    openList: (String) -> Unit,
) {
    var from by remember {
        mutableStateOf(
            state.selected
                ?.text("suggested_start")
                .orEmpty()
                .ifBlank { state.day.toString() },
        )
    }
    var until by remember {
        mutableStateOf(LocalDate.parse(from).plusDays(MENU_WEEK_DAYS).toString())
    }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { state.dialog = null },
        title = { Text("Faire les courses") },
        text = { MenuPeriodFields(from, { from = it }, until, { until = it }) },
        confirmButton = {
            TextButton(
                enabled = !state.busy,
                onClick = {
                    scope.launch {
                        val valid =
                            runCatching {
                                val a = LocalDate.parse(from)
                                val b = LocalDate.parse(until)
                                !b.isBefore(a) && b <= a.plusDays(MENU_PERIOD_LIMIT)
                            }.getOrDefault(false)
                        if (!valid) {
                            state.error = "Choisissez une période valide de 32 jours maximum."
                            return@launch
                        }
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
            ) {
                Text("Créer la liste")
            }
        },
        dismissButton = { MenuCancel(state) },
    )
}

@Composable
private fun MenuAgents(state: MenusState) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { state.dialog = null },
        title = { Text("Agents autorisés") },
        text = {
            LazyColumn {
                item {
                    Text(
                        "Connectez votre agent à Parcourses puis choisissez les calendriers à autoriser.",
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

@Composable
private fun MenuCompletion(
    state: MenusState,
    batch: JsonObject,
) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { state.completing = null },
        title = { Text("Ingrédients disponibles ?") },
        text = {
            Text(
                "Les plats concernés seront prêts à cuisiner. Confirmez uniquement si les ingrédients " +
                    "sont disponibles, même si certaines lignes ne sont pas cochées.",
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    state.completing = null
                    scope.launch {
                        state.action(
                            "shopping_complete",
                            buildJsonObject {
                                put("id", batch.text("id"))
                                put("confirm_missing", true)
                            },
                        )
                    }
                },
            ) {
                Text("Achats terminés")
            }
        },
        dismissButton = {
            TextButton(onClick = { state.completing = null }) { Text("Annuler") }
        },
    )
}

@Composable
private fun MenuCancel(state: MenusState) {
    TextButton(onClick = { state.dialog = null }) { Text("Annuler") }
}

@Composable
internal fun MenuRecipe(
    entry: JsonObject,
    close: () -> Unit,
) {
    val recipe = entry["recipe"] as JsonObject
    val parts = entry.text("servings").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = close,
        title = { Text(recipe.text("name")) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(
                        parts?.let { "$it parts" }
                            ?: "Quantités pour une personne · parts à préciser",
                    )
                }
                items(recipe.rows("recipeIngredient")) { i ->
                    val units =
                        mapOf(
                            "GRM" to "g",
                            "KGM" to "kg",
                            "MLT" to "ml",
                            "CLT" to "cl",
                            "LTR" to "l",
                            "C62" to "pièce(s)",
                        )
                    val amount = (i.text("value").toDoubleOrNull() ?: 0.0) * (parts ?: 1.0)
                    val number =
                        java.text.NumberFormat
                            .getNumberInstance(Locale.FRENCH)
                            .format(amount)
                    Text("${i.text("name")} · $number ${units[i.text("unitCode")].orEmpty()}")
                }
                items(
                    recipe.rows("recipeInstructions").mapIndexed { index, item ->
                        "${index + 1}. ${item.text("text")}"
                    },
                ) {
                    Text(it)
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text("Fermer") } },
    )
}

@Composable
private fun MenuEndpoint(endpoint: String?) {
    val context = LocalContext.current
    endpoint?.let { value ->
        Text(value)
        TextButton(
            onClick = {
                val clipboard =
                    context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                clipboard.setPrimaryClip(
                    android.content.ClipData.newPlainText("MCP Parcourses", value),
                )
            },
        ) {
            Text("Copier l’adresse MCP")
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
    OutlinedTextField(value = email, onValueChange = onEmail, label = { Text("Adresse e-mail") })
    Row {
        Checkbox(checked = viewer, onCheckedChange = onViewer)
        Text("Lecture seule")
    }
    Text(
        "L’invitation apparaîtra dans les menus de cette personne " +
            "après connexion avec son compte e-mail.",
    )
}

@Composable
private fun MenuPeriodFields(
    from: String,
    onFrom: (String) -> Unit,
    until: String,
    onUntil: (String) -> Unit,
) {
    Column {
        OutlinedTextField(value = from, onValueChange = onFrom, label = { Text("Du · AAAA-MM-JJ") })
        OutlinedTextField(
            value = until,
            onValueChange = onUntil,
            label = { Text("Au inclus · AAAA-MM-JJ") },
        )
        Text(
            "La liste sera partagée avec les membres du calendrier. " +
                "Les changements ultérieurs des menus ne modifieront pas cette liste.",
        )
    }
}
