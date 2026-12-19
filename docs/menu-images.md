# Photos privées des menus (#182)

## Contrat commun pour les apps

Lire les anciennes recettes et les clés facultatives de `shared/contracts/menu-recipe-v2.schema.json`. Les étapes peuvent donner une durée ISO 8601 en heures et minutes entières et des indices distincts, à partir de zéro, dans `recipeIngredient`. Afficher la quantité multipliée par le nombre de parts quand il est connu. Ne pas déduire une répartition si un ingrédient revient dans plusieurs étapes.

`MenuImage` contient `identifier`, `width`, `height`, `creditText` et éventuellement `caption`. Enlever le préfixe `sha256:` pour obtenir H. Avec le jeton de l’utilisateur, télécharger dans le bucket privé `menu-images` le chemin `H[0:2]/H/thumb.webp` (carré 256) ou `H[0:2]/H/full.webp` (grand côté ≤ 1280). Aucune URL tierce. Précharger les vignettes avec la synchronisation, indexer par compte, H et variante, purger à la déconnexion et à la perte d’accès. Conserver le rendu actuel du catalogue embarqué si la photo privée manque. Étapes sans photo inchangées.

Pour le lot 4, coordonner d’abord la maquette de la carte, de la recette et de la feuille #181. Valider VoiceOver/TalkBack, grandes polices et mode avion avant les deux implémentations. Le lien entre article et ingrédient de #181 servira à déterminer la photo d’article. La colonne locale et la projection serveur par article restent à réaliser.

## Favoris persistants (#235)

À la création du favori, vérifier l’accès à la source et copier le JSON v2 complet. Dans la même transaction, créer des références autonomes vers chaque empreinte avec la clé stable du favori. Étendre `menus.image_refs` et `menus.can_read_image` au propriétaire du favori avant activation de #235. Aucun lien en cascade vers le calendrier pour ces références. À la réutilisation, contrôler le mandat du compte et le calendrier cible puis rattacher les empreintes avant l’insertion. Tester la suppression du calendrier source, le changement de proches et la suppression du dernier favori. Aucun partage public implicite.

## Exploitation

Prévoir un secret aléatoire `MENU_IMAGES_SECRET` identique à `menu_images_secret` dans Vault. Définir `MENU_IMAGES_PUBLIC_URL` et `menu_images_url` dans Vault pour pointer vers l’URL publique HTTPS de la fonction menu-images. Le PUT signé par HMAC est consommé en base avant écriture dans Storage privé, ce qui borne sa validité à dix minutes. Le nettoyage tourne toutes les dix minutes, retire les originaux abandonnés après une heure et les variantes sept jours après la perte du dernier lien. Surveiller le stockage dès 70 % du forfait. Les imports sans plat ont un lien provisoire de 24 h.

Essai local reproductible avec `deno run --allow-read supabase/functions/menu-images/bench.ts *.jpg`. Cinq JPEG progressifs 4000 × 3000 (Picsum, IDs 10 à 14), décodage JPEG réduit, deux WebP q75. CPU Deno local mesuré en ms dans l’ordre 1015, 516, 504, 639, 566. RSS maximal observé après traitement 188 Mio. Le runtime Edge local a terminé le traitement d’un JPEG de 12 Mpx avec un signal de limite souple. Il reste à mesurer le runtime hébergé avant activation.

## Maquette à coordonner avec #181 et #235

Préparer une planche commune iOS et Android dans le style Marché de #202. Montrer le même plat dans le calendrier, en fiche, depuis la feuille de la liste, puis hors connexion. Garder l’emplacement du cœur de #235 indépendant du bouton d’agrandissement.

- Carte du calendrier avec vignette du plat, titre long et nombre de parts à préciser.
- Fiche commune avec photo pleine largeur, légende accessible ou nom du plat, ingrédients et quantités ajustées, durée et ingrédients par étape, photo facultative sous le geste. Au toucher, agrandir avec crédit discret et retour à la même position.
- Article en courses avec photo privée, standard puis icône du rayon. Comparer les trois états à hauteur constante, y compris en grandes polices. Vignette décorative, description à l’agrandissement.
- Vérifier les états clair, sombre, chargement, révocation et mode avion. Précharger les deux variantes des 14 jours à venir et les vignettes de la liste à chaque synchronisation. Réserver 100 Mo par compte avec éviction par dernière utilisation hors sélections actives. Utiliser Application Support sans sauvegarde sur iOS et filesDir sur Android.
