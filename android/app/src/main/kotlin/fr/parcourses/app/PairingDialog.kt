package fr.parcourses.app

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import fr.parcourses.core.designsystem.Kitchen
import fr.parcourses.core.designsystem.MarketModal
import fr.parcourses.feature.lists.AgentRequest
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/** Approbation d'une connexion d'agent (#158, lot 2), comme la feuille d'iOS (`PairingView`). */
@Composable
internal fun PairingDialog(
    state: PairingState,
    accountEmail: String?,
    actions: PairingActions,
) {
    // Une recréation de l'activité retrouve l'état : une demande déjà prise en charge ou décidée ne se relit pas.
    LaunchedEffect(state, state.retries) {
        if (state.phase == PairingPhase.Loading) {
            actions.settled()
            state.claim()
        }
    }
    LaunchedEffect(state, state.phase) { state.followDelivery() }
    // Création interrompue par une rotation (#396) : la liste est relue avant de redemander un nom.
    LaunchedEffect(state, state.reading, state.busy) {
        if (state.reading == CalendarsReading.Stale && !state.busy) state.readCalendars()
    }
    val scope = rememberCoroutineScope()
    // Changement de compte en cours (#340) : fermer l'interrompt avant de rendre la demande.
    var switching by remember { mutableStateOf<Job?>(null) }
    val close: () -> Unit = {
        scope.launch {
            switching?.cancelAndJoin()
            state.release()
            actions.close()
        }
    }
    val ready = state.phase == PairingPhase.Ready
    MarketModal {
        AlertDialog(
            onDismissRequest = close,
            title = { Text("Approuver une connexion") },
            text = {
                KeepButtonsAboveKeyboard(state)
                Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    PairingContent(
                        state,
                        accountEmail,
                        actions.signIn,
                        switchAccount = {
                            switching = scope.launch { if (state.leaveAccount()) actions.switchAccount() }
                        },
                        readCalendars = { scope.launch { state.readCalendars() } },
                    )
                }
            },
            confirmButton = { PairingConfirm(state, actions, close) },
            dismissButton =
                if (ready) {
                    {
                        TextButton(
                            onClick = { scope.launch { state.decide(approve = false) } },
                            enabled = !state.busy,
                            modifier = Modifier.testTag("pairingDeny"),
                        ) { Text("Refuser") }
                    }
                } else if (state.canAsk) {
                    { TextButton(onClick = close) { Text("Fermer") } }
                } else {
                    null
                },
        )
    }
}

/**
 * Clavier ouvert sur le nom du calendrier (#396) : la boîte rétrécit et son texte défile. Par défaut elle glisserait
 * derrière le clavier, « Autoriser » et « Refuser » compris. `Dialog` remet son propre réglage quand ses boutons
 * changent : celui-ci est donc reposé après chaque étape.
 */
@Composable
private fun KeepButtonsAboveKeyboard(state: PairingState) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    LaunchedEffect(window, state.phase, state.busy, state.reading) {
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
}

@Composable
private fun PairingConfirm(
    state: PairingState,
    actions: PairingActions,
    close: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    if (state.canAsk) {
        TextButton(onClick = actions.showMenus, modifier = Modifier.testTag("pairingShowMenus")) {
            Text("Voir mes menus")
        }
    } else if (state.phase == PairingPhase.Ready) {
        TextButton(
            onClick = { scope.launch { state.approve(actions.createCalendar) } },
            enabled = state.canApprove,
            modifier = Modifier.testTag("pairingApprove"),
        ) { Text("Autoriser") }
    } else {
        TextButton(onClick = close) { Text("Fermer") }
    }
}

/** Agent connecté et autorisé à écrire : la demande à lui faire (#385). */
private val PairingState.canAsk
    get() = phase == PairingPhase.Approved && delivery == PairingDelivery.Delivered && grantsWriting == true

