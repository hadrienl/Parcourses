package fr.parcourses.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import fr.parcourses.core.designsystem.DishPhotos
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Consultation, partage et courses ; les plats restent édités par l'agent. [state] est partagé avec l'accueil (#226) :
 * même calendrier choisi, mêmes données. Relu toutes les 3 s tant que le dialogue est ouvert.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MenusDialog(
    state: MenusState,
    onClose: () -> Unit,
    onOpenList: (String) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (!state.busy) state.reload()
                delay(MENU_POLL_MILLIS)
            }
        }
    }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("Mes menus") },
                    navigationIcon = {
                        TextButton(onClick = onClose) { Text("Fermer") }
                    },
                    actions = {
                        TextButton(onClick = { state.dialog = "create" }) { Text("Créer") }
                    },
                )
            },
            bottomBar = { MenuShoppingButton(state) },
        ) { padding ->
            MenuTimeline(state, padding, onOpenList)
        }
        MenuDialogs(state, onOpenList)
        state.detail?.let { RecipeDetailSheet(it, state.progress) { state.detail = null } }
    }
}

/**
 * État des menus partagé par l'accueil et l'écran Menus. Un compte e-mail reconnecté ([emailAccount]) reçoit un état
 * neuf : les plats du compte précédent ne sont pas gardés en mémoire, et les rappels « à lancer la veille », annulés à
 * la déconnexion, sont reprogrammés (#225).
 */
@Composable
internal fun rememberMenusState(
    gateway: RemoteGateway?,
    emailAccount: Boolean,
    prepareList: suspend (String) -> Unit,
): MenusState {
    val context = LocalContext.current
    return remember(gateway, emailAccount) {
        val app = context.applicationContext
        val density = Density(app)
        MenusState(
            gateway,
            context.getSharedPreferences("menus", 0),
            prepareList,
            RecipeStepNotifications(app),
            scheduleReminders = { entries -> RecipeStartReminders.schedule(app, entries) },
            preparePhotos = { entries ->
                withContext(Dispatchers.Default) {
                    DishPhotos.prepare(app, density, entries.map { it.recipe.ingredients })
                }
            },
        )
    }
}

@Composable
private fun MenuShoppingButton(state: MenusState) {
    if (state.selected != null) {
        BottomAppBar {
            Button(
                onClick = { state.dialog = "period" },
                enabled = state.canWrite && !state.busy && !state.offline,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Text("Faire les courses")
            }
        }
    }
}

@Composable
private fun MenuTimeline(
    state: MenusState,
    padding: PaddingValues,
    openList: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    LazyColumn(
        Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.offline) item { Text("Hors connexion · dernière version reçue") }
        state.error?.let { message ->
            item {
                Text(message, color = MaterialTheme.colorScheme.error)
                TextButton(
                    onClick = {
                        state.error = null
                        scope.launch { state.reload() }
                    },
                ) {
                    Text("Réessayer")
                }
            }
        }
        items(state.snapshot.rows("invitations"), key = { "inv" + it.text("id") }) {
            MenuInvitation(state, it)
        }
        item { MenuCalendarNavigation(state) }
        if (state.selected != null) {
            val entries = state.snapshot.rows("entries").filter { it.text("calendar_id") == state.selectedId }
            val notices = RecipeStart.startsToday(LocalDate.now(), entries.mapNotNull { RecipeStart.Entry.of(it) })
            if (notices.isNotEmpty()) {
                item(key = "start") {
                    RecipeStartBanner(notices) { id -> state.detail = entries.find { it.text("id") == id } }
                }
            }
            for (offset in 0L until MENU_WEEK_DAYS) {
                val date = state.day.plusDays(offset)
                item(key = date.toString()) { MenuDay(state, date) }
            }
            items(
                state.snapshot.rows("batches").filter {
                    it.text("calendar_id") == state.selectedId
                },
                key = { "batch" + it.text("id") },
            ) {
                MenuBatch(state, it, openList)
            }
        }
    }
}

@Composable
private fun MenuInvitation(
    state: MenusState,
    invitation: JsonObject,
) {
    val scope = rememberCoroutineScope()
    Text("Invitation : ${invitation.text("name")}")
    Row {
        for (
        (action, title) in
        listOf("invitation_accept" to "Accepter", "invitation_decline" to "Refuser")
        ) {
            TextButton(
                onClick = {
                    scope.launch {
                        state.action(action, buildJsonObject { put("id", invitation.text("id")) })
                    }
                },
            ) {
                Text(title)
            }
        }
    }
}

@Composable
private fun MenuCalendarNavigation(state: MenusState) {
    val scope = rememberCoroutineScope()
    state.calendars.forEach { calendar ->
        FilterChip(
            selected = calendar.text("id") == state.selectedId,
            onClick = { state.selectedId = calendar.text("id") },
            label = { Text(calendar.text("name")) },
        )
    }
    if (state.calendars.isEmpty()) {
        Text("Créez un calendrier, puis connectez votre agent pour y ajouter les recettes.")
    }
    if (state.selected == null) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { state.day = state.day.minusDays(MENU_WEEK_DAYS) }) {
            Text("← Semaine")
        }
        TextButton(onClick = { state.day = LocalDate.now() }) { Text("Aujourd’hui") }
        TextButton(onClick = { state.day = state.day.plusDays(MENU_WEEK_DAYS) }) {
            Text("Semaine →")
        }
    }
    Row {
        TextButton(
            onClick = { scope.launch { state.show("share") } },
            enabled = state.selected?.text("role") == "owner",
        ) {
            Text("Partager")
        }
        TextButton(onClick = { scope.launch { state.show("agents") } }) { Text("Agents autorisés") }
    }
}

@Composable
private fun MenuDay(
    state: MenusState,
    date: LocalDate,
) {
    HorizontalDivider()
    Text(
        date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)),
        style = MaterialTheme.typography.titleMedium,
    )
    val entries =
        state.snapshot.rows("entries").filter {
            it.text("calendar_id") == state.selectedId && it.text("date") == date.toString()
        }
    if (entries.isEmpty()) Text("Aucun plat", color = MaterialTheme.colorScheme.onSurfaceVariant)
    entries.forEach { entry ->
        TextButton(onClick = { state.detail = entry }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text((entry["recipe"] as JsonObject).text("name"))
                RecipeTimes.of(entry["recipe"] as JsonObject).summary()?.let { Text(it) }
                Text(
                    entry.text("servings").takeIf { it.isNotBlank() }?.let { "$it parts" }
                        ?: "Parts à préciser",
                )
                if (entry.flag("ready")) Text("✓ Prêt à cuisiner")
                if (entry.flag("shopping_outdated")) Text("Menus modifiés depuis les courses")
            }
        }
    }
}

@Composable
private fun MenuBatch(
    state: MenusState,
    batch: JsonObject,
    openList: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    HorizontalDivider()
    Text("Courses du ${batch.text("start_date")} au ${batch.text("end_date")}")
    if (batch.text("list_id").isNotBlank()) {
        TextButton(
            onClick = {
                scope.launch { state.openList(batch.text("list_id"), openList) }
            },
        ) {
            Text("Ouvrir la liste")
        }
    }
    if (batch.text("completed_at").isNotBlank()) {
        Text("✓ Achats terminés")
    } else if (state.canWrite && batch.text("list_id").isNotBlank()) {
        TextButton(onClick = { state.completing = batch }) { Text("Déclarer les achats terminés") }
    }
}
