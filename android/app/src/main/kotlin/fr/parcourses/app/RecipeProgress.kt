package fr.parcourses.app

import android.content.SharedPreferences
import androidx.core.content.edit
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuFavorite
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Instant

/**
 * Coches d'un repas du calendrier en cuisine (#184), propres à l'appareil.
 * Les indices (base 0) désignent les lignes de `recipeIngredient` et `recipeInstructions` ;
 * ils ne valent que pour la `revision` de l'entrée qui les a vus naître.
 */
internal data class RecipeProgress(
    val entryId: String,
    val revision: Long,
    val checkedIngredients: List<Int> = emptyList(),
    val checkedSteps: List<Int> = emptyList(),
    val updatedAt: Instant = Instant.EPOCH,
    val stepTimers: Map<Int, RecipeStepTimer> = emptyMap(),
) {
    /** Première étape non cochée ; `null` si toutes sont faites ou s'il n'y a pas d'étape. */
    fun currentStepIndex(stepCount: Int): Int? = (0 until stepCount).firstOrNull { it !in checkedSteps }

    /** Au moins une étape, toutes cochées ; les ingrédients ne comptent pas. */
    fun isFinished(stepCount: Int): Boolean = stepCount > 0 && currentStepIndex(stepCount) == null

    val isEmpty get() = checkedIngredients.isEmpty() && checkedSteps.isEmpty()

    /**
     * Progrès repris pour une recette modifiée (#229) : un minuteur dont l'étape garde sa place et son texte continue,
     * avec sa coche ; les autres coches sont effacées (#184).
     */
    fun carriedTo(
        revision: Long,
        steps: List<String>,
    ): RecipeProgress {
        val kept =
            stepTimers.filter { (index, timer) -> timer.step.isNotEmpty() && steps.getOrNull(index) == timer.step }
        return RecipeProgress(entryId, revision, emptyList(), kept.keys.sorted(), updatedAt, kept)
    }

    internal fun toJson() =
        buildJsonObject {
            put("entryId", entryId)
            put("revision", revision)
            put("checkedIngredients", JsonArray(checkedIngredients.map(::JsonPrimitive)))
            put("checkedSteps", JsonArray(checkedSteps.map(::JsonPrimitive)))
            put("updatedAt", updatedAt.toString())
            if (stepTimers.isNotEmpty()) {
                put(
                    "stepTimers",
                    JsonObject(stepTimers.mapKeys { it.key.toString() }.mapValues { (_, timer) -> timer.toJson() }),
                )
            }
        }

    internal companion object {
        fun fromJson(json: JsonObject): RecipeProgress? {
            val id = (json["entryId"] as? JsonPrimitive)?.contentOrNull
            val revision = (json["revision"] as? JsonPrimitive)?.longOrNull
            if (id == null || revision == null) return null

            fun indices(key: String) =
                (json[key] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                    ?.filter { it >= 0 }
                    ?.distinct()
                    ?.sorted()
                    .orEmpty()
            val updated =
                (json["updatedAt"] as? JsonPrimitive)?.contentOrNull?.let {
                    runCatching { Instant.parse(it) }.getOrNull()
                } ?: Instant.EPOCH
            val checkedSteps = indices("checkedSteps")
            val timers =
                (json["stepTimers"] as? JsonObject)
                    .orEmpty()
                    .mapNotNull { (key, value) ->
                        val index = key.toIntOrNull()?.takeIf { it in checkedSteps } ?: return@mapNotNull null
                        val timer = (value as? JsonObject)?.let(RecipeStepTimer::fromJson) ?: return@mapNotNull null
                        index to timer
                    }.toMap()
            return RecipeProgress(id, revision, indices("checkedIngredients"), checkedSteps, updated, timers)
        }
    }
}

/** Ajoute l'indice absent ou retire l'indice présent ; résultat trié, sans doublon. */
internal fun List<Int>.toggled(index: Int): List<Int> =
    when {
        index < 0 -> this
        index in this -> this - index
        else -> (this + index).sorted()
    }

/**
 * Dépôt des coches, rangé avec le cache des menus (`SharedPreferences` `menus`, clé `progress.<compte>`),
 * donc vidé à la déconnexion avec lui. Rien ne part au serveur.
 * Une coche est écrite à chaque toucher : elle survit à la rotation, à l'arrière-plan et au redémarrage.
 */
@Suppress("TooManyFunctions") // coches et minuteurs d'un même repas, écrits ensemble
internal class RecipeProgressStore(
    private val prefs: SharedPreferences,
    private val account: () -> String,
    private val clock: Clock = Clock.systemUTC(),
    private val notifications: RecipeStepNotifying? = null,
) {
    private val key get() = "progress.${account()}"

    fun storedProgress(): Map<String, RecipeProgress> =
        runCatching {
            (Json.parseToJsonElement(prefs.getString(key, "{}")!!) as JsonObject)
                .values
                .mapNotNull { (it as? JsonObject)?.let(RecipeProgress::fromJson) }
                .associateBy { it.entryId }
        }.getOrDefault(emptyMap())

    val supportsTimerNotifications: Boolean get() = notifications != null

    private fun save(map: Map<String, RecipeProgress>) {
        prefs.edit { putString(key, JsonObject(map.mapValues { it.value.toJson() }).toString()) }
    }

    /**
     * Coches du repas ; une revision différente (recette modifiée) les efface, sauf les minuteurs dont l'étape est
     * inchangée dans [steps].
     */
    fun progressFor(
        entryId: String,
        revision: Long,
        steps: List<String> = emptyList(),
    ): RecipeProgress {
        val map = storedProgress()
        val stored = map[entryId]
        if (stored == null || stored.revision == revision) return stored ?: RecipeProgress(entryId, revision)
        val next = stored.carriedTo(revision, steps)
        save(if (next.isEmpty) map - entryId else map + (entryId to next))
        cancelTimers(stored, keeping = next)
        rearm(next)
        return next
    }

    fun toggleIngredient(
        entryId: String,
        revision: Long,
        index: Int,
    ) = update(entryId, revision) { it.copy(checkedIngredients = it.checkedIngredients.toggled(index)) }

    fun toggleStep(
        entryId: String,
        revision: Long,
        index: Int,
        durationSeconds: Int? = null,
        title: String = "",
        body: String = "",
        step: String = "",
    ): RecipeProgress {
        val current = progressFor(entryId, revision)
        val checked = current.checkedSteps.toggled(index)
        val oldTimer = current.stepTimers[index]
        val newTimer =
            durationSeconds?.takeIf { index in checked }?.let {
                RecipeStepTimer.start(it, clock.instant()).copy(title = title, body = body, step = step)
            }
        val remaining = current.stepTimers - index
        val timers = if (newTimer == null) remaining else remaining + (index to newTimer)
        val next = update(entryId, revision) { it.copy(checkedSteps = checked, stepTimers = timers) }
        oldTimer?.let { notifications?.cancel(it.id) }
        newTimer?.let { notifications?.schedule(account(), entryId, index, it) }
        return next
    }

    /** « Recommencer » : efface les coches et rend l'état d'avant, pour « Annuler ». */
    fun reset(entryId: String): RecipeProgress? {
        val map = storedProgress()
        val previous = map[entryId] ?: return null
        save(map - entryId)
        cancelTimers(previous)
        return previous.copy(stepTimers = emptyMap())
    }

    /** « Annuler » après « Recommencer ». */
    fun restore(progress: RecipeProgress) {
        val map = storedProgress()
        save(map + (progress.entryId to progress.copy(stepTimers = emptyMap())))
        map[progress.entryId]?.let { cancelTimers(it) }
    }

    /**
     * Ne garde que les repas encore présents dans le calendrier reçu ; aucune limite de durée. Une recette modifiée
     * garde les minuteurs dont l'étape est inchangée dans [steps]. Rend les minuteurs arrêtés avant leur échéance, à
     * annoncer.
     */
    fun prune(
        keeping: Set<String>,
        revisions: Map<String, Long> = emptyMap(),
        steps: Map<String, List<String>> = emptyMap(),
    ): List<RecipeStoppedTimer> {
        val map = storedProgress()
        val kept =
            map
                .filterKeys { it in keeping }
                .mapValues { (id, progress) ->
                    val revision = revisions[id] ?: progress.revision
                    if (revision == progress.revision) progress else progress.carriedTo(revision, steps[id].orEmpty())
                }.filterValues { !it.isEmpty }
        if (kept == map) return emptyList()
        save(kept)
        val now = clock.instant()
        kept.filter { (id, progress) -> progress.revision != map[id]?.revision }.values.forEach(::rearm)
        return map.flatMap { (id, progress) ->
            cancelTimers(progress, keeping = kept[id])
                .filterValues { it.endsAt > now }
                .map { (index, timer) ->
                    RecipeStoppedTimer(
                        timer.id,
                        timer.title,
                        index + 1,
                        removed = id !in keeping,
                        // Gardée avec les coches : l'origine se retrouve après une relance, la copie déjà partie.
                        favorite = progress.revision == MenuFavorite.REVISION,
                    )
                }
        }
    }

    /** Recette modifiée : l'alarme et le widget visent la nouvelle révision. */
    private fun rearm(progress: RecipeProgress) {
        val now = clock.instant()
        progress.stepTimers
            .filterValues { it.endsAt > now }
            .forEach { (index, timer) -> notifications?.schedule(account(), progress.entryId, index, timer) }
    }

    /** Annule les minuteurs absents de [keeping] et les rend. */
    private fun cancelTimers(
        progress: RecipeProgress,
        keeping: RecipeProgress? = null,
    ): Map<Int, RecipeStepTimer> {
        val kept =
            keeping
                ?.stepTimers
                ?.values
                .orEmpty()
                .map { it.id }
        val dropped = progress.stepTimers.filterValues { it.id !in kept }
        dropped.values.forEach { notifications?.cancel(it.id) }
        return dropped
    }

    /** Repas dont toutes les étapes sont cochées (« Cuisiné ») : lecture seule. Même nom qu'iOS. */
    fun cookedEntryIds(entries: List<MenuEntry>): Set<String> {
        val map = storedProgress()
        return entries
            .filter { entry ->
                map[entry.id]?.let {
                    it.revision == entry.revision &&
                        it.isFinished(entry.recipe.stepCount)
                } ==
                    true
            }.map { it.id }
            .toSet()
    }

    private fun update(
        entryId: String,
        revision: Long,
        change: (RecipeProgress) -> RecipeProgress,
    ): RecipeProgress {
        val map = storedProgress()
        val current = map[entryId]?.takeIf { it.revision == revision } ?: RecipeProgress(entryId, revision)
        val next = change(current).copy(updatedAt = clock.instant())
        save(if (next.isEmpty) map - entryId else map + (entryId to next))
        map[entryId]?.takeIf { it.revision != revision }?.let { cancelTimers(it) }
        return next
    }
}

/** Identifiants des repas qui ont des coches (tests). */
internal fun RecipeProgressStore.storedEntryIds(): List<String> = storedProgress().keys.sorted()
