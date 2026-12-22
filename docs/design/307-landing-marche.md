# Page d'accueil Marché (#307)

Statut : **à valider**. Maquette : `design/307-landing-marche.html`. Rien n'est changé dans `site/`.

## Le constat qui décide de la page

**Aucune des nouveautés du ticket n'est dans une version distribuée**, ni sur iPhone ni sur Android. La page peut les
annoncer, pas les promettre. Relevé du 22 décembre 2026 :

| Store | Version publique | Contenu | Source |
| --- | --- | --- | --- |
| Google Play | 0.1.1 (code 3), 6 décembre | commit `2537cacb`, antérieur aux menus (#165) | fiche publique ; `~/.config/parcourses/builds/parcourses-0.1.1-3.json` |
| App Store | 0.1.0, 10 décembre | ni calendriers ni Menus. **Commit exact non retrouvé : à confirmer par l'utilisateur** | API publique `itunes.apple.com/lookup` ; corps de la PR #174 ; #179 (« la 0.1.x ne contient pas le calendrier ») |

De plus, #179 (ouvert) demande de **cacher Menus derrière un interrupteur dans la prochaine version**. La page n'annonce
donc ni date ni numéro de version.

## Inventaire

« Stores » vaut pour les deux versions publiques ci-dessus. « main » : `98bec191`.

| Fonctionnalité | main iOS | main Android | Stores | Source | Sur la page |
| --- | --- | --- | --- | --- | --- |
| Rayon deviné, fautes comprises ; ordre des rayons ; apprentissage | oui | oui | oui | fiches des stores | présent |
| Partage en temps réel, hors ligne | oui | oui | oui | fiches des stores | présent |
| Écran verrouillé (Live Activity / notification de progression) | oui | oui | oui | fiches des stores | présent, par plateforme |
| Magasins de toute la France, recherche par nom ou adresse | oui | oui | oui (données serveur) | import vérifié dans #157 ; recherche présente dans `2537cacb` | présent, remplace « d'abord dans le Gers » |
| Thème Marché, photos des articles | oui | oui | **non** | #208, #207, #214 (iOS) ; #215, #226 (Android) | habillage de la page |
| Menus, accueil « Aujourd'hui », liste générée | oui | oui | **non** | #165, #210, #249 | à venir |
| Recette : étapes à cocher, temps, minuteurs | oui | oui | **non** | #194, #195, #228, #232, #231 | à venir |
| Dictée | oui, iOS 26 et plus | oui | **non** | #300, #303 | à venir, limite iOS dite |
| Assistant relié aux menus (ChatGPT, Claude, Codex) | oui | oui | **non** (demande les Menus) | #165, #283 | à venir |
| Approuver la connexion depuis l'app (QR, code) | oui | oui | **non**, et serveur pas activé | #293, `158-lot2-approbation-app.md` | **laissé de côté** |
| Photos de recettes fournies par l'assistant | oui | non | **non**, et serveur pas déployé | `SYNC.md` (19 décembre) | **laissé de côté** |
| Recettes favorites | PR #301 ouverte | non | **non** | PR #301 | **laissé de côté** |

Deux points des anciens textes changent :

- « Ce soir » s'appelle « Aujourd'hui » depuis #223.
- **On ne peut pas ajouter un plat à la main dans l'app** : seul l'assistant relié en ajoute (`docs/weekly-menus.md`).
  La page le dit, sinon elle ferait croire à un agenda que l'on remplit soi-même.

## Public et promesse

Pour qui fait les courses du foyer dans un supermarché, avec une liste. La promesse ne change pas : **« Votre liste de
courses, dans l'ordre des rayons »**. Elle est vraie aujourd'hui, et les menus la prolongent (d'où vient la liste).

## Deux états

La maquette a un bouton **État**, dans la barre noire de relecture :

- **aujourd'hui** (recommandé pour publier maintenant) : les nouveautés sont dans une section « À venir sur iPhone et
  Android », avec la phrase « Ce qui suit n'est pas encore dans l'app que vous téléchargez aujourd'hui » ;
- **menus sortis** : la même section sans ces réserves, et trois ajouts à la confidentialité (menus, voix, adresse
  e-mail). Ce sera une petite PR le jour où les deux stores auront la version.

## Ordre des sections

| # | Section | Contenu | Par rapport à la page actuelle |
| --- | --- | --- | --- |
| 1 | Promesse | Titre, texte, stores ; ticket Marché avec les photos du catalogue, « Comme je l'ai écrite / Dans l'ordre des rayons » | gardée ; photos ajoutées |
| 2 | Travée | Les mêmes rayons, vus du magasin : produits posés sur une étagère, étiquettes de rayon | nouvelle, décorative |
| 3 | Comment ça marche | Saisie, magasin, apprentissage sur le fil ; puis partage, hors ligne, écran verrouillé en trois colonnes | six textes gardés, disposition resserrée |
| 4 | Menus | Semaine → liste générée ; assistant ; cuisine ; dictée | nouvelle |
| 5 | Histoire | Le ticket du samedi | textes repris mot pour mot |
| 6 | Confidentialité | Jamais / Gardé | textes repris mot pour mot ; ajouts dans l'état « menus sortis » |
| 7 | Télécharger | Stores, couverture | texte réécrit |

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

Conséquence à connaître : tant que la version Marché n'est pas distribuée, **l'app téléchargée n'a pas ce style**, ni les
photos dans les listes.

## Titre, description, partage

- Titre : « Parcourses : votre liste de courses, dans l'ordre des rayons » (inchangé).
- Description : « Parcourses range votre liste de courses dans l'ordre des rayons de votre magasin, appris avec les courses
  de tous. Partage en temps réel, hors ligne, sans publicité. Sur iPhone et Android. »
- `og.png` : titre et ticket Marché, sans les menus tant qu'ils ne sont pas sortis.

## Réalisation prévue

`site/index.html`, `site/landing.css`, copie des photos utilisées dans `site/`, `og.png`, `docs/site.md`. `assets.css`,
partagé avec les autres pages, n'est pas touché. Aucun script : les boutons de relecture ne vont pas sur le site. Le
sombre passera par `prefers-color-scheme` ; la maquette utilise `light-dark()` pour pouvoir forcer un thème.

## Vérifié sur la maquette

Dans la vue web (WebKit) : aucun texte sous 4,5:1 en clair ni en sombre (calcul automatique, hors SVG) ; pas de
débordement horizontal à 320, 390, 768 et 1440 px, ni avec le texte à 200 % à 390 et 768 px. Le reste (clavier, lecteur
d'écran, `check-site.ts`) relève de l'étape 2.

## À traiter hors de cette page

- `/confidentialite/` ne décrit la dictée que pour l'iPhone. Android l'a aussi dans main, avec un repli sur la dictée du
  système : à compléter avant de distribuer cette version.
- La fiche App Store publiée dit encore « D'abord dans le Gers » et « Ailleurs, les magasins ne sont pas encore
  référencés » ; la fiche Play dit « démarre dans les supermarchés du Gers ». Les textes corrigés sont dans le dépôt,
  pas en ligne.

## Questions

1. **Version App Store** : confirmes-tu que la 0.1.0 publiée n'a ni Menus, ni dictée, ni thème Marché ?
2. **Quand publier ?** Recommandé : maintenant, dans l'état « aujourd'hui ». Sinon, attendre la version Marché.
3. **Annoncer les menus et l'assistant ?** Recommandé : oui, sans date. À retirer si #179 doit les garder cachés longtemps.
4. **Favoris** : recommandé de les laisser de côté jusqu'à la fusion de #301 et leur sortie sur les stores.
