# Marché : listes et courses (#213)

Conception validée par l’utilisateur le 12 décembre 2026 (« bon ça a l’air ok »), après sa demande d’alignement typographique de toutes les surfaces. Implémentation iOS autorisée. Références : #202, direction A retenue dans #203, fil immobile #115, recette depuis un article #181/#200 et photos alpha #209. La levée de l'attente de #212 autorise ce travail indépendant.

## Besoin et options

Préparer sans friction à la maison ; lire et cocher à une main en magasin. L'habillage doit relier ces deux moments à l'accueil Marché, sans déplacer les gestes ni masquer quantité, rayon ou état.

1. Recoloration seule : risque minimal, mais les titres mono restent étrangers à l'accueil.
2. **Ticket Marché (recommandé)** : papier chaud et encre brune, typographie Marché sur toutes les surfaces, tomate pour les actions et herbe pour la progression. Titres et compteurs arrondis, textes système proportionnels ; chiffres tabulaires pour stabiliser les compteurs.
3. Cartes par produit : davantage de place pour les photos, mais moins d'articles visibles et rupture du fil. Écarté.

La maquette `design/213-marche-listes.html` illustre l'option 2 en clair/sombre et à 200 %, sur iOS et Android. Les contrôles servent à comparer les présentations ; les données sont fictives.

## Surfaces

| Surface | Présentation et états |
| --- | --- |
| Listes | Cartes de l'accueil Marché réutilisées dans la destination fournie par #212. Nom multiligne, nombre d'articles, état partagé/en cours et date. Création et renommage gardent leur dialogue natif. Aucun écran racine modifié par #213. |
| Préparation | Nom en titre arrondi, compteur et métadonnées brunes. Fil continu et sections de rayons conservés, sans carte autour de chaque article. Quantité séparée du nom et toujours lisible. Photos détourées existantes 32–44 pt ; icône de rayon si absentes. |
| Saisie | Dock existant ; suggestions en capsules sur fond carte, contour visible, texte système. Champ et bouton Ajouter conservent leurs identifiants, traitement des quantités et clavier. Défilement horizontal des suggestions, sans hauteur de texte imposée. |
| Quantité | Feuille existante recolorée : nom et photo, quantité libre, unités g/kg/l et pas de quantité inchangés. Boutons −/+ et Enregistrer au moins 44 pt / 48 dp. Grande taille : groupes sur plusieurs lignes. |
| Courses | Papier Marché, encre brune, compteur arrondi expressif à chiffres tabulaires et hiérarchie des rayons conservés. Action principale tomate ; fil parcouru, coche et progression herbe. Articles cochés barrés ; introuvables avec pictogramme et libellé, jamais couleur seule. Compteurs et zones cochés/introuvables existants conservés, sans nouvel indicateur concurrent. |
| Début et fin | Choix magasin et confirmation de fin inchangés dans leur flux. Bilan sur papier chaud, nombre d'articles et durée, actions existantes. Aucun confetti ni nouvelle animation. |
| Magasin | Recherche, proximité, précision approximative, refus de localisation, cache/hors ligne et attribution OSM conservés ; fonds carte/canvas, textes bruns, sélection tomate. |
| Partage/invitations | Fonds Marché, contours lisibles ; rôles, statuts et avertissements portent toujours leur texte/icône. Conserver membres, adresse, lien, invitation expirée, autre compte, lecteur, retrait d'accès, erreurs et reprise hors ligne. Connexion requise utilise l'écran compte existant. |
| Recette depuis un article | Habiller seulement le panneau `RecipeUseCard` et son conteneur ; ne pas modifier la recette ni son état de cuisson (lot 3). L'appui long ouvre ce panneau sans cocher et conserve la session au retour. |
| Vides/erreurs | Fond chaud, icône existante, texte explicite et action actuelle. Liste vide : exemple de saisie ; liste supprimée : retour existant. Fin : bilan existant. Hors ligne : bandeau persistant, aucune promesse de synchronisation immédiate. |

## Jetons et frontière technique

