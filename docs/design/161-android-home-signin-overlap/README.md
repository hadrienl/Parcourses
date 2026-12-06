# #161 — accueil Android aligné sur iOS

Conception révisée : https://github.com/hadrienl/Parcourses/issues/161#issuecomment-7455565829
Validation utilisateur reçue avant code le 6 décembre 2026 (« je valide »).

## Reproduction et cause

Code initial `342a5dd`, première installation debug, sans compte connecté, émulateur dédié `issue161` (`emulator-5580`), Android API 37.1, 720 × 1280 px à 320 dpi (360 × 640 dp). Données dans `/tmp/parcourses-161-avd`. Le téléphone USB et le Pixel préexistant n'ont pas été modifiés.

Le FAB du Scaffold recouvrait le contenu. Le padding du Scaffold protégeait les barres système mais ne réservait pas la hauteur du FAB. Dans l'état vide, la proposition de connexion était au pied du contenu ; seule la liste remplie réservait 96 dp. UI Automator relevait le FAB à `[371,1088][688,1200]` px et le libellé de connexion inférieur tronqué à `[275,1116][371,1156]` px.

| Navigation | Avant | Après |
| --- | --- | --- |
| Gestes | ![Avant gestes](before-compact-gestures.png) | ![Après gestes](after-compact-gestures.png) |
| Trois boutons | ![Avant trois boutons](before-compact-three-buttons.png) | ![Après trois boutons](after-compact-three-buttons.png) |

## Correction validée

Comme `ios/Parcourses/Features/Lists/ListsView.swift` : connexion dans la barre supérieure, explication d'invitation dans le message central anonyme, création pleine largeur en bas. Le `bottomBar` réserve sa hauteur réelle, insets de navigation compris ; le contenu consomme le padding du Scaffold une seule fois. La réserve fixe du FAB disparaît. Le contenu vide peut grandir et défiler ; le titre supérieur reste sur une ligne avec ellipse lorsque le texte est agrandi. Les autres écrans d'invitation, callbacks et dialogues restent identiques.

## Vérification

- Émulateur : compact, gestes et trois boutons ; les deux actions sont accessibles. Ouverture de la connexion puis vérification du code sur serveur factice ; création effective d'une liste et retour à l'accueil.
- Compte e-mail simulé localement : session de test `ticket161@example.test`, serveur factice exclusivement `127.0.0.1:5161`, redirection ADB limitée à `emulator-5580`. Ce test valide l'affichage connecté, pas l'intégration de l'authentification distante.
- Texte système à 200 % : création et connexion visibles ; contrôle supplémentaire à 360 × 480 dp, défilement effectif jusqu’à la fin du message (ScrollView observée par UI Automator).
- Tests Compose : géométrie compacte (création pleine largeur, connexion unique et distincte), clic connexion et état e-mail ; les tests existants couvrent création et reconnexion. La géométrie compacte est séparée des tests de dialogues pour éviter une boucle du moteur texte Robolectric lors de l'ouverture d'un TextField dans cette configuration.
- Relecture indépendante : risque initial de contrainte de hauteur corrigé ; aucune autre anomalie bloquante relevée.

Les APK de test sont construits depuis les sources avec une clé publique factice vers localhost ; ils ne sont pas signés par Google Play. Aucun compte distant créé ni release publiée.

![Compte connecté](after-compact-connected.png)
![Accueil avec liste](after-compact-with-list.png)
![Texte à 200 %, écran compact](after-compact-large-text.png)
![Texte à 200 %, fenêtre courte après défilement](after-short-large-text-scrolled.png)
