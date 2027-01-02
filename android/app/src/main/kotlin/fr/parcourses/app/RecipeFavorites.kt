package fr.parcourses.app

import android.view.View
import fr.parcourses.core.model.MenuFavorite
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Recettes favorites (#235) : lecture et correction de l'instantané des menus, issue d'un appui sur le cœur.

/** Favori de l'instantané, typé pour le carnet ; `null` sans identifiant ni recette. */
internal fun JsonObject.toMenuFavorite(): MenuFavorite? {
    val id = text("id")
    val recipe = get("recipe") as? JsonObject
    if (id.isBlank() || recipe == null) return null
    return MenuFavorite(id, recipe.toMenuRecipe(), text("servings").toDoubleOrNull(), text("created_at"))
}

/** Copie [id] présentée comme un plat, pour la recette en cuisine : ni calendrier, ni jour ; révision 0. */
internal fun JsonObject.favoriteEntry(id: String): JsonObject? =
    rows("favorites").find { it.text("id") == id }?.let { favorite ->
        buildJsonObject {
            put("id", id)
            put("calendar_id", MenuFavorite.NO_CALENDAR)
            put("servings", favorite["servings"] ?: JsonNull)
            put("recipe", favorite["recipe"] ?: JsonObject(emptyMap()))
            put("revision", MenuFavorite.REVISION)
            put("favorite_id", id)
        }
    }

/** Plats du calendrier dont la recette est en favori. */
internal fun JsonObject.favoriteEntryIds(): Set<String> =
    rows("entries").filter { it.text("favorite_id").isNotBlank() }.map { it.text("id") }.toSet()

/** Ajout confirmé par le serveur : cœur plein sur les plats de même recette, copie en tête des favoris. */
internal fun JsonObject.withFavorite(
    id: String,
    entry: JsonObject,
    createdAt: String,
): JsonObject {
    val known = rows("favorites")
    val copy =
        buildJsonObject {
            put("id", id)
            put("recipe", entry["recipe"] ?: JsonObject(emptyMap()))
            put("servings", entry["servings"] ?: JsonNull)
            put("created_at", createdAt)
        }
    return withRows(
        entries = {
            if (it["recipe"] == entry["recipe"]) JsonObject(it + ("favorite_id" to JsonPrimitive(id))) else it
        },
        favorites = if (known.any { it.text("id") == id }) known else listOf(copy) + known,
    )
}

/** Retrait confirmé par le serveur. */
internal fun JsonObject.withoutFavorite(id: String): JsonObject =
    withRows(
        entries = { if (it.text("favorite_id") == id) JsonObject(it - "favorite_id") else it },
        favorites = rows("favorites").filter { it.text("id") != id },
    )

private fun JsonObject.withRows(
    entries: (JsonObject) -> JsonObject,
    favorites: List<JsonObject>,
) = JsonObject(this + mapOf("entries" to JsonArray(rows("entries").map(entries)), "favorites" to JsonArray(favorites)))

/**
 * Issue d'un appui sur le cœur. La limite vient de la réponse du serveur, jamais du nombre de favoris affichés : à 200
 * favoris, une panne de réseau reste une panne de réseau. Même nom qu'iOS.
 */
internal enum class RecipeFavoriteOutcome { Done, LimitReached, AddFailed, RemoveFailed }

/** Issue de l'enregistrement d'une recette lue sur une photo (#423). */
internal sealed interface RecipeImportOutcome {
    data class Saved(
        val id: String,
    ) : RecipeImportOutcome

    data object LimitReached : RecipeImportOutcome

    /** Pas de connexion. */
    data object Failed : RecipeImportOutcome

    /** Le serveur a répondu, mais n'a pas enregistré la recette. */
    data object Refused : RecipeImportOutcome
}

/**
 * Ce que la recette en cuisine sait du favori : état confirmé par le serveur, action ([toggle], qui confirme d'abord le
 * retrait d'une copie, et annonce sa suite par la vue donnée), et suite d'une recette terminée ou reprise
 * ([onFinished], pour le rappel). [reminds] : un rappel suit la recette terminée, sa notification est à autoriser.
 */
internal data class RecipeFavoriteControl(
    val isFavorite: Boolean,
    val busy: Boolean = false,
    val reminds: Boolean = false,
    val toggle: (View) -> Unit = {},
    val onFinished: (Boolean) -> Unit = {},
)
