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
Les relations des frontières outre-mer (13, par code ISO) sont inscrites dans `sync.py`
(`BOUNDARY_RELATIONS`, relevées dans les instantanés réussis des 6 et 7 décembre 2026) : la
préparation ne dépend plus d'une requête Overpass commune à tous ces territoires.
`prepare --verify-boundaries` les recoupe avec Overpass (code ISO, niveau administratif le plus
élevé, unique) et échoue en cas de divergence ; l'échec de cette requête est mémorisé, jamais
répété par territoire. Les composants imbriqués d'un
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

La préparation est un dry-run sans identifiant Supabase. Elle télécharge les PBF Geofabrik datés
de deux jours avant la date UTC courante, deux à la fois au plus (service gratuit), compare leur
MD5 publié et calcule le SHA-256 ; elle interroge ensuite les cinq petits territoires Overpass,
un par un. Pyosmium filtre les magasins et leurs références en streaming avant de construire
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

Par défaut un seul territoire en échec suffit à refuser l'instantané. Le workflow passe
`--max-missing 3` à `prepare` et à `apply` : jusqu'à trois extraits Geofabrik peuvent manquer, et
les cinq petits territoires Overpass peuvent tous manquer (une panne d'Overpass ne bloque pas les
trente autres ; ce plafond Overpass n'est pas réglable). Les territoires manquants gardent leurs magasins tels quels (l'import n'écrit que des insertions et mises à jour, jamais
de fermeture ni de suppression), les autres sont importés, `finish` termine en `partial`, et
l'étape « Signaler les territoires non mis à jour » fait échouer la run exprès, avec la liste.
Au-delà de trois extraits Geofabrik manquants, `prepare` échoue et `apply` refuse avant tout
appel, mais la liste est quand même signalée. Un échec propre à un territoire (y compris une erreur imprévue : code stable
`extraction_invalid`, `network_error`, `io_error`, `geometry_error` ou `unexpected_error`, sans
message du serveur) ne fait pas échouer les autres ; disque plein, disque en lecture seule et
mémoire épuisée restent fatals. Un budget de temps de préparation (`--budget-minutes`, 150 par
défaut) marque `time_budget_exceeded` les territoires non commencés au-delà. Une échéance dure
(`--hard-deadline-minutes`, 200 par défaut, pour un job de 240) borne aussi les territoires déjà
commencés : requêtes, nouvelles tentatives, attentes (Retry-After compris), téléchargements et
retéléchargements s'y arrêtent avec `deadline_exceeded`, ce qui laisse le temps d'appliquer, d'archiver
et de signaler. Un disque plein pendant un téléchargement est fatal, jamais traité comme une panne
réseau.

Si `apply` échoue en route, les lots déjà confirmés par le serveur restent écrits (insertions et
mises à jour seulement) : la run dit « Import interrompu » ; relancer en mode `apply` avec
`resume_run` pour terminer avec le même manifeste.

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
  Timeout 240 minutes (préparation limitée à 150 minutes, voir plus haut) ; artefacts conservés
  30 jours. Une reprise doit intervenir tant que
  les sources ont moins de sept jours, sinon préparer un nouvel instantané.

Créer l’Environment **`stores-production`**, limité par une règle GitHub externe au YAML à la
seule branche **`main`**, puis y configurer **`STORES_SYNC_SECRET_KEY`**. Ne jamais placer ce
secret au niveau du dépôt : un workflow modifié sur une autre branche pourrait alors le lire.
Aucun reviewer ni délai par exécution n’est nécessaire : l’accord porte sur la fusion du code,
puis la routine doit rester autonome. Une référence `environment:` dans le YAML ne suffit pas
à créer la restriction ; sans provisionnement, GitHub peut créer un Environment non protégé.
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
transaction. Les RPC reçoivent le JSON canonique sous forme de texte et recalculent son
SHA-256 avant parsing/upsert : aucune divergence de sérialisation des flottants ou d’Unicode
entre Python et JSONB. Les empreintes du manifeste et de chaque lot sont vérifiées côté
serveur, y compris si elles sont absentes/NULL. Les identités OSM doivent être des entiers
JSON positifs sûrs ; les strings numériques et doublons inter-lots sont refusés.
Un replay identique n'écrit ni ne recompte ; un replay altéré est refusé.
`store_sync.lease` sérialise les écritures et expire après 15 minutes sans lot confirmé.
Un replay d’un ancien run déjà terminé reste soumis aux contrôles client de fraîcheur et
aux garde-fous courants de baseline. Après une forte croissance de celle-ci, il peut être refusé
alors que le run historique est déjà terminé ; cela ne réécrit rien et ne renouvelle pas son
`finished_at` ni le health. Consulter alors le run historique au lieu de conclure à son échec.
Après un crash, attendre cette expiration puis relancer avec le même artefact. Aucun
checkpoint local à retrouver ou à modifier à la main.

