# Photos privées des menus (#182)

## Contrat commun pour les apps

Lire les anciennes recettes et les clés facultatives de `shared/contracts/menu-recipe-v2.schema.json`. Les étapes peuvent donner une durée ISO 8601 en heures et minutes entières et des indices distincts, à partir de zéro, dans `recipeIngredient`. Afficher la quantité multipliée par le nombre de parts quand il est connu. Ne pas déduire une répartition si un ingrédient revient dans plusieurs étapes.

`MenuImage` contient `identifier`, `width`, `height`, `creditText` et éventuellement `caption`. Enlever le préfixe `sha256:` pour obtenir H. Avec le jeton de l’utilisateur, télécharger dans le bucket privé `menu-images` le chemin `H[0:2]/H/thumb.webp` (carré 256) ou `H[0:2]/H/full.webp` (grand côté ≤ 1280). Aucune URL tierce. Précharger les vignettes avec la synchronisation, indexer par compte, H et variante, purger à la déconnexion et à la perte d’accès. Conserver le rendu actuel du catalogue embarqué si la photo privée manque. Étapes sans photo inchangées.

Pour le lot 4, coordonner d’abord la maquette de la carte, de la recette et de la feuille #181. Valider VoiceOver/TalkBack, grandes polices et mode avion avant les deux implémentations. Le lien entre article et ingrédient de #181 servira à déterminer la photo d’article. La colonne locale et la projection serveur par article restent à réaliser.

## Photos facultatives (#405)

