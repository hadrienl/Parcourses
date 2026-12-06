# Revue indépendante de la PR #163 — 6 décembre 2026

Revue automatisée par un sous-agent distinct de l’implémentation, avec deux passes ciblées.
Le sous-agent n’a modifié aucun fichier ni accédé à la production. Les corrections et les tests
supplémentaires ont été réalisés par l’agent principal. Ce compte rendu ne constitue pas un
accord de fusion : le coordinateur présente la PR à l’utilisateur pour cet accord.

## Points trouvés et corrigés

| Point | Scénario initial | Correction |
| --- | --- | --- |
| Liaison au manifeste | Un premier lot de même taille mais différent pouvait être accepté par les RPC | SHA-256 du manifeste et de chaque payload recalculé dans Postgres sur les octets UTF-8 reçus ; comparaison NULL-safe avant parsing/écriture |
| Couverture territoriale | Un total global correct ne prouvait pas les comptes de chaque source | Quota progressif par territoire puis vérification des comptes de chaque source en fin de run |
| Identités ambiguës | `1` et une string `"01"` désignaient le même bigint sans être reconnus comme doublons textuels | Identifiant JSON numérique, entier positif borné à 2^53−1 ; doublons inter-lots refusés |
| Baseline concurrente | Un begin en attente pouvait valider contre une baseline antérieure au dernier commit | Lecture et contrôle de baseline sous le verrou global |
| Checkpoint concurrent | finish pouvait lire un run avant d’attendre le verrou, puis garder un checkpoint périmé | Ordre cohérent `lease → run`, relecture du run après acquisition du verrou |
| Détournement du bail | Un même owner pouvait tenter un autre manifeste sous un bail actif | Owner et run du bail doivent correspondre au digest demandé |
| Secret de dépôt | Un garde-fou main dans un YAML modifiable ne protège pas un secret de dépôt | Environment `stores-production` référencé ; provisionnement externe main-only avant ajout du secret, aucun secret de dépôt homonyme |

Le passage des payloads JSON en texte conserve exactement Unicode et les représentations de
flottants utilisées pour l’empreinte Python. Le parsing JSONB et les contrôles de contenu se
font ensuite, sans abandonner la transaction atomique lot/checkpoint.

## Garanties relues

L’upsert ne fournit ni ne modifie `id`, `created_at` ou `organic_aisle`. Il ne contient aucun
DELETE/TRUNCATE de magasin, ni aucune écriture dans les listes, visites, arêtes, entrées,
statistiques ou instantanés. Les références existantes restent attachées aux mêmes UUID.
La lecture seule du schéma hébergé ne montre aucun trigger métier sur `stores` qui ajouterait
un effet indirect à ces mises à jour.

Les RPC restent `security invoker`, avec EXECUTE retiré aux rôles PUBLIC/anon/authenticated.
Le journal est dans un schéma privé, ses tables ont RLS et les privilèges nécessaires sont
réservés au serveur. La clé nommée de routine reste une clé service_role à large portée ;
l’Environment protège son accès par branche, sans réduire ses privilèges SQL.

Une panne ou un résultat incomplet n’efface ni ne masque les magasins. Les absents ne sont
comptés comme candidats qu’après succès national complet. Les trois objets existants désormais
taggués convenience/outpost sont conservés ; ce changement de tag ne prouve pas une fermeture.

## Validation effectuée

- 17 tests unitaires Python ; 48 assertions pgTAP propres à la sync, dans une suite complète
  de 1 178 assertions (37 fichiers). Comparaison exacte des données liées avant/après import.
- Deux tests multi-sessions PostgreSQL, exécutés réellement sur le conteneur local : finish
  attend un dernier batch puis voit son commit ; begin attend un commit puis refuse une baisse
  selon la nouvelle baseline. Le nettoyage ne vise que leurs fixtures synthétiques marquées.
- Reconstruction locale depuis les migrations, lint SQL/base, advisors et contrat de types.
- Smoke REST sur pile locale reconstruite avec les nouvelles signatures texte : 16 256 magasins,
  33 lots, statut succeeded, health vert puis rejeu sans nouvelle écriture.
- Vérification indépendante de l’artefact, sans réutiliser les fonctions de l’importeur :
  16 256 identités uniques, 35 sources distinctes, 33 lots ; empreintes des sources/lots/frontières,
  comptes, coordonnées et inclusion géographique concordants.
- Workflow contrôlé par actionlint. La CI Supabase et SonarCloud doivent être verts sur le
  commit final de revue avant présentation pour accord de fusion.

## Limites et état externe

La cohérence de l’instantané n’établit pas l’exhaustivité d’OSM ni celle d’un recensement officiel
français. Le service de frontières fournit une géométrie complète avec empreinte, mais sa date
de mise à jour par relation n’est pas attestée dans cet artefact.

Un ancien run déjà terminé peut être refusé au replay après forte croissance de la baseline :
limite de réponse idempotente non bloquante, sans écriture ni renouvellement du health. La limite
client de fraîcheur des snapshots reste de sept jours.

Les payloads historiques sont conservés sans rétention : ordre de grandeur d’environ 150 Mo/an
avant compression et index pour cet instantané. Une reprise immuable d’artefact partiel importe
ce qui est présent ; elle ne complète pas les extractions manquantes et ne produit pas un succès
national. Ces limites et la reprise de préparation sont expliquées dans le guide d’exploitation.

L’Environment n’a pas été créé/configuré et son secret n’a pas été posé pendant cette revue.
Le workflow n’est pas présent sur main ni activé. La protection main-only et un run réel devront
être vérifiés après accord, fusion et provisionnement. Une règle d’Environment ne remplace pas
une protection de branche : main n’avait pas de branch protection au moment de la lecture seule.
Aucun paramètre de branche n’a été changé.

Production relue sans écriture : **365 magasins**, **43 arêtes**, **6 entrées**, **2 statistiques** ;
schéma `store_sync` absent. Aucune fusion, migration, import, création de clé ou activation n’a été
réalisée. Le premier déclenchement calendaire ne pourra être attesté qu’après son exécution.

Les [commandes exactes de déploiement, provisionnement, import et activation](stores-sync.md#commandes-après-accord-de-fusion-non-exécutées-avant-cet-accord)
sont prêtes ; les ID de runs seront ceux imprimés par GitHub au moment de l’exécution.
