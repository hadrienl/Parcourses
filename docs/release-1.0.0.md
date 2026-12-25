# Release 1.0.0 « Menus et recettes » : feuille de route

Visée le 26 décembre 2026. Ticket #371. État au 26 décembre, dans la nuit : **rien n'est envoyé aux stores ni en production**.

## Avant tout : quatre points bloquants

1. **« Signaler et bloquer » (#173)** manque dans les apps de `main`. Apple a refusé l'app sur ce motif (règle 1.2).
   **iOS** : PR #374 ouverte, avec #368 et #362 ; unitaires et tests d'interface de #173 verts en local, CI et audits
   iOS 18 en attente. **Android** : `feat/173-android-main`, sans PR ; depuis #369, elle est en conflit avec `main`
   dans `MenusDialogs.kt` et `MenusState.kt`, et le sera avec #374 dans `SYNC.md`.
2. **Politique de confidentialité.** La version en ligne ne décrit ni la dictée Android, ni les photos de recettes, et
   dit encore qu'un agent se reconnecte « sans rien redemander », faux depuis #365. Les relecteurs des stores la lisent :
   elle doit être à jour **avant la soumission**. #309 ne peut pas partir si tôt, sa page d'accueil annonce la 1.0.0.
   La branche `fix/371-confidentialite` ne contient que la politique et la page « Supprimer mes données ». Elle est prête,
   sans PR.
3. **CI iOS de `main`** : pas encore de run complet vert. #370 est fusionnée ; les douze audits de #362 sont corrigés
   dans #374. Après sa fusion, lancer un run complet (étape 6).
4. **La fiche Play est commune à toute l'app** : l'envoyer montre les menus à des personnes qui téléchargent encore la
   0.1.1. Elle part donc avec la mise en production, **publication gérée** activée.

## Ce que nous faisons, dans l'ordre

| # | Étape | Accord de l'utilisateur |
| --- | --- | --- |
| 1 | Finir « Signaler et bloquer » sur iOS et Android, relecture indépendante, CI | Oui, pour chaque fusion |
| 2 | Fusionner #374 (iOS : #173, #368, #362), la PR Android de #173, les PR retenues, puis `release/0.2.0` (version 1.0.0, textes ; la branche garde son ancien nom) | Oui |
| 3 | Vérifier la production, en lecture seule (liste plus bas). S'il manque quelque chose : migrations d'abord, fonctions ensuite | Oui |
| 4 | Ajouter « Photos » au manifeste iOS et à son test, si la déclaration ci-dessous est confirmée | Non |
| 5 | Refaire les captures (plus bas) | Validation des images |
| 6 | Geler `main`, puis `gh workflow run iOS --ref main` : 1 h 30 environ, vert sur le commit exact ; CI Android verte aussi | Non |
| 7 | Vérifier que les apps auront un serveur : `parcourses.supabase.prod.url` et `.key` (Gradle ou variables), `ios/Config/Cloud.xcconfig`. Sans eux, l'AAB se construit quand même, mais reste local | Non |
| 8 | Construire l'AAB (`versionCode=4`, à confirmer dans l'Explorateur d'app bundles ; `versionName=1.0.0`), vérifier sa signature, en garder une copie | Non |
| 9 | `fastlane beta` (iOS) et `fastlane android internal`, puis essais, synchronisation entre deux appareils comprise | Oui |
| 10 | Dater la politique, puis fusionner `fix/371-confidentialite` (point bloquant 2) | Oui, publie le site |
| 11 | Remettre à zéro le compte de revue, **juste avant chaque soumission et après chaque refus** : `select accounts.reset_review_account(false);` | Oui |
| 12 | iOS : regarder la version en préparation (une 0.1.2 serait renommée), `fastlane metadata`, choisir le build, « Publier manuellement », soumettre | Oui |
| 13 | Android : `fastlane android metadata validate_only:true images:true` pour vérifier. Puis activer la publication gérée, promouvoir la version 4 en production, envoyer la fiche et soumettre | Oui |
| 14 | Une fois les deux apps acceptées, le même jour : passer #309 en « prête » et la fusionner, puis `fix/371-chemins-connexion-agents`, puis sortir les deux apps | Oui, chaque fusion publie le site |
| 15 | Fermer #179 (aucun flag n'a été ajouté) | Oui |

Un build ne part que si tout tient : aucune étape 9 avant la fin des étapes 1 à 8.

**Étape 14** : #309 et `fix/371-chemins-connexion-agents` portent les mêmes pages légales que `fix/371-confidentialite`.
Après sa fusion, reprendre `main` dans #309, en gardant les pages légales de `main` (la date y aura changé). Si #309 est
fusionnée en squash :
`git rebase --onto origin/main <dernier commit de feat/landing-marche> fix/371-chemins-connexion-agents`.

**Si #186 est retenu** : migration `20261225120001` (#366) avant les apps. Une fois l'app distribuée, plus de retour
arrière complet.

**Étape 3, à vérifier en production** :

- migrations de `main` ;
- fonctions `menus-mcp`, `oauth-pairing`, `report-content`, `moderation-digest`, `menu-images`, `send-invitation`,
  `send-calendar-invitation`, `review-sign-in`, `attest-device` ;
- secrets Vault de `menu-images` et de `moderation-digest` (`…_url` et `…_secret`). Sans ceux de `menu-images`, les
  photos ne sont jamais effacées et la politique devient fausse.

Déjà confirmé par la coordination : `report-content`, `moderation-digest` et `menu-images` sont actives.

### Tickets encore ouverts dans la milestone

| Ticket | Code | Ce qui permet de le fermer |
| --- | --- | --- |
| #173 Signaler et bloquer | iOS : #374 ; Android : branche sans PR | Les deux fusions, puis l'essai avec un second compte |
| #362 Audits iOS 18 | #374 | Audits iOS 18 verts |
| #368 Partage lié à son calendrier | iOS : #374 ; Android : sur `main` (#369) | Fusion de #374 |
| #346, #356 Tests iOS 18 | Sur `main` (#370) | Le run complet de l'étape 6 : une PR ne les joue pas sur iOS 18 |
| #335 Connecter Claude depuis l'iPhone | Sur `main` | Essai réel sur iPhone (partie « Assistants ») |
| #237 Choix des calendriers à la reconnexion | Sur `main` (#365) | Essai réel : reconnecter ChatGPT |
| #235 Favoris, #308 Minuteurs | Sur `main` | Essais sur les deux téléphones |
| #307 Page d'accueil | #309, brouillon | Étape 14 |
| #285 Couleurs du mois | iOS : #373 ; Android : à venir | **À décider** : dans la 1.0.0 ou après |
| #179 Flag des menus | Aucun flag ajouté | Étape 15 |

Les suites de la relecture de #374 sont dans #375, hors de la 1.0.0.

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
un plat, le voir dans Parcourses, révoquer.

- [ ] **Claude depuis l'iPhone** (#335) : « Ajouter à Claude », approuver, et vérifier que l'on revient à Claude, connecté.
      Refaire en refusant : « Connexion refusée. » s'affiche.
- [ ] **ChatGPT, « Reconnecter »** (#237) : le choix des calendriers s'affiche de nouveau.

Un assistant qui échoue est retiré des textes : fiches pour Claude et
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
- [ ] **Accès à l'application** : adresse et code du compte de revue, les menus exigent un compte.
- [ ] **Statut de professionnel** (commerçant, DSA) : à déclarer par l'utilisateur, nous ne pouvons pas répondre à sa place.

### 5. App Store Connect

- [ ] **Confidentialité de l'app** : ajouter « Photos ou vidéos », liées à l'utilisateur, sans suivi, finalité
      « Fonctionnement de l'app ». Les autres réponses ne changent pas.
- [ ] **Compte de démonstration** : adresse et code de revue, à saisir dans leurs champs, jamais dans les notes ni ici.
- [ ] **Notes pour la validation**, texte à coller (retirer le dernier paragraphe si le report n'est pas dans le build) :

  > La version 1.0.0 ajoute les menus de la semaine, les recettes à suivre étape par étape, les minuteurs et la dictée des articles.
  >
  > Pour les menus : connectez-vous avec le compte de démonstration, puis ouvrez l'onglet Menus. Des plats y sont déjà. Ouvrez un plat pour voir sa recette, cochez une étape avec une durée pour lancer un minuteur, et touchez « Faire les courses » pour créer une liste.
  >
  > L'app n'embarque aucune intelligence artificielle et n'envoie rien à un service d'IA. L'utilisateur peut connecter lui-même son propre assistant (Claude ou ChatGPT, par exemple) depuis Compte, « Connexion agents ». Il choisit les calendriers accessibles, donne son accord avant tout accès, et peut le révoquer au même endroit. Un assistant connecté peut aussi lire les recettes favorites, sans les modifier ; l'app l'indique avant l'accord. Cette connexion est facultative et n'est pas nécessaire pour tester l'app.
  >
  > Le micro sert seulement à dicter des articles. La reconnaissance se fait sur l'appareil, et l'audio n'est ni enregistré ni envoyé.
  >
  > Contenu des utilisateurs : une invitation, un membre, une liste ou un calendrier partagé peuvent être signalés, et la personne à l'origine bloquée, depuis leur menu. Un mot proposé par le catalogue commun, anonyme, peut être signalé par un appui long. Les signalements sont examinés sous 24 heures.

- [ ] **Nouveautés** : `ios/fastlane/metadata/fr-FR/release_notes.txt`, envoyé par `fastlane metadata`.
- [ ] **Statut de commerçant** (DSA) : à vérifier ici aussi.

## Captures

Les captures en place datent des 4 et 5 décembre : elles montrent l'ancienne présentation et aucun menu.

| Écran | iOS (1320 × 2868) | Android (1080 × 1920) |
| --- | --- | --- |
| Liste triée, magasin, mode courses, liste partagée, saisie | À refaire | À refaire |
| Partage | Aucune, facultative | À refaire |
| Menus de la semaine, recette avec minuteur, dictée | À créer | À créer |
| Image de présentation 1024 × 500 | Sans objet | À relancer, puis comparer |

- **iOS** : ajouter les trois écrans à `ios/ParcoursesUITests/Screenshots/AppStoreScreenshotTests.swift`, puis `bundle exec fastlane screenshots`. Le
  simulateur « iPhone 17 Pro Max » est effacé.
- **Android** : ajouter les trois écrans à `PlayListingImagesTest.kt` (8 captures au plus, il y en aura 9 : retirer
  « Partage »), puis `bundle exec fastlane android screenshots`, sans émulateur.
- Les deux compilent : sous `PARCOURSES_BUILD_MIN_FREE_KB=7864320 scripts/build-lock.sh`, 7,5 Go libres au départ, arrêt sous 5,5 Go, simulateur éteint ensuite.
- Magasins fictifs, aucune marque, aucun nom réel : les données de démonstration (`UITestDemoData.swift`,
  `PlayListingImagesTest.kt`) ne citent plus de lieu réel. À compiler avec les captures.

## Hors de la 1.0.0, sauf décision contraire

- Couleurs du mois (#285, PR #373 pour iOS) : absentes des textes. Le ticket est pourtant dans la milestone : à
  trancher **avant les captures**. Si elles entrent, il faut aussi Android, les nouveautés des deux stores, et des
  captures sans décor de Noël (réglage « Couleurs du mois » éteint, dans À propos).
- Rayon choisi à la main (#186) : migration et trois PR, proposé pour la version suivante.
- Photos de recettes : le service `menu-images` est actif, mais les fiches n'en parlent pas.
- iOS 18 : pris en charge et testé en CI, mais aucun essai sur un vrai téléphone n'est prévu.
