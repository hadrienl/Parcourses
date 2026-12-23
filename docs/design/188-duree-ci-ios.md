# Durée de la CI iOS (#188)

Conception validée le 22 décembre 2026, avec les conditions de « Décisions » en fin de page. Mesures du même jour.

## En bref

- **La limite est le nombre de machines, pas le parallélisme.** GitHub donne 5 jobs macOS à la fois à tout le dépôt ;
  un seul passage de PR en demande 5.
- **main consomme un quart des machines, surtout pour rejouer du déjà validé** : 13 fusions sur 17 avaient les mêmes
  entrées iOS, au fichier près, qu'une PR déjà verte.
- **Recommandation, sans machine de plus :** ne plus rejouer sur main un contenu identique, relancer seuls les jobs
  annulés faute de machine, ne lancer le diagnostic du simulateur qu'en cas d'échec, rééquilibrer les trois jobs iOS 27,
  réduire iOS 18 sur les PR à environ 30 min de tests.
- **Gain estimé :** job le plus long d'une PR de 94 à environ 70-75 min, machines par PR de 316 à environ 250 min,
  machines du dépôt de 306 à environ 215 h sur une période comparable.

## Mesures

70 exécutions du workflow iOS, du 16 au 22 décembre 2026 : durées tirées de l'API GitHub, phases et tests lus dans 90
journaux de jobs. Les jobs recopiés par GitHub lors d'une relance ne sont comptés qu'une fois.

### L'attente d'une PR

| Mesure | Valeur |
| --- | --- |
| Du lancement à la fin, premier passage vert | médiane 137 min, de 84 à 300 |
| Premiers passages de PR terminés | 40 : 11 verts, 14 avec un échec, 15 annulés en tout ou partie |
| File d'attente d'un job de PR | médiane 11 min, moyenne 39, un job sur dix à 119 min ou plus, maximum 264 |
| Jobs annulés faute de machine | 44, dans 21 exécutions sur 70, après 15 à 96 min d'attente |
| Jobs macOS simultanés | jamais plus de 5 ; 5 pendant 27 h des 91 h où au moins un job tournait |

Les jobs annulés portent le message « The job was not acquired by Runner of type hosted even after multiple attempts ».
Le plus touché est `lint` (11 fois), qui ne dure que 5 min.

### Où vont les machines

| Déclencheur | Heures de machine | Part |
| --- | --- | --- |
| PR | 185 | 60 % |
| Fusion sur main | 74 | 24 % |
| Nuit | 31 | 10 % |
| À la main | 16 | 5 % |
| **Total** | **306** | |

Sur main, 13 fusions sur 17 (56 h sur 74) avaient les mêmes entrées iOS qu'un passage de PR vert. La comparaison porte
sur les objets git de tous les chemins qui déclenchent le workflow.

### Où va le temps d'un job

