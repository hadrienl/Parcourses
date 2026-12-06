# Synchronisation nationale des supermarchés OSM (#157)

## Périmètre et garanties

Source : © contributeurs OpenStreetMap, ODbL. Seuls les objets `shop=supermarket` actifs
sont retenus (hypermarchés et discount ainsi tagués inclus). Les épiceries `convenience`,
les marchés et les commerces spécialisés sont exclus. OSM ne garantit ni exhaustivité
ni actualité des adresses : un résultat nul ou une baisse n'est pas une preuve de fermeture.

22 extractions régionales Geofabrik couvrent la métropole et la Corse. Huit autres couvrent
Guadeloupe, Guyane, Martinique, Mayotte, Réunion, Nouvelle-Calédonie, Polynésie et Wallis-et-Futuna.
Cinq petites requêtes Overpass couvrent Saint-Pierre-et-Miquelon, Saint-Martin,
Saint-Barthélemy, TAAF et Clipperton. Aucun téléchargement national de magasins depuis Overpass.
TAAF et Clipperton sont les seuls territoires où un résultat vide est attendu, à condition
qu'une frontière et une aire OSM existent et que la réponse soit complète.

Les limites administratives OSM proviennent de `polygons.openstreetmap.fr`, résolution complète,
avec empreinte conservée. La relation 1403916 couvre la France métropolitaine (Corse incluse).
Les frontières outre-mer sont résolues par code ISO, en retenant le niveau administratif
le plus élevé (plus petit nombre), qui doit être unique. Les composants imbriqués d'un
MultiPolygon sont unis géométriquement ; une géométrie non polygonale ou irréparable bloque
le territoire. Cette restriction écarte les magasins des pays voisins inclus dans les buffers
Geofabrik. Le manifeste compte aussi les exclusions hors frontière.

Les magasins sont dédupliqués par `(osm_type, osm_id)` et attribués à la première extraction
régionale qui les contient. Les compteurs de région sont donc des compteurs d'extraction,
pas des statistiques administratives officielles. Des objets OSM distincts décrivant un même
commerce ne sont jamais fusionnés automatiquement : cela pourrait réaffecter un graphe.

Aucun magasin n'est supprimé. L'upsert n'écrit que le nom, l'enseigne, l'adresse, la position
et la date de source OSM. Il conserve `id`, `created_at`, `organic_aisle`, les listes, visites,
arêtes, entrées, statistiques et instantanés. Un ancien instantané ne remplace jamais des
métadonnées de source plus récentes. Une panne de synchronisation ne masque plus un magasin
après 90 jours. Les absents d'un instantané national complet sont comptés comme candidats
à examiner ; aucune fermeture n'est automatiquement déduite.

## Préparation et import

Python 3.12 et dépendances épinglées :

```sh
python3.12 -m venv /tmp/parcourses-stores
/tmp/parcourses-stores/bin/pip install --only-binary=:all: --require-hashes -r scripts/store-sync-requirements.txt
/tmp/parcourses-stores/bin/python scripts/store_sync/sync.py prepare --output snapshot
```

La préparation est un dry-run sans identifiant Supabase. Elle télécharge successivement des
PBF datés de deux jours avant la date UTC courante, compare leur MD5 publié et calcule le
SHA-256. Pyosmium filtre les magasins et leurs références en streaming avant de construire
les centres d'emprise des nodes, ways et relations (y compris les relations `site`). Le disque
et la mémoire dépendent de la plus grosse région, pas de la France entière.

Les résultats normalisés, frontières et manifestes ne contiennent que des données OSM
publiques, sans métadonnées de contributeurs. Ils sont écrits atomiquement dans le dossier
choisi, obligatoirement sous `snapshot/` dans le dépôt ou sous le dossier temporaire
`parcourses-store-sync/`. Les chemins extérieurs et liens symboliques qui en sortent
sont refusés avant toute lecture/écriture. Le cache temporaire doit appartenir à
l’exploitant et être privé (permissions 0700), sinon il est refusé. Un second `prepare` réutilise les extractions valides de moins de sept jours et
retente les invalides/manquantes. `--date=YYMMDD` fixe une date et `--territory=corse`
limite une investigation. Pour un instantané national, relancer sans `--territory` : le
fichier `snapshot.json` est assemblé à partir de tous les territoires valides. Une erreur de
préparation provoque une sortie 1 ; le workflow n'applique alors aucun lot.