Les consignes de `menus-mcp` ne demandent plus de photo : l'agent n'en cherche pas de lui-même. Si l'utilisateur en veut une, l'agent donne l'adresse HTTPS directe d'une photo sous licence libre ou que l'utilisateur a le droit d'utiliser, ou envoie le fichier de l'utilisateur. Une photo absente n'est plus signalée (`recipe_image_missing` et `ingredient_image_missing` n'existent plus) ; une photo donnée puis refusée l'est toujours. `prepare.ts` est partagé : déployer `menu-images` et `menus-mcp`.

## Favoris persistants (#235)

`favorite_add` vérifie que le compte lit le calendrier du repas, à la révision affichée, puis copie le JSON v2 complet dans `menus.recipe_favorites`. Dans la même transaction, chaque empreinte de la recette reçoit une référence autonome dans `menus.recipe_favorite_images` (clé : favori et empreinte, avec le crédit), sans lien vers un calendrier. Table à part : `menus.image_refs` garde sa clé d'unicité, sur laquelle s'appuie `attach`. `menus.ref_changed` ne rend une image orpheline qu'en l'absence de référence de calendrier, de liste et de favori ; `sweep` et `remove` vérifient aussi l'absence de référence de favori. `menus.can_read_image` ouvre les photos d'un favori à son propriétaire, depuis l'app seulement.

À la réutilisation, `menu-images` transmet à `resolve` le `client` lu par `menu_image_access` (`null` pour l'app). Si l'app, ou un agent connecté au compte (`menus.favorites_readable`), réutilise un favori, les empreintes des favoris du compte sont rattachées au calendrier cible par une référence d'un jour, comme un import, avant l'écriture du plat. Le contrôle d'écriture sur ce calendrier et la limite de 2 000 photos par calendrier s'appliquent. Sans clé `client`, rien n'est rattaché. Retirer le dernier favori d'une photo la rend orpheline ; elle est balayée sept jours plus tard. Une photo privée d'un autre membre suit le favori qui la contient, comme la recette : son titulaire la garde après son départ du calendrier et peut la replanifier ailleurs. Aucun partage public implicite.

## Exploitation

Prévoir un secret aléatoire `MENU_IMAGES_SECRET` identique à `menu_images_secret` dans Vault. Définir `MENU_IMAGES_PUBLIC_URL` et `menu_images_url` dans Vault pour pointer vers l’URL publique HTTPS de la fonction menu-images. Le PUT signé par HMAC réserve le lien pendant deux minutes, vérifie le type annoncé, la taille et la signature réelle du fichier, l’écrit dans Storage privé, puis seulement le consomme en base. Un envoi refusé ou interrompu libère la réservation : le même lien sert jusqu’à son expiration, dix minutes après sa création. Une erreur transitoire (Storage, réseau, base indisponible) n’est pas mémorisée pour le `request_id` : l’agent rejoue la même requête. Les erreurs métier de `menus_execute` (`invalid_parts`, `entry_not_found`…) sont transmises avec leur code. Une recette sans aucune image ne passe pas par menu-images : `menus-mcp` appelle `menus_execute` directement, comme avant #182. Le nettoyage tourne toutes les dix minutes, retire les originaux abandonnés après une heure et les variantes sept jours après la perte du dernier lien. Surveiller le stockage dès 70 % du forfait. Les imports sans plat ont un lien provisoire de 24 h.

Essai local reproductible avec `deno run --allow-read supabase/functions/menu-images/bench.ts *.jpg`. Le codec est borné pour le runtime Edge hébergé (256 Mo, 2 s de CPU) : JPEG jusqu’à 40 Mpx, toujours décodé réduit (`jpeg:size`, mise à l’échelle DCT) ; PNG et WebP, décodés en entier, jusqu’à 4 Mpx ; un seul décodage à la fois par isolat ; WebP encodé avec `method=2`. Au-delà, refus `image_too_large` avant décodage.

Mesures locales (Apple M, Deno 2.9, processus neuf par image, initialisation du wasm comprise dans le pic) :

| Entrée | CPU d’encodage | RSS maximal |
| --- | --- | --- |
| JPEG 2 500 × 2 500 | 562 ms | 162 Mio |
| JPEG 4 032 × 3 024 | 526 ms | 160 Mio |
| JPEG 7 700 × 5 190 | 433 ms | 160 Mio |
| PNG 2 048 × 2 048 | 677 ms | 186 Mio |
| PNG ou WebP 8 Mpx et plus | refusé avant décodage | 148 Mio |

Avant ces bornes, un PNG de 12 Mpx atteignait 217 Mio et 1,0 s, un PNG ou WebP de 40 Mpx 332 Mio avant échec. L’initialisation du wasm coûte environ 350 ms de CPU au démarrage à froid. Après déploiement de menu-images, vérifier dans les journaux hébergés l’absence de `WORKER_LIMIT` sur un JPEG de 12 Mpx et un PNG de 4 Mpx avant de déployer menus-mcp.

## Maquette à coordonner avec #181 et #235

Préparer une planche commune iOS et Android dans le style Marché de #202. Montrer le même plat dans le calendrier, en fiche, depuis la feuille de la liste, puis hors connexion. Garder l’emplacement du cœur de #235 indépendant du bouton d’agrandissement.

- Carte du calendrier avec vignette du plat, titre long et nombre de parts à préciser.
- Fiche commune avec photo pleine largeur, légende accessible ou nom du plat, ingrédients et quantités ajustées, durée et ingrédients par étape, photo facultative sous le geste. Au toucher, agrandir avec crédit discret et retour à la même position.
- Article en courses avec photo privée, standard puis icône du rayon. Comparer les trois états à hauteur constante, y compris en grandes polices. Vignette décorative, description à l’agrandissement.
- Vérifier les états clair, sombre, chargement, révocation et mode avion. Précharger les deux variantes des 14 jours à venir et les vignettes de la liste à chaque synchronisation. Réserver 100 Mo par compte avec éviction par dernière utilisation hors sélections actives. Utiliser Application Support sans sauvegarde sur iOS et filesDir sur Android.

## App Android

`MenuImageCache` range les photos dans `filesDir/menu-images/<compte>/<empreinte>-{thumb,full}.webp`, hors sauvegarde et transfert d'appareil. `MenuImageAccess` lui dit quelles recettes le compte peut lire : l'instantané des menus et les recettes des listes, relus à chaque changement. Une photo absente des deux est effacée. La déconnexion, la suppression du compte et le changement de compte effacent tout ; une réponse arrivée après n'est ni gardée, ni montrée.

Les deux variantes des quatorze jours à venir et des recettes d'une liste ouverte sont téléchargées d'avance. Après une panne, le téléchargement reprend au plus tôt une minute plus tard. Une photo refusée (400, 403 ou 404 de Storage) n'est pas redemandée d'avance tant que la liste des photos ne change pas ; l'écran qui la montre la redemande à chaque ouverture.

Les captures `android/app/src/test/screenshots/illustrated-*.png` utilisent les photos de `design/182/`.

## Démonstration iPhone locale (Debug)

Le scénario `PARCOURSES_TEST_MENUS=illustrated` ouvre un menu de démonstration sans initialiser le magasin SwiftData, les préférences de menus ni la session de l'utilisateur. Il utilise les photos générées de la maquette #182 (`Features/Menus/DemoPhotos/`) et les vignettes du catalogue, via la passerelle de test et le cache d'images dédié au compte fictif. La carte « Dîner » de « Spaghetti aux tomates cerises et au basilic » ouvre la fiche en consultation, « Cuisiner » l'ouvre en cuisine. La photo du plat et celle de la poêle s'agrandissent au toucher, avec leur crédit. L'action « Agrandir la photo » est aussi proposée sur les ingrédients (menu contextuel et VoiceOver). Les parts sont affichées sans contrôle pour les changer.

Générer le projet avec `xcodegen generate` dans `ios/`, construire en Debug signé pour l'appareil, puis installer :

```sh
xcodebuild -project ios/Parcourses.xcodeproj -scheme Parcourses -configuration Debug \
  -destination id=<udid> -allowProvisioningUpdates build
xcrun devicectl device install app --device <udid> <DerivedData>/Build/Products/Debug-iphoneos/Parcourses.app
```

Lancer la démonstration et la garder pour les lancements suivants depuis l'icône (`PARCOURSES_DEMO_PERSIST=1`) :

```sh
xcrun devicectl device process launch --device <udid> --terminate-existing \
  --environment-variables '{"PARCOURSES_TEST_MENUS":"illustrated","PARCOURSES_DEMO_PERSIST":"1"}' app.parcourses
```

Le bouton « Quitter la démonstration », en bas de l'écran, efface ce réglage et ferme l'app : le lancement suivant ouvre le vrai parcours. Depuis le Mac, `PARCOURSES_TEST_MENUS=off` produit le même effet. Les tests UI ne mémorisent jamais la démonstration. La fixture fonctionne en mode avion, ses photos sont embarquées. Le cache avec une vraie session et la révocation demandent le serveur #288 déployé.
