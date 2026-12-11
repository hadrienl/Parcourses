# Vecteurs des photos standard (#182)

Un article de liste ou un ingrédient de recette prend la photo standard de son libellé, embarquée dans les apps
(`shared/catalog/photos.fr.json`, fichiers `shared/catalog/photos/256/<clé>.webp`). Mêmes noms sur les deux
plateformes : `StandardPhotoCatalog`, `matchStandardPhoto(label)`. Référence TypeScript : `shared/reference/photos.ts`.

Même format que `shared/test-vectors/recipe-progress/` : chaque fichier `NNN-*.json` décrit une fonction (`function`)
et ses cas (`input` → `expected`). Les vecteurs sont relus par `reference/photos.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `matchStandardPhoto(label)` | clé de photo ou `null` |

Règle :
- libellé passé par `normalize` ;
- expression du catalogue (`name` et `match`) la plus longue, puis la plus à gauche ;
- une forme d'achat de `matching.formModifiers` (lue sur `normalizeText`, au pluriel ou au féminin près) écrite dans le
  libellé mais absente des expressions trouvées → `null` ;
- une expression qui commence par un mot vide est ignorée.

En plus, chaque clé du catalogue doit être atteinte par au moins une de ses expressions.
