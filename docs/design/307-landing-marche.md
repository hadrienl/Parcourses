# Page d'accueil Marché (#307)

Statut : **maquette validée et réalisée** dans `site/` (22 décembre 2026). Maquette : `design/307-landing-marche.html`.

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

Code lu dans `main` (`98bec191`) et, pour les favoris, dans `main` (#301).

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
| Photos de recette fournies par l'assistant | oui | oui | `MenuImageView.swift` ; Android : #310 | présent, sans mention de plateforme |
| Recettes favorites, lues par tout assistant connecté (#320) | oui | **pas dans `main`** au 22 décembre 2026 (#235) | #301 | présent, sans mention de plateforme |

Décision de l'utilisateur (22 décembre 2026) : photos et favoris seront aussi sur Android à la release, la page ne les limite
pas à l'iPhone.

Deux limites que la page dit :

- **On ne peut pas ajouter un plat à la main dans l'app** : c'est l'assistant relié qui en ajoute (`docs/weekly-menus.md`).
- **ChatGPT** : Business, Enterprise ou Edu. Pro ne fait que lire ; Free, Go et Plus ne peuvent pas ajouter Parcourses
  (texte de l'app, `AgentsSheet.swift`).

## Assistants cités

Décision de l'utilisateur : ne plus citer Codex, qui est le même agent que ChatGPT ; ajouter Grok et Gemini si leur
application grand public accepte notre serveur. Pages consultées le 22 décembre 2026.

| | Grok : **ajouté** | Gemini : **pas ajouté** |
| --- | --- | --- |
| Serveur MCP ajouté par l'utilisateur | oui, grok.com/connectors → « New Connector » → « Custom » [1] | oui, gemini.google.com → « Connected Apps » → « Add a custom app » [3] |
| Abonnement | « available to all Grok users » ; en Business et Enterprise, un administrateur l'ajoute d'abord [1] | compte Google personnel, 18 ans ou plus, historique activé [3] |
| Web ou mobile | ajout décrit sur le web ; connecteurs disponibles sur le web, iOS et Android [1][2] | ajout sur le web, puis utilisable sur mobile [3] |
| France | aucune restriction de pays écrite, aucune confirmation non plus | **non** : « Be 18 or over and in the US », en anglais seulement [3] |
| Authentification | URL, puis « any required authentication » ; OAuth cité [1][4] | OAuth, enregistrement dynamique ou identifiants saisis [3] |

1. https://docs.grok.com/grok/connectors
2. https://grok.com/news/grok-connectors
3. https://support.google.com/gemini/answer/17209137
4. https://docs.grok.com/grok/connectors/custom-mcp-tunneling

**Compatibilité de Grok avec notre serveur** : rien ne s'y oppose dans le code, mais rien n'a été essayé.

- Transport : `menus-mcp` répond en HTTP, sans SSE. La page sur les tunnels admet Streamable HTTP.
- Enregistrement du client : dynamique, activé dans `supabase/config.toml` (`allow_dynamic_registration`). La doc de Grok ne
  dit pas quelle méthode il emploie ; des projets tiers rapportent un enregistrement dynamique.
- Adresse de retour : non documentée par Grok, et les projets tiers en citent plusieurs sous `https://grok.com/`. Notre page
  `/oauth/` accepte tout retour en `https` (`isAllowedRedirect`, `site/oauth/flow.js`), sans liste fermée.
- Point à surveiller : `menus-mcp` refuse (403) un en-tête `Origin` autre que Claude ou Parcourses. Sans effet si Grok appelle
  depuis ses serveurs sans cet en-tête ; l'essai le dira.
- Dans l'app, Grok a son entrée dans « Connecter un agent » (#313).

Gemini est à revoir quand Google ouvrira les apps personnalisées à la France et au français.

## À vérifier avant de publier

Tout doit être vrai le jour de la fusion. Un point faux : corriger le texte ou retirer la fonction de la page.

**Apps**

- [ ] La version avec les nouveautés est **acceptée par Apple et par Google**, prête à sortir : la page est fusionnée juste
      avant, et une revue refusée la rendrait fausse.
- [ ] Les Menus sont visibles dans cette version : #179 (les cacher derrière un interrupteur) est abandonné ou désactivé.
- [ ] Les favoris iOS sont dans le build. Fusionnés dans `main` le 22 décembre 2026 (#301). Vérifier que l'interrupteur
      « Lire mes recettes favorites » y est bien remplacé par une phrase d'information (#320).
- [ ] Les **photos de recettes (#182)** sont dans le build Android. Fusionnées dans `main` le 22 décembre 2026 (#310).
- [ ] Les **recettes favorites (#235) sont livrées sur Android** et dans le build : pas dans `main` au 22 décembre 2026. La
      page et la politique supposent le cœur, sans interrupteur à part pour l'assistant (#320).
- [ ] La dictée marche sur un vrai iPhone (iOS 26 et plus) et un vrai Android, en français.

**Serveur hébergé** (action de l'utilisateur, jamais d'un agent)

- [x] Approbation depuis l'app : `oauth-pairing` répond en production (22 décembre 2026).
- [x] Favoris : migration `20261222120001` appliquée, `menus-mcp` à jour, politique et page `/oauth/` en ligne
      (22 décembre 2026, #321, #322, #324).
- [ ] Photos de recette : serveur de #288 (fonction `menu-images`, bucket privé, secrets de `docs/menu-images.md`).
- [ ] Le balayage des photos tourne : sans `menu_images_url` et `menu_images_secret` dans Vault, aucune photo n'est
      effacée et la politique devient fausse.
- [ ] `menus-mcp` à jour ; le parcours suivant réussi avec **chaque assistant cité** : ajouter l'adresse, approuver la
      connexion depuis l'app, faire ajouter un plat, le voir dans Parcourses, retirer l'accès.
  - [ ] Claude
  - [ ] ChatGPT Business, Enterprise ou Edu
  - [ ] Grok, depuis la France, sur grok.com avec un compte **gratuit** puis dans l'app mobile. En cas d'échec, le retirer
        de la page.
- [ ] L'import des magasins est sain (`stores-sync`, mode `health`).

**Textes**

- [ ] Les offres ChatGPT acceptées et l'ouverture de Grok à tous n'ont pas changé depuis le 22 décembre 2026.
- [ ] **BLOQUANT : compléter `/confidentialite/`.** Ni la CI ni `check-site.ts` ne voient cet oubli, et le lien
      `/confidentialite/#photos` de `/supprimer-mes-donnees/` ne mène nulle part sans cela. La branche garde la politique en ligne (`main`, #324), qui ne parle pas encore de la
      copie des favoris, des photos de recettes, de l'accord dans l'app et des jetons, de la dictée Android, de xAI, ni des
      signalements gardés un an. Le texte complet est dans le commit `4aeee6e6` :
      `git checkout 4aeee6e6 -- site/confidentialite/index.html`, puis retirer « à valider par l'éditeur » du commentaire.
      Les corrections de #324 y sont déjà. Reporter à la main ce que `main` a changé depuis :
      `git diff 7a02ad3a origin/main -- site/confidentialite/index.html`.
- [ ] Mettre la date de `/confidentialite/` (« Version du … ») au jour de la publication.
- [ ] Signalements : effacés au bout d'un an (#315). `/supprimer-mes-donnees/` le dit déjà ; `/confidentialite/` le dira avec
      le texte complet. Migration `20261222100001` appliquée avant la publication.
- [ ] Déclarer « Photos » par prudence (choix retenu, modifiable) : Play Console avec `docs/play-data-safety.md` §5.9,
      App Store Connect avec `docs/app-store-privacy.md`. Ajouter avant le type au manifeste iOS et à son test.
- [ ] Les fiches des stores en ligne ne disent plus « d'abord dans le Gers » et présentent les nouveautés.
- [ ] `og.png`, titre et description correspondent à la page (à revoir si le texte change d'ici là).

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
| 5 | En cuisine | Étapes, minuteurs ; photos et favoris | nouvelle |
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

## Réalisation

`site/index.html`, `site/home.css`, `site/photos/`, `og.png` (source : `design/307-og.html`), `check-site.ts`,
`docs/site.md`. `landing.css` n'est pas touchée : `/oauth/` la charge. `assets.css`, partagé avec les autres pages, non plus.
Aucun script. Le sombre passe par `prefers-color-scheme`.

## Vérifié

Dans Chromium, sur la page réalisée : aucun texte sous 5,1:1 en clair ni 7,3:1 en sombre (calcul automatique, hors SVG) ;
pas de débordement horizontal de 320 à 1440 px, ni avec le texte à 200 % à 390 et 768 px ; focus visible sur chaque lien,
tri du ticket aux flèches ; aucune animation avec `prefers-reduced-motion`. Vérifié aussi sans affichage dans WebKit (moteur de Safari) et Firefox, de 320 à 1440 px, clair et sombre : rendu, images, tri du ticket, clavier, axe sans violation, titres et noms accessibles. Non vérifié : écoute avec VoiceOver ou TalkBack, Safari sur un vrai appareil.
