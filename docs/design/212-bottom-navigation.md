# #212 — Navigation racine Marché

Statut : validée le 12 décembre 2026 sur la maquette `design/212-navigation-basse.html`. Le démarrage parallèle de #212 et #213 remplace l’attente indiquée dans les tickets. Références : #202, maquette #203, lot 3 (#210 puis recette/carnet). Aucun changement serveur.

## Besoin et options

Quatre destinations permanentes : Aujourd’hui, Menus, Recettes, Listes. La navigation doit conserver les écrans métier, les actions de compte, invitations, partage et agents, ainsi que l’état local et hors ligne.

1. Une pile commune remplacée à chaque onglet : simple, mais perd le contexte de chaque destination.
2. Une pile indépendante par onglet, et les présentations transverses au-dessus de la racine : choix proposé. Chaque onglet retrouve son écran, sa semaine, son défilement et sa recherche.
3. Garder Menus/Recettes en feuilles : contredit l’accès direct demandé et crée des racines en doublon.

## Navigation et retours

- Démarrage normal sur Aujourd’hui. Une visite restaurée ouvre directement le mode courses existant.
- Ordre fixe Aujourd’hui · Menus · Recettes · Listes, icônes maison/calendrier/livre/liste. Libellés toujours présents, état sélectionné annoncé et signalé par forme/poids de l’icône et indicateur système, en plus de la couleur.
- Changer d’onglet conserve les quatre piles et leurs modèles. Toucher l’onglet déjà sélectionné le ramène à sa racine : c’est le comportement natif de la barre d’onglets iOS (écart à la proposition, voir « Validation »).
- Aujourd’hui reprend les sections du lot 3 : ce soir, demain, semaine, courses en cours, listes. Les listes gardent leurs actions existantes ; « Nouvelle liste » reste accessible. Listes donne accès au répertoire complet, création, renommage, suppression, partage et invitations.
- « Menus » depuis l’accueil sélectionne Menus et son écran semaine. Toucher un jour ou Demain sélectionne Menus et ouvre ce jour (calendrier choisi + date civile). Retour → semaine, puis racine Menus.
- « Cuisiner » depuis l’accueil sélectionne Menus et ouvre jour → recette. Retour → jour → semaine. Depuis Menus : recette au-dessus du jour courant. Depuis le carnet : recette au-dessus du carnet, sans changer d’onglet.
- Ouvrir une liste depuis l’accueil, Menus ou une invitation sélectionne Listes et ouvre cette liste. Retour → répertoire Listes. Une ouverture explicite remplace le détail précédent dans cette pile, sans doublon si la cible est déjà ouverte.
- Les recettes ouvertes depuis un article restent dans le parcours liste/courses existant (#181), avec leur retour et leurs modes inchangés.
- Compte et À propos disponibles dans chaque racine via un composant commun. Partage/agents/période restent les présentations métier existantes. Une seule présentation d’invitation au niveau racine ; acceptation → Listes/détail accepté. Les invitations de calendrier restent dans Menus.

## Courses, clavier et sûreté des interactions

La visite en magasin reste une présentation plein écran au-dessus des onglets (iOS : fullScreenCover existant ; Android : destination courses globale). Barre d’onglets absente pendant la visite et sa recette, sans terminer la visite ni recréer la session. Choix du magasin et préparation gardent leurs gardes contre doubles départs. Fin/sortie restitue Listes/détail ; reprise au lancement ne crée aucune seconde visite.

Pendant une saisie, la barre basse est masquée, sans suppression du contenu, de la pile, du focus ou de la saisie. Elle revient après fermeture du clavier. Les actions Ajouter/Terminer et les suggestions utilisent les insets clavier existants ; aucune barre supplémentaire ne les recouvre. Pas de geste horizontal pour changer d’onglet. Barre visible dans les détails, sauf en mode courses, pendant une recette et quand le clavier est ouvert.

## État, compte et réseau

Un modèle Menus partagé entre accueil, Menus et carnet garantit le même calendrier sélectionné et les mêmes données. Les piles gardent des identifiants, pas des copies figées de recettes ; résolution sur l’instantané courant. Une entrée supprimée ramène au parent avec un message, sans crash. Les remappages d’identifiants de listes traversent toutes les piles, le choix du magasin et le départ en attente.

Les quatre onglets restent visibles sans calendrier, sans compte e-mail ou hors ligne. Les vrais états vides des écrans expliquent création/connexion ; aucune recette exemple et aucun écran factice. La déconnexion, le changement de compte et la suppression vident les routes et données privées liées à l’ancien compte ; ils ferment les présentations concernées en conservant la procédure de purge existante. Les listes locales restent utilisables selon les règles actuelles. Aucun appel réseau n’est nécessaire au changement d’onglet.

Conservation attendue pendant la vie du processus et les allers-retours entre onglets. Android conserve aussi ses routes lors de recréation via SavedState ; aucune promesse nouvelle de restauration des écrans cuisine après arrêt forcé iOS. Les coches et la visite restent persistées par les mécanismes existants.

## Contrats et responsabilité des lots

#212 possède racine, sélection d’onglet, piles, routage accueil/liens et séparation structurelle Aujourd’hui/Listes. #213 possède styles des listes, détail, magasin, partage et courses ; aucune modification de tri, repository ou session.

Contrats proposés (noms communs à consigner dans SYNC.md lors de l’implémentation) :

| Contrat | Rôle |
| --- | --- |
| AppTab : today, menus, recipes, lists | Sélection stable des quatre destinations |
| openList(listId) | Sélection Listes et routage unique vers détail |
| openDay(calendarId, date) | Sélection Menus, date civile au format existant |
| openRecipe(entryId) | Route dans la pile appelante, résolution sur données actuelles |
| onInvitations() | Invitations de listes dans la pile Listes |

Le lot 3 fournit MenusView/MenuDayView et RecipeBook avec les vrais états, sans imposer une seconde NavigationStack racine ni fermer une feuille racine pour ouvrir une liste. Les feuilles métier restent internes. Les signatures exactes seront adaptées ensemble aux commits livrés, sans réécrire leurs écrans. RecipeDetail reste le composant cuisine partagé et le mode courses garde son entrée actuelle. Le modèle sélectionné et le progressStore restent communs.

Découpage : PR iOS sur les vrais écrans lot 3 disponibles ; PR Android après inventaire de la parité cuisine. Si des écrans Android manquent, porter les vrais écrans ou expliciter la dépendance avant livraison : aucun onglet factice livré. Ne pas fusionner main dans cette mission.

## Accessibilité et vérifications

Composants système : TabView iOS 18 minimum, NavigationBar Material côté Android ; aucune API post-iOS 18 requise. Liquid Glass vient du système sur versions récentes, sans dépendance de modèle à une API récente. Respect des zones sûres et rotation ; pas de hauteur de barre codée en dur.

Clair/sombre et contraste augmenté utilisent Kitchen existant. Cibles ≥44 pt/48 dp, état sélectionné lu par VoiceOver/TalkBack. Vérifier les quatre libellés, dont Aujourd’hui, sans couper les informations essentielles avec AX5/texte 200 % ; utiliser la présentation adaptative système et son affichage de grand contenu. Aucun mouvement ajouté pour changer d’onglet ; Réduire les animations respecté par les transitions métier existantes.

Tests ciblés : changement d’onglet et conservation des piles/recherche/semaine ; aller-retour jour/recette/liste ; renvois Demain et courses en cours ; acceptation d’invitation à chaud/au lancement et doublon ; remappage UUID ; déconnexion/purge ; état anonyme/vide/hors ligne ; visite restaurée sans double création ; clavier et action Ajouter accessibles. Audits existants conservés, nouveaux audits racines/onglets en clair/sombre/grand texte/contraste augmenté. Vérifications iOS 18 et version récente, Android 200 % et TalkBack. Builds/tests uniquement sous scripts/build-lock.sh, vérification de disponibilité avant tout contrôle Mac/simulateur.

## Validation (12 décembre 2026)

Validés sur la maquette `design/212-navigation-basse.html` : l'option 2 (une pile par onglet), le mode courses plein écran sans onglets, la barre masquée au clavier et les règles de retour ci-dessus.

Un écart à la proposition est retenu : **la barre d'onglets est masquée pendant une recette**, comme en magasin, pour laisser la place aux étapes et éviter un changement d'onglet par erreur en cuisinant. La recette reste la feuille de cuisine du lot 3, qui couvre la barre. Fermer la feuille ramène au jour (ou au carnet), puis Retour ramène à la semaine.

Écart constaté à l’implémentation iOS : un second appui sur l’onglet déjà choisi ramène à sa racine, comme dans toutes les apps iOS. La barre d’onglets du système le fait d’elle-même ; l’empêcher demanderait de contourner `TabView`, avec un aller-retour visible de l’écran. Ce comportement natif est gardé, à confirmer par l’utilisateur.

## Inventaire technique au démarrage

- PR #210, tête `5c03a894881416c85c5dec92ffffd522481bc595` : `MenusView(model:day:openList:)`, `MenusRoute.week/day(String)`, `MenuDayRoute(day:)`, `MenuDayView(model:day:cooked:onCook:)` existent. Adapter l’hébergement et les routes dans #212 après accord, conserver le contenu métier.
- Au relevé du 12 décembre, lint et Sonar sont verts sur #210 ; les trois jobs app iOS sont en échec. Cette PR ne constitue donc pas encore une base validée pour la livraison #212.
- La branche locale recette existe ; le carnet n’est pas encore présent dans son arbre suivi. Attendre les commits annoncés par le lot 3 avant intégration de l’onglet Recettes.
- Les outils de messagerie intersession ont refusé les deux envois (lot 3 : session non chargée ; #213 : writer actif). Les interfaces ci-dessus sont publiées dans #212 pour coordination, sans prise de contrôle de leurs sessions.
- `RTK.md` référencé dans les instructions utilisateur n’est présent ni dans ce worktree ni à la racine du dépôt. À fournir ou localiser pour appliquer ses éventuelles consignes supplémentaires.

## Suivi après essai sur iPhone : onglet Compte (13 décembre 2026)

Le retour utilisateur demande une cinquième destination utilisateur et le retrait du bouton ⓘ. L’onglet **Compte**
(`AppTab.account`, symbole `person.crop.circle`) suit Listes : il reprend la vue Compte pour un compte e-mail et donne
accès à la connexion pour un compte anonyme. Sans serveur, les informations et la gestion locale restent accessibles.

« À propos » est poussé depuis cet onglet : cartographie/ODbL, confidentialité et politique, version. La gestion des
données est dans « Connexion utilisateur », avec ou sans compte (#336). Son bouton OK de feuille disparaît au profit du retour natif vers Compte. Les raccourcis compte et
connexion en tête des autres onglets sont conservés. Les alertes et voiles restent présentés par un seul hôte actif ;
les changements d’onglet sont bloqués pendant les opérations qui interdisaient déjà la fermeture de la feuille.

La pile de Compte est conservée entre onglets. Les tests de navigation et de suppression/déconnexion sont adaptés ;
les audits couvrent le nouvel onglet et la page À propos comme destinations de navigation, avec la limite de mesure à chaud documentée ci-dessous.

### Défilement sous les contrôles (retour visuel du 13 décembre)

Le pied opaque de Menus et des racines Aujourd’hui/Listes est retiré. Le bouton flottant passe en verre teinté
interactif sur iOS 26+ ; `safeAreaBar` réserve sa place en fin de contenu tout en intégrant l’effet de bord système.
La saisie de liste suit la même règle. Les barres de navigation et d’onglets restent natives et reçoivent le contenu
qui défile dessous. iOS 18 garde `safeAreaInset` et le matériau système ; Réduire la transparence et Contraste augmenté
gardent un aplat lisible. Aucune hauteur de barre d’onglets n’est codée en dur.

La référence est la capture utilisateur Menus sombre, `pasted-20261213-170720-1.jpg`, lue dans cette session.
Les tests vérifient la dernière carte entièrement au-dessus du bouton, sa position fixe, son appui et l’accès aux
cinq onglets, en taille normale, AX5 et transparence réduite ; captures avant, pendant et à la fin du défilement.

### Vérification Dynamic Type de Compte et À propos

Les audits à chaud des `List` Compte/À propos signalent « partially unsupported », alors que le réglage système réel
fait grandir les vues sans relancer l’app : ligne e-mail de 86 à 210,5 pt et paragraphe de confidentialité de 226,5 à
1 705,5 pt (mesure du 14 décembre). Les cellules sont recréées pendant la transition. L’exception d’audit posée
alors pour iOS 27 (règle « 1 ter ») est supprimée le 17 décembre 2026 : elle cachait aussi un texte coupé à une ligne.
À la place, quand l’audit signale un texte de ces écrans, le test mesure lui-même tous ceux de leur liste, à la taille
normale puis en AX5, sur iOS 18 comme sur iOS 27 (`TextGrowth.swift` ; limites dans `ios/README.md`). `testAccountTextsGrowAtLargestSize` reste.

### Compte Marché après retour sur iPhone (14 décembre)

Le raccourci compte des autres onglets est retiré de leurs préférences de toolbar pendant que Compte est actif ;
la barre de navigation reste présente et À propos conserve son retour natif. Aucun bouton invisible ou inactif ne
remplace le raccourci. Les racines e-mail, anonyme et locale sont couvertes après visite des autres onglets.

Compte (onglet et feuille) et À propos réutilisent `marketListSurface`, `ticketBackground` résolu dans ce thème,
`kitchenRow` et les couleurs Marché. Les actions destructives gardent leur rôle et leurs confirmations ; les opérations
et données ne changent pas. Le défilement Liquid Glass validé par l’utilisateur est conservé.

### Retrait des raccourcis compte (15 décembre)

Après essai sur iPhone, l'utilisateur demande de retirer partout le bouton en haut à gauche. Les raccourcis compte et
connexion disparaissent des quatre autres onglets, connecté comme anonyme : cette décision remplace leur maintien décrit
plus haut. L'onglet Compte est le seul accès ; la feuille Compte, qui n'a plus d'entrée, est retirée. Le bandeau de session
perdue reste en tête des racines : il signale une synchro arrêtée et n'apparaît que dans ce cas.

### Préparation des parcours CI sous le verre

Le répertoire Listes porte un repère distinct de l’accueil ; les tests recettes/partage ouvrent leurs fixtures dans
ce répertoire et bornent leurs recherches à ce conteneur. Le placement avant appui tient compte du bouton flottant
« Nouvelle liste », du dock et des onglets. Une carte AX5 plus haute que la zone libre ne peut pas y tenir entière :
son centre doit être visible et touchable, ce qui évite l’oscillation du défilement sans masquer les contrôles.
Le parcours d’accueil place aussi la ligne à cocher au-dessus du clavier et attend le changement d’état effectif.
