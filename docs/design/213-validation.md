# Vérification #213 — en cours

Référence : issue #213 et conception validée `213-marche-listes.md`. Grille du skill ticket-validator, appliquée avant relecture finale. Ce rapport ne vaut pas validation des scénarios encore en attente.

| Exigence | Statut | Preuve / contrôle restant |
| --- | --- | --- |
| Conception dédiée clair/sombre et grande taille | IMPLEMENTED | `design/213-marche-listes.html` : 16 vues, comparaison 200 % et contraste augmenté ; absence de débordement horizontal et photos locales contrôlées dans le navigateur. |
| Alignement typographique demandé par l'utilisateur | IMPLEMENTED | `ListSurfaceTheme` : titres/compteurs arrondis, textes proportionnels ; aucun maintien du mono dans les sous-écrans iOS du périmètre. |
| Détail liste, saisie, suggestions et quantité iOS | IMPLEMENTED | `ListDetailView`, `ItemEditSheet`, `EntryFieldStyle`, `EmptyState` et primitives héritant du thème local. Contrôles UI finaux en cours. |
| Courses, états coché/introuvable, progression, début/fin iOS | IMPLEMENTED | `ShoppingView`, `ShoppingSummaryView`, `RemainingItemsSheet`, `CheckBox`, `Bead`, `ThreadTrack`. Métriques, ordre et modèle de session conservés. |
| Magasin, partage, invitations iOS | IMPLEMENTED | `StorePickerView`, `ShareListSheet`, `InvitationCard`, `InvitationLinkSheet`, `ReceivedInvitationsScreen`. Contrôles UI finaux en cours. |
| Appui long #110/#200, ligne glissée unique, aucune écriture à l'ouverture, focus rendu | IMPLEMENTED | Reconnaissance et logique inchangées ; `PressHoldTests`, `ListRecipesTests` et session verts. UI sur le binaire isolé : 50 appuis longs (20 sur article coché, 20 sur introuvable, 10 sur article à prendre) sans changement d'état ; parcours Listes et Courses verts. |
| Saisie, position et visite après onglet/arrière-plan/recette | PARTIAL | Aucun modèle ni identité stable modifié ; retour recette existant conservé. Scénario inter-onglets à vérifier avec #212 une fois sa navigation validée et intégrée. |
| Tri, apprentissage, hors ligne et synchronisation | IMPLEMENTED | Aucune modification Domain/SortEngine/Data/ShoppingSession. Suite locale : 712 tests dans 110 suites verts ; CI vérifie aussi le HEAD final. |
| Photos alpha et assombrissement sombre iOS | IMPLEMENTED | `ProductPhoto` conserve scaledToFit, brightness −0,1, opacité 0,5 coché et aucun fond ajouté. Tests unitaires verts ; captures natives en clair et en sombre relues : transparence et assombrissement conservés. |
| Contrastes AA, grands textes, cibles et technologies d'assistance | PARTIAL | `MarketListContrastTests` vérifie les associations en clair/sombre/contraste augmenté ; métriques 44 pt et sémantique inchangées. Audit sombre Listes et audit AX5 Courses verts en local ; en AX5, la confirmation de fin passe en plein écran (e149c41d), sans exception d'audit ajoutée ni assouplie. Sur iOS 18 (CI de ca9da8fd), le test Dynamic Type de l'audit faisait basculer la confirmation de la feuille au plein écran puis l'inverse, et la feuille rouverte ne répondait plus (contraste renforcé). Le style est désormais figé à l'ouverture ; les cinq audits Courses sont verts en local (iOS 27.2) et à confirmer sur iOS 18. VoiceOver manuel reste à relever séparément. |
| Réduction des animations/transparence | IMPLEMENTED | Durées et variantes existantes conservées ; `ParcoursesGlass` résout ses replis avec le thème local. Audits CI conservés. |
| Scope et absence de modification serveur/navigation racine | IMPLEMENTED | `Palette`, `TicketFont`, recettes, compte, Live Activity/widgets inchangés par défaut. Réinitialisation explicite du thème/tint dans les feuilles compte/recette. Pas de changement serveur, App ou ListsView. |
| Parité Android | PARTIAL | PR #215 en brouillon, empilée sur #214 : 438 tests unitaires (3 ignorés), spotless, detekt et lint verts. Prérequis manquants de la base : Kitchen/accueil/carnet Marché et portage des photos standard #182/#209. Ne pas revendiquer la parité complète avant ces portages. |
| PR et CI verte | PARTIAL | PR iOS #214 en brouillon. Sur ca9da8fd : lint, Sonar, audits et parcours iOS 27.2 verts ; iOS 18 : 2 tests en échec sur 80 (contraste renforcé Courses, corrigé depuis ; recette AX5, une seconde ligne coupée en haut de la feuille, au-delà du quota de l'exception 2 septies, comparée au run iOS 18 de `main` en cours). PR Android #215 verte sur a4a33809. |

## Limites des vérifications locales

Le premier run UI a été interrompu : le binaire installé avait l'UUID `878F2CF6-1A5D-3F70-B9BE-B72EF96CD9EA`, différent de celui compilé pour #213 (`F812939A-7A61-3D1A-9B68-7B08A44ED344`), et sa capture montrait le ticket bleu. Ces résultats ne sont pas utilisés comme preuve d'une régression de #213. L'espace disque est ensuite passé sous le seuil du dépôt ; le run et son verrou ont été arrêtés, puis l'utilisateur a libéré de l'espace. La relance compile l'application avec `app.parcourses.market213` et un App Group distinct, puis vérifie son UUID installé avant les scénarios.

Verdict provisoire : INCOMPLETE pour la livraison globale du ticket. Le code iOS est proposé en revue ; audits, scénarios UI, intégration #212 et parité Android complète restent à confirmer.
