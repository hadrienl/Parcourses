# Visuels Parcourses — stores, 6 décembre 2026

Direction validée : logo et nom Parcourses, plan de magasin en vue 3/4, POI par rayon et trajet doré.
Palette de l'icône existante : or `#DDB454`, marine `#202A43`, ivoire `#FFF7E8`.
Illustrations produites avec le skill imagegen et l'outil intégré `image_gen`, puis inspectées et ajustées.
Le plan illustre l'ordre des rayons ; ce n'est pas une fonctionnalité de cartographie affichée dans l'app.

![En-tête final Parcourses](parcourses-header.png)

[Composition marketing grand format](parcourses-marketing.png) · [Visuel de recherche](parcourses-search.png)

| Fichier | Pixels | Destination et rôle |
| --- | --- | --- |
| `parcourses-marketing.png` | 1536 × 1024 | Composition marketing approuvée, grand plan et marque ; aperçu réutilisable hors stores |
| `parcourses-source.png` | 1536 × 1024 | Source avec composition réduite pour protéger logo, nom et plan des recadrages Apple |
| `parcourses-header.png` | 3840 × 1646 | App Store Connect → version 0.1.0 → En-tête et résultats de recherche → En-tête |
| `parcourses-search.png` | 3840 × 2560 | Même onglet → Résultats de recherche ; créatif distinct des captures |
| `../../ios/fastlane/screenshots/fr-FR/iPhone 17 Pro Max-00-parcours.png` | 1320 × 2868 | Première image iPhone 6,9 pouces, avant les cinq captures brutes |
| `../../android/fastlane/metadata/android/fr-FR/images/phoneScreenshots/0-parcours.png` | 1080 × 1920 | Première image téléphone Google Play, avant les six captures brutes |

Tous les exports sont des PNG opaques. Les images verticales sont des compositions marketing générées à partir
du plan et de la capture réelle de chaque plateforme ; l'interface est recomposée par imagegen, pas collée pixel
pour pixel. Elles montrent la liste triée dans un téléphone, avec l'illustration séparée au-dessus. Les captures
brutes suivantes restent les références exactes de l'interface. Aucun build, numéro de version ou logo de l'app
n'a été modifié. Les exports Apple sont agrandis à partir de la source générée, sans prétendre à un rendu 4K natif.

## Emplacements Apple vérifiés

Les créatifs d'en-tête et de recherche sont **facultatifs**, accessibles à la fiche standard et affichés sur
iOS/iPadOS 27 ou ultérieur. Ils sont distincts des captures, des aperçus vidéo et de l'artwork éditorial demandé
par Apple pour une mise en avant. Ils ne constituent pas un prérequis obligatoire à la revue.

- En-tête : PNG 3840 × 1646 ; zone sûre 1646 × 661 à `(1097, 493)`.
- Recherche : ratio 3:2, de 1920 × 1280 à 3840 × 2560 ; à la taille maximale, zone sûre 2168 × 1030 à `(836, 765)`.
- Universel possible : PNG 5244 × 2950 ; inutile ici, deux cadrages dédiés livrés.
- Pas de canal alpha. Les éléments essentiels sont centrés dans les zones sûres ; le trajet décoratif déborde.
- Sans créatif de recherche, Apple peut montrer les premières captures/vidéos. L'icône vient du build, pas d'un
  champ de téléversement indépendant de cette fiche.

Sources officielles consultées le 6 décembre 2026 :

