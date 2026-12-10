# Vecteurs des recettes d'un article depuis la liste (#181)

Un appui long sur un article de la liste (mode courses : lignes à prendre, cochées et introuvables) propose la ou
les recettes dont il vient. Le serveur renvoie, pour toute la liste, `menus_execute('list_recipes', {list_id})`
(contrat `shared/contracts/list-recipes-v1.schema.json`) ; l'app garde la réponse en cache par compte et par liste.
Ces vecteurs décrivent le menu calculé à partir de ce cache. Référence TypeScript : `shared/reference/list_recipes.ts`.

Même format que `shared/test-vectors/recipe-progress/` : chaque fichier `NNN-*.json` décrit une fonction
(`function`) et ses cas (`input` → `expected`) ; les tests des apps lisent **tous** les fichiers et échouent sur une
fonction inconnue. Les vecteurs sont relus par `reference/list_recipes.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `recipeMenu(listRecipes, itemId, listFromBatch)` | `kind`, `count`, `entries[]` (`entryId`, `name`, `quantity`, `date`, `servings`, `ingredientIndexes`) |
| `002` | `rowMenu(status, listRecipes, itemId, listFromBatch)` | `hasMenu`, `items[]` (`kind` : `not_found`, `quantity`, `recipe` + `entryId`, `recipes` + `count` + `entryId`, `unavailable`), `accessibilityActions[]` |
| `003` | `recipeSheet(listRecipes, itemId, entryId)` | `null` (feuille fermée) ou `entry` + `others[]` (`RecipeMenuEntry`) |

Règles (décisions du 10 décembre 2026) :

- `listRecipes` est la réponse du serveur, clés du serveur (`entry_id`, `ingredient_indexes`…), `null` sans cache.
- Sans cache : `unavailable` si le cache des menus rattache la liste à un lot (`batches[].list_id`), sinon `none`.
- Recettes de l'article triées par `date`, puis `position`, puis `entry_id` (ordre des unités de code), quel que
  soit l'ordre de la réponse ; un usage dont la recette manque est ignoré.
- Aucune recette : `none` (menu inchangé). Une à trois : `recipes`, une entrée par recette. Plus de trois :
  `grouped`, une seule entrée « Recettes (n) » qui ouvre la feuille sur la première ; `entries` garde toutes les
  recettes pour les puces « Aussi dans ».
- `quantity` est le texte du serveur (part de la recette dans la ligne, calculée à la génération) : les apps ne le
  reformatent pas. `ingredientIndexes` désigne les ingrédients à surligner dans la recette **actuelle** ; vide :
  aucun surlignage.

Menu d'une ligne (`002`, `status` : `to_buy`, `checked`, `not_found`) :

- Ligne à prendre : « Pas trouvé », « Quantité » d'abord, puis les recettes (séparateur entre les deux groupes).
- Ligne cochée ou introuvable : les recettes seules ; sans recette (et hors du cas `unavailable`), **pas de menu**,
  l'appui long ne fait rien, comme avant.
- `recipe` : une entrée par recette (jusqu'à trois). `recipes` : entrée groupée « Recettes (n) » qui ouvre la feuille
  sur `entryId`, la première. `unavailable` : entrée inactive « Recettes indisponibles ».
- `accessibilityActions` : actions TalkBack / VoiceOver **ajoutées** après celles de la ligne (« Décocher », « Pas
  trouvé », « Modifier la quantité » restent inchangées) ; l'entrée inactive n'en donne pas.

Feuille (`003`) : `entry` est la recette affichée (carte « Pour cette recette », ingrédients surlignés), `others`
les autres recettes de la même ligne dans l'ordre du menu (puces « Aussi dans », « le reste : … »). `null` quand
l'article n'a plus cette recette dans le cache rafraîchi : la feuille se ferme.
