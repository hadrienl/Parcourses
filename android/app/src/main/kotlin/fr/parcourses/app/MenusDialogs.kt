package fr.parcourses.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.core.designsystem.Ticket
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.feature.lists.MenuModeration
import fr.parcourses.feature.lists.MenuModerationButton
import fr.parcourses.feature.lists.MenuModerationTarget
import fr.parcourses.feature.lists.ModerationOutcomeNotice
import fr.parcourses.feature.lists.RulesNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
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
    // Saisie gardée par calendrier : restaurée après un arrêt de l'app, une adresse ou une période ne passe pas à un
    // autre calendrier (#369).
    key(state.dialogCalendar) {
        when (state.dialog) {
            "create" -> MenuCreate(state)
            "share" -> MenuShare(state, scope)
            "period" -> MenuPeriod(state, maxOf(week, today), openList)
        }
    }
    state.completing?.let { MenuCompletion(state, it, scope) }
}

@Composable
private fun MenuCreate(state: MenusState) {
    var name by rememberSaveable { mutableStateOf(DEFAULT_CALENDAR_NAME) }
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
private fun MenuShare(
    state: MenusState,
    /** Portée de l'écran : un blocage va à son terme même si la feuille se ferme. */
    moderationScope: CoroutineScope,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var viewer by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    MarketModal {
        AlertDialog(
            onDismissRequest = { state.dialog = null },
            title = { Text("Partager les menus") },
            text = {
                val moderation = menuModeration(state, moderationScope)
                Column {
                    // Hors de la liste : visible même si elle a défilé jusqu'au membre.
                    state.memberOutcome?.let { ModerationOutcomeNotice(it) }
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        item { MenuSharingFields(email, { email = it }, viewer, { viewer = it }) }
                        items(state.members, key = { it.text("user_id") }) { member ->
                            MenuMemberRow(state, member, moderation, scope)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && email.contains("@"),
                    onClick = { scope.launch { state.invite(email, viewer) } },
                ) {
                    Text("Inviter")
                }
            },
            dismissButton = { MenuCancel(state) },
        )
    }
}

/** Membre du calendrier : rôle, menu « ⋮ » (#173), retrait de son accès. */
@Composable
private fun MenuMemberRow(
    state: MenusState,
    member: JsonObject,
    moderation: MenuModeration?,
    scope: CoroutineScope,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            member.text("name").ifBlank { "Membre" } + " · " +
                if (member.text("role") == "editor") "Éditeur" else "Lecteur",
            Modifier.weight(1f),
        )
        moderation?.let {
            val target =
                MenuModerationTarget.member(
                    member.text("user_id"),
                    member.text("name").ifBlank { null },
                )
            MenuModerationButton(
                target,
                it,
                enabled = !state.busy,
                busy = state.moderating == target.id,
            )
        }
    }
    TextButton(
        // Refusé pendant un autre envoi, un blocage par exemple : le message irait derrière la feuille.
        enabled = !state.busy,
        onClick = { scope.launch { state.removeMember(member.text("user_id")) } },
    ) {
        Text("Retirer l’accès")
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
    LaunchedEffect(Unit) { state.error = null }
    MarketModal {
        AlertDialog(
            onDismissRequest = { if (!state.busy) state.dialog = null },
            // Le rouge y reste lisible (4,5:1), pas sur le fond par défaut des dialogues (#285).
            containerColor = Ticket.colors.paper,
            title = { Text("Faire les courses") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MenuPeriodFields(
                        start,
                        { day ->
                            from = day.toString()
                            until = MenuPeriodRules.clampUntil(day, end).toString()
                        },
                        end,
                        { until = it.toString() },
                        enabled = !state.busy,
                    )
                    if (state.busy) {
                        CircularProgressIndicator()
                        Text("Création de la liste…")
                    }
                    state.error?.let { message ->
                        Text(
                            message,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = { scope.launch { state.generateList(from, until, openList) } },
                    modifier = Modifier.testTag(TAG_PERIOD_CREATE),
                ) {
                    Text("Créer la liste")
                }
            },
            dismissButton = {
                TextButton(enabled = !state.busy, onClick = { state.dialog = null }) { Text("Annuler") }
            },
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
    RulesNote()
}

internal const val TAG_PERIOD_CREATE = "menusPeriodCreate"
internal const val TAG_SHARE_EMAIL = "menusShareEmail"
