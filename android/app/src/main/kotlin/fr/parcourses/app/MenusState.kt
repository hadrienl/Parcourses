package fr.parcourses.app

import android.content.SharedPreferences
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import fr.parcourses.core.data.moderation.ContentReportErrorKind
import fr.parcourses.core.data.moderation.ModerationFailure
import fr.parcourses.core.data.moderation.ModerationOutcome
import fr.parcourses.core.data.moderation.ModerationService
import fr.parcourses.core.model.MenuAgent
import fr.parcourses.core.model.MenuBatch
import fr.parcourses.core.model.MenuCalendar
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuInvitation
import fr.parcourses.core.model.MenuRecipe
import fr.parcourses.core.model.MenuSnapshot
import fr.parcourses.core.model.MenusAgentCard
import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import fr.parcourses.core.network.RemoteError
import fr.parcourses.core.network.RemoteGateway
import fr.parcourses.core.network.dto.ContentReportKind
import fr.parcourses.feature.lists.MenuModerationTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.time.Duration

internal const val MENU_WEEK_DAYS = 7L

private const val ACTION_FAILED =
    "L’opération n’a pas abouti. Vérifiez les parts, les droits et la connexion. Réactualisez avant de réessayer."
private const val ACTION_BUSY = "Une autre action est en cours. Réessayez dans un instant."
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
    return MenuEntry(
        id = id,
        calendarId = calendarId,
        date = text("date"),
        position = text("position").toIntOrNull() ?: 0,
        servings = text("servings").toDoubleOrNull(),
        recipe = (get("recipe") as? JsonObject ?: JsonObject(emptyMap())).toMenuRecipe(),
        ready = flag("ready"),
        shoppingOutdated = flag("shopping_outdated"),
        revision = text("revision").toLongOrNull() ?: 1L,
        favoriteId = text("favorite_id").ifBlank { null },
    )
}

/** Recette d'un plat ou d'un favori, typée. */
internal fun JsonObject.toMenuRecipe() =
    MenuRecipe(
        name = text("name"),
        ingredients = rows("recipeIngredient").map { it.text("name") },
        times = RecipeTimes.of(this),
        totalTime = text("totalTime").ifBlank { null },
        stepCount = rows("recipeInstructions").size,
        image = menuImage(),
        images = recipeImages(),
    )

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
                    it.text("owner_id").ifBlank { null },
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
        invitations =
            rows("invitations").map {
                MenuInvitation(
                    it.text("id"),
                    it.text("name"),
                    it.text("owner_id").ifBlank { null },
                    it.text("owner_name").ifBlank { null },
                )
            },
        // Un cache antérieur à #235 n'en a pas : la liste est vide.
        favorites = rows("favorites").mapNotNull { it.toMenuFavorite() },
        agents = menuAgents(),
    )

/** Plats que l'accueil peut montrer : à une semaine près. Leurs photos sont préparées hors du fil principal. */
private fun JsonObject.nearEntries(): List<MenuEntry> {
    val days = LocalDate.now().let { it.minusWeeks(1).toString()..it.plusWeeks(1).toString() }
    return menuEntries().filter { it.date in days }
}

/** Témoin des menus sur l'appareil, effacé avec eux par la purge du compte (`RecipeStepNotifications.clearMenus`). */
private const val PURGE_MARKER = "purge-marker"
private val markerLock = Any()

/**
 * Témoin en cours, posé au besoin : une réponse partie avant une purge ne le retrouve plus, comme sur iOS. Commun à
 * [MenusState] et à la relecture en arrière-plan ([RecipeStartMenus]).
 */
internal fun SharedPreferences.purgeMarker(): String =
    // Posé par l'écran ou par un travail de fond : jamais deux témoins différents à la fois.
    synchronized(markerLock) {
        getString(PURGE_MARKER, null)
            ?: UUID.randomUUID().toString().also { edit().putString(PURGE_MARKER, it).apply() }
    }

internal fun SharedPreferences.wasPurged(marker: String) = getString(PURGE_MARKER, null) != marker

/** Compte quitté pendant une lecture : sa réponse n'est ni montrée, ni gardée. */
private class MenusPurged : Exception()

