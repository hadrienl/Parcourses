package fr.parcourses.feature.shopping.recipes

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// Recettes d'un article depuis la liste (#181). Réponse de menus_execute('list_recipes', {list_id}), contrat
// shared/contracts/list-recipes-v1.schema.json, et règles partagées avec iOS (shared/reference/list_recipes.ts,
// vecteurs shared/test-vectors/list-recipes/). Mêmes noms que sur iOS : voir SYNC.md.

/** Lecture tolérante : les clés inconnues (#180, #182) sont ignorées. */
internal val ListRecipesJson =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

/** Réponse du serveur pour une liste, gardée telle quelle dans le cache de l'appareil. */
@Immutable
@Serializable
data class ListRecipes(
    @SerialName("list_id") val listId: String,
    val recipes: List<ListRecipe> = emptyList(),
    val uses: List<RecipeUse> = emptyList(),
) {
    /** Recettes de l'article, dans l'ordre du menu (date, position, entry_id). */
    fun usesForItem(itemId: String): List<RecipeMenuEntry> = usesForItem(this, itemId)

    fun recipe(entryId: String): ListRecipe? = recipes.firstOrNull { it.entryId == entryId }
}

/**
 * Recette **actuelle** d'un repas du calendrier lié à la liste (décision 3 : pas d'instantané). [recipe] reste un
 * objet JSON : le composant de recette de l'app (`RecipeDetail`) le lit déjà sous cette forme.
 */