Médianes en minutes, jobs verts. Chaque ligne a sa propre médiane : la colonne ne s'additionne pas exactement. Le total
porte sur les jobs lancés depuis le 20 décembre (#291).

| Phase | latest, audits | latest, parcours | latest, recettes | 18, parcours | 18, audits |
| --- | --- | --- | --- | --- | --- |
| Préparation (dont runtime iOS 18) | 0,4 | 0,4 | 0,5 | 3,2 | 4,0 |
| Compilation | 9,0 | 9,0 | 9,3 | 4,9 | 5,5 |
| Démarrage du simulateur, attente, lancement à blanc | 0,6 | 0,6 | 0,6 | 4,5 | 4,6 |
| Jusqu'au premier test | 1,1 | 1,1 | 0,9 | 0,9 | 0,8 |
| **Tests** | **78** | **68** | **40** | **74** | **64** |
| Diagnostic du simulateur (#256) | 8,1 | 3,8 | 3,7 | 5,2 | 8,7 |
| Captures | – | – | – | 0,5 | 0,5 |
| **Job entier** | **94** | **76** | **52** | **89** | **86** |

- **Tests unitaires : environ 1 min** pour plus de 800 tests. Tout le reste est du test d'interface.
- **Compilation.** Sur iOS 27, le simulateur démarre en même temps et la retient : dans le journal lu en détail, 4 min
  30 s sans rien compiler. iOS 18 compile en 5 min, puis attend le simulateur 4 min 30 s. Les deux ordres se valent.
- **Le diagnostic tourne aussi quand tout est vert.** Il a pris 6 h 36 de machine en 77 jobs, alors que #256 est fermé.
- **Attentes des tests.** `waitForExistence` ne regarde l'écran qu'au bout d'une seconde. Dans `parcours`, environ 880
  attentes coûtent 15 min, et 97 % réussissent au premier regard. S'y ajoutent 8 min dans `recettes`, 6 à 7 min dans
  `audits` et 20 min dans `iOS 18, parcours`.

### Ce que les échecs montrent

- **iOS 18 sur les PR : aucun défaut trouvé par lui seul sur la période.** Sur ses 7 échecs, 2 touchaient des tests aussi
  en échec sur iOS 27, 4 des tests passés à la relance du même commit, et 1 venait du téléchargement du runtime. Six jours ne
  prouvent pas qu'il n'en trouvera jamais.
- **Les audits iOS 18 ont échoué 6 fois sur 16 passages terminés** (main, nuit, à la main), surtout sur Compte et
  À propos. #272 a corrigé des signalements à tort sur ces écrans. #247 reste ouvert.
- **Les tests instables coûtent un passage de plus :** 16 exécutions sur 70 ont été relancées, 7 d'entre elles à cause
  d'annulations faute de machine au premier passage.
- **La nuit voit ce que la PR ne peut pas voir :** trois tests de `FloatingControlsUITests` ont échoué sur main et la nuit
  du 20 décembre alors que la PR au contenu identique était verte. La cause n'est pas établie.
- **#201, puis #240, ont tenu :** animations coupées et tests répartis, aucun arrêt à 130 min sur la période. Les relances
  restantes viennent d'échecs de tests et du manque de machines.

### Limites de GitHub vérifiées

- [5 jobs macOS simultanés](https://docs.github.com/en/actions/reference/limits) en Free, Pro et Team, machines plus
  grandes comprises. Le support peut relever la limite sur demande. Changer d'abonnement jusqu'à Team n'y change rien.
- Un cache créé par une PR [n'est lisible ni par main ni par une autre PR](https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching).
  Limite de 10 Go par dépôt par défaut ; nous sommes à 11 Go, en grande partie du Gradle, donc des caches iOS peuvent être évincés.
- Une exécution se relance [50 fois au plus, pendant 30 jours](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/re-run-workflows-and-jobs),
  sur le même commit.

## Pistes comparées

| Piste | Gain estimé | Couverture perdue | Avis |
| --- | --- | --- | --- |
| **A. Ne pas rejouer sur main un contenu identique** | 56 h de machine sur 306 | iOS 18 complet vérifié la nuit, plus après chaque fusion | **Oui** |
| **B. Relance automatique des jobs annulés faute de machine** | Supprime l'attente d'une relance à la main | Aucune | **Oui** |
| **C. Diagnostic seulement si le job échoue** | 4 à 8 min par job, 21 min de machine par PR | Avertissements d'appuis perdus dans les jobs verts | **Oui** |
| **D. Rééquilibrer les trois jobs iOS 27** | Le plus long passe de 86 à environ 70 min, une fois C fait | Aucune | **Oui** |
| **E. iOS 18 réduit sur les PR** | 44 min de machine par PR | Certains écrans vérifiés sur iOS 18 la nuit seulement | **Oui, à trancher** |
| **F. Regarder l'écran avant d'attendre** | Jusqu'à 29 min sur les trois jobs iOS 27, sans doute la moitié | Aucune, mais risque d'instabilité | Ensuite, à part |
| G. Compiler une fois et partager | Au mieux 4 à 5 min par job | Aucune | Non |
| H. Regrouper les jobs iOS 27 en deux | 11 min de machine | Aucune | Non |
| I. Quatre jobs iOS 27 ou plus | Environ 11 min sur le plus long | Aucune | Non |
| J. Plusieurs simulateurs par machine | Non mesuré | Aucune | Non |
| K. Relancer les tests en échec | Moins de passages entiers perdus | Masque de vrais défauts intermittents | Non |

Pourquoi les pistes écartées le sont :

- **G.** Le simulateur doit de toute façon démarrer et se stabiliser environ 4 min 30 s dans chaque job. Il faudrait
  ajouter un job de compilation, avec sa propre attente de machine, avant tous les autres. iOS 18 garderait sa
  compilation, faite avec un autre Xcode.
- **H.** Environ 105 min par job : trop près de la limite de 130 min, et une PR attendrait plus longtemps.
- **I.** Avec iOS 18 et `lint`, une seule PR dépasserait les 5 machines du dépôt.
- **J.** Les machines ont 3 cœurs et 7 Go. Elles saturent déjà avec un simulateur (#79, #201, #256).
- **K.** Déjà écarté dans #256. Les instabilités se corrigent dans leur ticket (#205, #247).

Aucune piste retenue n'est payante. Des machines plus grandes compteraient dans la même limite de 5 : elles ne régleraient
pas la file, je ne les ai donc pas chiffrées.

## Conception proposée

Texte soumis à validation. Là où il diffère de « Décisions », en fin de page, c'est « Décisions » qui vaut : preuves venant
aussi de main et de la nuit, passage de nuit sauté si le contenu est déjà validé, sélection des tests d'iOS 18.

### Lot 1 : workflow seul

**A. Preuve de contenu validé.**

1. Le job `changes` calcule une empreinte des entrées iOS : `git ls-tree` sur les chemins déclencheurs, workflow compris.
2. À la fin d'un passage de PR, un job Ubuntu dépose un artefact nommé d'après cette empreinte, seulement si tous les jobs
   demandés sont verts.
3. Sur main, `changes` cherche cet artefact. Il l'accepte s'il vient d'une PR de ce dépôt, pas d'un fork, et d'une exécution
   réussie de ce workflow. Alors aucun job macOS ne part.
4. Au moindre doute (artefact absent, API muette, PR fusionnée avant la fin), tout est lancé, comme aujourd'hui.

La même règle évite à une PR de tout rejouer après un commit de documentation, si le contenu iOS était déjà vert. La nuit
et le lancement à la main ne sautent jamais rien : ils couvrent aussi les changements d'image ou de Xcode, absents de
l'empreinte.

**B. Relance automatique.** Un petit workflow Ubuntu se déclenche à la fin de chaque exécution iOS. Il relance si tous les
jobs non verts portent l'annotation « not acquired », deux fois au plus, et si aucune exécution plus récente n'existe sur la
branche. Un vrai échec ou une annulation volontaire n'est jamais relancé. GitHub n'autorise la relance qu'une fois
l'exécution entière terminée : l'attente baisse, elle ne disparaît pas.

**C. Diagnostic** : `if: failure()` au lieu de `!cancelled()`.

**D. Répartition.** Déplacer des audits de `audits` vers `recettes` pour viser environ 62 min de tests par job. La règle
actuelle reste : un nouveau test entre d'office dans une partie, et `ios_ci_scope.py` vérifie qu'aucun n'est oublié ou doublé.

**E. iOS 18 sur les PR** : tests unitaires et six classes, environ 31 min de tests au lieu de 75 : `ParcoursesUITests`
(parcours principal), `RootTabsUITests`, `ItemEditUITests`, `AccountScreenUITests`, `SharingUITests`, `AboutUITests`.
La compilation avec Xcode 26 reste vérifiée à chaque PR. Recettes, menus et accueil passent à la nuit sur iOS 18, et
restent testés à chaque PR sur iOS 27. Les captures iOS 18 jointes aux PR se limitent à ces six classes.

### Lot 2 : tests, dans une PR séparée

**F.** Une aide commune regarde l'écran tout de suite, puis appelle `waitForExistence` si l'élément manque. Les tests iront
plus vite, donc agiront plus tôt : un appui peut tomber pendant une transition, comme dans #205. À faire après correction
de #205, d'abord sur `parcours`, en comparant les échecs avant et après. Gain à mesurer, pas acquis.

## Effet attendu du lot 1

| | Aujourd'hui | Après |
| --- | --- | --- |
| Job le plus long d'une PR | 94 min | 70 à 75 min |
| Machines par passage de PR | 316 min | environ 250 min |
| Machines après une fusion identique | environ 385 min | 0 |
| Machines du dépôt, sur la même période | 306 h | environ 215 h |

Ces chiffres sont calculés sur les médianes, pas mesurés. La file d'attente devrait baisser avec la charge, mais je ne peux
pas chiffrer ce gain : elle dépend aussi des machines disponibles chez GitHub.

## Vérification prévue

- `ios_ci_scope.py --self-test` étendu : empreinte sensible à chaque chemin déclencheur, refus d'un artefact de fork ou d'une
  exécution rouge, répartition iOS 18 de PR et de nuit.
- Règles rejouées sur les réponses d'API enregistrées des 70 exécutions (voir « Décisions »). La relance
  des « jobs en échec » reprend bien les jobs annulés sans refaire les verts : constaté sur 51008115270 et 50131341209.
- Mêmes mesures refaites une semaine après la fusion.

## Décisions

Les trois recommandations ci-dessous sont acceptées. Conditions ajoutées, et ce qui a été fait :

- **iOS 18 sur les PR : lancement, connexion, courses et un parcours recettes et menus.** Le tout tient en environ 29 min de
  tests, d'après les médianes mesurées : `ParcoursesUITests`, `AccountScreenUITests`, `RootTabsUITests` en entier, 3 tests
  d'`ItemEditUITests`, 3 de `SharingUITests`, 3 de `MenusUITests`, `testStepBarFinishAndUpNext` et les tests unitaires.
  Laissés à la nuit : À propos, suppression du compte, dictée, accueil, contrôles flottants, rappels, minuteurs, recette
  ouverte depuis la liste, connexion d'agents, partage en grand texte ou en sombre, et tous les audits.
- **Nuit.** Un échec réel ouvre un ticket ou complète celui déjà ouvert, sans mention. Une nuit restée sans machine après une
  relance est signalée aussi, comme un job arrêté par son délai. Si la relance elle-même ne part pas, une nuit sans machine
  ne laisse de trace que dans l'onglet Actions. Le passage est sauté si le contenu a déjà passé la CI complète.
- **Ce que la PR n'a pas lancé n'est jamais tenu pour validé.** Sa preuve ne vaut que pour la suite réduite, et seule une
  preuve complète permet de sauter la nuit. Après une fusion identique à une PR verte, main ne joue rien : un défaut
  propre au reste d'iOS 18 est donc vu la nuit suivante. Au pire, si la fusion suit juste l'heure du passage : environ
  33 h avec un départ retardé de 7 h par GitHub, retard habituel ; environ 46 h avec le plus long retard observé (19 h 30
  le 15 décembre). Une nuit sans machine ajoute 24 h. Après une fusion différente, main joue tout et l'échec est signalé à
  la fin de l'exécution.
- **Cas plus longs.** Un contenu déjà vert en entier, puis cassé par une nouvelle image macOS : environ 4 jours. La branche
  `release/0.1` : jamais vu automatiquement, seulement par le lancement à la main exigé avant une livraison. Si la relance
  automatique ne part jamais, des nuits sans machine se suivraient sans signalement : à vérifier au premier cas réel, et
  sinon signaler dès la première tentative.
- **Contenu identique.** L'empreinte couvre tout le dépôt sauf une liste de dossiers que la CI iOS ne lit pas : un oubli fait
  relancer, jamais sauter. Un job que la PR n'a pas eu à lancer n'est pas compté comme validé : main le joue.
- **Version de Xcode.** `changes` tourne sur Ubuntu et ne peut pas connaître l'image de la prochaine machine macOS. La preuve
  est donc comparée aux dernières versions relevées par la CI iOS. Une image changée que personne n'a encore utilisée passe
  inaperçue jusqu'au passage suivant ; la durée de vie des preuves borne ce cas : 7 jours,
  2 pour la nuit, soit un passage au moins toutes les 3 nuits.
- **Relance.** Jobs sans machine seulement, trois tentatives en tout. Le jeton ne peut écrire que sur les exécutions
  (`actions: write`), et seul le script de la branche par défaut est exécuté.
- **Rejeu sur les exécutions mesurées.** L'empreinte réelle est plus large que celle des mesures : 10 fusions sur 17 auraient
  été sautées, et non 13, soit environ 49 h de machine au lieu de 56. La relance se serait déclenchée 10 fois, seulement sur
  des exécutions dont tous les jobs manquants étaient restés sans machine.
- **Trouvé en route :** trois dossiers de vecteurs lus par `ParcoursesTests` (`recipe-progress`, `recipe-times`,
  `list-recipes`) ne déclenchaient pas la CI iOS. Ils la déclenchent maintenant.

À constater après la fusion, faute de pouvoir l'essayer avant : `workflow_run` ne part que depuis la branche par défaut, et
la seconde relance dépend de ce que GitHub émet à la fin d'une exécution relancée par un workflow.

## Points tranchés

1. **iOS 18 sur les PR (E).** Je recommande le sous-ensemble. Sans E, le reste tient, mais une PR dure encore environ 84 min
   à cause d'iOS 18.
2. **iOS 18 complet la nuit seulement (A).** Je le recommande : une régression propre à iOS 18 serait vue sous un jour au lieu
   de deux à trois heures. L'autre choix, garder les deux jobs iOS 18 après chaque fusion, coûte environ 160 min de machine par
   fusion. Dans les deux cas, lancer le workflow à la main avant une livraison.
3. **Heure de la nuit.** Le passage prévu à 2 h 23 UTC part en réalité entre 8 h et 9 h 15 UTC et prend les machines du matin.
   Je propose de l'avancer à 19 h 23 UTC et de mesurer, sans garantie : GitHub ne promet pas l'heure.