/** Premières cartes de « Favoris », filtre d'office du carnet (#235) : les autres se décodent à leur affichage. */
private fun JsonObject.firstFavorites(): List<MenuEntry> =
    rows("favorites").take(FIRST_FAVORITES).mapNotNull { it.toMenuFavorite()?.menuEntry }

private const val FIRST_FAVORITES = 12

private const val UNAVAILABLE = "Menus indisponibles. Vérifiez la connexion et utilisez un compte e-mail."

/** État du calendrier, isolé du rendu ; le cache est propre au compte et purgé à la déconnexion. */
@Suppress("TooManyFunctions", "LargeClass")
internal class MenusState(
    private val gateway: RemoteGateway?,
    private val cache: SharedPreferences,
    private val prepareList: suspend (String) -> Unit,
    notifications: RecipeStepNotifying? = null,
    private val scheduleReminders: (List<RecipeStart.Entry>) -> Unit = {},
    /** Rappels toujours en place : la relecture en arrière-plan (#230) a pu les remplacer depuis. */
    private val remindersInPlace: (List<RecipeStart.Entry>) -> Boolean = { true },
    private val preparePhotos: suspend (List<MenuEntry>) -> Unit = {},
    /** Lecture et écriture du cache des menus, JSON compris : jamais sur le fil principal. */
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Photos privées des recettes (#182) ; `null` sans Supabase. */
    private val images: MenuImageAccess? = null,
    private val favoriteReminders: RecipeFavoriteReminding? = null,
    /** Signaler et bloquer (#173) ; `null` sans Supabase. */
    private val moderation: ModerationService? = null,
    private val removeRecipePhoto: (String) -> Unit = {},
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

    /**
     * Calendrier pour lequel le dialogue ouvert a été demandé : ses actions le visent, même si la sélection change
     * ensuite (#369).
     */
    var dialogCalendar by mutableStateOf("")
        private set
    var dialog by mutableStateOf<String?>(null)
    var completing by mutableStateOf<MenuBatch?>(null)
    var grants by mutableStateOf(emptyList<JsonObject>())

    /** Agents connectés lus : avant, « Aucun agent connecté » serait faux. */
    var grantsLoaded by mutableStateOf(false)
        private set

    /** Dernière lecture des agents connectés en échec : « Connexion agents » le dit et propose de réessayer. */
    var grantsFailed by mutableStateOf(false)
        private set

    var members by mutableStateOf(emptyList<JsonObject>())

    /** Issue d'un signalement ou d'un blocage (#173), montrée par l'écran Menus puis acquittée. */
    var moderationOutcome by mutableStateOf<ModerationOutcome?>(null)

    /** Même chose pour un membre, montrée dans la feuille « Partager les menus », qui reste ouverte. */
    var memberOutcome by mutableStateOf<ModerationOutcome?>(null)
        private set

    /** Cible du signalement ou du blocage en cours : un indicateur remplace son menu. */
    var moderating by mutableStateOf<String?>(null)
        private set

    /** Prénom des propriétaires des calendriers partagés avec moi, par calendrier ; vide : sans prénom. */
    private var ownerNames by mutableStateOf(emptyMap<String, String>())
    val ownerName get() = ownerNames[selectedId]?.ifBlank { null }
    val canModerate get() = moderation != null

    /** Compte dont l'instantané est affiché, cache compris ; vide tant qu'il est inconnu. */
    var accountId = ""
        private set

    /** La dernière lecture a été refusée : session absente ou expirée. Une panne de réseau n'en dit rien. */
    var sessionRefused = false
        private set

    /** Instantanés reçus du serveur. */
    private var snapshotsRead = 0

    /** Favoris et droits d'agent changés ici : une lecture partie avant est refaite, elle les effacerait. */
    private var serverWrites = 0

    /** Appui sur le cœur en cours, relecture comprise. Ici et non à l'écran : une rotation ne le relâche pas. */
    var favoriteBusy by mutableStateOf(false)
        private set

    /** Échec du dernier appui sur le cœur, affiché jusqu'à sa lecture, même après une rotation. */
    var favoriteFailure by mutableStateOf<RecipeFavoriteOutcome?>(null)

    /** Plats en favori au dernier instantané : leurs rappels sont déjà retirés (#235). */
    private var knownFavorites = emptySet<String>()

    /** Minuteurs arrêtés par une modification du calendrier (#229), affichés jusqu'à leur lecture. */
    var stoppedTimers by mutableStateOf(emptyList<RecipeStoppedTimer>())

    /** Calendrier où le droit d'écrire n'a pas pu être donné à l'agent (#385) ; dit sur la carte. */
    var writingFailedFor by mutableStateOf<String?>(null)
        private set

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

    /** Plat de l'instantané courant, ou copie favorite, par son identifiant, pour la fiche recette. */
    fun entryJson(id: String): JsonObject? =
        snapshot.rows("entries").find { it.text("id") == id } ?: snapshot.favoriteEntry(id)

    /** [id] : copie ouverte depuis « Favoris » (#235), et non plat du calendrier. */
    fun isFavoriteCopy(id: String) = menus.favorites.any { it.id == id }

    fun isFavorite(id: String) = isFavoriteCopy(id) || entries.any { it.id == id && it.favoriteId != null }

    /** Le plat [id], une fois terminé, donne lieu à un rappel : pas encore en favori, réglage actif. */
    fun remindsFavorite(id: String) = !isFavorite(id) && favoriteReminders?.enabled == true

    /** Recette terminée, ou reprise après l'avoir été, sur cet appareil : rappel programmé ou retiré (#235). */
    fun recipeFinished(
        id: String,
        finished: Boolean,
    ) {
        if (!finished) {
            favoriteReminders?.cancel(setOf(id))
            return
        }
        val entry = entries.find { it.id == id && it.favoriteId == null } ?: return
        favoriteReminders?.schedule(
            RecipeDestination(
                accountId = accountId,
                calendarId = entry.calendarId,
                entryId = id,
                revision = entry.revision,
                source = RecipeDestination.FAVORITE_REMINDER,
            ),
            entry.recipe.name,
        )
    }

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
        writingFailedFor = null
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
        // Pris avant le compte : une déconnexion pendant sa lecture se voit aussi.
        val marker = purgeMarker()
        try {
            val id = gateway.currentAccountId().toString()
            ensureNotPurged(marker)
            showAccount(id)
            images?.activate(id)
            val asked = awaitedId
            val (received, text) = readSnapshot(gateway, id, marker)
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
            pruneProgress()
            // Recette mise en favori ailleurs (autre plat, autre appareil, agent) : plus de rappel pour ses plats.
            // Seulement ceux qui viennent de le devenir : la relecture revient toutes les trois secondes.
            val favorites = snapshot.favoriteEntryIds()
            favoriteReminders?.cancel(favorites - knownFavorites)
            knownFavorites = favorites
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

    private fun purgeMarker(): String = cache.purgeMarker()

    private fun wasPurged(marker: String) = cache.wasPurged(marker)

    private fun ensureNotPurged(marker: String) {
        if (wasPurged(marker)) throw MenusPurged()
    }

    /**
     * Instantané du serveur et son texte s'il diffère du cache ; [MenusPurged] si le compte [id] a été quitté
     * entre-temps. Relu si un favori ou les droits d'un agent ont changé pendant la lecture : la réponse pourrait dater
     * d'avant.
     */
    private suspend fun readSnapshot(
        remote: RemoteGateway,
        id: String,
        marker: String,
    ): Pair<JsonObject, String?> {
        while (true) {
            val writes = serverWrites
            val received = remote.menusRequest("snapshot", buildJsonObject {})
            ensureNotPurged(marker)
            prepareNearPhotos(received)
            val text = withContext(io) { received.toString().takeIf { it != cache.getString(id, null) } }
            if (text != null) images?.expect(id, received)
            // Dernière attente avant d'écrire : la lecture survit à l'écran, une déconnexion a pu tout effacer (#243).
            ensureNotPurged(marker)
            if (writes == serverWrites) return received to text
        }
    }

    /** Calendrier complet reçu : les repas supprimés perdent leurs coches. Les favoris gardent les leurs (#235). */
    private fun pruneProgress() {
        // Seulement les recettes commencées : la relecture revient toutes les trois secondes, avec 200 favoris au plus.
        val started = progress.storedProgress().keys
        val recipes = started.mapNotNull(::entryJson).map(::RecipeView).associateBy { it.entryId }
        // Parts ou date changées : le minuteur d'une étape inchangée continue, les autres sont arrêtés et annoncés.
        stoppedTimers +=
            progress.prune(recipes.keys, recipes.mapValues { it.value.revision }, recipes.mapValues { it.value.steps })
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
        preparePhotos(withContext(io) { snapshot.nearEntries() + snapshot.firstFavorites() })

    /** Relit les plats cuisinés : après une relecture, et quand la recette ouverte change ou se ferme. */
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
        if (reminders == scheduledReminders && remindersInPlace(entries)) return
        // Un rappel ne doit jamais faire passer le calendrier reçu pour hors connexion.
        runCatching { scheduleReminders(entries) }
            .onSuccess { scheduledReminders = reminders }
            .onFailure { android.util.Log.w("RecipeStart", "Rappels non programmés", it) }
    }

    /**
     * Envoie une action. Une fois partie, elle va à son terme même si l'écran se ferme : annulée, elle se perdrait sans
     * message. [calendar] : calendrier visé, celui d'un dialogue déjà ouvert ou, sinon, la sélection.
     */
    suspend fun action(
        kind: String,
        args: JsonObject = buildJsonObject {},
        calendar: String = selectedId,
    ): JsonObject? {
        if (busy) error = ACTION_BUSY
        if (busy || gateway == null) return null
        busy = true
        error = null
        return try {
            val (pendingKey, requestId) = requestFor(kind, args, calendar)
            val result =
                withContext(NonCancellable) {
                    gateway.menusRequest(kind, withRequest(requestId, args, calendar))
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

    /**
     * Même création que « Nouveau calendrier », depuis une page d'agent (#396) : son échec se dit là-bas, et non dans
     * Menus. Rend l'identifiant du calendrier ; `null` sans réponse claire.
     */
    suspend fun createFirstCalendar(name: String): String? {
        val result = action("calendar_create", buildJsonObject { put("name", name) })
        val id = result?.text("calendar_id")?.ifBlank { null }
        if (id == null) error = null
        return id
    }

    /** Attend l'action d'un écran déjà quitté ou recréé (#396) : lue avant elle, la liste serait périmée. */
    suspend fun settled() {
        snapshotFlow { busy }.first { !it }
    }

    /** Relit les menus ; vrai si le serveur vient de répondre, et non le cache. */
    suspend fun readAgain(): Boolean {
        val before = snapshotsRead
        reload()
        return snapshotsRead > before
    }

    private fun withRequest(
        requestId: String,
        args: JsonObject,
        calendar: String,
    ) = buildJsonObject {
        put("request_id", requestId)
        if (calendar.isNotBlank()) put("calendar_id", calendar)
        args.forEach { (k, v) -> put(k, v) }
    }

    /**
     * Comme [action], sans relecture ni message dans les menus : l'appelant montre lui-même l'échec, levé. [confirmed]
     * reçoit la réponse du serveur même si l'écran s'est fermé entre-temps.
     */
    private suspend fun send(
        kind: String,
        args: JsonObject,
        confirmed: suspend (JsonObject) -> Unit,
    ) {
        if (busy || gateway == null) throw RemoteError.Unexpected()
        busy = true
        try {
            withContext(NonCancellable) {
                val calendar = selectedId
                val (pendingKey, requestId) = requestFor(kind, args, calendar)
                val marker = purgeMarker()
                val result = gateway.menusRequest(kind, withRequest(requestId, args, calendar))
                // Compte quitté pendant l'opération : sa réponse ne touche plus à l'appareil.
                if (wasPurged(marker)) throw RemoteError.AccountChanged()
                cache.edit().remove(pendingKey).apply()
                confirmed(result)
            }
        } finally {
            busy = false
        }
    }

    /**
     * Ajoute la recette du plat [id] aux favoris, ou retire son favori (#235). Le cœur suit la réponse du serveur, puis
     * l'instantané relu. Après un échec aussi, pour qu'un nouvel essai parte de la révision et du cœur du serveur (plat
     * modifié entre-temps par un proche ou un agent). [settled] reçoit l'issue sans attendre cette relecture.
     */
    suspend fun toggleFavorite(
        id: String,
        settled: (RecipeFavoriteOutcome) -> Unit = {},
    ): RecipeFavoriteOutcome {
        favoriteBusy = true
        try {
            // Mené au bout même si l'écran est recréé : son échec doit encore se dire.
            val outcome = withContext(NonCancellable) { changeFavorite(id) }
            settled(outcome)
            reload()
            return outcome
        } finally {
            favoriteBusy = false
        }
    }

    /**
     * Enregistre une recette lue sur une photo (#423). Après un échec, les menus sont relus : si seule la réponse s'est
     * perdue, la recette apparaît, et un nouvel essai la retrouve sans la dupliquer.
     */
    suspend fun importFavorite(payload: JsonObject): RecipeImportOutcome {
        val owner = accountId
        var favorite: String? = null
        return try {
            send("favorite_import", payload) { result ->
                favorite = result.text("favorite_id").ifBlank { null }
                favorite?.let { id -> correct(owner) { it.withFavorite(id, payload, Instant.now().toString()) } }
            }
            reload()
            favorite?.takeIf { accountId == owner }?.let(RecipeImportOutcome::Saved) ?: RecipeImportOutcome.Refused
        } catch (e: CancellationException) {
            throw e
        } catch (e: RemoteError.Constraint) {
            reload()
            if (e.code == MenuFavorite.LIMIT_CODE) RecipeImportOutcome.LimitReached else RecipeImportOutcome.Refused
        } catch (_: RemoteError.Network) {
            reload()
            RecipeImportOutcome.Failed
        } catch (_: Exception) {
            reload()
            RecipeImportOutcome.Refused
        }
    }

    private suspend fun changeFavorite(id: String): RecipeFavoriteOutcome {
        val entry = entryJson(id)
        val favorite = entry?.text("favorite_id")?.ifBlank { null }
        val failed = if (favorite == null) RecipeFavoriteOutcome.AddFailed else RecipeFavoriteOutcome.RemoveFailed
        val outcome =
            try {
                when {
                    entry == null -> {
                        failed
                    }

                    favorite == null -> {
                        addFavorite(entry)
                        RecipeFavoriteOutcome.Done
                    }

                    else -> {
                        removeFavorite(favorite)
                        RecipeFavoriteOutcome.Done
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RemoteError.Constraint) {
                if (e.code == MenuFavorite.LIMIT_CODE) RecipeFavoriteOutcome.LimitReached else failed
            } catch (_: Exception) {
                failed
            }
        favoriteFailure = outcome.takeIf { it != RecipeFavoriteOutcome.Done }
        return outcome
    }

    private suspend fun addFavorite(entry: JsonObject) {
        val owner = accountId
        val args =
            buildJsonObject {
                put("entry_id", entry.text("id"))
                put("expected_revision", RecipeView(entry).revision)
            }
        send("favorite_add", args) { result ->
            // Plat ajouté : le rappel après la recette n'a plus lieu d'être.
            favoriteReminders?.cancel(setOf(entry.text("id")))
            val id = result.text("favorite_id")
            if (id.isNotBlank()) correct(owner) { it.withFavorite(id, entry, Instant.now().toString()) }
        }
    }

    private suspend fun removeFavorite(favorite: String) {
        val owner = accountId
        send("favorite_remove", buildJsonObject { put("favorite_id", favorite) }) {
            correct(owner) { it.withoutFavorite(favorite) }
            withContext(io) { removeRecipePhoto(favorite) }
            // Remis en favori ailleurs, le plat comptera comme un nouveau favori : son rappel sera retiré.
            knownFavorites = knownFavorites intersect snapshot.favoriteEntryIds()
        }
    }

    /** Corrige l'instantané affiché et sa copie hors connexion d'après une réponse du serveur. */
    private suspend fun correct(
        owner: String,
        change: (JsonObject) -> JsonObject,
    ) {
        if (accountId != owner) return
        serverWrites++
        val corrected = change(snapshot)
        snapshot = corrected
        val marker = purgeMarker()
        withContext(io) {
            val text = corrected.toString()
            if (!wasPurged(marker)) cache.edit().putString(owner, text).apply()
        }
    }

    /**
     * Prénom du propriétaire du calendrier partagé affiché, lu une fois : l'instantané ne donne que son compte. En
     * échec, « Un autre membre » le remplace jusqu'à la lecture suivante.
     */
    suspend fun loadOwnerName() {
        val server = gateway ?: return
        val calendar =
            menus.calendars.find { it.id == selectedId && !it.isOwner && it.id !in ownerNames } ?: return
        try {
            val read = server.menusRequest("sharing", buildJsonObject { put("calendar_id", calendar.id) })
            ownerNames = ownerNames + (calendar.id to read.text("owner_name"))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Lu de nouveau à l'ouverture du menu.
        }
    }

    /** « Signaler » ; [block] : « Signaler et bloquer » (#173). */
    suspend fun report(
        target: MenuModerationTarget,
        block: Boolean,
    ) = moderate(target, failedBlock = false) { service ->
        service.reportContent(target.kind, target.id, block, blockedUser = target.userId.takeIf { block })
        if (block) {
            ModerationOutcome.ReportedAndBlocked(target.name, target.calendarName)
        } else {
            ModerationOutcome.Reported
        }
    }

    /** « Bloquer {prénom} » (#173 §6) : je quitte ses calendriers, et cette personne quitte les miens. */
    suspend fun block(target: MenuModerationTarget) {
        val userId = target.userId ?: return
        moderate(target, failedBlock = true) { service ->
            service.blockUser(userId)
            ModerationOutcome.Blocked(target.name, target.calendarName)
        }
    }

    /**
     * Une fois parti, l'envoi va à son terme et son issue est gardée, même si l'écran est recréé. Cible disparue ou
     * compte bloqué : elle quitte l'appareil tout de suite, même si la relecture échoue.
     */
    private suspend fun moderate(
        target: MenuModerationTarget,
        failedBlock: Boolean,
        send: suspend (ModerationService) -> ModerationOutcome,
    ) {
        val service = moderation ?: return
        if (busy) {
            error = ACTION_BUSY
            return
        }
        val owner = accountId
        val marker = purgeMarker()
        busy = true
        moderating = target.id
        val changed =
            try {
                withContext(NonCancellable) {
                    val outcome =
                        try {
                            send(service)
                        } catch (e: ModerationFailure) {
                            if (e.kind == ContentReportErrorKind.NotFound) {
                                ModerationOutcome.Gone
                            } else {
                                ModerationOutcome.Failed(e.kind, failedBlock)
                            }
                        }
                    // Compte quitté pendant l'envoi : ses menus, effacés, ne reviennent pas sur l'appareil.
                    if (wasPurged(marker)) return@withContext false
                    val changed = outcome != ModerationOutcome.Reported && outcome !is ModerationOutcome.Failed
                    if (changed) forget(target, owner, blocked = outcome != ModerationOutcome.Gone)
                    // Feuille fermée avant la réponse : l'écran dit l'issue, sinon elle se perdrait.
                    if (target.kind == ContentReportKind.Member && dialog == "share") {
                        memberOutcome = outcome
                    } else {
                        moderationOutcome = outcome
                    }
                    changed
                }
            } finally {
                moderating = null
                busy = false
            }
        if (changed) reload()
    }

    private suspend fun forget(
        target: MenuModerationTarget,
        owner: String,
        blocked: Boolean,
    ) {
        if (target.kind == ContentReportKind.Member) members = members.filter { it.text("user_id") != target.id }
        correct(owner) { it.withoutModerated(target.id, target.userId.takeIf { blocked }) }
        if (calendars.none { it.text("id") == selectedId }) settleSelection(null)
        // Sans attendre la relecture, qui peut échouer : un plat du calendrier quitté ne sonne plus.
        scheduleIfChanged()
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
                dialogCalendar,
            ) ?: return
        dialog = null
        openList(result.text("list_id"))
    }

    private fun requestFor(
        kind: String,
        args: JsonObject,
        calendar: String,
    ): Pair<String, String> {
        val intent =
            buildJsonObject {
                put("kind", kind)
                put("calendar_id", calendar)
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
        val asked = selectedId
        if (kind == "share") {
            val read = action("sharing", calendar = asked)?.rows("members").orEmpty()
            // Autre calendrier choisi avant la réponse : la feuille montrerait les membres du précédent (#369).
            if (selectedId != asked) return
            // Écran quitté pendant la demande : le dialogue s'ouvrirait tout seul à la visite suivante.
            currentCoroutineContext().ensureActive()
            members = read
        }
        dialogCalendar = asked
        memberOutcome = null
        dialog = kind
    }

    /** « Inviter » dans la feuille ouverte ; elle se ferme si le serveur l'a fait. */
    suspend fun invite(
        email: String,
        viewer: Boolean,
    ) {
        val calendar = dialogCalendar
        val args =
            buildJsonObject {
                put("email", email)
                put("role", if (viewer) "viewer" else "editor")
            }
        val sent = action("invite", args, calendar) != null
        // Fermée pendant l'envoi, puis un autre dialogue ouvert : celui-là reste.
        if (sent && dialog == "share" && dialogCalendar == calendar) dialog = null
    }

    /** « Retirer l'accès ». Comme iOS : retiré de la liste seulement si le serveur l'a fait. */
    suspend fun removeMember(id: String) {
        val calendar = dialogCalendar
        val removed = action("member_remove", buildJsonObject { put("user_id", id) }, calendar) != null
        if (removed && dialogCalendar == calendar) members = members.filter { it.text("user_id") != id }
    }

    /**
     * Agents connectés, lus à chaque affichage de « Connexion agents » : une rotation pendant la lecture la relance au
     * lieu de laisser une liste vide.
     */
    suspend fun loadGrants() {
        // Lecture seule : ni verrou `busy` ni envoi non annulable, réservés aux écritures. Une lecture annulée par la
        // rotation laisserait sinon `busy` levé, et la page recréée ne pourrait plus lire.
        val server = gateway ?: return
        grantsFailed = false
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
                grantsFailed = true
                return
            }
        grants = read
        grantsLoaded = true
    }

    /** Retire l'accès de l'agent [clientId] ; faux, et [error] dit pourquoi, si le serveur ne l'a pas fait. */
    suspend fun revoke(clientId: String): Boolean {
        action("agent_revoke", buildJsonObject { put("client_id", clientId) }) ?: return false
        grants = grants.filter { it.text("client_id") != clientId }
        return true
    }

    /**
     * Donne à l'agent [clientId] le droit d'écrire dans [calendar] (#385). `agent_grant` remplace tous ses droits : ils
     * sont relus juste avant, et renvoyés avec ce seul changement. Réponse perdue : l'instantané relu tranche.
     */
    suspend fun allowWriting(
        clientId: String,
        calendar: String,
    ) {
        val server = gateway ?: return
        if (busy) return
        busy = true
        writingFailedFor = null
        try {
            // Mené au bout même si l'écran se ferme : à la visite suivante, la carte dit l'état réel.
            withContext(NonCancellable) {
                val marker = purgeMarker()
                val given =
                    try {
                        sendWriting(server, clientId, calendar, marker)
                        true
                    } catch (_: Exception) {
                        false
                    }
                // Une relecture partie avant l'envoi remettrait les anciens droits à l'écran.
                serverWrites++
                if (wasPurged(marker)) return@withContext
                reload()
                val agent = menus.agents?.find { it.clientId == clientId }
                if (!given && agent?.canWrite(calendar) != true) writingFailedFor = calendar
            }
        } finally {
            busy = false
        }
    }

    private suspend fun sendWriting(
        server: RemoteGateway,
        clientId: String,
        calendar: String,
        marker: String,
    ) {
        val agents = server.menusRequest("snapshot", buildJsonObject {}).toMenuSnapshot().agents
        // Compte quitté pendant la lecture : ces droits ne sont pas ceux du suivant.
        ensureNotPurged(marker)
        val agent = agents?.find { it.clientId == clientId }
        // Révoqué entre-temps : ne pas lui rendre l'accès.
        check(agent != null && agent.kind == MenuAgent.Kind.OAuth) { "agent absent" }
        if (agent.canWrite(calendar)) return
        server.menusRequest(
            "agent_grant",
            buildJsonObject {
                // Toujours neuf : rejouée, une demande ancienne n'écrirait rien.
                put("request_id", UUID.randomUUID().toString())
                put("client_id", clientId)
                putJsonArray("calendars") {
                    MenusAgentCard.grantCalendars(agent, calendar).forEach { (id, writable) ->
                        addJsonObject {
                            put("id", id)
                            put("writable", writable)
                        }
                    }
                }
            },
        )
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
