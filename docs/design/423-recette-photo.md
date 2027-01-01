# Importer une recette depuis une photo

Étude [#423](https://github.com/hadrienl/Parcourses/issues/423) · [Maquette HTML](423-recette-photo.html)

## Décision proposée

Poursuivre la lecture assistée pour les **recettes imprimées, nettes et bien cadrées**. Commencer par une photo d'une page, proposer les zones « Ingrédients » et « Préparation », puis ouvrir un brouillon modifiable. Une recette sur deux pages peut être photographiée page par page dans un second temps. Exclure le manuscrit du premier périmètre et renvoyer les photos difficiles vers une nouvelle prise ou la saisie manuelle. Le gain de temps reste à établir avant de lancer le développement applicatif.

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

**Règles communes avec #420.** Les adaptateurs OCR donnent des lignes avec page, coordonnées, texte et confiance quand elle existe. L'import web structuré arrive avec ses sections déjà délimitées. Mutualiser la spécification et les vecteurs dans `shared/test-vectors/` pour la segmentation du texte et la conversion quantité/unité/nom. Réutiliser les normalisations métier existantes des deux clients. Priorité aux unités longues (« c. à soupe »), fractions, groupes et quantités décimales françaises. Gérer les colonnes quantité/nom par appariement vertical uniquement si les alignements sont nets. Conserver la ligne originale si une quantité reste ambiguë. Unité ou parts inconnues restent à compléter. Une fois les parts validées, convertir les quantités au format par personne en conservant la quantité source dans le brouillon pour éviter une seconde division à la correction. Regrouper les lignes continuées dans une étape numérotée, préserver les paragraphes en prose et permettre fusion, scission et déplacement. Les seuils de confiance servent à proposer une relecture. Le score OCR seul ne valide pas un chiffre.

## Parcours et écran commun #387

1. Dans le carnet, « Ajouter une recette » ouvre « Prendre une photo », « Choisir une photo » ou « Saisir à la main ». La capture conseille une seule page, sans ombre et sans reflet.
2. Montrer la page redressée et les zones suggérées. L'utilisateur valide ou redéfinit les ingrédients et les étapes. Il peut revenir à la photo ou choisir des lignes dans une liste. Si aucune zone exploitable ne ressort, proposer une nouvelle photo ou la saisie manuelle.
3. Ouvrir le brouillon partagé avec #387 et #420. Titre, parts, ingrédients et préparation restent éditables. Une quantité douteuse est signalée par un texte et la ligne source est consultable. La saisie directe ouvre le même formulaire vide. L'ajout d'un repas dans #387 utilisera l'action liée au jour qui a ouvert le formulaire.
4. Enregistrer dans le carnet privé. Prévoir un brouillon local rééditable si l'enregistrement échoue. Le partage d'une recette issue d'un livre reste hors du premier périmètre.

La maquette reprend les couleurs Kitchen, les surfaces du carnet et le style de la fiche recette. Les libellés, tailles de cibles (44 pt iOS, 48 dp Android), mise à l'échelle du texte, ordre du focus et messages lus par VoiceOver/TalkBack s'appliquent aux deux clients. Les zones visuelles ont une alternative par sélection de lignes et commandes de déplacement. Après lecture, annoncer le nombre de champs à vérifier et placer le focus sur le titre du brouillon.

## Confidentialité et droits

L'image, ses métadonnées et le texte intermédiaire restent sur l'appareil, hors journaux et sauvegardes. Supprimer la copie de travail dès annulation ou enregistrement. L'original sélectionné appartient à l'utilisateur. Le texte validé peut être synchronisé avec le carnet privé Parcourses lors de l'enregistrement. Le libellé de confirmation l'indique. Google indique que ML Kit traite les entrées et sorties sur l'appareil. Le SDK Android déclare néanmoins des données techniques, dont l'identifiant d'installation, les caractéristiques du terminal et les mesures de performance. Les reporter dans « Sécurité des données » selon la version effectivement intégrée et les pratiques de l'app. Si « sans service extérieur » exclut cette télémétrie, garder ML Kit en essai uniquement et évaluer un moteur embarqué sans télémétrie pour Android. [Conditions ML Kit](https://developers.google.com/ml-kit/terms) · [Déclaration Play](https://developers.google.com/ml-kit/android-data-disclosure)

La copie privée vise une source licite et l'usage privé du copiste. Le caractère privé du carnet compte, car une formulation originale, une mise en page ou une illustration peut relever du droit d'auteur. Demander à l'utilisateur une source qu'il peut copier pour son usage personnel. Écarter la photo, la republication et l'envoi automatique vers un calendrier partagé. [Code de la propriété intellectuelle, art. L122-5](https://www.legifrance.gouv.fr/codes/article_lc/LEGIARTI000006278912)

## Questions de produit

- Une reconnaissance embarquée avec modèle appris répond-elle à « sans IA », et la télémétrie technique ML Kit est-elle acceptable sur Android ? Recommandation : accepter le modèle local et conserver l'exigence sans télémétrie tierce pour la version publiée tant qu'elle n'a pas été explicitement validée.
- Où retrouver la recette importée ? Recommandation : dans le carnet privé, avec une action ultérieure de planification pour les recettes que l'utilisateur peut partager.