### Extension proposée du scope de #202/#203

#203 ne maquette ni le détail d'une liste ni le mode courses. Le scope historique de `kitchen.*` les laisse explicitement dans `ticketFile`, avec le magasin et le partage. **#213 propose de modifier cette frontière**, sur la base de sa propre maquette, et ne considère pas cette extension comme déjà validée par #203. La correction typographique « Aligne tout » demandée par l'utilisateur s'applique à cette nouvelle proposition.

| Scope | Avant #213 | Proposition #213 |
| --- | --- | --- |
| Détail liste, saisie, suggestions, quantité | Ticket bleu | Marché, typographie alignée |
| Mode courses, bilan et confirmations | Ticket bleu | Marché, fil et gestes conservés |
| Magasin, partage et invitations associés | Ticket bleu | Marché, contrôles natifs conservés |
| Accueil, Menus, recette cuisine, carnet | Kitchen selon les lots #202 | Propriétaires #202/#212, aucune modification par #213 |
| Compte, widgets et autres consommateurs du ticket | Ticket existant | Aucun changement global |

Cette table constitue la proposition de scope de #213 ; les anciens fichiers de jetons et leur scope ne sont pas modifiés silencieusement. Lors de l'implémentation validée, mettre à jour les commentaires de portée dans `KitchenTokens.swift`, la documentation iOS et SYNC.md, en conservant les valeurs historiques pour les consommateurs hors périmètre.

Réutiliser les valeurs de `Kitchen` (`kitchen.color.marche`) : canvas #FBF3E6/#1B1512, card #FFFDF8/#271F1A, ink #2A1F17/#F7EDE2, inkMuted #6B5849/#C9B7A6, accent #B93A12/#FF9468, herb #2F6B3A/#93D3A0, avec leurs variantes de contraste augmenté. Les textes de bouton prennent `onAccent` / `onHerb`, y compris en sombre. Contours de contrôles : `outline`, jamais le filet décoratif `divider`.

Ajouter un thème de présentation **limité aux surfaces listes/courses** plutôt que changer globalement `Palette` : aucune recoloration involontaire des écrans compte, recette ou widgets. Les primitives partagées du ticket devront recevoir le thème avec un défaut historique conservé. Noms communs proposés : `MarketListTheme`, `canvas`, `surface`, `ink`, `inkMuted`, `action`, `onAction`, `progress`, `onProgress`, `outline`, `divider`, `threadIdle`. Documenter le mapping SwiftUI/Compose dans SYNC.md lors de l'implémentation.

Ne pas modifier `ListDetailModel`, `ShoppingSession`, repositories, tri, cache, outbox, schéma ou serveur. Conserver les identités des lignes, `RowLane`, `TapOnlyButton` et le traitement exclusif de l'appui long #200. Ne pas ajouter de couche de bouton autour de ces gestes. Photos : réutiliser `ProductPhoto` et le décodeur alpha #209, sans fond ivoire ajouté aux images.

### Invariants de structure et d'état (#110/#200)

- Conserver la structure du ticket, son ordre et ses hauteurs de ligne existantes. La maquette illustre les couleurs et la typographie ; elle n'autorise pas de changement de densité, de regroupement ou d'ordre. Seul l'ajustement nécessaire au texte agrandi peut augmenter la hauteur pour éviter une troncature.
- Un appui long ne coche jamais, y compris au relâchement. Une seule ligne glissée peut être ouverte à la fois. Ne changer ni reconnaissance des gestes ni arbitrage entre toucher, maintien et balayage.
- Ouvrir le panneau d'un article ou sa recette ne déclenche aucune écriture de données métier, ni quantité, ni coche, ni visite. Conserver le rendu du focus à la ligne d'origine au retour de recette ; si l'article a disparu, utiliser le repli accessible existant.
- Conserver saisie, position de défilement et visite après changement d'onglet, arrière-plan et aller-retour magasin/recette. Ne pas réinitialiser les modèles ou changer l'identité des vues pour appliquer le thème.

### Live Activity, Dynamic Island et widgets

