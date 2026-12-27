# Release 1.0.0 « Menus et recettes » : feuille de route

Visée le 26 décembre 2026. Ticket #371. État au 26 décembre, dans la nuit : **rien n'est envoyé aux stores ni en production**.

## Avant tout : quatre points bloquants

1. **« Signaler et bloquer » (#173)** : Apple a refusé l'app sur son absence (règle 1.2). Levé : sur `main` pour iOS (#373) et
   Android (#376). Reste l'essai avec un second compte.
2. **Politique de confidentialité.** La version en ligne ne décrit ni la dictée Android, ni les photos de recettes, et
   dit encore qu'un agent se reconnecte « sans rien redemander », faux depuis #365. Les relecteurs des stores la lisent :
   elle doit être à jour **avant la soumission**. #309 ne peut pas partir si tôt, sa page d'accueil annonce la 1.0.0.
   La branche `fix/371-confidentialite` contient la politique, « Supprimer mes données », les règles et une phrase de
   l'accueil sur le GPS. Elle est prête, sans PR.
3. **Pas de pipeline GitHub complet avant les essais** (décision de l'utilisateur, 26 décembre) : les tests locaux font foi.
   Limite connue : iOS 18 n'est joué que par la CI, seul le simulateur iOS 27.2 est installé ici.
4. **La fiche Play est commune à toute l'app** : l'envoyer montre les menus à des personnes qui téléchargent encore la
   0.1.1. Elle part donc avec la mise en production, **publication gérée** activée.

## Ce que nous faisons, dans l'ordre

| # | Étape | Accord de l'utilisateur |
| --- | --- | --- |
| 1 | Fait : finir « Signaler et bloquer » sur iOS et Android, relecture indépendante, tests locaux | Oui, pour chaque fusion |
| 2 | Fait : #373 fusionnée (`e43467d5`), #374 fermée sans fusion (incluse dans #373), `release/0.2.0` reposée dessus. Reste : fusionner `release/0.2.0` (version 1.0.0, textes, captures ; la branche garde son ancien nom) | Oui |
| 3 | Vérifier la production, en lecture seule (liste plus bas). S'il manque quelque chose : migrations d'abord, fonctions ensuite | Oui |
| 4 | Fait : « Photos » et « Position exacte » sont dans le manifeste iOS (huit types) et son test | Non |
| 5 | Fait : captures refaites (plus bas), à regarder | Validation des images |
| 6 | Geler `main`. Tests locaux verts sur ce contenu exact, iOS et Android ; aucun pipeline (voir « GitHub ») | Non |
| 7 | Vérifier que les apps auront un serveur. Android : charger `~/.config/parcourses/android-prod.env` (`PARCOURSES_SUPABASE_PROD_URL` et `PARCOURSES_SUPABASE_PROD_KEY`) avant le build ; sans ces variables, l'AAB se construit quand même, mais reste local. iOS : copier `Config/Cloud.xcconfig` dans le worktree du build | Non |
| 8 | Construire l'AAB (`versionCode=5`, le 4 est déjà envoyé ; à confirmer dans l'Explorateur d'app bundles ; `versionName=1.0.0`), vérifier sa signature **et la présence du serveur** (`docs/release-android.md`), en garder une copie. Avec un autre numéro que 5, renommer `changelogs/5.txt` : sinon `default.txt` part à sa place, sans avertissement | Non |
| 9 | `fastlane beta` (iOS) et `fastlane android internal`, puis essais, synchronisation entre deux appareils comprise | Oui |
| 10 | Dater la politique, puis fusionner `fix/371-confidentialite` (point bloquant 2) | Oui, publie le site |
| 11 | Remettre à zéro le compte de revue, **juste avant chaque soumission et après chaque refus** : `select accounts.reset_review_account(false);` | Oui |
| 12 | iOS : regarder la version en préparation (une 0.1.2 serait renommée), `fastlane metadata`, choisir le build, « Publier manuellement », soumettre | Oui |
| 13 | Android : `fastlane android metadata validate_only:true images:true` pour vérifier. Puis activer la publication gérée, promouvoir la version 5 en production, envoyer la fiche avec ses images (`fastlane android metadata images:true` : sans `images:true`, seuls les textes partent) et soumettre | Oui |
| 14 | Une fois les deux apps acceptées, le même jour : passer #309 en « prête » et la fusionner, puis `fix/371-chemins-connexion-agents`, puis sortir les deux apps | Oui, chaque fusion publie le site |
| 15 | Fermer #179 (aucun flag n'a été ajouté) | Oui |

Un build ne part que si tout tient : aucune étape 9 avant la fin des étapes 1 à 8.

**GitHub** : aucun build de store n'en dépend. `fastlane beta`, l'AAB et `fastlane android internal` partent du Mac. Seule la
publication du site passe par GitHub (`pages`, une minute environ hors attente). Pour ne lancer aucun pipeline :

- `git push -o ci.skip` est sans effet sur GitHub : dès qu'une PR est ouverte, chaque push lance ses workflows ;
- mettre `[skip ci]` dans le message du **dernier commit** poussé sur la PR, puis dans celui du **squash** ;
- **jamais** `[skip ci]` sur une fusion qui touche `site/` : le site ne serait pas publié ;
- le passage iOS de nuit (`schedule`, 19 h 23 UTC) part quand même sur `main`.

**Étape 14** : #309 et `fix/371-chemins-connexion-agents` portent les mêmes pages légales que `fix/371-confidentialite`.
Après sa fusion, reprendre `main` dans #309, en gardant les pages légales de `main` (la date y aura changé) et,
pour le conflit de `site/index.html`, l'accueil de #309, qui a déjà la phrase sur le GPS. Si #309 est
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

Rejoué le 26 décembre sur la version réunie (`release/0.2.0` et #373 à `26a4ddba`), simulateur iOS 27.2 :

- iOS : les 976 tests unitaires, `TextMeasureTests`, `AboutUITests`, `AccountScreenUITests`,
  `RootTabsUITests.testAccountTextsGrowAtLargestSize`, audits À propos et Compte (clair, sombre, AX5) : verts ;
- Android : `StorePickerScreenTest`, `AboutScreenTest`, `AccountScreenTest`, `AccountPagesAuditTest` : verts ; dix images de
  référence réenregistrées et regardées, une ajoutée (`store-picker-permission-200`) ;
- à l'œil, en très grande police : demande de position sur iPhone (le texte défile dans l'alerte du système) et sur Android.

#373 est ensuite passée à `5d1d8365` : seuls changent deux classes de tests d'interface, `ios.yml` et `ios/README.md`. Rejoués
le 26 décembre sur `release/0.2.0` posée sur `main` (`e43467d5`), simulateur iOS 27.2 : `MenusUITests` (23) et
`ModerationUITests` (20), 43 tests verts, aucun échec. Rien à rejouer sur Android, ni les captures.

### Tickets encore ouverts dans la milestone

| Ticket | Code | Ce qui permet de le fermer |
| --- | --- | --- |
| #346, #356 Tests iOS 18 | Sur `main` (#370) | Un passage iOS 18 vert, en CI seulement (celui de nuit suffit) |
| #335 Connecter Claude depuis l'iPhone | Sur `main` | Essai réel sur iPhone (partie « Assistants ») |
| #237 Choix des calendriers à la reconnexion | Sur `main` (#365) | Essai réel : reconnecter ChatGPT |
| #235 Favoris, #308 Minuteurs | Sur `main` | Essais sur les deux téléphones |
| #307 Page d'accueil | #309, brouillon | Étape 14 |
| #179 Flag des menus | Aucun flag ajouté | Étape 15 |

Fermés le 26 décembre, contrôle restant :

- #173 Signaler et bloquer : l'essai avec un second compte ;
- #362 Audits iOS 18 : un passage iOS 18 vert ;
- #285 Couleurs du mois : les essais sur les deux téléphones.

Hors de la 1.0.0 : #379, #380 (« Personnes bloquées »), et ce qui reste de #375 (Android et trois tests).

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

Refaites le 26 décembre sur la version réunie (`release/0.2.0` et #373 à `26a4ddba`), huit par store, dans le même ordre :
liste triée, menus de la semaine, recette avec minuteur, mode courses, dictée, liste partagée, magasin, saisie.

- **iOS** (1320 × 2868) : `AppStoreScreenshotTests.swift`, `bundle exec fastlane screenshots` depuis `ios/`. Le simulateur
  « iPhone 17 Pro Max » est effacé.
- **Android** (1080 × 1920) : `PlayListingImagesTest.kt`, `bundle exec fastlane android screenshots`, sans émulateur. Play n'en
  accepte que huit : l'écran « Partage » n'y est plus. L'image de présentation (1024 × 500) a pris les couleurs et la police de l'app.
- Les deux compilent : sous `PARCOURSES_BUILD_MIN_FREE_KB=7864320 scripts/build-lock.sh`, 7,5 Go libres au départ. Le script ne
  surveille pas la suite : arrêter soi-même sous 5,5 Go. Simulateur éteint ensuite.
- Couleurs d'origine, quel que soit le jour (#285). Magasins fictifs, aucune marque ; photos de plats générées pour Parcourses.
- À refaire seulement si un de ces écrans change.

## Hors de la 1.0.0, sauf décision contraire

- Rayon choisi à la main (#186) : migration et trois PR, proposé pour la version suivante.
- Photos de recettes : le service `menu-images` est actif, mais les fiches n'en parlent pas.
- iOS 18 : pris en charge et testé en CI, mais aucun essai sur un vrai téléphone n'est prévu.
