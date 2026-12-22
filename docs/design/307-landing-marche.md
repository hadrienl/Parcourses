# Page d'accueil Marché (#307)

Statut : **maquette à valider**. Maquette : `design/307-landing-marche.html`. Rien n'est changé dans `site/`.

Décision de l'utilisateur (22 décembre 2026) : pas de « à venir ». La page est publiée **juste avant la release** et décrit
l'app de cette release, au présent. La PR n'est fusionnée que sur sa demande explicite.

## Pourquoi la date de publication compte

Au 22 décembre 2026, les nouveautés ne sont dans aucune version distribuée. Publier la page avant la release la rendrait
fausse.

| Store | Version publique | Contenu | Source |
| --- | --- | --- | --- |
| Google Play | 0.1.1 (code 3), 6 décembre | commit `2537cacb`, antérieur aux menus (#165) | fiche publique ; `~/.config/parcourses/builds/parcourses-0.1.1-3.json` |
| App Store | 0.1.0, 10 décembre | ni calendriers ni Menus, d'après la PR #174 et #179 ; commit exact non retrouvé | API publique `itunes.apple.com/lookup` |

## Inventaire

Code lu dans `main` (`98bec191`) et, pour les favoris, dans la branche de la PR #301.

| Fonctionnalité | iOS | Android | Source | Sur la page |
| --- | --- | --- | --- | --- |
| Rayon deviné, ordre des rayons, apprentissage, partage, hors ligne | oui | oui | fiches des stores | présent |
| Écran verrouillé | Live Activity | notification de progression | fiches des stores | présent, par plateforme |
| Magasins de toute la France, recherche par nom ou adresse | oui | oui | #157 | présent, remplace « d'abord dans le Gers » |
| Thème Marché, photos des articles | oui | oui | #208, #207, #214 ; #215, #226 | habillage |
| Menus de la semaine, calendrier partagé, liste générée | oui | oui | #165, #210, #249 | présent |
| Recette : cases, temps, minuteurs simultanés, notification | oui | oui | #194, #195, #228, #232, #231 | présent |
| Dictée, dans la liste et en courses | iOS 26 et plus | oui | #300, #303 | présent, limite iOS dite |
| Assistant relié aux menus | oui | oui | #165, #283 | présent |
| Approuver la connexion depuis l'app (QR, code court) | oui | oui | #293 (`Pairing.swift`, `PairingDialog.kt`) | présent |
| Photos de recette fournies par l'assistant | oui | **non** | `MenuImageView.swift` ; rien côté Android, `SYNC.md` du 19 décembre | présent, « sur iPhone » |
| Recettes favorites, lues par l'assistant avec accord | PR #301, pas fusionnée | **non** | branche `feat/235-favoris-ios` | présent, « sur iPhone » |

Deux limites que la page dit :

- **On ne peut pas ajouter un plat à la main dans l'app** : c'est l'assistant relié qui en ajoute (`docs/weekly-menus.md`).
- **ChatGPT** : Business, Enterprise ou Edu. Pro ne fait que lire ; Free, Go et Plus ne peuvent pas ajouter Parcourses
  (texte de l'app, `AgentsSheet.swift`).

## À vérifier avant de publier

Tout doit être vrai le jour de la fusion. Un point faux : corriger le texte ou retirer la fonction de la page.

**Apps**

- [ ] La version avec les nouveautés est **acceptée par Apple et par Google**, prête à sortir : la page est fusionnée juste
      avant, et une revue refusée la rendrait fausse.
- [ ] Les Menus sont visibles dans cette version : #179 (les cacher derrière un interrupteur) est abandonné ou désactivé.
- [ ] La PR #301 (favoris iOS) est fusionnée et dans le build.
- [ ] « Sur iPhone » est encore juste pour les photos de recette et les favoris ; l'enlever si Android les a reçus.
- [ ] La dictée marche sur un vrai iPhone (iOS 26 et plus) et un vrai Android, en français.

**Serveur hébergé** (action de l'utilisateur, jamais d'un agent)

- [ ] Approbation depuis l'app : migration `20261220100001`, fonction `oauth-pairing`, secret `OAUTH_PAIRING_SECRET`.
- [ ] Favoris : migration `20261220140001`, et version de `oauth-pairing` de la PR #301.
- [ ] Photos de recette : serveur de #288 (fonction `menu-images`, bucket privé, secrets de `docs/menu-images.md`).
- [ ] `menus-mcp` à jour ; un parcours complet réussi avec Claude, Codex et un ChatGPT Business, Enterprise ou Edu.
- [ ] L'import des magasins est sain (`stores-sync`, mode `health`).

**Textes**

- [ ] Les offres ChatGPT acceptées n'ont pas changé depuis le 22 décembre 2026.
- [ ] `/confidentialite/` décrit la dictée **sur Android** (aujourd'hui iPhone seulement), les favoris et les photos.
- [ ] Les fiches des stores en ligne ne disent plus « d'abord dans le Gers » et présentent les nouveautés.
- [ ] `og.png`, titre et description correspondent à la page.

## Public et promesse

Pour qui fait les courses du foyer dans un supermarché, avec une liste. La promesse ne change pas : **« Votre liste de
courses, dans l'ordre des rayons »**. Les menus la prolongent :
ils disent d'où vient la liste.

## Ordre des sections

| # | Section | Contenu | Par rapport à la page actuelle |
| --- | --- | --- | --- |
| 1 | Promesse | Titre, texte, stores ; ticket Marché avec les photos du catalogue, « Comme je l'ai écrite / Dans l'ordre des rayons » | gardée ; photos et une phrase sur les menus ajoutées |
| 2 | Travée | Les mêmes rayons, vus du magasin | nouvelle, décorative |
| 3 | Comment ça marche | Saisie, **dictée**, magasin, apprentissage sur le fil ; puis partage, hors ligne, écran verrouillé | six textes gardés, dictée ajoutée |
| 4 | Menus | Semaine → liste générée ; l'assistant qui prépare les menus | nouvelle |
| 5 | En cuisine | Étapes, minuteurs ; photos et favoris sur iPhone | nouvelle |
| 6 | Histoire | Le ticket du samedi | textes repris mot pour mot |
| 7 | Confidentialité | Jamais / Gardé | textes repris ; ajouts : voix, menus, assistant, adresse e-mail, suppression |
| 8 | Télécharger | Stores, couverture | texte réécrit |

## Ce qui est retiré ou réécrit

| Avant | Après | Pourquoi |
| --- | --- | --- |
| « d'abord dans le Gers » (héros) | « avec des supermarchés partout en France » | faux depuis l'import national (#157) |
| « Parcourses commence dans le Gers, où les premiers magasins apprennent leur trajet » | « Parcourses est né dans le Gers et connaît désormais des supermarchés dans toute la France… » | idem ; dit aussi ce qui se passe là où personne n'est passé |
| Titre final « Disponible sur l'App Store et Google Play » | « Vos prochaines courses peuvent montrer le chemin » | les deux boutons le disent déjà |
| Surtitres (« 01 · La saisie », « L'histoire »…) | retirés | ils répètent les titres |
| Lien « Voir comment ça marche » | retiré | la travée invite à descendre, le menu garde le lien |
| Icône au-dessus du titre final | retirée | déjà en tête et en pied de page |
| Lien « Télécharger » sur mobile seulement | visible partout | accès aux stores depuis toute la page |
| Bleu, chasse fixe, papier froid | jetons Marché | #202, #213 |

## Visuel

Le monde de la page est celui du produit : le marché et le ticket. Couleurs `kitchen.color.marche` de
`KitchenTokens.swift`, tomate pour l'action, herbe pour la progression. Le **fil** herbe relie les étapes, puis les menus
à la liste. Les couleurs vives viennent des photos du catalogue, déjà dans le dépôt (`shared/catalog/photos/256`, 3 à 8 Ko
chacune) ; aucune image à commander. Polices système, titres en `ui-rounded` : arrondis sur les appareils Apple, police
système ailleurs, comme dans l'app Android. L'encadré de l'écran verrouillé reste bleu et sombre, comme dans l'app (#213).

La photo du plat (`design/182/plat.webp`) est une image générée pour la maquette de #182.

## Titre, description, partage

- Titre : « Parcourses : votre liste de courses, dans l'ordre des rayons » (inchangé).
- Description : « Parcourses range votre liste de courses dans l'ordre des rayons de votre magasin. Vos menus de la semaine
  la remplissent, et vous la partagez en temps réel, même hors ligne. Sur iPhone et Android. »
- `og.png` : titre et ticket Marché.

## Réalisation prévue

`site/index.html`, `site/landing.css`, copie des photos utilisées dans `site/`, `og.png`, `docs/site.md`. `assets.css`,
partagé avec les autres pages, n'est pas touché. Aucun script : les boutons de relecture ne vont pas sur le site. Le
sombre passera par `prefers-color-scheme` ; la maquette utilise `light-dark()` pour pouvoir forcer un thème.

## Vérifié sur la maquette

Dans la vue web (WebKit) : aucun texte sous 4,5:1 en clair ni en sombre (calcul automatique, hors SVG) ; pas de
débordement horizontal à 320, 390, 768 et 1440 px, ni avec le texte à 200 % à 390 et 768 px. Le reste (clavier, lecteur
d'écran, `check-site.ts`) relève de l'étape 2.
