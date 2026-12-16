package fr.parcourses.app

import android.content.SharedPreferences
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.UUID

internal const val MENU_WEEK_DAYS = 7L
internal const val MENU_POLL_MILLIS = 3000L
internal const val MENU_PERIOD_LIMIT = 31L

internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

internal fun JsonObject.rows(key: String) = (get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull == true

/** Plat de l'instantané, typé pour l'accueil et les menus (#226) ; `null` sans identifiant ni calendrier. */
internal fun JsonObject.toMenuEntry(): MenuEntry? {
    val id = text("id")
    val calendarId = text("calendar_id")
    if (id.isBlank() || calendarId.isBlank()) return null
    val recipe = get("recipe") as? JsonObject ?: JsonObject(emptyMap())
    return MenuEntry(
        id = id,
        calendarId = calendarId,
        date = text("date"),
        position = text("position").toIntOrNull() ?: 0,
        servings = text("servings").toDoubleOrNull(),
        recipe =
            MenuRecipe(
                name = recipe.text("name"),
                ingredients = recipe.rows("recipeIngredient").map { it.text("name") },
                times = RecipeTimes.of(recipe),
            ),
        ready = flag("ready"),
        shoppingOutdated = flag("shopping_outdated"),
        revision = text("revision").toLongOrNull() ?: 1L,
    )
}

internal fun JsonObject.menuEntries(): List<MenuEntry> = rows("entries").mapNotNull { it.toMenuEntry() }

/** Plats que l'accueil peut montrer : à une semaine près. Leurs photos sont préparées hors du fil principal. */
private fun JsonObject.nearEntries(): List<MenuEntry> {
    val days = LocalDate.now().let { it.minusWeeks(1).toString()..it.plusWeeks(1).toString() }
    return menuEntries().filter { it.date in days }
}

/** État du calendrier, isolé du rendu ; le cache est propre au compte et purgé à la déconnexion. */
internal class MenusState(
    private val gateway: RemoteGateway?,
    private val cache: SharedPreferences,
    private val prepareList: suspend (String) -> Unit,
    notifications: RecipeStepNotifying? = null,
    private val scheduleReminders: (List<RecipeStart.Entry>) -> Unit = {},
    private val preparePhotos: suspend (List<MenuEntry>) -> Unit = {},
) {
    var snapshot by mutableStateOf(JsonObject(emptyMap()))
    var selectedId by mutableStateOf("")
    var day by mutableStateOf(LocalDate.now())
    var offline by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var dialog by mutableStateOf<String?>(null)
    var detail by mutableStateOf<JsonObject?>(null)
    var completing by mutableStateOf<JsonObject?>(null)
    var grants by mutableStateOf(emptyList<JsonObject>())
    var members by mutableStateOf(emptyList<JsonObject>())
    private var accountId = ""

    /** Minuteurs arrêtés par une modification du calendrier (#229), affichés jusqu'à leur lecture. */
    var stoppedTimers by mutableStateOf(emptyList<RecipeStoppedTimer>())

    /** Photos de l'instantané affiché décodées : sinon l'accueil montre l'illustration d'attente. */
    var photosReady by mutableStateOf(false)
        private set

    /** Rappels déjà programmés (#225) : on ne reprogramme que si le calendrier les change. */
    private var scheduledReminders: List<RecipeStart.Reminder>? = null

    /** Plats de tous les calendriers, pour le rappel « à lancer la veille » (#225). */
    val startEntries
        get() = snapshot.rows("entries").mapNotNull { RecipeStart.Entry.of(it) }

    /** Coches des recettes en cuisine (#184), rangées par compte avec le cache. */
    val progress = RecipeProgressStore(cache, { accountId }, notifications = notifications)
    val endpoint: String? get() = gateway?.menusEndpoint
    val calendars
        get() = snapshot.rows("calendars")

    /** Plats de tous les calendriers, typés (accueil, menus). Recalculés à chaque nouvel instantané. */
    val entries by derivedStateOf { snapshot.menuEntries() }

    /** Plat de l'instantané courant par son identifiant, pour la fiche recette. */
    fun entryJson(id: String): JsonObject? = snapshot.rows("entries").find { it.text("id") == id }

    val selected
        get() = calendars.find { it.text("id") == selectedId }

    val canWrite
        get() = selected?.text("role") in listOf("owner", "editor")

    /** Menus ouverts sur [day], sans rien garder de l'ouverture précédente : l'état survit à l'écran (#226). */
    fun openOn(day: LocalDate) {
        this.day = day
        detail = null
        completing = null
        dialog = null
        error = null
    }

    suspend fun reload() {
        if (gateway == null) {
            error = "Connectez-vous pour accéder aux menus partagés."
            return
        }
        try {
            val id = gateway.currentAccountId().toString()
            loadCachedAccount(id)
            prepareShownPhotos()
            val received = gateway.menusRequest("snapshot", buildJsonObject {})
            preparePhotos(received.nearEntries())
            snapshot = received
            cache.edit().putString(id, snapshot.toString()).apply()
            // Calendrier complet reçu : les repas supprimés perdent leurs coches.
            val entries = snapshot.rows("entries").associateBy { it.text("id") }
            val revisions = entries.mapValues { (_, entry) -> entry.text("revision").toLongOrNull() ?: 1L }
            // Parts ou date changées : le minuteur d'une étape inchangée continue, les autres sont arrêtés et annoncés.
            val steps = entries.mapValues { (_, entry) -> RecipeView(entry).steps }
            stoppedTimers += progress.prune(revisions.keys, revisions, steps)
            detail = detail?.let { entries[it.text("id")] }
            scheduleIfChanged()
            if (calendars.none { it.text("id") == selectedId }) {
                selectedId = calendars.firstOrNull()?.text("id").orEmpty()
            }
            offline = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: RemoteError.Network) {
            try {
                gateway.storedSessionAccount()?.let {
                    loadCachedAccount(it.accountId.toString())
                    prepareShownPhotos()
                }
            } catch (_: RemoteError) {
                // Cache inaccessible sans compte local lisible.
            }
            markOffline()
        } catch (_: Exception) {
            markOffline()
        }
    }

    private fun markOffline() {
        offline = true
        if (calendars.isEmpty()) {
            error = "Menus indisponibles. Vérifiez la connexion et utilisez un compte e-mail."
        }
    }

    private fun loadCachedAccount(id: String) {
        if (id == accountId) return
        accountId = id
        detail = null
        stoppedTimers = emptyList()
        // Autre compte : tout est reprogrammé. Le même compte reconnecté après une purge a un état neuf
        // (voir `rememberMenusState`), donc tout est reprogrammé aussi.
        scheduledReminders = null
        // Affiché sans attendre : une relecture annulée ensuite (compte qui se charge) ne perd pas le cache.
        photosReady = false
        snapshot =
            runCatching {
                Json.parseToJsonElement(cache.getString(id, "{}")!!) as JsonObject
            }.getOrDefault(JsonObject(emptyMap()))
        selectedId = calendars.firstOrNull()?.text("id").orEmpty()
    }

    /** Photos du cache affiché ; repris à la relecture suivante si celle-ci est annulée avant la fin. */
    private suspend fun prepareShownPhotos() {
        if (photosReady) return
        preparePhotos(snapshot.nearEntries())
        photosReady = true
    }

    /** Notifications « à lancer la veille » de tous les calendriers, reprogrammées seulement si elles changent. */
    private fun scheduleIfChanged() {
        val entries = startEntries
        val reminders = RecipeStart.startReminders(java.time.LocalDateTime.now(), entries)
        if (reminders == scheduledReminders) return
        // Un rappel ne doit jamais faire passer le calendrier reçu pour hors connexion.
        runCatching { scheduleReminders(entries) }
            .onSuccess { scheduledReminders = reminders }
            .onFailure { android.util.Log.w("RecipeStart", "Rappels non programmés", it) }
    }

    suspend fun action(
        kind: String,
        args: JsonObject = buildJsonObject {},
    ): JsonObject? {
        if (busy || gateway == null) return null
        busy = true
        return try {
            val (pendingKey, requestId) = requestFor(kind, args)
            val result =
                gateway.menusRequest(
                    kind,
                    buildJsonObject {
                        put("request_id", requestId)
                        if (selectedId.isNotBlank()) put("calendar_id", selectedId)
                        args.forEach { (k, v) -> put(k, v) }
                    },
                )
            cache.edit().remove(pendingKey).apply()
            result.text("calendar_id").takeIf { it.isNotBlank() }?.let { selectedId = it }
            if (kind == "shopping_generate") prepareList(result.text("list_id"))
            reload()
            if (kind == "invite" && !result.flag("sent")) {
                error = "Invitation enregistrée dans l’app, mais l’e-mail n’a pas pu être envoyé."
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion."
            null
        } finally {
            busy = false
        }
    }

    private fun requestFor(
        kind: String,
        args: JsonObject,
    ): Pair<String, String> {
        val intent =
            buildJsonObject {
                put("kind", kind)
                put("calendar_id", selectedId)
                put("args", args)
            }.toString()
        val key = "pending.$accountId"
        val saved =
            runCatching {
                Json.parseToJsonElement(cache.getString(key, "{}")!!) as JsonObject
            }.getOrNull()
        val id =
            if (saved?.text("intent") == intent) saved.text("id") else UUID.randomUUID().toString()
        check(
            cache
                .edit()
                .putString(
                    key,
                    buildJsonObject {
                        put("intent", intent)
                        put("id", id)
                    }.toString(),
                ).commit(),
        )
        return key to id
    }

    suspend fun show(kind: String) {
        when (kind) {
            "share" -> members = action("sharing")?.rows("members").orEmpty()
            "agents" -> grants = action("agent_grants")?.rows("grants").orEmpty()
        }
        dialog = kind
    }

    suspend fun openList(
        id: String,
        open: (String) -> Unit,
    ) {
        try {
            prepareList(id)
            open(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "La liste attend sa synchronisation. Réessayez."
        }
    }
}
