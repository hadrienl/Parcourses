package fr.parcourses.app

import android.content.SharedPreferences
import androidx.core.content.edit
import fr.parcourses.core.model.MenuEntry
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
) {
    /** Première étape non cochée ; `null` si toutes sont faites ou s'il n'y a pas d'étape. */
    fun currentStepIndex(stepCount: Int): Int? = (0 until stepCount).firstOrNull { it !in checkedSteps }

    /** Au moins une étape, toutes cochées ; les ingrédients ne comptent pas. */
    fun isFinished(stepCount: Int): Boolean = stepCount > 0 && currentStepIndex(stepCount) == null

    val isEmpty get() = checkedIngredients.isEmpty() && checkedSteps.isEmpty()

    internal fun toJson() =
        buildJsonObject {
            put("entryId", entryId)
            put("revision", revision)
            put("checkedIngredients", JsonArray(checkedIngredients.map(::JsonPrimitive)))
            put("checkedSteps", JsonArray(checkedSteps.map(::JsonPrimitive)))
            put("updatedAt", updatedAt.toString())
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
            return RecipeProgress(id, revision, indices("checkedIngredients"), indices("checkedSteps"), updated)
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
internal class RecipeProgressStore(
    private val prefs: SharedPreferences,
    private val account: () -> String,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val key get() = "progress.${account()}"

    private fun all(): Map<String, RecipeProgress> =
        runCatching {
            (Json.parseToJsonElement(prefs.getString(key, "{}")!!) as JsonObject)
                .values
                .mapNotNull { (it as? JsonObject)?.let(RecipeProgress::fromJson) }
                .associateBy { it.entryId }
        }.getOrDefault(emptyMap())

    private fun save(map: Map<String, RecipeProgress>) {
        prefs.edit { putString(key, JsonObject(map.mapValues { it.value.toJson() }).toString()) }
    }

    /** Coches du repas ; une revision différente (recette modifiée) les efface. */
    fun progressFor(
        entryId: String,
        revision: Long,
    ): RecipeProgress {
        val stored = all()[entryId]
        if (stored == null || stored.revision == revision) return stored ?: RecipeProgress(entryId, revision)
        save(all() - entryId)
        return RecipeProgress(entryId, revision)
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
    ) = update(entryId, revision) { it.copy(checkedSteps = it.checkedSteps.toggled(index)) }

    /** « Recommencer » : efface les coches et rend l'état d'avant, pour « Annuler ». */
    fun reset(entryId: String): RecipeProgress? {
        val map = all()
        val previous = map[entryId] ?: return null
        save(map - entryId)
        return previous
    }

    /** « Annuler » après « Recommencer ». */
    fun restore(progress: RecipeProgress) {
        save(all() + (progress.entryId to progress))
    }

    /** Ne garde que les repas encore présents dans le calendrier reçu ; aucune limite de durée. */
    fun prune(keeping: Set<String>) {
        val map = all()
        val kept = map.filterKeys { it in keeping }
        if (kept.size != map.size) save(kept)
    }

    /** Repas dont toutes les étapes sont cochées (« Cuisiné ») : lecture seule. Même nom qu'iOS. */
    fun cookedEntryIds(entries: List<MenuEntry>): Set<String> {
        val map = all()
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

    /** Identifiants des repas qui ont des coches (tests). */
    fun storedEntryIds(): List<String> = all().keys.sorted()

    private fun update(
        entryId: String,
        revision: Long,
        change: (RecipeProgress) -> RecipeProgress,
    ): RecipeProgress {
        val map = all()
        val current = map[entryId]?.takeIf { it.revision == revision } ?: RecipeProgress(entryId, revision)
        val next = change(current).copy(updatedAt = clock.instant())
        save(if (next.isEmpty) map - entryId else map + (entryId to next))
        return next
    }
}
