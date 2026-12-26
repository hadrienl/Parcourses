# Vecteurs des couleurs du mois (#285)

Palette, panier et accessoire de fête d'un jour, calculés sur le téléphone. Conception :
`docs/design/285-themes-mensuels.md`. iOS (`MonthlyLook`) et Android (`MonthlyLook`) lisent tous les fichiers du dossier
et refusent une fonction inconnue.

Même format que `shared/test-vectors/recipe-times/` : `id`, `function`, `description`, `format_version`, `cases`
(`name`, `input`, `expected`).

| Fichier | Fonction | Contenu |
| --- | --- | --- |
| `001-palettes.json` | `palettes` | Jetons de `Kitchen` qui suivent le mois, pour `base` et les douze mois |
| `002-easter.json` | `easter` | Dimanche de Pâques d'une année |
| `003-look.json` | `look` | Habillage à un instant (`instant`, UTC), dans un fuseau, réglage allumé ou éteint |

- `palette` donne aussi le panier : `kitchen.basket.<palette>`, ou `kitchen.home` pour `base`.
- `celebration` vaut `epiphany`, `valentine`, `easter`, `bastille_day`, `halloween` ou `null`.
- Couleur : `light`, `dark`, et `light_high`, `dark_high` en contraste augmenté. Absentes, ces deux dernières valent
  `light` et `dark`.

Les dates de Pâques ont été calculées par une autre formule (Gauss) que celle des apps (Meeus).