Le lot iOS proposé ici habille les écrans de l'app. `ShoppingLiveActivity` (écran verrouillé et Dynamic Island), les widgets et leurs actions ne sont pas inclus dans la maquette #213 actuelle : ils gardent explicitement leur présentation et leur fonctionnement existants. Leur éventuel alignement Marché demande une conception dédiée tenant compte des fonds et hauteurs système ; il ne doit pas résulter d'un changement global de `Palette` ou `TicketFont`. Le flux d'état de la Live Activity et les actions de coche restent inchangés. Cette limite doit figurer dans la PR et dans SYNC.md, sans revendiquer une parité visuelle de l'extension.

## Interactions et accessibilité

| Déclencheur | Résultat et retour |
| --- | --- |
| Toucher une ligne | Coche/décoche existante, haptique existante ; case et barré explicitent l'état. Aucun déplacement ajouté. |
| Maintenir | Retour haptique existant puis quantité en préparation / recette en courses ; aucune coche au relâchement. |
| Balayer | Actions actuelles Supprimer/Pas trouvé et leur possibilité d'annulation. |
| Ajouter/suggestion | Même parseur, focus et clavier conservés ; aucune nouvelle requête. |
| Magasin, partage, recette puis retour | Même instance de modèle et de session ; position et saisie utiles préservées. |
| Réordonnancement | Fil immobile existant ; annonce du prochain article existante. |

VoiceOver/TalkBack : conserver ordre rayon → nom/quantité/état → actions ; photos décoratives, titres marqués comme en-têtes, noms combinés avec leur quantité. Cibles 44 pt iOS / 48 dp Android, retours à la ligne jusqu'à AX5 / 200 %, métadonnées essentielles jamais tronquées. Les blocs compteur/titre passent en vertical si nécessaire. Les composants flottants gardent leur matériau iOS 26+, repli regularMaterial iOS 18 et fond opaque avec Réduire la transparence ; aucune nouvelle API post-iOS 18. Android garde ses composants Material natifs. Réduire les animations : variantes existantes, aucun mouvement supplémentaire.

## Découpage et intégration

1. Conception et vues clair/sombre/grand texte validées (12 décembre 2026).
2. PR iOS : thème limité, préparation/saisie/quantité, courses, magasin et partage. Audits et tests ciblés.
3. PR Android de parité après iOS : mêmes jetons et comportements, contrôles Material, vérifications TalkBack et 200 %. Les cadres Android de la maquette expriment une intention ; ils ne prouvent pas la présence des écrans Marché dans l'application Android.

### Prérequis Android explicites

- `Kitchen`, l'accueil Marché et le carnet Marché ne sont pas encore portés. Leur absence ne bloque pas la conception ni le lot iOS de #213.
- Pour les sous-écrans Android de #213 : définir les jetons Marché locaux au périmètre (clair/sombre/contraste augmenté), leur mapping vers `TicketColors`/Material et les styles de texte proportionnels, puis porter détail, saisie, quantité, courses, magasin et partage. Ne pas recolorer le thème racine globalement pour simuler cette parité.
- Pour la parité complète du parcours à quatre destinations : #212 et le portage Android des lots #202 doivent fournir accueil, Menus, carnet et navigation. Ces travaux appartiennent à leurs propriétaires ; ils ne sont pas inclus implicitement dans l'habillage #213.
- Reprendre la couverture de l'appui long sans coche, du retour recette et des photos transparentes sur Android à partir de l'état réel de sa branche ; ne pas supposer que le correctif iOS #200 constitue une validation Android.

### Contrat avec #212 et décisions encore ouvertes

#212 possède `ListsView`/navigation racine et le comportement de la barre d'onglets. Contrat demandé au coordinateur : fournir une destination Listes qui ouvre `ListDetailView(model:onShop:)` ; laisser à #213 ses sous-écrans et docks. La construction de modèles reste chez leur propriétaire actuel. Aucun changement de route publique nécessaire. Lot 3 possède les écrans recette/carnet : le panneau depuis un article reste la seule surface recette touchée ici. Résoudre explicitement les éventuels conflits des primitives de thème avant intégration.

