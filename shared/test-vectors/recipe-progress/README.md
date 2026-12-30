# Vecteurs des coches de recette (#184)

En cuisine, la recette d'un repas du calendrier porte une case par ingrédient et par étape. Les coches restent **sur
l'appareil**, rangées par repas (`entryId`, l'entrée `menus.entries`) avec la `revision` de l'entrée. Mêmes noms sur
les deux plateformes : modèle `RecipeProgress(entryId, revision, checkedIngredients, checkedSteps, updatedAt)`, dépôt
`RecipeProgressStore`, calculs `currentStepIndex` et `isFinished`. Référence TypeScript :
`shared/reference/recipe_progress.ts`.

Même format que `shared/test-vectors/quantity/` : chaque fichier `NNN-*.json` décrit une fonction (`function`) et ses
cas (`input` → `expected`) ; les tests des apps lisent **tous** les fichiers et échouent sur une fonction inconnue.
Les vecteurs sont écrits à la main et relus par `reference/recipe_progress.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `recipeProgress(revision, stepCount, actions)` | `revision`, `checkedIngredients`, `checkedSteps`, `currentStepIndex`, `isFinished` |
| `002` | `pruneProgress(stored, keeping)` | repas qui gardent leurs coches, triés |
| `003` | `cookedLast(dishes, cooked)` | plats du jour, les cuisinés à la fin (#392) |
| `004` | `nextDish(dishes, after, today, cooked)` | plat suivant de la fin de recette, ou `null` (#408) |

Actions de `001` : `toggleIngredient` / `toggleStep` (`index` base 0), `open` (`revision` courante de l'entrée :
différente → coches effacées, et « Annuler » n'est plus possible), `reset` (« Recommencer »), `undoReset` (« Annuler »
du bandeau « Coches effacées »).

Règles (décisions du 9 décembre 2026) :

- Indices **triés, sans doublon** ; un indice négatif est ignoré.
- `currentStepIndex` : première étape non cochée, `null` si toutes sont faites ou s'il n'y a pas d'étape.
- `isFinished` : au moins une étape, toutes cochées ; les ingrédients ne comptent pas.
- **Pas d'effacement après 7 jours** ni à la fin de la recette : seulement « Recommencer », une recette modifiée
  (`revision` différente) ou un repas retiré du calendrier (`pruneProgress`).
- `cookedLast` : la carte « Aujourd'hui » de l'accueil met en avant le premier plat non cuisiné. Chaque groupe garde
  l'ordre du calendrier ; tous cuisinés, l'ordre ne change pas.
- `nextDish` (`MenuWeek.next` dans les apps) : premier plat non cuisiné du même calendrier, après le plat courant (jour,
  puis position) et pas avant aujourd'hui. Aucun : pas de « Plat suivant ». On ne revient jamais à un plat plus tôt.
- Exception des minuteurs (#229), hors de ces vecteurs : dans une recette modifiée, l'étape dont le minuteur continue
  (texte et place inchangés) garde sa coche.