@Composable
private fun PairingContent(
    state: PairingState,
    accountEmail: String?,
    signIn: () -> Unit,
    switchAccount: () -> Unit,
    readCalendars: () -> Unit,
) {
    when (state.phase) {
        PairingPhase.Loading -> {
            Text("Lecture de la demande…")
        }

        PairingPhase.NeedsAccount -> {
            Text("Connectez-vous avec votre compte e-mail pour approuver cette connexion.")
            TextButton(onClick = signIn, modifier = Modifier.testTag("pairingSignIn")) {
                Text("Se connecter")
            }
        }

        PairingPhase.Ready -> {
            PairingRequest(state, accountEmail, switchAccount, readCalendars)
        }

        PairingPhase.Approved -> {
            Result(state.approvedText)
            if (state.canAsk) {
                Text("Demandez-lui maintenant :")
                // Sur `card` : une boîte de dialogue a déjà le fond `band`.
                AgentRequest(Modifier.testTag("pairingCopyRequest"), background = Kitchen.colors.card)
            } else if (state.delivery == PairingDelivery.Delivered && state.grantsWriting == false) {
                Text("${state.clientName} peut lire vos menus, sans les modifier.")
            }
        }

        PairingPhase.Denied -> {
            Result("Connexion refusée.")
        }

        PairingPhase.Failed -> {
            Result(state.failure)
        }
    }
}

@Composable
private fun PairingRequest(
    state: PairingState,
    accountEmail: String?,
    switchAccount: () -> Unit,
    readCalendars: () -> Unit,
) {
    AgentHeading("${state.clientName} demande un accès")
    if (state.alreadyConsented) Text("Agent déjà autorisé. Confirmez son retour.")
    Text("Retour vers ${state.redirectHost}.")
    Text("Code : ${state.secret.displayCode}", fontFamily = FontFamily.Monospace)
    Text("Si quelqu’un vous a envoyé ce lien ou ce code, refusez.", fontWeight = FontWeight.Bold)
    AgentNote("Informations d’identité transmises : ${state.scope.ifBlank { "aucune" }}.")
    AgentHeading("Compte")
    if (accountEmail != null) Text(accountEmail)
    // Désactivé aussi pendant l'envoi d'une décision : l'écran partirait sans la montrer (#340).
    TextButton(onClick = switchAccount, enabled = !state.busy) { Text("Changer de compte") }
    state.switchMessage?.let {
        AgentNote(it, Modifier.testTag("pairingSwitchMessage").semantics { liveRegion = LiveRegionMode.Polite })
    }
    AgentHeading("Calendriers")
    PairingCalendars(state, readCalendars)
    AgentFavoritesNote()
    CheckLine("J’ai lancé moi-même cette connexion", state.confirmed, "pairingConfirm") { state.confirmed = it }
    state.message?.let { AgentNote(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
}

@Composable
private fun PairingCalendars(
    state: PairingState,
    readCalendars: () -> Unit,
) {
    if (state.creating || state.needsCalendar) {
        FirstCalendarName(state.first, enabled = !state.busy)
        CheckLine(
            WRITE_LABEL,
            state.first.writable,
            TAG_FIRST_CALENDAR_WRITE,
            note = WRITE_NOTE,
            enabled = !state.busy,
        ) { state.first.writable = it }
        return
    }
    if (state.reading == CalendarsReading.Failed) CalendarsUnread(readCalendars)
    if (state.reading == CalendarsReading.Stale) AgentNote("Chargement…")
    state.calendars.forEach { calendar ->
        CheckLine(calendar.name, calendar.id in state.rights, "pairingCalendar") { checked ->
            if (checked) state.rights[calendar.id] = false else state.rights.remove(calendar.id)
        }
        if (calendar.id in state.rights && calendar.canWrite) {
            CheckLine(
                WRITE_LABEL,
                state.rights[calendar.id] == true,
                "pairingWrite",
                note = WRITE_NOTE,
            ) { state.rights[calendar.id] = it }
        }
    }
}

private const val WRITE_LABEL = "Autoriser l’écriture"
private const val WRITE_NOTE = "Nécessaire pour que l’agent ajoute des plats."

@Composable
private fun CheckLine(
    label: String,
    checked: Boolean,
    tag: String,
    note: String? = null,
    enabled: Boolean = true,
    change: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = change)
            .testTag(tag),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Column {
            Text(label)
            note?.let { AgentNote(it) }
        }
    }
}

@Composable
private fun Result(text: String) {
    Text(text, Modifier.testTag("pairingResult").semantics { liveRegion = LiveRegionMode.Polite })
}
