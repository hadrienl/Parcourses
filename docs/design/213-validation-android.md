# Vérification Android #213 — reprise du 12 décembre 2026

Périmètre : sous-écrans de la PR #215, conception validée dans #213. Relecture du diff applicatif et des journaux, sans ouverture des PNG de comparaison.

| Exigence | Statut | Preuve |
| --- | --- | --- |
| Thème local et typographie proportionnelle | IMPLEMENTED | `ListSurfaceTheme.kt`, `ListSurface`, `Ticket.type` ; défaut Ticket conservé. |
| Détail, saisie, quantité, courses, bilan, magasin, partage et invitations | IMPLEMENTED | Surfaces de `feature/lists`, `feature/shopping`, `feature/storepicker` enveloppées localement. |
| Recette isolée, panneau d’usage Marché | IMPLEMENTED | `RecipeSheetUi.kt` rétablit Ticket autour de la recette et Marché autour de `RecipeUseCard`. |
| Gestes, état, tri et synchronisation conservés | IMPLEMENTED | Aucun changement de modèles, repositories, navigation ou reconnaissance des gestes ; assertions existantes conservées. |
| Couleurs clair/sombre et contraste augmenté | IMPLEMENTED | `MarketListContrastTest` ; CI Android verte sur a4a33809. |
| Références Roborazzi cohérentes | IMPLEMENTED | `:app:recordRoborazziDebug` réussi (222 tests, aucun échec), aucun changement des références déjà commitées ; `:app:verifyRoborazziDebug` réussi (222 tests, 67 comparaisons identiques). |
| Parité complète accueil/carnet et photos standard | PARTIAL | Prérequis #202/#182/#209 hors de ce lot, explicités dans `SYNC.md` et `android/README.md`. |
| TalkBack manuel sur appareil réel | PARTIAL | Non réalisé pendant cette reprise ; sémantique et contrôles automatisés existants conservés. |

## Diagnostic des 39 échecs historiques

Le journal `/tmp/parcourses-213-android-robo.log` compte 222 tests et 39 échecs, tous des `AssertionError` aux appels de capture/comparaison de `ItemEditScreenshotTest`, `ScreenshotTest`, `SharingScreenshotTest` et `ThreadGutterScreenshotTest`. Les emplacements correspondent à `captureRoboImage` / `captureScreenRoboImage`, y compris la comparaison du fil, et non à un plantage applicatif. Les 41 références changées sont déjà dans la PR.

La reprise a rencontré séparément un manque d’espace disque puis des résultats binaires Gradle corrompus (`Illegal Capacity`). Après retour de l’espace libre et suppression du seul dossier généré `app/build/test-results/testDebugUnitTest/binary`, enregistrement et vérification passent avec Java 21. Aucun test ni seuil de comparaison n’a été assoupli.

Verdict : COMPLETE pour les références et la relecture du lot Android ; la parité complète et le contrôle manuel restent limités comme indiqué ci-dessus. La fusion reste conditionnée à la CI verte sur le HEAD final et à l’intégration de #214.
