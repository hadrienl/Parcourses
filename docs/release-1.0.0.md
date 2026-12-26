# Release 1.0.0 « Menus et recettes » : feuille de route

Visée le 26 décembre 2026. Ticket #371. État au 26 décembre, dans la nuit : **rien n'est envoyé aux stores ni en production**.

## Avant tout : quatre points bloquants

1. **« Signaler et bloquer » (#173)** manque dans l'app iOS de `main`. Apple a refusé l'app sur ce motif (règle 1.2).
   **iOS** : dans #373, qui réunit #373 et #374 (#173, #368, #362, #375, #285) ; CI et audits iOS 18 en attente.
   **Android** : sur `main` (#376).
2. **Politique de confidentialité.** La version en ligne ne décrit ni la dictée Android, ni les photos de recettes, et
   dit encore qu'un agent se reconnecte « sans rien redemander », faux depuis #365. Les relecteurs des stores la lisent :
   elle doit être à jour **avant la soumission**. #309 ne peut pas partir si tôt, sa page d'accueil annonce la 1.0.0.
   La branche `fix/371-confidentialite` ne contient que la politique et la page « Supprimer mes données ». Elle est prête,
   sans PR.
3. **CI iOS de `main`** : pas encore de run complet vert. Les corrections sont dans #373. Après sa fusion, lancer un run
   complet (étape 6).
4. **La fiche Play est commune à toute l'app** : l'envoyer montre les menus à des personnes qui téléchargent encore la
   0.1.1. Elle part donc avec la mise en production, **publication gérée** activée.

## Ce que nous faisons, dans l'ordre

| # | Étape | Accord de l'utilisateur |
| --- | --- | --- |
| 1 | Finir « Signaler et bloquer » sur iOS et Android, relecture indépendante, CI | Oui, pour chaque fusion |
| 2 | Fusionner #373 (tout iOS ; #374 est fermée comme incluse), puis `release/0.2.0` (version 1.0.0, textes ; la branche garde son ancien nom) | Oui |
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

**Vérifié le 26 décembre 2026, en lecture seule** (métadonnées seulement, version commune `26a4ddba`) :

- migrations : 58 sur 58, aucune en trop ;
- fonctions : les dix sont actives. Huit ont exactement le code du dépôt. `attest-device` et `notify-inactive-accounts` ont
  une version antérieure de `_shared/keys.ts`, au comportement identique : rien à redéployer pour la 1.0.0 ;
- secrets et coffre : `menu-images`, `moderation-digest`, e-mails, associations et compte de revue sont en place ;
- tâches planifiées : 20 actives, aucun échec sur 48 h ; réglages de connexion conformes (22 sur 22) ;
- compte de revue : activé, non bloqué, mais ses quatre plats datent du 9 au 14 décembre. **Sans remise à zéro, le relecteur
  voit des menus vides**. À refaire juste avant chaque soumission, puis tous les quatre jours tant que la revue dure ;
- `attest-device` n'a pas ses secrets (`APP_ATTEST_APP_IDS`, `PLAY_INTEGRITY_…`) : aucun appareil n'est attesté. L'exigence
  est coupée, donc rien n'est bloqué. Hors de la 1.0.0.

### À rejouer pour les textes sur la position et l'adresse e-mail

Sur la version qui réunit `release/0.2.0` et #373. Conflit attendu dans `TextGrowth.swift` : garder « Votre adresse sert à vous
connecter » **et** la ligne « CONNECTER UN AGENT », « AGENTS CONNECTÉS ». Régénérer le projet Xcode avant de compiler.

- iOS : `PrivacyManifestTests`, `TextMeasureTests`, `testAuditAbout`, `testAuditAccountTab` et ses variantes, `AboutUITests`,
  `AccountScreenUITests`, `RootTabsUITests.testAccountTextsGrowAtLargestSize`.
- Android : `StorePickerScreenTest`, `AboutScreenTest`, `AccountScreenTest`, `AccountPagesAuditTest`.
- Images Android à réenregistrer sans attendre un échec, la comparaison tolérant 1 % d'écart : `about-light`, `about-dark`,
  `about-email-light`, `user-connection-light`, `-dark`, `-200`, `moderation-about-contact-light`,
  `purge-alert-third-failure-light`, `-dark`, `-200`.
- À l'œil, en très grande police : demande de position sur iPhone, choix du magasin sur Android.

### Tickets encore ouverts dans la milestone

| Ticket | Code | Ce qui permet de le fermer |
| --- | --- | --- |
| #173 Signaler et bloquer | iOS : #373 ; Android : sur `main` (#376) | Fusion de #373, puis l'essai avec un second compte |
| #362 Audits iOS 18 | #373 | Audits iOS 18 verts |
| #368 Partage lié à son calendrier | iOS : #373 ; Android : sur `main` (#369) | Fusion de #373 |
| #346, #356 Tests iOS 18 | Sur `main` (#370) | Le run complet de l'étape 6 : une PR ne les joue pas sur iOS 18 |
| #335 Connecter Claude depuis l'iPhone | Sur `main` | Essai réel sur iPhone (partie « Assistants ») |
| #237 Choix des calendriers à la reconnexion | Sur `main` (#365) | Essai réel : reconnecter ChatGPT |
| #235 Favoris, #308 Minuteurs | Sur `main` | Essais sur les deux téléphones |
| #307 Page d'accueil | #309, brouillon | Étape 14 |
| #285 Couleurs du mois | iOS : #373 ; Android : sur `main` (#377) | Fusion de #373 |
| #179 Flag des menus | Aucun flag ajouté | Étape 15 |

Hors de la 1.0.0 : #379, et ce qui reste de #375 (Android et trois tests).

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
- [ ] Signaler puis bloquer, avec un second compte, dans une liste et dans un calendrier partagés.
- [ ] Couleurs du mois : panier de décembre sur l'accueil ; À propos, réglage éteint puis rallumé.

### 2. Samsung, test interne

- [ ] Installer par-dessus la 0.1.1 : les listes sont toujours là.
- [ ] Minuteurs : étapes « Android », « Sonnerie, widget et plein écran » et « contenus sensibles masqués » du même document.
- [ ] Vidéo pour Google : cocher « Repos 1 min », verrouiller, laisser sonner, toucher « Arrêter ».
- [ ] Favoris : ajouter, retrouver dans Recettes, retirer.
- [ ] Rappel « à lancer la veille » : la notification arrive et ouvre la recette.
- [ ] Dictée, comme sur iPhone.
- [ ] TalkBack : accueil, recette, minuteur.
- [ ] Couleurs du mois, comme sur iPhone.
- [ ] Signaler puis bloquer, avec un second compte, dans une liste et dans un calendrier partagés.

### 3. Assistants

Pour Claude, puis ChatGPT (Business, Enterprise ou Edu), puis Grok : Compte, « Connexion agents », connecter, faire ajouter
un plat, le voir dans Parcourses, révoquer.

- [ ] **Claude depuis l'iPhone** (#335) : « Ajouter à Claude », approuver, et vérifier que l'on revient à Claude, connecté.
      Refaire en refusant : « Connexion refusée. » s'affiche.
- [ ] **ChatGPT, « Reconnecter »** (#237) : le choix des calendriers s'affiche de nouveau.

Un assistant qui échoue est retiré des textes : fiches pour Claude et ChatGPT, page d'accueil pour les trois.

### 4. Play Console et App Store Connect

Réponses et textes à coller, dans l'ordre des écrans : [`release-1.0.0-declarations.md`](release-1.0.0-declarations.md).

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
- Couleurs du mois (#285) : les captures des deux apps gardent les couleurs d'origine, quel que soit le jour où on les prend.
- Magasins fictifs, aucune marque, aucun nom réel : les données de démonstration (`UITestDemoData.swift`,
  `PlayListingImagesTest.kt`) ne citent plus de lieu réel. À compiler avec les captures.

## Hors de la 1.0.0, sauf décision contraire

- Rayon choisi à la main (#186) : migration et trois PR, proposé pour la version suivante.
- Photos de recettes : le service `menu-images` est actif, mais les fiches n'en parlent pas.
- iOS 18 : pris en charge et testé en CI, mais aucun essai sur un vrai téléphone n'est prévu.
