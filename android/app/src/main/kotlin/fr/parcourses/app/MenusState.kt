package fr.parcourses.app

import android.content.SharedPreferences
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
import kotlin.time.Duration

internal const val MENU_WEEK_DAYS = 7L

private const val ACTION_FAILED =
    "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion. Réactualisez avant de réessayer."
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
                totalTime = recipe.text("totalTime").ifBlank { null },
                stepCount = recipe.rows("recipeInstructions").size,
                image = recipe.menuImage(),
                images = recipe.recipeImages(),
            ),
        ready = flag("ready"),
        shoppingOutdated = flag("shopping_outdated"),
        revision = text("revision").toLongOrNull() ?: 1L,
    )
}

internal fun JsonObject.menuEntries(): List<MenuEntry> = rows("entries").mapNotNull { it.toMenuEntry() }

/** Instantané du serveur, typé pour les écrans. */
internal fun JsonObject.toMenuSnapshot() =
    MenuSnapshot(
        calendars =
            rows("calendars").map {
                MenuCalendar(
                    it.text("id"),
                    it.text("name"),
                    it.text("role"),
                    it.text("suggested_start").ifBlank { null },
                )
            },
        entries = menuEntries(),
        batches =
            rows("batches").map {
                MenuBatch(
                    id = it.text("id"),
                    calendarId = it.text("calendar_id"),
                    listId = it.text("list_id").ifBlank { null },
                    startDate = it.text("start_date"),
                    endDate = it.text("end_date"),
                    completedAt = it.text("completed_at").ifBlank { null },
                )
            },
        invitations = rows("invitations").map { MenuInvitation(it.text("id"), it.text("name")) },
    )

/** Plats que l'accueil peut montrer : à une semaine près. Leurs photos sont préparées hors du fil principal. */
private fun JsonObject.nearEntries(): List<MenuEntry> {
    val days = LocalDate.now().let { it.minusWeeks(1).toString()..it.plusWeeks(1).toString() }
    return menuEntries().filter { it.date in days }
}

/** Témoin des menus sur l'appareil, effacé avec eux par la purge du compte (`RecipeStepNotifications.clearMenus`). */
private const val PURGE_MARKER = "purge-marker"

/** Compte quitté pendant une lecture : sa réponse n'est ni montrée, ni gardée. */
private class MenusPurged : Exception()

private const val UNAVAILABLE = "Menus indisponibles. Vérifiez la connexion et utilisez un compte e-mail."

