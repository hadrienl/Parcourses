package fr.parcourses.app

import fr.parcourses.core.model.RecipeStart
import fr.parcourses.core.model.RecipeTimes
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

// Lecture des temps (#225) dans l'instantané JSON des menus ; les règles sont dans `:core:model`.

internal fun RecipeTimes.Companion.of(recipe: JsonObject): RecipeTimes =
    of(recipe.optText("prepTime"), recipe.optText("cookTime"), recipe.optText("totalTime"))

private fun JsonObject.optText(key: String) = text(key).takeIf { containsKey(key) }

/** Entrée `menus.entries` du cache des menus ; `null` sans date lisible. */
internal fun RecipeStart.Entry.Companion.of(entry: JsonObject): RecipeStart.Entry? {
    val date = runCatching { LocalDate.parse(entry.text("date")) }.getOrNull()
    val recipe = entry["recipe"] as? JsonObject
    return if (date == null || recipe == null) {
        null
    } else {
        RecipeStart.Entry(entry.text("id"), date, recipe.text("name"), RecipeTimes.of(recipe))
    }
}
