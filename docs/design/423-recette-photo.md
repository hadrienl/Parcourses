# Importer une recette depuis une photo

Étude [#423](https://github.com/hadrienl/Parcourses/issues/423) · [Maquette HTML](423-recette-photo.html)

## Décision proposée

Poursuivre la lecture assistée pour les **recettes imprimées, nettes et bien cadrées**. Commencer par une photo d'une page, proposer les zones « Ingrédients » et « Préparation », puis ouvrir un brouillon modifiable depuis le calendrier. Aucun agent conversationnel n’est requis. La lecture locale est la piste mesurée dans cette étude. Une recette sur deux pages peut être photographiée page par page dans un second temps. Exclure le manuscrit du premier périmètre et renvoyer les photos difficiles vers une nouvelle prise ou la saisie manuelle. Le gain de temps reste à établir avant de lancer le développement applicatif.

## Corpus et méthode

- **7 vraies photos de fiches**, 4 dactylographiées et 3 manuscrites, du fonds Flickr « recettesdefamille » (CC BY-NC-SA 2.0, essai local, aucune image redistribuée). Les fiches proviennent d'une même collection. [Exemple imprimé](https://www.flickr.com/photo.gne?id=33244577710) · [Exemple manuscrit](https://www.flickr.com/photo.gne?id=28067263806) · [Licence](https://creativecommons.org/licenses/by-nc-sa/2.0/)
- **9 reproductions numérisées** pour explorer les imprimés anciens et les cahiers, dont des pages de la [brochure sur les confitures](https://archive.org/details/confitgeleemar). Une autre photo de texte mural sert de contrôle hors recette. Ces 10 entrées ne comptent pas parmi les photos de recettes. Aucun fichier de ce corpus n'est publié.
- **10 pages fabriquées**, trois rendus par page. Une colonne, deux colonnes, encadré, magazine, double page, recettes voisines, prose, tableau, police imitant le manuscrit et sous-sections. A = presque de face et bien éclairé, B = de biais avec ombre et flou léger, C = sombre avec flou et bruit forts. Les 30 entrées partagent les mêmes dix recettes et ne constituent pas 30 exemples indépendants. La police cursive n'est pas un échantillon de manuscrit réel.

Le prototype Swift réutilise la même image orientée selon l'EXIF, côté long limité à 4 032 px, pour les deux requêtes. Les réglages activent la correction linguistique en français, avec le mode précis pour la lecture de texte. Essai sur Mac ARM, macOS 27.2.1. Les scripts et les photos restent dans le dossier temporaire de l'étude.

Le prototype de découpage compare des lignes remontées par les deux moteurs. En automatique, il cherche les en-têtes, sépare les colonnes lorsque deux en-têtes sont côte à côte, extrait les parts et découpe aux puces et numéros. Dans l'essai guidé, il projette les rectangles du gabarit dans la photo et affecte chaque ligne selon sa position. Le gabarit fournit des zones idéales pour le titre, les parts, les ingrédients et les étapes. En usage, seules les zones utiles seraient ajustées et le bénéfice peut être inférieur. Le guidage filtre les sorties du moteur sur la photo entière.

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

Sur les pages fabriquées bien cadrées, en moyenne par recette, **8,4 lignes** d'ingrédients ou d'étapes sont exactes et **4,8** restent à compléter ou corriger. Il y a également **2,1 propositions en trop ou inexactes** par recette, dont certaines correspondent à ces corrections. En incluant ces défauts, un scénario illustratif à 8 s par ingrédient, 20 s par étape, 2 s de contrôle par ligne proposée et 20 s pour la capture et les zones donne environ **162 s** de saisie manuelle contre **122 s** après import (hors titre et parts, avec 2 s pour chaque suppression excédentaire, dans le cas conservateur où les 21 propositions inexactes du lot s'ajoutent aux champs à réécrire). Ces temps sont des hypothèses, pas des mesures. Avec le biais et l'ombre, les mêmes hypothèses donnent environ 151 s après import. Prévoir un essai chronométré à ordre alterné, sur 20 à 30 vraies photos diversifiées, jusqu'au même brouillon correct. Critère proposé avant développement complet : gain médian d'au moins 25 % sur les imprimés bien cadrés, suivi des échecs et des erreurs résiduelles de quantité. Le gain illustratif sur les rendus A est de 24,7 % à partir des temps arrondis.

## Piste technique

**iOS.** Utiliser VisionKit pour la prise de vue redressée, et PhotosPicker pour l'image choisie. Utiliser `RecognizeTextRequest` sur iOS 18, d'après le SDK. `RecognizeDocumentsRequest` requiert iOS 26 et rapporte titres, paragraphes, listes et tableaux. Il ne justifie pas une seconde voie en première version au vu des résultats. Laisser une reprise manuelle si la caméra est indisponible ou refusée. [VisionKit](https://developer.apple.com/documentation/visionkit/vndocumentcameraviewcontroller) · [Vision](https://developer.apple.com/documentation/vision/recognizedocumentsrequest)

**Android.** ML Kit Text Recognition v2 pour l'alphabet latin, embarqué (`com.google.mlkit:text-recognition:16.0.1`, environ **4 Mo par architecture** annoncés, disponible dès l'installation). Variante Play Services (`com.google.android.gms:play-services-mlkit-text-recognition:19.0.2`, environ **260 Ko** annoncés) avec téléchargement préalable. Le guide d'intégration demande API 23 malgré le résumé qui affiche API 21. Le SDK renvoie blocs, lignes, éléments et symboles. Google recommande environ 16 × 16 px par caractère, avec peu de gain au-delà de 24 × 24. Chiffrer l'écart réel sur l'App Bundle. Utiliser le sélecteur système et une capture locale. Le scanner Google (16.0.0, ~300 Ko, API 21, RAM totale minimale 1,7 Go) offre import galerie et redressement avec téléchargement dynamique. Le laisser hors du parcours initial pour garantir la disponibilité dès le premier usage. L'émulateur Android a été laissé à l'arrêt pendant le travail de #418. Les résultats Android restent à mesurer. [Texte](https://developers.google.com/ml-kit/vision/text-recognition/v2/android) · [Scanner](https://developers.google.com/ml-kit/vision/doc-scanner/android)

**Règles communes avec #420.** Les adaptateurs OCR donnent des lignes avec page, coordonnées, texte et confiance quand elle existe. L'import web structuré arrive avec ses sections déjà délimitées. Mutualiser la spécification et les vecteurs dans `shared/test-vectors/` pour la segmentation du texte et la conversion quantité/unité/nom. Réutiliser les normalisations métier existantes des deux clients. Priorité aux unités longues (« c. à soupe »), fractions, groupes et quantités décimales françaises. Gérer les colonnes quantité/nom par appariement vertical uniquement si les alignements sont nets. Conserver la ligne originale si une quantité reste ambiguë. Unité ou parts inconnues restent à compléter. Conserver les quantités et les parts de référence dans le brouillon. À la validation, convertir les quantités au format par personne en suivant le contrat ci-dessous. Regrouper les lignes continuées dans une étape numérotée, préserver les paragraphes en prose et permettre fusion, scission et déplacement. Les seuils de confiance servent à proposer une relecture. Le score OCR seul ne valide pas un chiffre.

## Parcours du calendrier

1. Dans la semaine du calendrier actif, sous le jour visé, proposer « Importer une recette » aux personnes qui peuvent y écrire (propriétaire ou éditeur). La semaine montre déjà les entrées groupées par date. Le modèle stocke une date et une position dans la journée. L’ajout proposé se place après les plats existants du jour, sans inventer de créneau déjeuner ou dîner. Le brouillon rappelle le calendrier et la date avant validation. [Vue du calendrier](../../ios/Parcourses/Features/Menus/MenusView.swift) · [Modèle](../../ios/Parcourses/Features/Menus/MenusModel.swift)
2. Choisir « Appareil photo » ou « Bibliothèque ». Montrer la photo et proposer de la reprendre ou d’en choisir une autre. Le redressement pour la lecture et les zones d’ingrédients et de préparation servent à extraire le texte.
3. Recadrer la **photo qui illustrera la recette** et afficher son aperçu. Cette sélection est indépendante des zones de lecture. Proposer « Continuer sans photo » si le cadre ne contient aucune illustration utile, ou si l’utilisateur souhaite garder sa photo sur son appareil.
4. Relire le brouillon commun avec #387 et #420. L’utilisateur confirme le titre, les quantités de la source, les étapes, les parts de référence et les parts du repas. Afficher l’aperçu recadré et le total d’ingrédients calculé pour les parts du repas. Une donnée incertaine reste signalée par un texte et une référence à la ligne lue.
5. « Ajouter au calendrier » crée une entrée au jour indiqué, puis revient à ce jour. Si le calendrier est partagé, indiquer qui peut voir le résultat avant validation. Si la synchronisation échoue, garder le brouillon local et permettre le réessai sans dupliquer l’entrée.

La maquette reprend les couleurs Kitchen et la présentation des jours et des plats. Elle permet d’essayer un cadrage sur une image de démonstration ou sur une image locale, puis affiche des données de recette d’exemple. Dans les clients, prévoir le texte agrandi, des cibles 44 pt iOS et 48 dp Android, des commandes de recadrage utilisables au clavier ou au lecteur d’écran et une alternative textuelle à la sélection visuelle des zones.

## Contrat JSON existant

Le contrat [Recette v2](../../shared/contracts/menu-recipe-v2.schema.json) exige une recette Schema.org pour **une portion**, avec au moins un ingrédient quantifié et une étape. Les unités acceptées sont `GRM`, `KGM`, `MLT`, `CLT`, `LTR` et `C62`. Le nombre de parts choisi pour le repas va dans `servings` sur l’**entrée du calendrier** (0 < valeur ≤ 1 000, au plus trois décimales), à côté de la recette. Le nombre de parts de référence est une donnée du brouillon, pas une clé supplémentaire de Recette v2. [Contrat de création d’une entrée](../../supabase/functions/menus-mcp/protocol.ts)

Exemple : la page indique **4 parts**, 1 000 g de courgettes et 200 g de chèvre. Le repas est prévu pour **6 parts**. Le brouillon garde 1 000 g et 200 g pour 4 parts. Le JSON enregistre 250 g et 50 g par portion. Le calendrier affiche 1 500 g et 300 g pour 6 parts. Modifier les parts du repas change `servings` et les totaux affichés, sans refaire la division. Si les parts de la source manquent ou sont barrées, demander à l’utilisateur à combien correspondent les quantités saisies avant de normaliser. Un nombre de parts choisi pour le repas ne renseigne pas ce dénominateur. Convertir les unités reconnues avant division et respecter la précision du contrat (0,001). Si une unité ou quantité reste ambiguë, demander une correction ou le retrait explicite de la ligne. Le schéma n’accepte ni quantité nulle, ni zéro en substitution.

Exemple de données pour créer l’entrée. Les identifiants sont illustratifs. En l’absence de `position`, la création ajoute le plat en fin de journée. Le même `request_id` accompagne les réessais d’un même ajout.

```json
{
  "calendar_id": "a1ae9278-8ed3-49bc-b7a7-95b517aa1122",
  "request_id": "c51f3d9d-44d0-4837-9128-acd40cfe62c8",
  "date": "2027-01-02",
  "servings": 6,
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

Le passage « sans agent » autorise un parcours dans l’application sans intermédiaire conversationnel. La prise de vue, la lecture locale, le recadrage et la relecture peuvent s’effectuer avant tout transfert. La synchronisation du texte final suit celle de l’entrée de calendrier. L’envoi de l’image recadrée à Parcourses et sa visibilité sur un calendrier partagé restent à valider. Recommandation : proposer une action explicite qui indique que seul le recadrage sera synchronisé et qui peut le voir. Préserver un parcours sans image synchronisée. La copie de travail et les métadonnées sont supprimées à l’annulation ou après validation selon le choix de conservation. L’original dans la bibliothèque reste à sa place.

La lecture ML Kit reste une piste locale. Google indique que ses entrées et sorties restent sur l’appareil, avec une collecte de données techniques par le SDK Android. La clarification ne vaut accord ni pour cette télémétrie ni pour un transfert de photos à un service de lecture externe. [Conditions ML Kit](https://developers.google.com/ml-kit/terms) · [Déclaration Play](https://developers.google.com/ml-kit/android-data-disclosure)

La copie privée vise une source licite et l’usage privé du copiste. Si l’utilisateur envisage de partager une recette ou son illustration avec les membres d’un calendrier, demander de vérifier qu’il peut les partager. Une photo illustrant une page peut reprendre des éléments protégés du livre. [Code de la propriété intellectuelle, art. L122-5](https://www.legifrance.gouv.fr/codes/article_lc/LEGIARTI000006278912)

## Choix restant

- **Destination**. Le jour depuis lequel l’import a été ouvert, dans le calendrier actif, est proposé et affiché. Permettre de changer la date dans le brouillon reste un choix d’ergonomie. La maquette revient au jour d’origine après ajout.
- **Photo recadrée**. Décider si et comment proposer sa synchronisation avec le calendrier, notamment partagé. Recommandation : aperçu local systématique et choix explicite avant tout transfert.
- **Android**. Valider séparément la télémétrie du SDK ou sélectionner un autre moteur selon la décision. Les mesures de la présente étude ne départagent pas les moteurs sur Android.