- **Visite en magasin** : #212 propose une présentation `fullScreenCover`, sans barre d'onglets. C'est une proposition d'intégration, pas une décision utilisateur acquise par #213. Elle doit conserver la session et permettre le retour vers la bonne liste.
- **Détail d'une liste et clavier** : masquer la barre peut libérer la zone de saisie et limiter les changements accidentels ; la garder facilite le changement de destination. Recommandation à discuter dans la conception #212, sans modifier la navigation racine dans #213 ni annoncer ce masquage comme validé.
- La navigation #212 attend la validation utilisateur : #213 ne l'implémente pas, ne la contourne pas et n'en prend pas la proposition comme validation acquise. Le thème des sous-écrans peut être conçu et, une fois sa conception validée, implémenté indépendamment.
- Les captures de #213 isolent les sous-écrans et ne tranchent pas ces choix de navigation. Les tests croisés de barre, clavier et conservation de l'état restent une étape d'intégration finale.

## Vérification de livraison

- Calculer contrastes texte/fond (≥4,5:1), grands textes/contrôles (≥3:1), sur clair/sombre/contraste augmenté ; vérifier aussi les fonds des champs, capsules, boutons et sélections.
- Conserver tous les audits existants, sans exception supplémentaire pour le thème. Ajouter seulement la couverture manquante des nouvelles dispositions.
- Jouer ajout manuel/suggestion, quantité, coche/décoche, balayage et appui long sans coche (#200), puis recette et retour, début/fin, partage/lecteur/invitation, magasin et retour.
- Tester changement d'onglet avec #212, arrière-plan et reprise, hors ligne/reconnexion. Aucun changement des vecteurs de tri/synchro n'est attendu.
- Avant build/test natif : vérifier la disponibilité du Mac, utiliser `scripts/build-lock.sh`, vérifier ≥3,5 Gio libres ; ne pas interrompre un autre simulateur/session. Couvrir iOS 18 et dernier SDK via CI si le runtime local manque.

Correction demandée par l’utilisateur : aligner aussi Courses sur la typographie Marché. Aucune police mono conservée sur les surfaces de #213 ; titres, compteurs, articles, quantités, métadonnées et bilan suivent le même système typographique que la préparation. Le fil et la hiérarchie des rayons assurent la lecture rapide.


## Relecture de conception (12 décembre)

- Maquette ouverte et relue dans le navigateur local : 16 vues, 8 surfaces ; toutes les photos locales chargées. À 200 % et en contraste augmenté, aucun cadre ne déborde horizontalement.
- Contrastes de la maquette : texte principal/canvas 14,59:1 clair et 15,63:1 sombre ; secondaire/surface 6,63:1 et 8,33:1 ; texte sur bouton action 5,71:1 et 7,64:1 ; contour/surface 3,97:1 et 4,88:1. Variantes de contraste augmenté également vérifiées. Ces calculs ne remplacent pas les audits natifs après implémentation.
- Le panneau quantité conserve les unités réellement disponibles (g/kg/l), sans ajout de raccourcis fonctionnels.
- Vérification statique de `ProductPhoto.swift` : photos en `scaledToFit`, sans fond ajouté ; assombrissement sombre actuel `.brightness(-0.1)`, atténuation des articles cochés à 0,5, taille mise à l'échelle plafonnée à 44 pt et photo cachée de l'accessibilité. Conserver ces propriétés avec #209. La maquette utilise un assombrissement CSS indicatif ; seul un contrôle natif sur le fond Marché validera le rendu alpha et les bords. L'icône de repli utilise actuellement `Palette.inkMuted` : prévoir une teinte limitée au périmètre lors de l'implémentation, sans modifier tous ses consommateurs.
- Aucun code natif ni serveur modifié ; aucune validation des interactions natives revendiquée à ce stade. Implémentation, tests de régression, audits d'accessibilité et relecture PR restent à réaliser après validation de la conception.