Un run `running` dont le bail a expiré est interrompu, pas un succès. `partial` signifie
que tous les lots du manifeste partiel sont confirmés ; cela ne rafraîchit pas le health
national. `succeeded` exige les 35 codes de territoire attendus, la fin des lots et des
compteurs cohérents **pour chaque source**. La baseline de volume est lue sous le même verrou
global que le bail ; `finish` prend ce verrou puis relit le checkpoint du run. Deux tests
multi-sessions PostgreSQL vérifient ces attentes avec des commits concurrents réels. Les refus (source >7 jours, rejets, baisse >20 % par rapport à la
précédente extraction réussie, territoire vide inattendu) ne sont pas contournables par
un simple mode apply. Examiner la cause et proposer un changement revu si le filtre ou
la couverture doit évoluer.

Les erreurs HTTP n'affichent pas le corps de réponse. Seuls réseau, 429 et 5xx sont retentés
(trois essais par défaut, cinq pour Geofabrik, six pour Overpass ; attente croissante de 5 à
80 s et Retry-After respecté, la pause étant partagée entre les téléchargements parallèles et
relue après chaque attente). Une attente demandée supérieure à 120 secondes (600 pour Geofabrik)
interrompt le travail plutôt que de marteler la source. Une somme MD5 en désaccord est relue puis
le fichier et sa somme sont retéléchargés (trois essais) avant refus. Aucun changement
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
L’instantané actuel représente environ 3 Mo de JSON normalisé, soit un ordre de grandeur de
150 Mo/an avant compression JSONB et surcoût des index si chaque semaine est conservée.
Une future rétention devra garder les manifestes/checkpoints utiles et ne toucher aucun magasin.

La reprise Actions avec `resume_run` importe le snapshot existant tel quel. Si sa préparation
était partielle, elle ne télécharge pas les territoires manquants et ne peut pas produire un
succès national. Relancer un dry-run complet ; pour réutiliser les fichiers normalisés déjà
validés, télécharger l’artefact dans `snapshot/` puis exécuter `prepare --output snapshot` depuis
le code main relu : cela produit un **nouveau** manifeste, distinct de la reprise immuable.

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

## Commandes après accord de fusion (non exécutées avant cet accord)

Exécuter depuis un checkout propre de `main` contenant la PR fusionnée et relue.
Ne pas appliquer directement le SQL de la branche. Les seules valeurs à remplacer ci-dessous
sont les ID de runs, connus seulement lors du déclenchement. Les commandes ont été vérifiées
contre les aides CLI et la documentation ; les opérations de production restent à exécuter.

### 1. Migration, sans seeds ni changements Vault

```sh
set +x
set -a
. "$HOME/.config/parcourses/supabase.env"
set +a
test "$SUPABASE_PROJECT_REF" = wqqnehsbepwpsjfvdpuh
supabase db push --project-ref wqqnehsbepwpsjfvdpuh --skip-vault --dry-run
```

La prévisualisation doit annoncer seulement `20261206100028_france_stores_sync.sql`.
Si d’autres migrations sont présentes, arrêter et les faire examiner. Après ce contrôle :

```sh
supabase db push --project-ref wqqnehsbepwpsjfvdpuh --skip-vault --yes
supabase db query --project-ref wqqnehsbepwpsjfvdpuh \
  "select proname,pg_get_function_identity_arguments(oid),prosecdef from pg_proc where pronamespace='public'::regnamespace and proname like 'store_sync_%';"
supabase db query --project-ref wqqnehsbepwpsjfvdpuh \
  "select relname,relrowsecurity from pg_class where relnamespace='store_sync'::regnamespace and relkind='r';"
```

Les quatre RPC sont invoker (`prosecdef=false`) ; `begin` et `batch` doivent avoir les nouveaux
arguments texte, sans ancienne surcharge JSONB. La production n’a encore jamais eu la migration,
mais une pile de développement ayant chargé une ancienne version doit être reconstruite.

### 2. Environment main-only puis secret

```sh
gh api --method PUT repos/hadrienl/Parcourses/environments/stores-production \
  --input - <<'JSON'
{"wait_timer":0,"reviewers":[],"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}
JSON
gh api --method POST repos/hadrienl/Parcourses/environments/stores-production/deployment-branch-policies \
  -f name=main -f type=branch
gh api repos/hadrienl/Parcourses/environments/stores-production \
  --jq '{name,deployment_branch_policy,protection_rules}'
gh api repos/hadrienl/Parcourses/environments/stores-production/deployment-branch-policies \
  --jq '.branch_policies'
```

Vérifier **avant tout secret** : politique personnalisée activée, une seule règle `main`
de type `branch`, aucun wildcard ni tag autorisé, aucun reviewer/délai bloquant la routine.
La création d’une règle existante peut retourner une redirection 303 : relire alors les règles,
ne pas en déduire une protection correcte sans inspection. Une règle de déploiement main-only
ne protège pas elle-même la branche main contre les pushes directs : la discipline de revue
et l’accord du coordinateur restent nécessaires (main n’avait pas de branch protection au
moment de cette revue, aucune configuration de branche n’a été modifiée ici).