/** État du calendrier, isolé du rendu ; le cache est propre au compte et purgé à la déconnexion. */
@Suppress("TooManyFunctions")
internal class MenusState(
    private val gateway: RemoteGateway?,
    private val cache: SharedPreferences,
    private val prepareList: suspend (String) -> Unit,
    notifications: RecipeStepNotifying? = null,
    private val scheduleReminders: (List<RecipeStart.Entry>) -> Unit = {},
    private val preparePhotos: suspend (List<MenuEntry>) -> Unit = {},
    /** Lecture et écriture du cache des menus, JSON compris : jamais sur le fil principal. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Photos privées des recettes (#182) ; `null` sans Supabase. */
    private val images: MenuImageAccess? = null,
) {
    var snapshot by mutableStateOf(JsonObject(emptyMap()))
    var selectedId by mutableStateOf("")
    var offline by mutableStateOf(false)
    var busy by mutableStateOf(false)
    private var shownError by mutableStateOf<String?>(null)

    /** Nombre d'erreurs signalées : deux échecs de suite portent le même texte, l'écran doit voir le second. */
    var errorCount by mutableStateOf(0)
        private set
    var error: String?
        get() = shownError
        set(value) {
            shownError = value
            if (value != null) errorCount++
        }

    /** Calendrier créé, choisi dès qu'un instantané le contient : [selectedId] reste parmi ceux reçus. */
    private var awaitedId by mutableStateOf<String?>(null)

    /** Premier calendrier créé, pas encore relu : ce n'est pas « aucun calendrier », qui inviterait à un doublon. */
    val awaitsFirstCalendar get() = awaitedId != null && calendars.isEmpty()
    var dialog by mutableStateOf<String?>(null)
    var completing by mutableStateOf<MenuBatch?>(null)
    var grants by mutableStateOf(emptyList<JsonObject>())

    /** Agents connectés lus depuis l'ouverture de la feuille : avant, « Aucun agent connecté » serait faux. */
    var grantsLoaded by mutableStateOf(false)
        private set

    /** Agent dont la feuille des agents montre la marche à suivre (#158, lot 1) ; `null` : la liste. */
    var agentClient by mutableStateOf<AgentClient?>(null)

    /** Code saisi dans la feuille des agents (#158, lot 2) : la racine présente la demande. */
    var pairingRequested by mutableStateOf<PairingSecret?>(null)

    fun approvePairing(secret: PairingSecret) {
        pairingRequested = secret
        dialog = null
    }

    var members by mutableStateOf(emptyList<JsonObject>())

    /** Compte dont l'instantané est affiché, cache compris ; vide tant qu'il est inconnu. */
    var accountId = ""
        private set

    /** La dernière lecture a été refusée : session absente ou expirée. Une panne de réseau n'en dit rien. */
    var sessionRefused = false
        private set

    /** Instantanés reçus du serveur. */
    private var snapshotsRead = 0

    /** Minuteurs arrêtés par une modification du calendrier (#229), affichés jusqu'à leur lecture. */
    var stoppedTimers by mutableStateOf(emptyList<RecipeStoppedTimer>())

    /** Photos de l'instantané affiché décodées : sinon l'accueil montre l'illustration d'attente. */
    var photosReady by mutableStateOf(false)
        private set

    /** Menus reçus au moins une fois, ou relus dans le cache : sans eux, l'écran Menus attend au lieu d'être vide. */
    var hasSnapshot by mutableStateOf(false)
        private set

    /** Plats cuisinés sur ce téléphone (#184). */
    var cooked by mutableStateOf(emptySet<String>())
        private set

    /** [cooked] a été lu pour des menus reçus ou relus dans le cache, et non avant leur arrivée. */
    var cookedReady by mutableStateOf(false)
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

    /** Instantané typé (accueil, menus), de tous les calendriers. Recalculé à chaque nouvel instantané. */
    val menus by derivedStateOf { snapshot.toMenuSnapshot() }
    val entries get() = menus.entries

    /** Plat de l'instantané courant par son identifiant, pour la fiche recette. */
    fun entryJson(id: String): JsonObject? = snapshot.rows("entries").find { it.text("id") == id }

    val selected
        get() = calendars.find { it.text("id") == selectedId }

    val canWrite
        get() = selected?.text("role") in listOf("owner", "editor")

    /**
     * Écran Menus quitté : la visite suivante n'en garde rien, l'état survit à l'écran (#226). À la sortie et non à
     * l'ouverture : l'échec d'un envoi encore en cours arrive après, et se lit à la visite suivante.
     */
    fun left() {
        completing = null
        dialog = null
        error = null
    }

    /** Calendrier choisi dans le menu de l'écran. */
    fun choose(id: String) {
        selectedId = id
        awaitedId = null
    }

    /** Choix à faire avec l'instantané reçu. [asked] : calendrier attendu au moment de la demande. */
    private fun settleSelection(asked: String?) {
        val ids = calendars.map { it.text("id") }
        val awaited = awaitedId?.takeIf { it in ids }
        if (awaited != null) {
            selectedId = awaited
        } else if (selectedId !in ids) {
            selectedId = ids.firstOrNull().orEmpty()
        }
        // Une relecture partie avant la création ne contient pas encore le calendrier : il reste attendu.
        if (awaited != null || awaitedId == asked) awaitedId = null
    }

    suspend fun reload() {
        if (gateway == null) {
            error = "Connectez-vous pour accéder aux menus partagés."
            return
        }
        val marker = purgeMarker()
        try {
            val id = gateway.currentAccountId().toString()
            ensureNotPurged(marker)
            showAccount(id)
            images?.activate(id)
            val asked = awaitedId
            val received = gateway.menusRequest("snapshot", buildJsonObject {})
            prepareNearPhotos(received)
            val text = withContext(io) { received.toString().takeIf { it != cache.getString(id, null) } }
            if (text != null) images?.expect(id, received)
            // Dernière attente avant d'écrire : la lecture survit à l'écran, une déconnexion a pu tout effacer (#243).
            ensureNotPurged(marker)
            snapshot = received
            settleSelection(asked)
            hasSnapshot = true
            snapshotsRead++
            sessionRefused = false
            text?.let {
                cache.edit().putString(id, it).apply()
                images?.reconcile(id)
            }
            images?.prefetch(entries)
            // Calendrier complet reçu : les repas supprimés perdent leurs coches.
            val entries = snapshot.rows("entries").associateBy { it.text("id") }
            val revisions = entries.mapValues { (_, entry) -> entry.text("revision").toLongOrNull() ?: 1L }
            // Parts ou date changées : le minuteur d'une étape inchangée continue, les autres sont arrêtés et annoncés.
            val steps = entries.mapValues { (_, entry) -> RecipeView(entry).steps }
            stoppedTimers += progress.prune(revisions.keys, revisions, steps)
            refreshCooked()
            ensureNotPurged(marker)
            scheduleIfChanged()
            offline = false
            if (error == UNAVAILABLE) error = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: MenusPurged) {
            // Rien à dire : la session suivante lira ses propres menus.
        } catch (_: RemoteError.Unauthorized) {
            sessionRefused = true
            markOffline()
        } catch (_: RemoteError.Network) {
            showStoredAccount()
            markOffline()
        } catch (_: Exception) {
            markOffline()
        }
    }

    /** Témoin en cours, posé au besoin : une réponse partie avant une purge ne le retrouve plus, comme sur iOS. */
    private fun purgeMarker(): String =
        cache.getString(PURGE_MARKER, null)
            ?: UUID.randomUUID().toString().also { cache.edit().putString(PURGE_MARKER, it).apply() }

    private fun ensureNotPurged(marker: String) {
        if (cache.getString(PURGE_MARKER, null) != marker) throw MenusPurged()
    }

    /**
     * Relit les menus en attendant [limit] au plus ; vrai si le serveur a répondu à temps. Sinon l'instantané gardé sur
     * l'appareil est montré, et la lecture continue dans [scope] (#243).
     */
    suspend fun reloadWithin(
        limit: Duration,
        scope: CoroutineScope,
    ): Boolean {
        val before = snapshotsRead
        sessionRefused = false
        val reading = scope.launch { reload() }
        withTimeoutOrNull(limit) { reading.join() }
        if (snapshotsRead > before) return true
        // À froid, le compte lui-même peut attendre le réseau : celui de la session gardée suffit à lire le cache.
        if (accountId.isEmpty()) showStoredAccount()
        return false
    }

    /** Sans réseau, le compte gardé sur l'appareil retrouve ses menus et ses minuteurs (#229). */
    private suspend fun showStoredAccount() {
        try {
            gateway?.storedSessionAccount()?.accountId?.toString()?.let {
                showAccount(it)
                images?.activate(it)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Compte local illisible ou photo en échec : l'app reste hors ligne avec ce qui est déjà affiché.
        }
    }

    private fun markOffline() {
        offline = true
        // Relu toutes les 3 s : l'erreur déjà affichée n'est ni remplacée, ni signalée de nouveau.
        if (calendars.isEmpty() && error == null) error = UNAVAILABLE
    }

    /** Affiche le cache du compte [id] s'il n'est pas déjà affiché, puis prépare ses photos. */
    private suspend fun showAccount(id: String) {
        // Cache lu avant de changer de compte : une relecture annulée pendant la lecture ne perd rien.
        val cached = if (id == accountId) null else readCache(id)
        // Une autre relecture a pu aboutir entre-temps : son instantané est plus récent que le cache.
        if (cached != null && id != accountId) {
            accountId = id
            stoppedTimers = emptyList()
            // Autre compte : tout est reprogrammé. Le même compte reconnecté après une purge a un état neuf
            // (voir `rememberMenusState`), donc tout est reprogrammé aussi.
            scheduledReminders = null
            // Affiché sans attendre : une relecture annulée ensuite (compte qui se charge) ne perd pas le cache.
            photosReady = false
            snapshot = cached
            hasSnapshot = cached.isNotEmpty()
            cookedReady = false
            awaitedId = null
            selectedId = calendars.firstOrNull()?.text("id").orEmpty()
        }
        // Repris ici si la relecture précédente a été annulée avant la fin.
        if (!photosReady) {
            refreshCooked()
            prepareNearPhotos(snapshot)
            photosReady = true
        }
    }

    private suspend fun readCache(id: String): JsonObject =
        withContext(io) {
            runCatching { Json.parseToJsonElement(cache.getString(id, "{}")!!) as JsonObject }
                .getOrDefault(JsonObject(emptyMap()))
        }

    private suspend fun prepareNearPhotos(snapshot: JsonObject) =
        preparePhotos(withContext(io) { snapshot.nearEntries() })

    /** Relit les plats cuisinés : après une relecture, et à la fermeture d'une recette. */
    suspend fun refreshCooked() {
        val entries = entries
        val loaded = hasSnapshot
        cooked = withContext(io) { progress.cookedEntryIds(entries) }
        cookedReady = loaded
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

    /**
     * Envoie une action. Une fois partie, elle va à son terme même si l'écran se ferme : annulée, elle se perdrait sans
     * message.
     */
    suspend fun action(
        kind: String,
        args: JsonObject = buildJsonObject {},
    ): JsonObject? {
        if (busy) error = "Une autre action est en cours. Réessayez dans un instant."
        if (busy || gateway == null) return null
        busy = true
        error = null
        return try {
            val (pendingKey, requestId) = requestFor(kind, args)
            val result =
                withContext(NonCancellable) {
                    gateway.menusRequest(
                        kind,
                        buildJsonObject {
                            put("request_id", requestId)
                            if (selectedId.isNotBlank()) put("calendar_id", selectedId)
                            args.forEach { (k, v) -> put(k, v) }
                        },
                    )
                }
            if (kind == "calendar_create") awaitedId = result.text("calendar_id").ifBlank { null }
            if (kind == "shopping_generate") {
                val id = result.text("list_id")
                require(id.isNotBlank())
                prepareList(id)
            } else {
                cache.edit().remove(pendingKey).apply()
            }
            reload()
            if (kind == "shopping_generate") {
                // La rotation peut annuler la relecture : la même période doit alors reprendre la même requête.
                currentCoroutineContext().ensureActive()
                cache.edit().remove(pendingKey).apply()
            }
            if (kind == "invite" && !result.flag("sent")) {
                error = "Invitation enregistrée dans l’app, mais l’e-mail n’a pas pu être envoyé."
            }
            result
        } catch (_: TimeoutCancellationException) {
            error = "La liste attend sa synchronisation. Réessayez."
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = ACTION_FAILED
            null
        } finally {
            busy = false
        }
    }

    suspend fun generateList(
        from: String,
        until: String,
        openList: (String) -> Unit,
    ) {
        if (busy || dialog != "period") return
        val result =
            action(
                "shopping_generate",
                buildJsonObject {
                    put("start_date", from)
                    put("end_date", until)
                },
            ) ?: return
        dialog = null
        openList(result.text("list_id"))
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
            "share" -> {
                members = action("sharing")?.rows("members").orEmpty()
            }

            // Comme iOS, la feuille des agents s'ouvre tout de suite, sur l'adresse ; elle lit ses agents elle-même
            // (`loadGrants`), comme le `.task` d'iOS (#226, écart 9).
            "agents" -> {
                grants = emptyList()
                grantsLoaded = false
                agentClient = null
                dialog = kind
                return
            }
        }
        // Écran quitté pendant la demande : le dialogue s'ouvrirait tout seul à la visite suivante.
        currentCoroutineContext().ensureActive()
        dialog = kind
    }

    /**
     * Agents autorisés, lus à chaque affichage de la feuille : une rotation pendant la lecture la relance au lieu de
     * laisser une liste vide. Feuille fermée entre-temps : rien à montrer.
     */
    suspend fun loadGrants() {
        // Lecture seule : ni verrou `busy` ni envoi non annulable, réservés aux écritures. Une lecture annulée par la
        // rotation laisserait sinon `busy` levé, et la feuille recréée ne pourrait plus lire.
        val server = gateway ?: return
        val read =
            try {
                server
                    .menusRequest(
                        "agent_grants",
                        buildJsonObject { if (selectedId.isNotBlank()) put("calendar_id", selectedId) },
                    ).rows("grants")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = ACTION_FAILED
                return
            }
        if (dialog == "agents") {
            grants = read
            grantsLoaded = true
        }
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
