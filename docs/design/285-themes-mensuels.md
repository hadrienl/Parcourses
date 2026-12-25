# Thèmes de couleurs par mois (#285)

Proposition du 25 décembre 2026, **à valider avant toute mise en œuvre**. Maquette : [`285-themes-mensuels.html`](285-themes-mensuels.html) (à ouvrir dans un navigateur : choix du mois, clair ou sombre, iOS ou Android, contraste augmenté).

## En bref

- Le fond et l'accent de l'app changent chaque mois. Les couleurs qui portent un sens ne changent pas.
- Le mois est celui du téléphone. Rien ne passe par le serveur.
- Un interrupteur « Couleurs du mois », allumé par défaut, permet de garder le thème de base toute l'année.
- Widgets, notifications et icône gardent le thème de base.

## Les douze palettes

| Mois | Nom | Fond | Accent | Clair : fond, accent | Sombre : fond, accent |
| --- | --- | --- | --- | --- | --- |
| Janvier | Givre | Bleu de givre | Bleu | `#EAF5FD` `#29599F` | `#10171C` `#95B3F1` |
| Février | Violette | Mauve pâle | Violet | `#F5F0FD` `#5739A5` | `#18141C` `#B4A8F5` |
| Mars | Jonquille | Jaune beurre | Ocre doré | `#FAF4D4` `#8B5C00` | `#19160A` `#E5A74B` |
| Avril | Fleur de cerisier | Rose pâle | Rose | `#FEEEF2` `#B3306E` | `#1C1316` `#F197B9` |
| Mai | Lilas et muguet | Vert tendre | Lilas | `#EDF7E6` `#8548BA` | `#131810` `#C9A1F3` |
| Juin | Framboise | Rosé chaud | Framboise | `#FFEFEC` `#B91C52` | `#1D1312` `#FD92A7` |
| Juillet | Lavande et blé | Blé | Lavande | `#FCF2DA` `#4B54BF` | `#1A160B` `#A0AEF3` |
| Août | Bord de mer | Sable | Bleu mer | `#FBF2E3` `#006B8F` | `#1A150E` `#67BCE4` |
| Septembre | Figue | Pêche | Figue | `#FEF0E4` `#782C63` | `#1B140E` `#E19DCA` |
| Octobre | Potiron | Orange pâle | Potiron | `#FFF0E2` `#9D4000` | `#1D140B` `#FA9B59` |
| Novembre | Châtaigne | Beige | Brun | `#FAF1EB` `#724529` | `#1B1411` `#DBA788` |
| Décembre | Canneberge et sapin | Vert de sapin pâle | Canneberge | `#EAF6EF` `#900E32` | `#101814` `#EC9DA3` |

Le thème de base (« Marché », crème et tomate) ne change pas d'une valeur. Les noms servent à la conception, ils ne s'affichent pas dans l'app. Toutes les valeurs sont dans la maquette, sous « Valeurs ».

À regarder de près :

- **Mars** : un jaune vif est illisible sous un texte blanc. L'accent devient un ocre, proche du safran des avertissements. Ceux-ci restent reconnaissables à leur fond et à leur texte.
- **Octobre** est le plus proche du thème de base : le potiron touche la tomate.
- **En sombre**, les accents de janvier et de juillet se ressemblent. Six mois les séparent, et leurs fonds diffèrent.
- **Les accents peuvent rappeler une couleur de rayon** (mai et l'hygiène, mars et l'épicerie, août et la crèmerie), comme la tomate rappelle déjà l'épicerie. Un écart minimal est vérifié, et le nom du rayon est toujours écrit.

## Ce qui change, ce qui ne change pas

**Dix jetons de `Kitchen` changent :** `canvas`, `card`, `band`, `divider`, `photoBackdrop` (en clair), `accent` et sa variante de contraste augmenté, `onAccent` (en sombre), `accentContainer`, `onAccentContainer`. Les listes et les courses suivent, car leur habillage Marché (`ListSurfaceTheme.market`) reprend ces jetons.

`photoBackdrop` peut suivre le mois : les photos d'ingrédients ont un fond transparent.

**Couleurs fixes :**

| Couleur | Sens |
| --- | --- |
| `herb` et ses conteneurs | Coché, avancement, fil parcouru, « Prêt à cuisiner » |
| `saffronContainer`, `onSaffronContainer` | Avertissement, « À acheter », plat à lancer d'avance |
| `destructive`, `deleteSwipe`, `notFoundSwipe` | Supprimer, erreur, « Pas trouvé » |
| `Aisle.*` | Familles de rayons |
| `ink`, `inkMuted`, `outline` | L'encre : lisibilité et identité communes aux douze mois |
| Illustrations, photos | Dessins et images tels quels |