Les anomalies détaillées sont dans `preparation.json` et les fichiers de territoire.
Un changement d'algorithme de normalisation exige un nouveau dossier de préparation : les
anciens snapshots valides sont intentionnellement immuables pour permettre la reprise.

Application explicite, **après revue du code et déploiement de la migration** :

```sh
# Variables déjà injectées depuis un gestionnaire de secrets, sans les afficher.
python scripts/store_sync/sync.py apply snapshot/snapshot.json
python scripts/store_sync/sync.py health
```

Variables : `SUPABASE_URL` doit être exactement l'URL HTTPS du projet hébergé attendu ;
`SUPABASE_SECRET_KEY` est une clé serveur secrète, jamais une clé publique/anon. Le client
refuse une URL arbitraire avant d'envoyer la clé. Ne pas utiliser le PAT de gestion Supabase
pour la routine. Utiliser une clé serveur nommée dédiée à la sync, révocable indépendamment
(ces clés ont toutefois les privilèges `service_role` du projet, elles ne sont pas limitées
au seul import). Ne jamais mettre une clé sur une ligne de commande, dans un artefact,
un commentaire, un fichier du dépôt ou les logs.

## Planification GitHub Actions

Workflow `.github/workflows/stores-sync.yml`, actif **sur main seulement après fusion** :

- Lundi **02:17 UTC** : extraction puis application ; 03:17 Paris l'hiver, 04:17 l'été.
- Chaque jour **09:47 UTC** : contrôle indépendant. Échec si le dernier succès national
  a plus de neuf jours ou n'existe pas.
- `workflow_dispatch` : `dry-run` par défaut, `apply` explicite, ou `health`.
- `resume_run` : identifiant numérique d'une exécution Actions précédente possédant
  l'artefact `stores-snapshot`. Reprend les mêmes lignes, jamais un `latest` différent.
- Concurrence unique pour tous les modes ; aucune annulation d'un import en cours.
  Timeout 180 minutes ; artefacts conservés 30 jours. Une reprise doit intervenir tant que
  les sources ont moins de sept jours, sinon préparer un nouvel instantané.

Configurer le secret de dépôt **`STORES_SYNC_SECRET_KEY`** avant le premier déclenchement.
Les droits GitHub sont limités à la lecture du code et des artefacts. Aucun secret n'est
fourni lors de la préparation ; le workflow refuse les branches autres que main.

Les planifications GitHub sont best-effort et peuvent être retardées. Les workflows de
dépôt public peuvent être désactivés après 60 jours sans activité : contrôler également
leur état dans Actions lors de l'exploitation. Activer les notifications d'échec Actions
pour le compte exploitant ; l'alerte est une exécution rouge et son résumé, pas un e-mail
envoyé par l'application. L'alerte quotidienne partage l'infrastructure GitHub : ce n'est
pas une sonde externe de disponibilité de GitHub lui-même.

## Journal durable et reprise

Le schéma privé `store_sync` n'est pas exposé par PostgREST et toutes ses tables ont RLS.
Seules les RPC `store_sync_*`, en invoker et réservées au serveur, peuvent être appelées
avec la clé de routine. Les clients anonymes/authentifiés n'ont ni droit sur les RPC ni
accès au schéma.

`store_sync.runs` conserve le manifeste, son empreinte, le checkpoint `next_batch`, les
compteurs processed/inserted et les dates. `store_sync.batches` conserve les lignes publiques
confirmées. Le lot (500 lignes maximum) et son checkpoint sont committés dans la même
transaction. Un replay identique n'écrit ni ne recompte ; un replay altéré est refusé.
`store_sync.lease` sérialise les écritures et expire après 15 minutes sans lot confirmé.
Après un crash, attendre cette expiration puis relancer avec le même artefact. Aucun
checkpoint local à retrouver ou à modifier à la main.

Un run `running` dont le bail a expiré est interrompu, pas un succès. `partial` signifie
que tous les lots du manifeste partiel sont confirmés ; cela ne rafraîchit pas le health
national. `succeeded` exige les 35 codes de territoire attendus, la fin des lots et des
compteurs cohérents. Les refus (source >7 jours, rejets, baisse >20 % par rapport à la
précédente extraction réussie, territoire vide inattendu) ne sont pas contournables par
un simple mode apply. Examiner la cause et proposer un changement revu si le filtre ou
la couverture doit évoluer.

