package fr.parcourses.app

import android.content.SharedPreferences
import fr.parcourses.feature.shopping.RecipeContent
import fr.parcourses.feature.shopping.recipes.ListRecipe
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Recettes d'un article depuis la liste (#181) : ce que l'app fournit au mode courses.

/** Dossier du cache des recettes des listes, sous `filesDir`. */
internal const val LIST_RECIPES_DIR = "list-recipes"

/**
 * Le cache des menus du compte [account] (`SharedPreferences` `menus`, clé = id du compte, comme `MenusState`)
 * rattache-t-il [listId] à un lot (`batches[].list_id`) ? Sert à l'entrée « Recettes indisponibles » hors connexion.
 */
internal fun menusCacheHasBatch(
    prefs: SharedPreferences,
    account: String,
    listId: String,
): Boolean {
    val text = prefs.getString(account, null)
    val snapshot = text?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
    return snapshot?.rows("batches")?.any { it.text("list_id") == listId } == true
}

/** Entrée du calendrier telle que la lit `RecipeView` : la recette actuelle d'un repas lié à la liste. */
internal fun ListRecipe.asEntry(): JsonObject =
    buildJsonObject {
        put("id", entryId)
        put("date", date)
        put("position", position)
        servings?.let { put("servings", it) }
        put("revision", revision)
        put("recipe", recipe)
    }

/**
 * Corps de la feuille de recette du mode courses : le composant commun avec l'écran Menus, en lecture seule (pas de
 * cases ni de coches de cuisine), carte « Pour cette recette » en tête, ingrédients consultés marqués.
 */
internal val shoppingRecipeContent: RecipeContent = { recipe, highlighted, lead, close ->
    RecipeDetail(
        entry = recipe.asEntry(),
        mode = RecipeDetailMode.Shopping,
        store = null,
        close = close,
        highlighted = highlighted.toSet(),
        lead = lead,
    )
}