Le **cœur des favoris** utilise aujourd'hui l'accent, pas une couleur à lui : il suit donc le mois. Son état se lit au cœur plein ou vide.

**Règle pour l'accent :** jamais de vert, qui veut dire « fait », ni de rouge proche de « supprimer ». C'est pourquoi mai et décembre portent le vert dans le fond, pas dans les boutons.

Quelques surfaces sont encore au thème « ticket » et gardent leur accent bleu : la recette ouverte pendant les courses, le bandeau de session d'iOS, et sur iOS la connexion ouverte depuis un partage ou une invitation. La recette ouverte pendant les courses se pose sur le fond du mois : ses contrastes sont vérifiés.

## Changement de mois

- **Calcul :** le mois grégorien de la date du téléphone, dans son fuseau. Même palette partout dans le monde, sans inversion dans l'hémisphère sud.
- **App fermée ou en arrière-plan :** la bonne palette est là dès l'ouverture.
- **App ouverte à minuit, ou changement d'heure ou de fuseau :** les couleurs changent tout de suite, sans animation ni message. Rien n'est rechargé : saisie, défilement et courses en cours restent en place.
- Pas de tâche planifiée, pas de réseau.

**iOS.** `CurrentDay` (#348) observe déjà minuit, le fuseau, l'heure et le retour dans l'app. L'app en déduit la palette et la donne à `MonthlyTheme`, un objet observable de `ios/Shared` qui vaut « base » par défaut. Les couleurs de `Kitchen` deviennent des propriétés calculées qui la lisent : SwiftUI redessine les vues, et les appels existants ne changent pas. Point à surveiller : `AvatarStyle.kitchen`, un `static let`, garderait la palette de son premier usage ; il devient calculé.

**Android.** `ParcoursesTheme` fournit la palette par un `CompositionLocal`. Elle est relue au démarrage de l'écran et sur `ACTION_DATE_CHANGED`, `ACTION_TIME_CHANGED` et `ACTION_TIMEZONE_CHANGED`, écoutés tant que l'app est visible. `kitchenColors` et `marketListColors`, qui répètent aujourd'hui les mêmes valeurs, lisent la même palette ; `inverseAccent`, l'accent de « Annuler », est celui du mois dans l'autre mode. Point à surveiller : la palette doit entrer dans les clés des `remember` de `KitchenTheme` et de `ListSurface`, sinon les anciennes couleurs restent. Le fond de la fenêtre, visible pendant le fondu entre deux écrans, est posé à la couleur du mois. L'écran de lancement, dessiné par le système avant l'app, garde le crème de base.

## Réglage

**Place proposée : Compte, À propos, en tête de page.** Un groupe « Apparence » avec une ligne :

> **Couleurs du mois** (interrupteur, allumé par défaut)
> Le fond et les boutons changent chaque mois, au fil des saisons. Désactivé, Parcourses garde ses couleurs d'origine toute l'année. Sur cet appareil.

Compte garde ses quatre lignes, décidées dans #336. Des quatre pages, À propos est la seule qui parle de l'app elle-même. Contrepartie : cette page n'avait que de l'information, et ce n'est pas le premier endroit où l'on cherche un réglage de couleur. L'autre choix est une cinquième ligne « Apparence », plus facile à trouver, mais qui revient sur #336.

- L'effet est immédiat, sur la page même.
- Le choix est gardé sur l'appareil, sans synchronisation, comme la sonnerie des minuteurs. Il survit à la déconnexion. Clé `theme.monthlyColors` sur iOS, `monthly_colors` sur Android ; absente, elle vaut « allumé ».
- Disponible avec ou sans compte.

## Widgets, notifications, icône

| Élément | Proposition |
| --- | --- |
| Widget des minuteurs, activité en direct et alarme d'un minuteur | Thème de base |
| Activité en direct des courses, notifications | Inchangées (thème « ticket ») |
| Icône, site, captures des stores | Inchangés |
| Écran d'alarme plein écran d'Android | Couleurs du mois : c'est un écran de l'app |

Raison : un widget devrait se redessiner le 1er du mois sans que l'app soit ouverte, et le système peut le faire en retard. Il faudrait aussi partager le réglage avec l'extension iOS et ajouter les couleurs de chaque mois aux ressources Android. C'est faisable plus tard sans rien défaire. Dans l'extension iOS, `Kitchen` garde la palette de base par défaut : aucun changement de code.

## Accessibilité

`python3 docs/design/285-contrastes.py` lit les valeurs dans la maquette et vérifie 2288 couples sur les treize palettes, en clair, en sombre et en contraste augmenté. **Aucun échec**, sauf un défaut déjà présent sur Android, décrit plus bas.

| Couples | Seuil | Le plus bas des douze mois |
| --- | --- | --- |
| Texte principal sur fond, carte, bandeau | 4,5:1 | 12,91:1 (juin, clair) |
| Texte secondaire sur fond, carte, bandeau, ingrédient consulté | 4,5:1 | 5,06:1 (décembre, clair) |
| Accent en texte sur fond, carte, bandeau | 4,5:1 | 4,73:1 (mars, clair) |
| Texte des boutons, principal et secondaire | 4,5:1 | 5,77:1 (mai, clair) |
| Texte sur article tout juste ajouté | 4,5:1 | 4,58:1 (décembre, clair) |
| Rouge « supprimer » en texte | 4,5:1 | 4,80:1 (avril, clair) |
| Coches, contours, rayons | 3,0:1 | 3,59:1 (avril, clair) |

- Les couples translucides sont compris : article tout juste ajouté, bouton en verre teinté. Le verre lui-même laisse passer ce qui défile dessous : à contrôler sur appareil, comme aujourd'hui.
- Le script vérifie aussi que l'accent reste distinct du rouge « supprimer » et du vert « fait ».
- **Défaut déjà présent sur Android :** dans plusieurs dialogues et menus, le rouge « Se déconnecter » ou « Quitter la liste » est posé sur `band`. Il y fait 4,41:1 avec le thème de base, et de 4,33 à 4,42:1 selon le mois, pour 4,5 demandés. Le lot Android donne à ces dialogues le fond `canvas`, comme d'autres l'ont déjà : 4,80:1 au moins.
- La couleur n'est jamais seule à porter une information : aucun libellé, icône ou état ne dépend du mois.
- Changement sans animation : rien à adapter pour « Réduire les animations ».
- L'interrupteur est lu avec son libellé et son état. En très grand texte, l'explication reste sous la ligne, comme pour « Rappel après une recette ».

## Parité

- Mêmes noms sur iOS et Android : `KitchenPalette`, avec `base` puis `january` à `december`.
- Les valeurs sont dans un fichier commun, `shared/test-vectors/monthly-theme/palettes.json`, repris de la maquette. Chaque app garde les siennes dans son code, et un test les compare à ce fichier.
- Dans le même dossier, des cas communs « instant, fuseau, réglage » donnent la palette attendue.
- `SYNC.md` : une ligne par lot.

## Lots

1. **iOS :** fichiers communs, palettes, changement de mois, réglage, tests.
2. **Android :** même contenu, à partir des mêmes fichiers, plus le fond des dialogues au texte rouge.

Les deux sortent dans la même version. Aucun changement côté serveur.

## Tests

- **Communs :** 31 janvier 23 h 59 et 1er février 0 h 00, 31 décembre et 1er janvier, 29 février, même instant dans deux fuseaux qui ne sont pas au même mois, réglage éteint, calendrier du téléphone non grégorien.
- **Contrastes :** les tests existants (`KitchenContrastTests`, `KitchenTest`, `MarketListContrastTest`) parcourent les treize palettes au lieu d'une.
- **App ouverte :** passage de minuit simulé, la couleur change et l'écran garde sa saisie.
- **Réglage :** mémorisé après relance et après déconnexion, effet immédiat.
- **Captures :** les tests fixent la palette de base, donc les captures actuelles ne changent pas avec la date. Les tests d'interface iOS, qui lancent l'app à la date réelle, la fixent par un argument de lancement. S'y ajoute une planche des douze mois, en clair et en sombre.
- **Sur téléphone :** les douze mois en changeant la date, le verre d'iOS 26, l'écran d'alarme d'Android.

## Choix à faire

1. **Les douze palettes** : validation, ou mois à reprendre. Recommandation : les garder toutes.
2. **Place du réglage** : en tête d'À propos (recommandé), ou cinquième ligne « Apparence » dans Compte.
3. **Widgets et minuteurs hors de l'app** : thème de base (recommandé), ou couleurs du mois.