- [Gestion des assets Apple](https://developer.apple.com/help/app-store-connect/manage-app-information/manage-your-app-store-assets)
- [Dimensions et zones sûres](https://developer.apple.com/help/app-store-connect/reference/app-information/creative-assets-specifications)
- [Recherche App Store](https://developer.apple.com/app-store/search/)
- [Ajout de l'icône](https://developer.apple.com/help/app-store-connect/manage-app-information/add-an-app-icon)
- [Référentiel des spécifications API](https://developer.apple.com/documentation/appstoreconnectapi/discovering-asset-specifications)
- [Placements API](https://developer.apple.com/documentation/appstoreconnectapi/placing-assets-on-your-app-store-surfaces)
- [Captures Google Play](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en)

## Génération et contrôle visuel

Référence : `ios/Parcourses/Assets.xcassets/AppIcon.appiconset/AppIcon.png`, puis captures réelles de liste triée
pour chaque plateforme. Prompts de la direction retenue dans [prompts.md](prompts.md).
Le premier concept panier a été remplacé par le plan à la demande de l'utilisateur. La marque a été ajoutée,
puis la composition a été réduite pour tenir dans la zone sûre Apple. Inspection : orthographe Parcourses,
logo reconnaissable, POI, trajet dans les allées, absence de marque tierce, textes et plateforme des téléphones.

L'icône du build 2 a été téléchargée depuis l'URL retournée par Apple et inspectée : panier marine, fond or,
point ivoire, cohérente avec l'icône 1024 × 1024 du dépôt. Le rendu public des résultats de recherche ne peut
pas être confirmé avant publication. La vérification actuelle porte sur les assets traités et leur ordre API.

## État App Store Connect

App `6836288730`, version `0.1.0`, locale `fr-FR`, vérification par API officielle authentifiée avec la clé
App Manager. La lecture du navigateur a expiré sans autorisation ; aucun aperçu natif App Store Connect n'a
été lu. L'API a permis l'envoi et la vérification des placements disponibles, sans soumission.

| Asset final | ID bibliothèque | Placement |
| --- | --- | --- |
| En-tête plan | `90c00019-7797-8cda-803f-fe5f230ecb5c` | `f4c00019-7797-8cda-8f0b-2a9082e85715` |
| Recherche plan | `d4400019-7797-8cda-8020-5b2464bd9886` | `ed400019-7797-8cda-8f21-558079d52997` |
| Première capture | `bc400019-7797-8cda-8028-1749c9c6b1a6` | `40800019-7797-8cda-8f16-9881165908a7` |

Images traitées en `PREPARE_FOR_SUBMISSION`, placements `ACTIVE` : cela indique leur association à la fiche,
**pas une approbation par Apple ni une publication**. Les deux placements du premier concept panier ont été
retirés ; leurs images restent dans la bibliothèque, sans utilisation sur la fiche. Les cinq captures originales
restent après la nouvelle première image. Aucun appel de soumission ni publication effectué.

Contrôle de suivi en lecture seule : les trois images finales ont toujours terminé leur traitement et les huit
placements sont `ACTIVE`. Avec les filtres `APP_SCREENSHOT`, `IPHONE_DYNAMIC_ISLAND_LARGE_PROFILE` et le tri
`placementGroupPosition`, l'ordre enregistré est **00-parcours, 01-liste-triee, 03-mode-courses, 05-saisie,
04-liste-partagee, 02-magasin**. Le tri local des noms ci-dessous ne décrit donc pas l'ordre distant actuel.
La relation `build` de la version est toujours vide. Aucun changement dans les stores lors de ce suivi ; Google
Play est en revue et doit rester intact.

Derniers prérequis concrets à la revue :

1. Sélectionner le build à examiner : relation `build` de la version 0.1.0 actuellement vide. Le build 2 est
   `VALID`, `APP_STORE_ELIGIBLE`, non expiré ; vérifier qu'il couvre bien les correctifs destinés à cette revue.
2. Terminer prix gratuit et territoires : la disponibilité API ne possède pas encore de ressource ; les prix
   manuels sont vides. Contrôler aussi les prix automatiques avant de conclure sur la tarification.
3. Vérifier le fonctionnement du compte de revue et relire les notes : coordonnées, identifiants et notes sont
   présents (valeurs non reproduites ici). Valider la confidentialité publiée, les déclarations et contrats
   applicables dans la console avant l'ajout à la revue.
4. Relire l'aperçu natif de la fiche sur iPhone, puis soumettre uniquement après autorisation explicite.

## État Google Play

Le fichier `0-parcours.png` est prêt et contrôlé en 1080 × 1920, sans alpha. Un envoi des sept images a été
tenté dans une édition API, puis annulé : Google refuse l'enregistrement avec `changesNotSentForReview=true`
et répond : « Changes are sent for review automatically. The query parameter changesNotSentForReview must
not be set. » Aucun nouvel envoi sans ce paramètre n'a été tenté, afin de respecter l'interdiction de soumettre
à la revue. Les six images précédentes sont conservées en ligne ; l'ajout effectif de la composition Google
reste à faire lors d'un envoi autorisé à la revue. Ce blocage vient du workflow Google, pas d'une permission
locale ou d'un refus d'approbation automatique.

Voir la [documentation du commit Google](https://developers.google.com/android-publisher/api-ref/rest/v3/edits/commit).

## Validation

- `bundle exec fastlane check` iOS : succès (fastlane 2.241.2).
- Contrôle Android `check_metadata` : code du Fastfile exécuté avec un adaptateur local du DSL, succès.
  La commande Bundler Android n'a pas démarré : fastlane 2.242.0 du lockfile absent du cache local ; aucun
  changement de dépendance effectué pour cette livraison d'images.
- En-têtes PNG : dimensions exactes, absence d'alpha ; contrôles visuels des exports et de l'icône distante.
- API Apple : traitement des trois images finales, présence des huit placements (six captures, en-tête,
  recherche), première capture et ordre des cinq suivantes vérifiés après écriture.
- Relecture locale des documents, destinations, prompts et diff ; `git diff --check`.
- Relecture indépendante du diff et des deux posters : aucun point bloquant. Suggestion de qualité pour une
  prochaine itération : insérer les captures réelles de façon déterministe plutôt que recomposer l'interface.

## Régénération des captures

Les lanes de captures produisent les vues brutes et peuvent supprimer les compositions d'ouverture. Conserver
les fichiers `00-parcours` et `0-parcours` avant régénération, puis les restaurer avant tout envoi de metadata.
L'ordre lexicographique les place en tête. Ne pas remplacer les captures réelles par une série d'illustrations.
