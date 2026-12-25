# Release 0.2.0 « Menus et recettes » : feuille de route

Visée le 26 décembre 2026. Ticket #371. État au 25 décembre au soir : **rien n'est envoyé aux stores ni en production**.

## Avant tout : deux points bloquants

1. **« Signaler et bloquer » (#173) manque dans les apps de `main`.** Le code n'est que sur `release/0.1` (#177, #178).
   Apple a refusé l'app sur ce motif (règle 1.2). À reporter, calendriers partagés compris, avant de geler `main`.
2. **Politique de confidentialité** : la version en ligne ne décrit pas la dictée Android. Elle l'est dans #309, donc
   #309 doit être en ligne avant que la version Android soit disponible.

## Ce que nous faisons, dans l'ordre

| # | Étape | Accord de l'utilisateur |
| --- | --- | --- |
| 1 | Reporter « Signaler et bloquer », relecture indépendante, CI | Oui, avant de commencer |
| 2 | Fusionner les PR retenues pour la 0.2.0, puis `release/0.2.0` (version, textes) | Oui |
| 3 | Vérifier en production, en lecture seule : migrations de `main`, `menus-mcp`, `oauth-pairing`, `report-content`, `moderation-digest`, `menu-images` et leurs secrets | Oui |
| 4 | Si #365 est retenue : migration `20261225100001`, puis fusion (publie le site), puis `menus-mcp` | Oui, à chaque étape |
| 5 | Si #186 est retenu : migration `20261225120001` (#366) avant les apps | Oui |
| 6 | Ajouter « Photos » au manifeste iOS et à son test, si la déclaration ci-dessous est confirmée | Non |
| 7 | Refaire les captures (plus bas) | Validation des images |
| 8 | Geler `main`, puis `gh workflow run iOS --ref main` : 1 h 30 environ, vert sur le commit exact | Non |
| 9 | Construire l'AAB (`versionCode=4`, `versionName=0.2.0`), vérifier sa signature, en garder une copie | Non |
| 10 | `fastlane beta` (iOS) et `fastlane android internal` | Oui |
| 11 | Après les essais : `fastlane metadata` (iOS), `fastlane android metadata images:true` | Oui |
| 12 | Remettre à zéro le compte de revue : `select accounts.reset_review_account(false);` | Oui |
| 13 | Une fois les deux apps acceptées : dater la politique, fusionner #309, puis `fix/371-chemins-connexion-agents` | Oui, chaque fusion publie le site |
| 14 | Sortir les deux apps, fermer #179 (aucun flag n'a été ajouté) | Oui |

Un build ne part que si tout tient : aucune étape 10 avant la fin des étapes 1 à 9.

## Ce que l'utilisateur fait

### 1. iPhone (iOS 26 ou plus), build TestFlight

- [ ] Installer **par-dessus** la version du store : les listes sont toujours là.
- [ ] Minuteurs : étapes 1 à 13 de `docs/design/308-essai-telephone.md`, puis « Sonnerie, widget et plein écran ». En
      priorité : écran verrouillé, app fermée, redémarrage sans déverrouiller.
- [ ] Dictée : dans une liste, toucher le micro, dire « du lait, trois yaourts et du pain », relire, ajouter. Refaire en
      mode courses.
- [ ] Menus : ouvrir un plat, cocher ingrédients et étapes, mettre en favori, « Faire les courses ».
- [ ] Photo d'un plat : visible, puis agrandie au toucher.
- [ ] VoiceOver : accueil, recette, minuteur, widget.
- [ ] Signaler puis bloquer, avec un second compte (une fois le report fait).

### 2. Samsung, test interne

- [ ] Installer par-dessus la 0.1.1 : les listes sont toujours là.
- [ ] Minuteurs : étapes « Android », « Sonnerie, widget et plein écran » et « contenus sensibles masqués » du même document.
- [ ] Vidéo pour Google : cocher « Repos 1 min », verrouiller, laisser sonner, toucher « Arrêter ».
- [ ] Favoris : ajouter, retrouver dans Recettes, retirer.
- [ ] Rappel « à lancer la veille » : la notification arrive et ouvre la recette.
- [ ] Dictée, comme sur iPhone.
- [ ] TalkBack : accueil, recette, minuteur.

### 3. Assistants

Pour Claude, puis ChatGPT (Business, Enterprise ou Edu), puis Grok : Compte, « Connexion agents », connecter, faire ajouter
un plat, le voir dans Parcourses, révoquer. Un assistant qui échoue est retiré des textes : fiches pour Claude et
ChatGPT, page d'accueil pour les trois.

### 4. Play Console

- [ ] **Intents plein écran** : app éligible à l'accord automatique, **non**. Texte :

  > Parcourses affiche les recettes et lance un minuteur par étape de cuisson. L'utilisateur peut choisir, dans Compte > Minuteries, que la fin d'un minuteur occupe l'écran verrouillé, avec "Arrêter" et "Ouvrir la recette". L'option est désactivée par défaut. Sans cette autorisation, l'alarme reste une notification.

- [ ] **Services de premier plan**, si `systemExempted` est demandé, avec la vidéo. Description, puis effet d'une interruption :

  > À la fin d'un minuteur lancé par l'utilisateur, le service joue la sonnerie d'alarme jusqu'à ce qu'il l'arrête, cinq minutes au plus.

  > L'utilisateur n'entend pas la fin de la cuisson. Le plat peut brûler.

- [ ] **Sécurité des données** : Photos collectées **oui**, partagées **non**, traitement éphémère **non**, facultatif,
      finalité « Fonctionnement de l'application ». Ne pas déclarer d'enregistrement vocal. Le reste suit
      `docs/play-data-safety.md`, §4 (et §5.9, dans #309).
- [ ] **Statut de professionnel** (commerçant, DSA) : à déclarer par l'utilisateur, nous ne pouvons pas répondre à sa place.

### 5. App Store Connect

- [ ] **Confidentialité de l'app** : ajouter « Photos ou vidéos », liées à l'utilisateur, sans suivi, finalité
      « Fonctionnement de l'app ». Les autres réponses ne changent pas.
- [ ] **Compte de démonstration** : adresse et code de revue, à saisir dans leurs champs, jamais dans les notes ni ici.
- [ ] **Notes pour la validation**, texte à coller (retirer le dernier paragraphe si le report n'est pas dans le build) :

  > La version 0.2.0 ajoute les menus de la semaine, les recettes à suivre étape par étape, les minuteurs et la dictée des articles.
  >
  > Pour les menus : connectez-vous avec le compte de démonstration, puis ouvrez l'onglet Menus. Des plats y sont déjà. Ouvrez un plat pour voir sa recette, cochez une étape avec une durée pour lancer un minuteur, et touchez « Faire les courses » pour créer une liste.
  >
  > L'app n'embarque aucune intelligence artificielle et n'envoie rien à un service d'IA. L'utilisateur peut connecter lui-même son propre assistant (Claude ou ChatGPT, par exemple) depuis Compte, « Connexion agents ». Il choisit les calendriers accessibles, donne son accord avant tout accès, et peut le révoquer au même endroit. Cette connexion est facultative et n'est pas nécessaire pour tester l'app.
  >
  > Le micro sert seulement à dicter des articles. La reconnaissance se fait sur l'appareil, et l'audio n'est ni enregistré ni envoyé.
  >
  > Contenu des utilisateurs : une invitation, un membre, une liste ou un calendrier partagé et une suggestion peuvent être signalés, et leur auteur bloqué, depuis leur menu. Les signalements sont examinés sous 24 heures.

- [ ] **Nouveautés** : `ios/fastlane/metadata/fr-FR/release_notes.txt`, envoyé par `fastlane metadata`. Si aucune version n'a
      encore été publiée, Apple n'a pas ce champ : le dire avant l'étape 11, le fichier est à mettre de côté.

## Captures

Les captures en place datent des 4 et 5 décembre : elles montrent l'ancienne présentation et aucun menu.

| Écran | iOS (1320 × 2868) | Android (1080 × 1920) |
| --- | --- | --- |
| Liste triée, magasin, mode courses, liste partagée, saisie | À refaire | À refaire |
| Partage | Aucune, facultative | À refaire |
| Menus de la semaine, recette avec minuteur, dictée | À créer | À créer |
| Image de présentation 1024 × 500 | Sans objet | À relancer, puis comparer |

- **iOS** : ajouter les trois écrans à `AppStoreScreenshotTests.swift`, puis `bundle exec fastlane screenshots`. Le
  simulateur « iPhone 17 Pro Max » est effacé.
- **Android** : ajouter les trois écrans à `PlayListingImagesTest.kt` (8 captures au plus, il y en aura 9 : retirer
  « Partage »), puis `bundle exec fastlane android screenshots`, sans émulateur.
- Les deux compilent : sous `scripts/build-lock.sh`, 7,5 Go libres au départ, arrêt sous 5,5 Go, simulateur éteint ensuite.
- Magasins fictifs, aucune marque, aucun nom réel.

## Hors de la 0.2.0, sauf décision contraire

- Thèmes par mois (#285) : absents des textes, à ajouter seulement s'ils sont fusionnés.
- Rayon choisi à la main (#186) : migration et trois PR, proposé pour la version suivante.
- Photos de recettes : absentes des fiches tant que le service `menu-images` n'est pas vérifié en production.
