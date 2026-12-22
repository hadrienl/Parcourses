package fr.parcourses.feature.lists

import fr.parcourses.core.model.MenuFavorite
import fr.parcourses.core.model.MenuRecipe

/** Textes et recherche des favoris du carnet (#235). Fonctions pures, mêmes noms et mêmes règles qu'iOS. */
internal object RecipeFavoriteText {
    private const val SHOWN_INGREDIENTS = 3

    /** Aperçu des ingrédients, pour distinguer deux variantes de même nom : « pommes de terre, raclette, jambon… ». */
    fun ingredients(recipe: MenuRecipe): String {
        val shown = recipe.ingredients.take(SHOWN_INGREDIENTS).joinToString(", ")
        return if (recipe.ingredients.size > SHOWN_INGREDIENTS) "$shown…" else shown
    }

    /** « 35 min · 4 parts ». */
    fun meta(favorite: MenuFavorite): String = DishMeta.compact(favorite.menuEntry)

    /** « Raclette, 35 min · 4 parts, avec pommes de terre, raclette, jambon… ». */
    fun spoken(favorite: MenuFavorite): String =
        listOf(
            favorite.recipe.name,
            DishMeta.spoken(favorite.menuEntry),
            ingredients(favorite.recipe).let { if (it.isEmpty()) it else "avec $it" },
        ).filter { it.isNotEmpty() }.joinToString(", ")

    /** Favoris dont le nom ou un ingrédient contient la recherche (sans casse ni accents), dans l'ordre reçu. */
    fun search(
        favorites: List<MenuFavorite>,
        query: String,
    ): List<MenuFavorite> {
        val needle = RecipeBookIndex.key(query)
        if (needle.isEmpty()) return favorites
        return favorites.filter { favorite ->
            (favorite.recipe.ingredients + favorite.recipe.name).any { needle in RecipeBookIndex.key(it) }
        }
    }
}