Les erreurs HTTP n'affichent pas le corps de réponse. Seuls réseau, 429 et 5xx sont retentés
(trois essais maximum, backoff et Retry-After respecté). Une attente demandée supérieure
à 120 secondes interrompt le travail plutôt que de marteler la source. Aucun changement
agressif de serveur Overpass. Un 401/403 exige de contrôler la configuration du secret ;
un 404 RPC exige de contrôler le déploiement de la migration.

Requêtes d'exploitation dans l'éditeur SQL (ne pas y coller de secret) :

```sql
select id, status, next_batch, processed, inserted, absent_candidates,
       started_at, updated_at, finished_at
from store_sync.runs order by started_at desc limit 10;
select run_id, expires_at, expires_at < now() as interrupted
from store_sync.lease;
select public.store_sync_health();
select r.id, s ->> 'code' as territory, s ->> 'count' as stores,
       s ->> 'rejected' as rejected, s ->> 'source_at' as source_at
from store_sync.runs as r
cross join lateral jsonb_array_elements(r.manifest -> 'sources') as s
where r.id = '<run UUID>';
```

Aucune rétention destructive du journal n'est activée ; sa croissance est à surveiller.
Les données des runs contiennent uniquement des informations publiques OSM et des compteurs.

## Mise en production et recette

1. PR relue, CI verte ; accord explicite du coordinateur avant fusion. Ne pas déployer de
   code de cette branche directement sur la base de production.
2. Après fusion : déployer la migration avec l'outil habituel Supabase, vérifier les droits
   des quatre RPC et la RLS du journal. Configurer la clé dédiée dans le secret Actions.
3. Capturer avant import les 365 UUID existants et les empreintes des données liées (visites,
   listes, arêtes, entrées, statistiques, instantanés, tâches de reconstruction). Garder
   cette vérification en mémoire ou hors dépôt avec accès restreint, sans données personnelles
   dans le compte rendu. Ne jamais suspendre/modifier les données métier pour faire le test.
4. Lancer `dry-run`, examiner les compteurs et les exclusions, puis `apply` avec `resume_run`
   du dry-run. La provenance du run est contrôlée : même workflow terminé sur main,
   jamais un artefact provenant d'une branche non revue. Vérifier les 35 territoires,
   les nouveaux/existants et les candidats absents.
5. Vérifier les UUID et données liés après import en tenant compte des écritures utilisateur
   et jobs graphes concurrents ; inspecter toute différence plutôt que l'attribuer à l'import.
   Vérifier proximité/recherche sur métropole, Corse et chacun des territoires habités ;
   contrôler aussi qu'aucun point étranger n'a franchi les limites.
6. Vérifier un run réel `succeeded`, `health.healthy=true`, workflow `active` et les deux cron
   sur la branche par défaut. Documenter les anomalies et les éventuelles zones sans commerce.
   L'existence du YAML sur une branche seule ne signifie jamais que la routine est activée.

L'ancien `scripts/import-osm-stores.ts` reste l'outil départemental historique/seed SQL.
Il ne constitue ni une synchronisation nationale ni le mécanisme de reprise de #157.

## Préparation vérifiée le 6 décembre 2026 (avant déploiement)

La production contient 365 identités OSM : 308 dans le 31 et 57 dans le 32 selon des
contours départementaux simplifiés (attribution indicative). L'instantané préparé contient
16 256 identités distinctes pour les 35 extractions, sans rejet ; il en partage 362 avec la
production et en ajoute 15 894. Les trois identités restantes sont conservées :

| Identité OSM | Ancien nom en base | Tag OSM courant constaté |
| --- | --- | --- |
| node/10821156226 | Auchan Supermarché | convenience (Intermarché Contact) |
| way/64547270 | E. Leclerc | outpost (E.Leclerc Drive) |
| way/455574355 | Carrefour Market | convenience |

Ce sont des changements de classification OSM, pas des preuves de fermeture. Avec cet
instantané et sans autre écriture concurrente, le total attendu après import serait donc
16 259 magasins conservés en base. Les compteurs de préparation ne prouvent pas que cet
import a eu lieu en production.

L'instantané a été appliqué intégralement sur la base **locale** (33 lots, statut succeeded,
health vert), puis rejoué sans nouvelle écriture. La migration, les RPC et le workflow ne
sont pas déployés/activés en production à ce stade. Le bilan de mise en production devra
être ajouté au ticket après revue, fusion autorisée et vérification réelle.
