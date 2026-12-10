// Recettes d'un article depuis la liste (#181) : référence des règles partagées par iOS et Android.
// Entrée : la réponse de menus_execute('list_recipes', {list_id}) telle que l'app la garde en cache
// (clés du serveur, voir shared/contracts/list-recipes-v1.schema.json). Sortie : le menu d'appui long.

/** Recette actuelle d'un repas lié à la liste (entrée `menus.entries`). */
export interface ListRecipe {
  entry_id: string;
  date: string;
  position: number;
  servings: number | null;
  revision: number;
  recipe: { name: string; [key: string]: unknown };
}

/** Part d'une recette dans un article : quantité calculée à la génération, index dans la recette actuelle. */
export interface RecipeUse {
  item_id: string;
  entry_id: string;
  ingredient_indexes: number[];
  amount: number;
  unit: string;
  quantity: string;
}

export interface ListRecipes {
  list_id: string;
  recipes: ListRecipe[];
  uses: RecipeUse[];
}

/** Au-delà de ce nombre de recettes, le menu n'a qu'une entrée « Recettes (n) ». */
export const MAX_MENU_RECIPES = 3;

export interface RecipeMenuEntry {
  entryId: string;
  name: string;
  quantity: string;
  date: string;
  servings: number | null;
  ingredientIndexes: number[];
}

export type RecipeMenuKind = "none" | "unavailable" | "recipes" | "grouped";

export interface RecipeMenu {
  kind: RecipeMenuKind;
  /** Nombre de recettes de l'article (affiché dans « Recettes (n) »). */
  count: number;
  /** Toutes les recettes, dans l'ordre ; en mode `grouped`, la feuille s'ouvre sur la première. */
  entries: RecipeMenuEntry[];
}

/** Ordre des unités de code, comme `compareTo` en Kotlin et `<` en Swift, sans règle de langue. */
function byCodeUnit(a: string, b: string): number {
  if (a === b) return 0;
  return a < b ? -1 : 1;
}

/** Usages d'un article, triés par date du repas, puis position, puis entry_id ; usages sans recette ignorés. */
export function usesForItem(listRecipes: ListRecipes, itemId: string): RecipeMenuEntry[] {
  const recipes = new Map(listRecipes.recipes.map((r) => [r.entry_id, r]));
  return listRecipes.uses
    .filter((u) => u.item_id === itemId && recipes.has(u.entry_id))
    .map((u) => ({ use: u, recipe: recipes.get(u.entry_id)! }))
    .sort((a, b) =>
      byCodeUnit(a.recipe.date, b.recipe.date) || a.recipe.position - b.recipe.position ||
      byCodeUnit(a.recipe.entry_id, b.recipe.entry_id)
    )
    .map(({ use, recipe }) => ({
      entryId: recipe.entry_id,
      name: recipe.recipe.name,
      quantity: use.quantity,
      date: recipe.date,
      servings: recipe.servings,
      ingredientIndexes: use.ingredient_indexes,
    }));
}

/**
 * Menu d'appui long d'un article. `listRecipes` est `null` sans cache pour cette liste (jamais chargée en ligne) ;
 * `listFromBatch` dit si le cache des menus rattache la liste à un lot (`batches[].list_id`).
 */
export function recipeMenu(input: {
  listRecipes: ListRecipes | null;
  itemId: string;
  listFromBatch: boolean;
}): RecipeMenu {
  if (input.listRecipes === null) {
    return { kind: input.listFromBatch ? "unavailable" : "none", count: 0, entries: [] };
  }
  const entries = usesForItem(input.listRecipes, input.itemId);
  if (entries.length === 0) return { kind: "none", count: 0, entries: [] };
  return {
    kind: entries.length > MAX_MENU_RECIPES ? "grouped" : "recipes",
    count: entries.length,
    entries,
  };
}

/** État d'une ligne du mode courses : à prendre, cochée (fil ou panier) ou introuvable. */
export type RowStatus = "to_buy" | "checked" | "not_found";

/**
 * Entrée du menu d'appui long : actions existantes (`not_found`, `quantity`, lignes à prendre seulement), puis une
 * `recipe` par recette, ou une seule `recipes` groupée (ouvre la première), ou `unavailable` (inactive).
 */
export type RowMenuItem =
  | { kind: "not_found" }
  | { kind: "quantity" }
  | { kind: "recipe"; entryId: string }
  | { kind: "recipes"; count: number; entryId: string }
  | { kind: "unavailable" };

export interface RowMenu {
  /** Faux : l'appui long ne fait rien (ligne cochée ou introuvable sans recette). */
  hasMenu: boolean;
  items: RowMenuItem[];
  /**
   * Actions d'accessibilité ajoutées après celles d'aujourd'hui (« Recette Ratatouille », « Recettes ») : les entrées
   * `recipe` et `recipes` du menu, dans le même ordre. L'entrée inactive n'en donne pas.
   */
  accessibilityActions: RowMenuItem[];
}

/** Menu d'appui long d'une ligne (décision 4 : aussi sur les lignes cochées et introuvables). */
export function rowMenu(input: {
  status: RowStatus;
  listRecipes: ListRecipes | null;
  itemId: string;
  listFromBatch: boolean;
}): RowMenu {
  const menu = recipeMenu(input);
  const recipes: RowMenuItem[] = menu.kind === "recipes"
    ? menu.entries.map((e) => ({ kind: "recipe", entryId: e.entryId }))
    : menu.kind === "grouped"
    ? [{ kind: "recipes", count: menu.count, entryId: menu.entries[0].entryId }]
    : [];
  const tail: RowMenuItem[] = menu.kind === "unavailable" ? [{ kind: "unavailable" }] : recipes;
  const base: RowMenuItem[] = input.status === "to_buy"
    ? [{ kind: "not_found" }, { kind: "quantity" }]
    : [];
  const items = [...base, ...tail];
  return { hasMenu: items.length > 0, items, accessibilityActions: recipes };
}

/** Contenu de la feuille ouverte sur une recette d'un article. */
export interface RecipeSheet {
  /** Recette affichée (carte « Pour cette recette », ingrédients à surligner). */
  entry: RecipeMenuEntry;
  /** Autres recettes de la même ligne, dans l'ordre du menu : puces « Aussi dans » et « le reste : … ». */
  others: RecipeMenuEntry[];
}

/**
 * Feuille de `entryId` pour l'article `itemId`. `null` si l'article n'a plus cette recette dans le cache (article
 * supprimé, recette retirée du calendrier) : la feuille se ferme.
 */
export function recipeSheet(input: {
  listRecipes: ListRecipes | null;
  itemId: string;
  entryId: string;
}): RecipeSheet | null {
  if (input.listRecipes === null) return null;
  const entries = usesForItem(input.listRecipes, input.itemId);
  const entry = entries.find((e) => e.entryId === input.entryId);
  if (!entry) return null;
  return { entry, others: entries.filter((e) => e.entryId !== input.entryId) };
}
