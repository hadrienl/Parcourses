package fr.parcourses.core.model

/**
 * Recette d'un plat des menus (contrat `menu-recipe-v1`), réduite à ce que montrent l'accueil et les menus. Mêmes noms
 * qu'iOS (`MenuRecipe`). La recette complète reste lue dans l'instantané par la fiche recette.
 */
data class MenuRecipe(
    val name: String,
    /** Noms des ingrédients (`recipeIngredient[].name`), dans l'ordre de la recette. */
    val ingredients: List<String> = emptyList(),
)

/** Un plat prévu dans un calendrier de menus. Mêmes noms qu'iOS (`MenuEntry`). */
data class MenuEntry(
    val id: String,
    val calendarId: String,
    /** Jour au format des menus (`yyyy-MM-dd`). */
    val date: String,
    val position: Int,
    val servings: Double?,
    val recipe: MenuRecipe,
    val ready: Boolean = false,
    val shoppingOutdated: Boolean = false,
    /** +1 à chaque modification de l'entrée (#184). */
    val revision: Long = 1,
)
