# Importer une recette depuis une photo

Étude [#423](https://github.com/hadrienl/Parcourses/issues/423) · [Maquette HTML](423-recette-photo.html)

## Décision proposée

Poursuivre la lecture assistée pour les **recettes imprimées, nettes et bien cadrées**. Depuis le carnet, lire une photo d’une page en arrière-plan, puis afficher la fiche recette dès qu’un résultat exploitable est disponible. Aucun agent conversationnel n’est requis. La lecture locale est la piste mesurée dans cette étude. Une recette sur deux pages peut être photographiée page par page dans un second temps. Exclure le manuscrit du premier périmètre et renvoyer les photos difficiles vers une nouvelle prise. Le gain de temps reste à établir avant de lancer le développement applicatif.

## Corpus et méthode

- **7 vraies photos de fiches**, 4 dactylographiées et 3 manuscrites, du fonds Flickr « recettesdefamille » (CC BY-NC-SA 2.0, essai local, aucune image redistribuée). Les fiches proviennent d'une même collection. [Exemple imprimé](https://www.flickr.com/photo.gne?id=33244577710) · [Exemple manuscrit](https://www.flickr.com/photo.gne?id=28067263806) · [Licence](https://creativecommons.org/licenses/by-nc-sa/2.0/)
- **9 reproductions numérisées** pour explorer les imprimés anciens et les cahiers, dont des pages de la [brochure sur les confitures](https://archive.org/details/confitgeleemar). Une autre photo de texte mural sert de contrôle hors recette. Ces 10 entrées ne comptent pas parmi les photos de recettes. Aucun fichier de ce corpus n'est publié.
- **10 pages fabriquées**, trois rendus par page. Une colonne, deux colonnes, encadré, magazine, double page, recettes voisines, prose, tableau, police imitant le manuscrit et sous-sections. A = presque de face et bien éclairé, B = de biais avec ombre et flou léger, C = sombre avec flou et bruit forts. Les 30 entrées partagent les mêmes dix recettes et ne constituent pas 30 exemples indépendants. La police cursive n'est pas un échantillon de manuscrit réel.

Le prototype Swift réutilise la même image orientée selon l'EXIF, côté long limité à 4 032 px, pour les deux requêtes. Les réglages activent la correction linguistique en français, avec le mode précis pour la lecture de texte. Essai sur Mac ARM, macOS 27.2.1. Les scripts et les photos restent dans le dossier temporaire de l'étude.

Le prototype de découpage compare des lignes remontées par les deux moteurs. En automatique, il cherche les en-têtes, sépare les colonnes lorsque deux en-têtes sont côte à côte, extrait les parts et découpe aux puces et numéros. Dans l'essai guidé, il projette les rectangles du gabarit dans la photo et affecte chaque ligne selon sa position. Le gabarit fournit des zones idéales pour le titre, les parts, les ingrédients et les étapes. Dans le parcours retenu, aucune zone n’est demandée à l’utilisateur. Le résultat guidé donne un point de comparaison expérimental qui ne prédit pas la qualité du parcours automatique. Le guidage filtre les sorties du moteur sur la photo entière.

Le score est le nombre de correspondances exactes avec la référence après normalisation de la casse, de la ponctuation et des espaces. Les ingrédients sont comparés sur quantité, unité et nom. Une étape doit être complète. Les accents sont conservés. Une ligne en trop apparaît dans le nombre de propositions. Le score ne mesure pas l'ordre des étapes, à contrôler en relecture.

## Résultats

Chaque condition comprend 10 titres, 9 nombres de parts, 85 ingrédients et 47 étapes. Ingrédients et étapes sont donnés en **exacts / attendus / proposés**.

| Rendu | API Vision | Zones | Titres / 10 | Parts / 9 | Ingrédients | Étapes |
| --- | --- | --- | ---: | ---: | ---: | ---: |
| A | Texte | Auto | 8 | 9 | 25 / 85 / 33 | 10 / 47 / 10 |
| A | Texte | Guidé | 10 | 9 | 69 / 85 / 80 | 15 / 47 / 25 |
| A | Document | Auto | 7 | 9 | 25 / 85 / 33 | 10 / 47 / 10 |
| A | Document | Guidé | 10 | 9 | 69 / 85 / 80 | 15 / 47 / 25 |
| B | Texte | Auto | 6 | 6 | 22 / 85 / 33 | 9 / 47 / 10 |
| B | Texte | Guidé | 10 | 6 | 39 / 85 / 67 | 13 / 47 / 25 |
| B | Document | Auto | 6 | 6 | 21 / 85 / 33 | 9 / 47 / 10 |
| B | Document | Guidé | 10 | 6 | 36 / 85 / 67 | 12 / 47 / 25 |
| C | Texte | Auto | 5 | 1 | 0 / 85 / 2 | 0 / 47 / 0 |
| C | Texte | Guidé | 8 | 1 | 0 / 85 / 9 | 0 / 47 / 4 |
| C | Document | Auto | 3 | 1 | 0 / 85 / 0 | 0 / 47 / 0 |
| C | Document | Guidé | 8 | 1 | 0 / 85 / 9 | 0 / 47 / 4 |

Sur les pages de face, le cadrage idéal fait monter la récupération d'ingrédients de 29 % à 81 %. Pour les étapes, le passage de 21 % à 32 % laisse beaucoup de travail. Le prototype regroupe mal la prose et les continuations ambiguës. Sur les rendus sombres et flous, le cadrage ne répare pas les caractères déjà perdus.

**Photos réelles, vérification ciblée sur deux fiches.** Sur la fiche de colin, le prototype générique n'associe correctement aucune des 7 paires nom–quantité. En désignant les deux colonnes et en associant leurs lignes par proximité verticale, les deux moteurs donnent 7/7 paires exactes. La fiche comporte une seconde recette et le nombre de parts imprimé est barré. Les deux moteurs lisent pourtant ce nombre. Le mode document propose un tableau avec les quantités seules et mélange encore des fragments de la méthode. Sur la fiche manuscrite de crème au beurre, **1 étape sur 5** est intégralement lisible pour chacun des moteurs, même en désignant la préparation et en regroupant manuellement les lignes. Le titre manque à la sortie et plusieurs mots ou quantités sont déformés. Les cinq autres fiches photographiées n'ont pas fait l'objet d'un score exhaustif. Ces observations illustrent deux mécanismes, sans estimer la précision sur les livres et magazines actuels.

Sur les 30 rendus fabriqués, médiane de 240 ms pour la requête texte et 293 ms pour la requête document, hors chargement d'image et correction. Les maxima sont 473 ms et 10 s. La première série sur le corpus réel s'est déroulée sur une machine très chargée, avec des valeurs aberrantes de plusieurs minutes. Les latences et la qualité sur iPhone restent à confirmer.

### Effort de correction

Sur les pages fabriquées bien cadrées, en moyenne par recette, **8,4 lignes** d'ingrédients ou d'étapes sont exactes et **4,8** restent à compléter ou corriger. Il y a également **2,1 propositions en trop ou inexactes** par recette, dont certaines correspondent à ces corrections. En incluant ces défauts, un scénario illustratif à 8 s par ingrédient, 20 s par étape, 2 s de contrôle par ligne proposée et 20 s pour la capture et les zones donne environ **162 s** de saisie manuelle contre **122 s** après import (hors titre et parts, avec 2 s pour chaque suppression excédentaire, dans le cas conservateur où les 21 propositions inexactes du lot s'ajoutent aux champs à réécrire). Ces temps sont des hypothèses, pas des mesures. Avec le biais et l'ombre, les mêmes hypothèses donnent environ 151 s après import. Prévoir un essai chronométré à ordre alterné, sur 20 à 30 vraies photos diversifiées, jusqu'au même brouillon correct. Critère proposé avant développement complet : gain médian d'au moins 25 % sur les imprimés bien cadrés, suivi des échecs et des erreurs résiduelles de quantité. Le gain illustratif de 24,7 % sur les rendus A correspond à l’ancien scénario avec zones et corrections. Mesurer à nouveau sur le parcours automatique avec validation ou refus.

## Piste technique

**iOS.** Utiliser VisionKit pour la prise de vue redressée, et PhotosPicker pour l'image choisie. Utiliser `RecognizeTextRequest` sur iOS 18, d'après le SDK. `RecognizeDocumentsRequest` requiert iOS 26 et rapporte titres, paragraphes, listes et tableaux. Il ne justifie pas une seconde voie en première version au vu des résultats. Laisser une reprise manuelle si la caméra est indisponible ou refusée. [VisionKit](https://developer.apple.com/documentation/visionkit/vndocumentcameraviewcontroller) · [Vision](https://developer.apple.com/documentation/vision/recognizedocumentsrequest)

**Android.** ML Kit Text Recognition v2 pour l'alphabet latin, embarqué (`com.google.mlkit:text-recognition:16.0.1`, environ **4 Mo par architecture** annoncés, disponible dès l'installation). Variante Play Services (`com.google.android.gms:play-services-mlkit-text-recognition:19.0.2`, environ **260 Ko** annoncés) avec téléchargement préalable. Le guide d'intégration demande API 23 malgré le résumé qui affiche API 21. Le SDK renvoie blocs, lignes, éléments et symboles. Google recommande environ 16 × 16 px par caractère, avec peu de gain au-delà de 24 × 24. Chiffrer l'écart réel sur l'App Bundle. Utiliser le sélecteur système et une capture locale. Le scanner Google (16.0.0, ~300 Ko, API 21, RAM totale minimale 1,7 Go) offre import galerie et redressement avec téléchargement dynamique. Le laisser hors du parcours initial pour garantir la disponibilité dès le premier usage. L'émulateur Android a été laissé à l'arrêt pendant le travail de #418. Les résultats Android restent à mesurer. [Texte](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) · [Scanner](https://developers.google.com/ml-kit/vision/doc-scanner/android)

**Règles communes avec #420.** Les adaptateurs OCR donnent des lignes avec page, coordonnées, texte et confiance quand elle existe. L'import web structuré arrive avec ses sections déjà délimitées. Mutualiser la spécification et les vecteurs dans `shared/test-vectors/` pour la segmentation du texte et la conversion quantité/unité/nom. Réutiliser les normalisations métier existantes des deux clients. Priorité aux unités longues (« c. à soupe »), fractions, groupes et quantités décimales françaises. Gérer les colonnes quantité/nom par appariement vertical uniquement si les alignements sont nets. Conserver la ligne originale si une quantité reste ambiguë. Une unité ou des parts de référence non résolues peuvent rendre le résultat inexploitable. Conserver les quantités et les parts de référence pendant la lecture. Convertir les quantités au format par personne avant d’afficher la fiche. Regrouper les lignes continuées dans une étape numérotée, préserver les paragraphes en prose et utiliser les seuils de confiance pour décider si le résultat peut être présenté. Le score OCR seul ne valide pas un chiffre.

## Parcours du carnet privé

1. Reprendre la vue « Recettes » telle qu’elle existe : titre, champ « Chercher », recherche par recette ou ingrédient, filtres et grille de cartes. Insérer « Ajouter une recette » directement sous le champ. Le menu présente « Depuis une URL » désactivé (#420), « Depuis l’appareil photo » (caméra) et « Depuis la bibliothèque » (sélecteur système). L’annulation du sélecteur laisse l’utilisateur dans le carnet. [Vue Recettes](../../ios/Parcourses/Features/Menus/RecipeBook.swift) · [Cartes des favoris](../../ios/Parcourses/Features/Menus/RecipeFavorites.swift)
2. Dès qu’une photo est reçue, afficher « Lecture de la photo… ». Si aucun résultat exploitable n’est disponible, afficher « Aucune recette trouvée ». « Fermer » ramène au carnet, avec le focus sur « Ajouter une recette », pour réessayer.
3. En cas de succès, ouvrir directement la fiche de consultation existante : titre, photo, parts affichées, durées, ingrédients et préparation. La fiche actuelle affiche les parts en lecture seule. La maquette reprend ce comportement et indique les parts reconnues. Toucher la photo ouvre uniquement son recadrage manuel. « Annuler » conserve l’image précédente, « Terminé » l’actualise sur la même fiche. [Fiche iOS](../../ios/Parcourses/Features/Menus/RecipeDetail.swift) · [Fiche Android](../../android/app/src/main/kotlin/fr/parcourses/app/RecipeDetail.kt)
4. « Valider » enregistre la recette dans les favoris privés et y revient. « Refuser » abandonne l’import et ramène au carnet. En cas d’échec d’enregistrement, garder la fiche et permettre le réessai sans dupliquer le favori.

Il n’y a ni formulaire séparé ni étape de cadrage préalable. Les commandes de démonstration sont en dehors de la vue Recettes. Elles simulent une photo exploitable ou une photo sans recette. La maquette utilise des données d’exemple et peut aussi ouvrir les sélecteurs du navigateur. Les deux états de lecture et les dialogues de fermeture ou de recadrage restent accessibles au clavier.

### Recadrage au doigt

Après son essai sur iPhone, l’utilisateur a refusé les curseurs (zoom, horizontal, vertical). L’écran n’en a plus aucun :

- **Gestes** : glisser déplace la photo, pincer l’agrandit autour des doigts, les deux à la fois ; les bords et les coins du cadre se tirent, dans toutes les proportions. La zone écartée est assombrie. Au repos, le cadre est recentré et agrandi dans l’écran.
- **Bornes** : la photo couvre toujours le cadre. Au-delà, elle suit le doigt de moins en moins, puis revient. Le plus petit côté du cadre vaut au moins un dixième du petit côté de la photo.
- **Reprise** : l’écran s’ouvre sur le cadre actuel, ou sur la photo entière la première fois.
- **Image gardée** : exactement les pixels du cadre. Seul l’enregistrement la réduit ensuite, à 1 280 pixels de côté.
- **VoiceOver et TalkBack** : la photo est un seul élément, qui dit la largeur et la hauteur gardées. Six actions l’agrandissent, la réduisent et déplacent le cadre dans les quatre sens.
- **Rotation** : l’ancien écran ne faisait pas pivoter la photo, celui-ci non plus.

Seuls les gestes du système servent (UIKit sur iOS, Compose sur Android), sans nouvelle dépendance. L’état est le cadre en pixels de la photo ; sa place à l’écran s’en déduit. [Écran iOS](../../ios/Parcourses/Features/Menus/RecipePhotoCrop.swift) · [Écran Android](../../android/app/src/main/kotlin/fr/parcourses/app/RecipePhotoCrop.kt) · [Vecteurs](../../shared/test-vectors/recipe-photo/crop.json)

## Contrat JSON existant

Le contrat [Recette v2](../../shared/contracts/menu-recipe-v2.schema.json) exige une recette Schema.org pour **une portion**, avec au moins un ingrédient quantifié et une étape. Les unités acceptées sont `GRM`, `KGM`, `MLT`, `CLT`, `LTR` et `C62`. Le modèle [MenuFavorite](../../ios/Parcourses/Features/Menus/MenusModel.swift) conserve `servings` à côté de la recette. Les parts de référence servent à normaliser le résultat de lecture.

Exemple : la page indique **4 parts**, 1 000 g de courgettes et 200 g de chèvre. Le JSON enregistre 250 g et 50 g par portion. Le favori enregistre `servings: 4` et la fiche affiche 1 000 g et 200 g. Si une future fiche permet d’afficher 6 parts, elle utilisera 1 500 g et 300 g sans modifier les quantités stockées par portion. Le résultat de lecture conserve les quantités source jusqu’à leur normalisation avec les parts d’origine. Lorsque les parts de référence manquent ou qu’une quantité nécessaire est illisible, l’import ne peut être considéré exploitable que si les quantités par portion peuvent être établies sans les deviner. Convertir les unités reconnues avant division et respecter la précision du contrat (0,001). Le schéma n’accepte ni quantité nulle, ni zéro en substitution.

Le JSON ci-dessous montre les champs métier du favori, `servings` et `recipe`. L’action actuelle `favorite_add` copie une entrée de calendrier existante à partir de son identifiant et de sa révision. L’implémentation future devra prévoir une création directe dans les favoris du compte, avec validation, limite existante et gestion des réessais. L’exemple décrit les données à conserver, sans définir un nouvel appel API. [Écriture actuelle des favoris](../../supabase/migrations/20261227200001_snapshot_agents.sql)

```json
{
  "servings": 4,
  "recipe": {
    "@context": "https://schema.org",
    "@type": "Recipe",
    "name": "Gratin de courgettes",
    "recipeYield": {"@type": "QuantitativeValue", "value": 1, "unitText": "portion"},
    "recipeIngredient": [
      {"@type": "PropertyValue", "name": "Courgettes", "value": 250, "unitCode": "GRM"},
      {"@type": "PropertyValue", "name": "Chèvre frais", "value": 50, "unitCode": "GRM"}
    ],
    "recipeInstructions": [
      {"@type": "HowToStep", "text": "Coupez les courgettes en rondelles et faites-les revenir."},
      {"@type": "HowToStep", "text": "Ajoutez le chèvre et faites gratiner au four."}
    ],
    "image": {
      "@type": "ImageObject",
      "identifier": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
      "width": 960,
      "height": 720,
      "creditText": "Photo de l’utilisateur"
    }
  }
}
```

L’identifiant image doit être celui confirmé par la chaîne d’import image. Le hachage ci-dessus est fictif et sert à montrer la forme du champ. En mode sans photo synchronisée, omettre `recipe.image`. Les données de recadrage, les octets et les lignes OCR restent hors du JSON de recette. [Traitement des images existant](../../supabase/functions/menu-images/index.ts)

## Confidentialité et droits

Le passage « sans agent » autorise un parcours dans l’application sans intermédiaire conversationnel. La prise de vue, la lecture locale, le recadrage et la relecture peuvent s’effectuer avant tout transfert. Le texte validé est destiné aux favoris privés du compte. La synchronisation de l’image, entière ou recadrée, reste à valider séparément. Prévoir un stockage local tant que ce choix n’est pas arrêté. La copie de travail de la page entière et ses métadonnées sont supprimées à l’annulation ou après validation. L’original dans la bibliothèque reste à sa place.

La lecture ML Kit reste une piste locale. Google indique que ses entrées et sorties restent sur l’appareil, avec une collecte de données techniques par le SDK Android. La clarification ne vaut accord ni pour cette télémétrie ni pour un transfert de photos à un service de lecture externe. [Conditions ML Kit](https://developers.google.com/ml-kit/terms) · [Déclaration Play](https://developers.google.com/ml-kit/android-data-disclosure)

La copie privée vise une source licite et l’usage privé du copiste. Si l’utilisateur envisage de partager une recette ou son illustration avec les membres d’un calendrier, demander de vérifier qu’il peut les partager. Une photo illustrant une page peut reprendre des éléments protégés du livre. [Code de la propriété intellectuelle, art. L122-5](https://www.legifrance.gouv.fr/codes/article_lc/LEGIARTI000006278912)

## Choix restant

- **Photo de recette**. Décider quand la photo choisie, recadrée ou non, peut être synchronisée avec le favori. Le recadrage reste facultatif. La validation de la recette ne vaut pas accord implicite de transfert.
- **Android**. Valider séparément la télémétrie du SDK ou sélectionner un autre moteur selon la décision. Les mesures de la présente étude ne départagent pas les moteurs sur Android.

## Implémentation et vérifications locales

La PR d’implémentation reprend l’interface validée. Android utilise Tesseract4Android 4.9.0 avec le modèle français `tessdata_fast` 4.1.0 embarqué sous licence Apache 2.0. Ce choix évite la collecte technique de ML Kit. Le modèle pèse 1,13 Mo. L’AAR contient 3,17 Mo de bibliothèques comprimées en arm64 et 3,40 Mo en x86-64, chacune alignée sur 16 Kio. Ces tailles mesurent l’archive de dépendance. L’écart de téléchargement Play reste à relever sur un App Bundle. [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) · [Modèle français](https://github.com/tesseract-ocr/tessdata_fast/tree/4.1.0)

### Ce qui est vérifié

Vérifications du 1er janvier 2027, sur simulateur iPhone (iOS 27) et sur émulateur Android 37 neuf, sans appareil personnel. Le serveur est simulé dans les deux parcours. Aucun test ne relie l’application à une vraie base.

| Point | iOS | Android |
| --- | --- | --- |
| Photo de bibliothèque, fiche, recadrage, « Valider » | ✅ imprimé simple, sélecteur du système | ✅ même imprimé, sélecteur remplacé par le test |
| Photo sans recette, « Fermer », retour au carnet | ✅ | ✅ |
| « Refuser » | non testé | ✅ rien n’est enregistré |
| Photo effacée avec le favori | ✅ test unitaire | ✅ sur l’émulateur |
| Prise de vue avec l’appareil photo | non testée | non testée |
| Rotation de l’écran pendant l’import | non testée | non testée |

La migration `favorite_import` s’applique deux fois de suite sans erreur sur une base locale isolée. Le test `73_recipe_photo_favorites` couvre l’accès, la validation du JSON, le réessai et le refus des agents.

### Découpage d’après la mise en page

Un premier essai sur iPhone, sur une page de livre nette, a été refusé. La lecture était bonne, mais le découpage exigeait les titres « Ingrédients » et « Préparation », un seul nombre de parts et une quantité sur chaque ligne. Il s’appuie maintenant sur la place des lignes :

- **Seconde lecture, iOS** : si la page est refusée et que le texte occupe moins de 80 % de l’image, elle est relue une fois recadrée sur ce texte, avec les mêmes contrôles ; un texte qui touche le bord du cadre y est coupé et fait refuser la page. Sur une double page, Vision lit ainsi « sel, poivre » au lieu de « se. boivre ».
- **Sections** : par leurs titres ou, sans titre, par la suite de numéros 1, 2, 3… ou la première phrase sous les quantités. Un encadré « Astuces » ou « Conseils » termine les étapes ; si elles continuent dessous ou à côté, la page est refusée.
- **Colonnes** : séparées par leur blanc vertical. Sous Android, Tesseract lit deux colonnes d’un trait ; elles sont recoupées d’après ses mots.
- **Suites de ligne** : « en cubes de 3 à 4 cm » rejoint l’ingrédient du dessus. « farine », « une gousse d’ail » ou « i carottes » refusent la page, car leur quantité a pu se perdre.
- **Parts** : « 4/6 » ou « 4 à 6 » valent 4, comme pour les agents. Au-delà de 20, la page est refusée : une barre perdue est plus probable.
- **Cuillères** : 15 ml à soupe, 5 ml à café, rases, puisque le contrat n’a pas d’unité cuillère. Les cuillères « bombées » ou sans type sont refusées.
- **Sans quantité** : le contrat exige une quantité par ingrédient. « Sel, poivre » devient donc une première étape « Prévoir aussi : sel, poivre. », sans quantité inventée. Seuls les assaisonnements, l’huile et les herbes courantes, « quelques… », « un peu de… » et « le jus d’un… » sont admis.
- **Lignes manquantes** : un blanc d’une ligne, un numéro sauté, une étape en suspens ou une phrase isolée sous les étapes refusent la page.
- **Barres** : « 1/2 », « 1/3 » et « 1/4 » sont des fractions. « 2/3 gousses » ou « 200/250 g » peuvent être des plages et sont refusés ; « 2/3 l » et « 3/4 l » restent admis.

Les plages (« 3 à 4 carottes »), les quantités composées, les unités perdues et les pages à deux recettes restent refusées.

### Mesures du 2 janvier 2027

Corpus de 47 photos de l’étude. Vision est celui du simulateur iOS 27.2, Tesseract 5.5.4 celui du Mac avec le modèle embarqué et les réglages de l’application. Aucune de ces mesures ne vient d’un téléphone. Sur l’émulateur Android, avec la bibliothèque réelle de l’application (Tesseract 5.5.1), une seule des 47 photos est lue : `f01-a` y est refusée.

| | Vision (simulateur iOS) | Tesseract (Mac) |
| --- | ---: | ---: |
| Recettes lues / 47, avant | 0 | 0 |
| Recettes lues / 47, maintenant | 5 | 2 |
| dont rendus nets ou peu dégradés / 20 | 5 | 2 |
| Quantités fausses / quantités importées | 0 / 42 | 0 / 17 |

Les 42 photos refusées avec Vision, par cause principale :

| Cause | Photos |
| --- | ---: |
| Rendu trop sombre ou flou : texte illisible | 10 |
| Manuscrit mal lu | 8 |
| Quantités dans une colonne séparée (fiches, tableaux) | 6 |
| Quelques caractères mal lus (« i carottes », « 3 el ») | 4 |
| Livre ancien : plusieurs recettes sur la page, parts absentes | 4 |
| Parts absentes | 4 |
| Étapes ou ingrédients en texte suivi, sans repère | 4 |
| Deux recettes côte à côte | 2 |

Si les lignes douteuses pouvaient être corrigées à la main, 4 de ces 42 photos deviendraient lisibles : 2 avec une ligne, 2 avec plusieurs lignes et une reformulation (« 3 cm de gingembre » n’a pas d’unité au contrat). S’il était aussi possible d’ajouter les parts ou les quantités manquantes, 4 autres pourraient l’être ; ces dernières n’ont pas été simulées avec succès. Ce corpus compte peu d’imprimés actuels : il ne donne pas le taux d’import sur des livres récents.

Pendant la mise au point, Tesseract a lu « 8 gousses » pour « 3 ». Un nombre lu avec moins de 85 % d’assurance dans un ingrédient ou les parts, même collé à son unité, refuse donc la recette sous Android. Les durées et températures des étapes ne sont pas concernées. Ce seuil vient d’un seul cas. Un chiffre pris pour un autre avec assurance resterait invisible : la fiche est à comparer à la page avant « Valider ».

Sur les six pages acceptées avec Vision, dont une photo d’utilisateur, chaque ligne a été retirée tour à tour : 161 essais, 121 refus, 22 sans effet. Les 18 autres perdent une ligne au bord d’une liste, ou une partie du titre, sans que la mise en page le montre. Aucune quantité restante n’est modifiée.

Autres limites : sans unité, un grand nombre au pluriel (« 24 crevettes ») est compté en pièces, même si l’unité a été mal lue ; une consigne courte et sans point, loin sous les étapes (« Servir tiède »), est prise pour un pied de page ; sans numéros, des étapes placées sous un encadré « Astuce » sont prises pour l’encadré et perdues ; un pied de page qui commence par un nombre (« 84 Cuisine du marché ») fait refuser la page.

### Durées de lecture avec Tesseract

| Photos | Mac, lecture seule | Émulateur Android, lecture complète |
| --- | ---: | ---: |
| 30 rendus fabriqués, médiane | 1,03 s | 2,0 s |
| 17 autres entrées, médiane | 0,72 s | 3,2 s |
| Maximum | non relevé | 51 s |

Les deux colonnes ne se comparent pas : la taille des images et les étapes mesurées diffèrent. L’émulateur tourne sur le processeur du Mac, donc un téléphone peut être plus lent. La colonne du Mac date d’avant le seuillage Sauvola ; celle de l’émulateur l’inclut, mesurée le 2 janvier 2027 sur un Mac occupé par d’autres calculs. Les attentes les plus longues viennent de photos sombres ou floues, finalement refusées.

Les deux analyseurs, Swift et Kotlin, sont comparés localement sur plus de 6 000 pages : les vecteurs communs, le corpus et 6 000 variantes dégradées au hasard, sans écart. Ces vecteurs sont dans `shared/test-vectors/recipe-photo/`.

### Enregistrement

Sur un serveur sans la migration, `favorite_import` répond `unknown_action` et rien n’est enregistré. L’application distingue ce refus d’une panne de réseau : « Le service Parcourses n’a pas pu l’enregistrer. Réessayez plus tard. », et non « Vérifiez la connexion, puis réessayez. » La fiche reste ouverte.

L’action `favorite_import` valide le JSON, limite l’accès au compte courant et réutilise le mécanisme de réessai idempotent. Le favori n’a pas à provenir d’un calendrier. Les images entière et recadrée restent sur l’appareil. Seuls le texte et les parts sont synchronisés, donc la photo n’apparaît pas sur un autre appareil du compte. Si la photo ne peut pas être gardée, la recette est enregistrée et l’application l’annonce : « Recette enregistrée sans photo ».

Deux limites demeurent. Un favori retiré depuis un autre appareil laisse sa photo sur celui-ci jusqu’à l’effacement des données locales du compte. La bibliothèque Tesseract4Android vient de JitPack, dépôt limité à ce groupe dans Gradle. Sa version est figée et Gradle vérifie l’empreinte de ses fichiers (`android/gradle/verification-metadata.xml`) ; les autres dépendances ne sont pas concernées.
