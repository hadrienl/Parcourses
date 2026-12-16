# Vecteurs des temps de recette (#225)

Une recette du calendrier porte trois durées ISO 8601 : `prepTime` (préparation), `cookTime` (cuisson, `PT0M` sans
cuisson) et `totalTime`, le temps avant de passer à table (préparation + cuisson + attentes : repos, marinade, levée,
refroidissement, mise au frais). Mêmes noms sur les deux plateformes : `RecipeDuration` (`minutes`, `text`,
`spoken`), `RecipeTimes` (`prepMinutes`, `cookMinutes`, `totalMinutes`, `waitMinutes`, `activeMinutes`,
`startDaysBefore`), `RecipeStart` (`startLabel`, `startsToday`, `startReminders`), `RecipeStepDuration` (`seconds`). Référence TypeScript :
`shared/reference/recipe_times.ts`.

Même format que `shared/test-vectors/recipe-progress/` : chaque fichier `NNN-*.json` décrit une fonction (`function`)
et ses cas (`input` → `expected`) ; les tests des apps lisent **tous** les fichiers et échouent sur une fonction
inconnue. Les vecteurs sont relus par `reference/recipe_times.test.ts` (`deno task test`).

| Fichier | Fonction | Entrée → sortie |
| --- | --- | --- |
| `001` | `durationText(iso)` | `minutes`, `text` (« 1 h 05 »), `spoken` (« 1 heure 5 minutes ») |
| `002` | `recipeTimes(prepTime, cookTime, totalTime)` | temps calculés et `startLabel` |
| `003` | `startsToday(today, entries)` | bandeau des plats à lancer aujourd'hui |
| `004` | `startReminders(now, entries)` | notifications locales à programmer |
| `005` | `stepDuration(timeRequired, text)` | secondes du minuteur d'une étape (#229), `null` = coche seule |

Règles (décisions du 13 décembre 2026) :

- Lecture tolérante : secondes et décimales des recettes antérieures à #225 lues, arrondies à la minute supérieure ;
  `null` au-delà de 100 h ou si illisible. Le serveur n'accepte plus à l'écriture que `PT[nH][nM]`.
- `prepMinutes` nul ignoré ; `cookMinutes` à 0 = « Sans cuisson ».
- `totalMinutes` : `totalTime`, sinon préparation + cuisson (recettes antérieures) ; un `totalTime` plus court que
  préparation + cuisson est ignoré. `waitMinutes` seulement si les trois temps sont connus.
- `startDaysBefore` : à partir de 8 h de total, 1 (la veille) jusqu'à 26 h (lancement la veille à 18 h pour un repas
  vers 20 h le lendemain), puis un jour de plus par tranche de 24 h.
- Rappel à **18 h** (heure locale) le jour du lancement, s'il est encore à venir ; identifiant
  `recipe-start-<entryId>` ; triés par déclenchement puis ordre reçu (jour, puis position du plat) ; au plus 20.
- Dates civiles `YYYY-MM-DD` et heures locales `YYYY-MM-DDTHH:MM`, sans fuseau.
- `stepDuration` : « N h MM » et « N min SS » se lisent avec deux chiffres, de 00 à 59. Aucune durée si le texte en
  donne plusieurs, une fourchette, une heure d'horloge (« à 18 h »), ou si la durée est suivie d'un nombre illisible,
  d'une fraction, de « et demie », « et quart », ou d'un tiret et d'un chiffre. Aucune non plus pour « 1 h. 30 »,
  « 1 heure trente » ou une seconde borne sans unité (« 10 min à 12 », « 8 min ou dix », « 10 min (ou 15) »), sauf
  température ou quantité (« à 180 °C », « à 10 cm »). Toutes les espaces horizontales comptent, fines comprises. Secondes arrondies au millième, puis à
  la seconde supérieure.