@Immutable
@Serializable
data class ListRecipe(
    @SerialName("entry_id") val entryId: String,
    val date: String,
    val position: Int,
    val servings: Double? = null,
    val revision: Long = 1,
    val recipe: JsonObject = JsonObject(emptyMap()),
) {
    val name: String get() = (recipe["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
}

/** Part d'une recette dans un article : quantité de la liste (texte du serveur) et ingrédients à surligner. */
@Immutable
@Serializable
data class RecipeUse(
    @SerialName("item_id") val itemId: String,
    @SerialName("entry_id") val entryId: String,
    @SerialName("ingredient_indexes") val ingredientIndexes: List<Int> = emptyList(),
    val amount: Double = 0.0,
    val unit: String = "",
    val quantity: String = "",
)

/** Au-delà de ce nombre de recettes, le menu n'a qu'une entrée « Recettes (n) ». */
const val MAX_MENU_RECIPES = 3

/** Une recette dans le menu d'appui long et dans la feuille. */
@Immutable
data class RecipeMenuEntry(
    val entryId: String,
    val name: String,
    val quantity: String,
    val date: String,
    val servings: Double?,
    val ingredientIndexes: List<Int>,
)

enum class RecipeMenuKind { None, Unavailable, Recipes, Grouped }

@Immutable
data class RecipeMenu(
    val kind: RecipeMenuKind,
    /** Nombre de recettes de l'article (« Recettes (n) »). */
    val count: Int,
    /** Toutes les recettes, dans l'ordre ; en mode groupé, la feuille s'ouvre sur la première. */
    val entries: List<RecipeMenuEntry>,
) {
    companion object {
        val None = RecipeMenu(RecipeMenuKind.None, 0, emptyList())
    }
}

/** Usages d'un article, triés par date du repas, puis position, puis entry_id ; usages sans recette ignorés. */
fun usesForItem(
    listRecipes: ListRecipes,
    itemId: String,
): List<RecipeMenuEntry> {
    val recipes = listRecipes.recipes.associateBy { it.entryId }
    return listRecipes.uses
        .filter { it.itemId == itemId && it.entryId in recipes }
        .map { it to recipes.getValue(it.entryId) }
        // `compareTo` de Kotlin : ordre des unités de code, comme la référence TypeScript et Swift.
        .sortedWith(compareBy({ it.second.date }, { it.second.position }, { it.second.entryId }))
        .map { (use, recipe) ->
            RecipeMenuEntry(
                entryId = recipe.entryId,
                name = recipe.name,
                quantity = use.quantity,
                date = recipe.date,
                servings = recipe.servings,
                ingredientIndexes = use.ingredientIndexes,
            )
        }
}

/**
 * Menu d'appui long d'un article. [listRecipes] à `null` : pas de cache pour cette liste (jamais chargée en ligne) ;
 * [listFromBatch] : le cache des menus rattache la liste à un lot (`batches[].list_id`).
 */
fun recipeMenu(
    listRecipes: ListRecipes?,
    itemId: String,
    listFromBatch: Boolean,
): RecipeMenu {
    val entries = listRecipes?.let { usesForItem(it, itemId) }.orEmpty()
    return when {
        listRecipes == null && listFromBatch -> RecipeMenu(RecipeMenuKind.Unavailable, 0, emptyList())
        entries.isEmpty() -> RecipeMenu.None
        entries.size > MAX_MENU_RECIPES -> RecipeMenu(RecipeMenuKind.Grouped, entries.size, entries)
        else -> RecipeMenu(RecipeMenuKind.Recipes, entries.size, entries)
    }
}

/** État d'une ligne du mode courses : à prendre, cochée (fil ou panier) ou introuvable. */
enum class RowStatus { ToBuy, Checked, NotFound }

/** Entrée du menu d'appui long d'une ligne. */
sealed interface RowMenuItem {
    data object NotFound : RowMenuItem

    data object Quantity : RowMenuItem

    data class Recipe(
        val entryId: String,
    ) : RowMenuItem

    /** Entrée groupée « Recettes (n) » : ouvre la feuille sur [entryId], la première. */
    data class Recipes(
        val count: Int,
        val entryId: String,
    ) : RowMenuItem

    /** « Recettes indisponibles » : hors connexion, jamais chargées ici. Inactive. */
    data object Unavailable : RowMenuItem
}

@Immutable
data class RowMenu(
    /** Faux : l'appui long ne fait rien (ligne cochée ou introuvable sans recette). */
    val hasMenu: Boolean,
    val items: List<RowMenuItem>,
    /** Actions TalkBack ajoutées après celles de la ligne : « Recette Ratatouille », ou « Recettes ». */
    val accessibilityActions: List<RowMenuItem>,
)

/** Menu d'appui long d'une ligne (décision 4 : aussi sur les lignes cochées et introuvables). */
fun rowMenu(
    status: RowStatus,
    menu: RecipeMenu,
): RowMenu {
    val recipes =
        when (menu.kind) {
            RecipeMenuKind.Recipes -> menu.entries.map { RowMenuItem.Recipe(it.entryId) }
            RecipeMenuKind.Grouped -> listOf(RowMenuItem.Recipes(menu.count, menu.entries.first().entryId))
            else -> emptyList()
        }
    val tail = if (menu.kind == RecipeMenuKind.Unavailable) listOf(RowMenuItem.Unavailable) else recipes
    val base = if (status == RowStatus.ToBuy) listOf(RowMenuItem.NotFound, RowMenuItem.Quantity) else emptyList()
    val items = base + tail
    return RowMenu(items.isNotEmpty(), items, recipes)
}

fun rowMenu(
    status: RowStatus,
    listRecipes: ListRecipes?,
    itemId: String,
    listFromBatch: Boolean,
): RowMenu = rowMenu(status, recipeMenu(listRecipes, itemId, listFromBatch))

/** Recette ouverte dans la feuille, pour un article. État d'interface du mode courses, gardé par le ViewModel. */
@Immutable
data class RecipeSheetTarget(
    val itemId: String,
    val entryId: String,
)

/** Contenu de la feuille : la recette affichée et les autres recettes de la même ligne (« Aussi dans »). */
@Immutable
data class RecipeSheet(
    val entry: RecipeMenuEntry,
    val others: List<RecipeMenuEntry>,
)

/** Feuille de [entryId] pour [itemId] ; `null` si l'article n'a plus cette recette : la feuille se ferme. */
fun recipeSheet(
    listRecipes: ListRecipes?,
    itemId: String,
    entryId: String,
): RecipeSheet? {
    val entries = listRecipes?.let { usesForItem(it, itemId) }.orEmpty()
    return entries
        .firstOrNull { it.entryId == entryId }
        ?.let { entry -> RecipeSheet(entry, entries.filter { it.entryId != entryId }) }
}