Créer une clé Supabase secrète **nommée `stores_sync`** dans Settings → API Keys (aucune
rotation de clé existante), puis utiliser la saisie masquée de `gh`, jamais un argument `--body` :

```sh
gh secret set STORES_SYNC_SECRET_KEY --env stores-production --repo hadrienl/Parcourses
gh secret list --env stores-production --repo hadrienl/Parcourses
gh secret list --repo hadrienl/Parcourses
```

Le dernier résultat ne doit contenir **aucun secret de dépôt homonyme**. S’il en existe un,
le retirer après avoir vérifié que la clé d’Environment est configurée :

```sh
gh secret delete STORES_SYNC_SECRET_KEY --repo hadrienl/Parcourses
```

Ne jamais importer le PAT de gestion, le mot de passe DB ni le fichier `supabase.env` dans GitHub.
La clé `stores_sync` reste une clé service_role à large portée ; l’Environment restreint les
branches pouvant y accéder, pas les privilèges SQL de cette clé. La création de clé et le
provisionnement de l’Environment n’ont pas été exercés dans cette revue.

### 3. Activer, préparer, importer, contrôler

```sh
gh workflow enable stores-sync.yml --repo hadrienl/Parcourses
gh api repos/hadrienl/Parcourses/actions/workflows/stores-sync.yml --jq '{id,path,state}'
gh workflow view stores-sync.yml --repo hadrienl/Parcourses --ref main --yaml
gh workflow run stores-sync.yml --repo hadrienl/Parcourses --ref main -f mode=dry-run
```

Le workflow doit être `active` et le YAML main doit contenir les deux cron et
`environment: stores-production`. L’URL du lancement manuel donne `ID_DRY_RUN` ; conserver
cet ID précis (ne pas choisir arbitrairement « le dernier run »). Puis :

```sh
gh run watch ID_DRY_RUN --repo hadrienl/Parcourses --exit-status --interval 30
gh run download ID_DRY_RUN --repo hadrienl/Parcourses --name stores-snapshot --dir snapshot/review-ID_DRY_RUN
```

Si une source a échoué, conserver le run et reprendre sa préparation :

```sh
gh workflow run stores-sync.yml --repo hadrienl/Parcourses --ref main \
  -f mode=dry-run -f resume_run=ID_DRY_RUN
```

Ce nouveau dry-run revalide les sources fraîches de l’artefact et ne réextrait que les sources
manquantes ou invalides. Conserver son **nouvel ID** après succès pour l’application.
Une reprise en `mode=apply` conserve au contraire l’instantané immuable sans extraction.
**N’appliquer que le nouvel artefact complet :** les RPC autorisent un import partiel et peuvent
en écrire les lots ; `finish` le marque ensuite `partial` : le CLI n'échoue que si `--max-missing`
est dépassé ou absent, et la run Actions est rouge dans tous les cas, sans renouveler le succès
national. La base ne constitue donc pas un refus avant écriture d’un mauvais ID.
Ne jamais fabriquer une source vide pour contourner une panne.

Examiner `snapshot/review-ID_DRY_RUN/preparation.json` et les 35 sources du manifeste, les compteurs/rejets,
les échantillons et les UUID/empreintes pré-import décrits dans la recette ci-dessus. Après ce
contrôle de sûreté de l’instantané, l’import autorisé réutilise exactement cet artefact :

```sh
gh workflow run stores-sync.yml --repo hadrienl/Parcourses --ref main \
  -f mode=apply -f resume_run=ID_DRY_RUN
gh run watch ID_APPLY --repo hadrienl/Parcourses --exit-status --interval 30
gh workflow run stores-sync.yml --repo hadrienl/Parcourses --ref main -f mode=health
gh run watch ID_HEALTH --repo hadrienl/Parcourses --exit-status --interval 30
supabase db query --project-ref wqqnehsbepwpsjfvdpuh "select public.store_sync_health();"
supabase db query --project-ref wqqnehsbepwpsjfvdpuh \
  "select id,status,processed,inserted,absent_candidates,finished_at from store_sync.runs order by started_at desc limit 5;"
supabase db query --project-ref wqqnehsbepwpsjfvdpuh "select count(*) as stores from public.stores;"
```

`ID_APPLY` et `ID_HEALTH` viennent de leurs URL respectives. Attendre `succeeded`,
`healthy=true`, la recette de préservation/proximité et le workflow `active` avant de conclure
à l’activation. Les cron sont lundi 02:17 UTC et quotidien 09:47 UTC ; un déclenchement manuel
réussi prouve le chemin de traitement, pas encore l’exécution du premier lundi. Le premier
run `event=schedule` devra ensuite être contrôlé dans Actions.

Sources : [règles d’Environment GitHub](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/manage-environments),
[politiques de branche](https://docs.github.com/en/rest/deployments/branch-policies),
[clés Supabase nommées](https://supabase.com/docs/guides/getting-started/migrating-to-new-api-keys).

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
