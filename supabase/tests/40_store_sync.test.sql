begin;
\ir 00_helpers.psql
select plan(48);

select ok(not has_schema_privilege('authenticated', 'store_sync', 'USAGE'), 'journal privé');
select ok(not has_function_privilege('anon', 'public.store_sync_begin(text,text,uuid)', 'EXECUTE'), 'anon refusé');
select ok(not has_function_privilege('authenticated', 'public.store_sync_batch(uuid,uuid,integer,text)', 'EXECUTE'), 'client refusé');
select ok(has_function_privilege('service_role', 'public.store_sync_health()', 'EXECUTE'), 'health serveur');
select is_empty($$select relname from pg_class where relnamespace='store_sync'::regnamespace and relkind='r' and not relrowsecurity$$, 'RLS sur le journal');
select is((public.store_sync_health() ->> 'healthy')::boolean, false, 'aucun succès national initial');

grant usage on schema tests to service_role;

-- Helpers de sérialisation des appels : le serveur doit vérifier les octets reçus.
create function tests.begin_sync(p_manifest jsonb, p_owner uuid) returns jsonb
language sql set search_path = '' as $$
  select public.store_sync_begin(store_sync.payload_digest(p_manifest::text), p_manifest::text, p_owner);
$$;
create function tests.batch_sync(p_run uuid, p_owner uuid, p_batch integer, p_rows jsonb) returns integer
language sql set search_path = '' as $$
  select public.store_sync_batch(p_run, p_owner, p_batch, p_rows::text);
$$;
grant execute on function tests.begin_sync(jsonb, uuid), tests.batch_sync(uuid, uuid, integer, jsonb) to service_role;

-- Magasin existant avec toutes les familles de données à protéger.
select tests.create_user('sync@test.local') as user_id \gset
insert into public.stores (osm_type, osm_id, name, location, organic_aisle)
values ('node', 999999999991, 'Ancien nom', 'SRID=4326;POINT(1 43)', true) returning id as store_id \gset
insert into public.lists (owner_id, name) values (:'user_id', 'Liste préservée') returning id as list_id \gset
insert into public.list_items (list_id,label) values (:'list_id','Pain préservé');
insert into public.visits (user_id, store_id, list_id, list_was_sorted)
values (:'user_id', :'store_id', :'list_id', false);
insert into public.store_stats (store_id, visits_count, confidence) values (:'store_id', 7, 0.7);
insert into public.store_entries (store_id, product_id, weight, observations, last_seen_at)
select :'store_id', id, 3.5, 2, now() from public.products order by id limit 1;
insert into public.store_edges (store_id, product_a, product_b, weight, observations, last_seen_at)
select :'store_id', min(id::text)::uuid, max(id::text)::uuid, 4.5, 3, now() from public.products;
insert into public.store_graph_snapshots
(store_id, snapshot_version, algo_version, generated_at, checked_at, etag, payload, payload_bytes)
values (:'store_id', 1, 1, now(), now(), 'preserved', '{"test":true}', 13);
create temp table before_data as
select 'visits' as name, jsonb_agg(to_jsonb(t)) as data from public.visits as t where store_id=:'store_id'
union all select 'lists', jsonb_agg(to_jsonb(t)) from public.lists as t where id=:'list_id'
union all select 'list_items', jsonb_agg(to_jsonb(t)) from public.list_items as t where list_id=:'list_id'
union all select 'list_members', jsonb_agg(to_jsonb(t)) from public.list_members as t where list_id=:'list_id'
union all select 'stats', jsonb_agg(to_jsonb(t)) from public.store_stats as t where store_id=:'store_id'
union all select 'edges', jsonb_agg(to_jsonb(t)) from public.store_edges as t where store_id=:'store_id'
union all select 'entries', jsonb_agg(to_jsonb(t)) from public.store_entries as t where store_id=:'store_id'
union all select 'snapshots', jsonb_agg(to_jsonb(t)) from public.store_graph_snapshots as t where store_id=:'store_id';

create temp table fixture as select
  jsonb_build_array(jsonb_build_object('osm_type','node','osm_id',999999999991,'name','Nouveau nom',
    'lat',43,'lng',1,'territory','corse','source_at',to_char(now(), 'YYYY-MM-DD"T"HH24:MI:SS"Z"'))) as rows,
  gen_random_uuid() as owner;
alter table fixture add column manifest jsonb;
update fixture set manifest=jsonb_build_object('version',1,
  'sources',jsonb_build_array(jsonb_build_object('code','corse','count',1,'rejected',0,
    'source_at', rows->0->>'source_at','empty_verified',false)),
  'batches',jsonb_build_array(jsonb_build_object('count',1,'sha256',store_sync.payload_digest(rows::text)))) where manifest is null;
select throws_ok(format('select tests.begin_sync(%L,%L)',
  jsonb_set(manifest,'{batches,0}','{"count":1}'::jsonb),owner),
  '22023','manifest_count_mismatch','empreinte de lot absente refusée (NULL-safe)') from fixture;
select throws_ok(format('select tests.begin_sync(%L,%L)',
  jsonb_set(jsonb_set(manifest,'{sources,0,count}','0'),'{sources}',
    jsonb_build_array(jsonb_set(manifest->'sources'->0,'{count}','0'),
      jsonb_set(manifest->'sources'->0,'{code}','"guadeloupe"'))),owner),
  '22023','unsafe_source','territoire vide inattendu refusé avec total cohérent') from fixture;
select tests.begin_sync(manifest, owner)->>'id' as run_id from fixture \gset
select is((select next_batch from store_sync.runs where id=:'run_id'),0,'checkpoint initial');
select throws_ok(format('select tests.begin_sync(%L,%L)',manifest,gen_random_uuid()),
  '55P03','sync_busy','concurrence refusée') from fixture;
select throws_ok(format('select public.store_sync_finish(%L,%L)',:'run_id',owner),
  '22023','incomplete_run','fin prématurée refusée') from fixture;
select throws_ok(format('select tests.batch_sync(%L,%L,1,%L)',:'run_id',owner,rows),
  '22023','batch_out_of_order','ordre de lots contrôlé') from fixture;
select throws_ok(format('select tests.batch_sync(%L,%L,0,%L)',:'run_id',owner,
    jsonb_set(rows,'{0,lat}','91')), '22023','batch_digest_mismatch','lot différent du manifeste refusé') from fixture;
select throws_ok(format('select tests.batch_sync(%L,%L,0,%L)',:'run_id',owner,
    jsonb_set(rows,'{0,name}','"Nouveau nom altéré"')), '22023','batch_digest_mismatch','premier lot de même taille altéré refusé') from fixture;
select throws_ok(format('select tests.begin_sync(%L,%L)',manifest || '{"note":"autre run"}'::jsonb,owner),
  '55P03','sync_busy','même propriétaire ne peut détourner un bail actif vers un autre run') from fixture;
select is((select next_batch from store_sync.runs where id=:'run_id'),0,'échec sans checkpoint');
select is((select name from public.stores where id=:'store_id'),'Ancien nom','échec sans écriture partielle');

-- Appel avec les vrais privilèges du serveur ; aucune fonction SECURITY DEFINER.
grant select on fixture to service_role;
set local role service_role;
select is((select tests.batch_sync(:'run_id',owner,0,rows) from fixture),1,'lot et checkpoint atomiques');
select is((select tests.batch_sync(:'run_id',owner,0,rows) from fixture),1,'réponse perdue : replay identique');
reset role;
select throws_ok(format('select tests.batch_sync(%L,%L,0,%L)',:'run_id',owner,
    jsonb_set(rows,'{0,name}','"Altéré"')), '22023','batch_digest_mismatch','replay modifié refusé') from fixture;
select is((select id from public.stores where osm_id=999999999991),:'store_id'::uuid,'UUID préservé');
select is((select organic_aisle from public.stores where id=:'store_id'),true,'rayon bio préservé');
select is((select name from public.stores where id=:'store_id'),'Nouveau nom','métadonnées OSM actualisées');
select is((select processed from store_sync.runs where id=:'run_id'),1,'replay non recompté');

-- Une interruption libère le travail à échéance du bail, sans perdre le checkpoint.
update store_sync.lease set expires_at=now()-interval '1 second';
update fixture set owner=gen_random_uuid() where owner is not null;
select is((select tests.begin_sync(manifest,owner)->>'next_batch' from fixture),'1','reprise après expiration du bail');
select is((select public.store_sync_finish(:'run_id',owner)->>'status' from fixture),'partial','Corse seule jamais succès national');
select is((select public.store_sync_finish(:'run_id',owner)->>'status' from fixture),'partial','fin idempotente');
select is((public.store_sync_health()->>'healthy')::boolean,false,'partiel ne rend pas le health vert');
select is((select tests.begin_sync(manifest,owner)->>'status' from fixture),'partial','instantané déjà appliqué reconnu');

create temp table after_data as
select 'visits' as name, jsonb_agg(to_jsonb(t)) as data from public.visits as t where store_id=:'store_id'
union all select 'lists', jsonb_agg(to_jsonb(t)) from public.lists as t where id=:'list_id'
union all select 'list_items', jsonb_agg(to_jsonb(t)) from public.list_items as t where list_id=:'list_id'
union all select 'list_members', jsonb_agg(to_jsonb(t)) from public.list_members as t where list_id=:'list_id'
union all select 'stats', jsonb_agg(to_jsonb(t)) from public.store_stats as t where store_id=:'store_id'
union all select 'edges', jsonb_agg(to_jsonb(t)) from public.store_edges as t where store_id=:'store_id'
union all select 'entries', jsonb_agg(to_jsonb(t)) from public.store_entries as t where store_id=:'store_id'
union all select 'snapshots', jsonb_agg(to_jsonb(t)) from public.store_graph_snapshots as t where store_id=:'store_id';
select results_eq('select * from before_data order by name','select * from after_data order by name','listes/visites/graphes strictement inchangés');
select throws_ok(format('select tests.begin_sync(%L,%L)',
  jsonb_set(manifest,'{sources,0,source_at}','"2000-01-01T00:00:00Z"'),owner),
  '22023','unsafe_source','source périmée refusée') from fixture;
select throws_ok(format('select tests.begin_sync(%L,%L)',
  jsonb_set(manifest,'{sources,0,rejected}','1'),owner),
  '22023','unsafe_source','rejets interdisent la validation du territoire') from fixture;
select throws_ok(format('select tests.begin_sync(%L,%L)',
  jsonb_set(manifest,'{sources,0,count}','0'),owner),
  '22023','manifest_count_mismatch','compteurs incohérents refusés avant écriture') from fixture;
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',store_sync.payload_digest(manifest::text),
  jsonb_set(manifest,'{extra}','true'),owner),
  '22023','manifest_digest_mismatch','même empreinte ne peut désigner deux manifestes') from fixture;
-- Baisse significative refusée même si le client oublie le contrôle.
update store_sync.runs set manifest=jsonb_set(manifest,'{sources,0,count}','10') where id=:'run_id';
select throws_ok(format('select tests.begin_sync(%L,%L)',manifest,owner),
  '22023','source_volume_drop','baisse supérieure à 20 % refusée') from fixture;
update store_sync.runs set manifest=jsonb_set(manifest,'{sources,0,count}','1') where id=:'run_id';
-- Un instantané ancien repris ne remplace jamais une mise à jour plus récente.
update public.stores set name='Plus récent', osm_seen_at=now()+interval '1 minute' where id=:'store_id';
select tests.begin_sync(manifest || '{"note":"réapplication"}'::jsonb,owner)->>'id' as second_run from fixture \gset
select is((select tests.batch_sync(:'second_run',owner,0,rows) from fixture),1,'réapplication idempotente');
select is((select inserted from store_sync.runs where id=:'second_run'),0,'aucun nouvel UUID au second import');
select is((select name from public.stores where id=:'store_id'),'Plus récent','instantané plus récent préservé');
select public.store_sync_finish(:'second_run',owner) from fixture;
update public.stores set name='Nouveau nom' where id=:'store_id';
update public.stores set osm_seen_at=now()-interval '100 days' where id=:'store_id';
select isnt_empty($$select * from public.nearby_stores(43,1) where name='Nouveau nom'$$,'panne de source : proximité conservée');
select isnt_empty($$select * from public.search_stores('Nouveau nom')$$,'panne de source : recherche conservée');

-- Un total global correct ne suffit pas : chaque territoire a son propre budget.
create temp table quota_fixture as select
  rows || jsonb_set(rows,'{0,osm_id}','999999999992') as rows, owner,
  jsonb_set(manifest,'{sources}',(manifest->'sources') ||
    jsonb_set(manifest->'sources'->0,'{code}','"guadeloupe"')) as manifest
from fixture;
update quota_fixture set manifest=jsonb_set(manifest,'{batches}',
  jsonb_build_array(jsonb_build_object('count',2,'sha256',store_sync.payload_digest(rows::text)))) where owner is not null;
select tests.begin_sync(manifest,owner)->>'id' as quota_run from quota_fixture \gset
select throws_ok(format('select tests.batch_sync(%L,%L,0,%L)',:'quota_run',owner,rows),
  '22023','source_count_mismatch','un lot ne peut remplacer le territoire manquant par un autre') from quota_fixture;
select is((select next_batch from store_sync.runs where id=:'quota_run'),0,'quota invalide sans checkpoint');
select is_empty($$select id from public.stores where osm_id=999999999992$$,'quota invalide sans nouveau magasin');
update store_sync.lease set expires_at=now()-interval '1 second' where singleton;

-- La même identité dans deux lots ne vaut pas deux magasins couverts.
create temp table duplicate_fixture as select rows, owner,
  jsonb_set(jsonb_set(manifest,'{sources,0,count}','2'),'{batches}',
    jsonb_build_array(jsonb_build_object('count',1,'sha256',store_sync.payload_digest(rows::text)),
                      jsonb_build_object('count',1,'sha256',store_sync.payload_digest(rows::text)))) as manifest
from fixture;
select tests.begin_sync(manifest,owner)->>'id' as duplicate_run from duplicate_fixture \gset
select is((select tests.batch_sync(:'duplicate_run',owner,0,rows) from duplicate_fixture),1,'première identité confirmée');
select throws_ok(format('select tests.batch_sync(%L,%L,1,%L)',:'duplicate_run',owner,rows),
  '22023','duplicate_store_identity','identité dupliquée dans un autre lot refusée') from duplicate_fixture;
select is((select next_batch from store_sync.runs where id=:'duplicate_run'),1,'doublon sans avancement du checkpoint');

update store_sync.lease set expires_at=now()-interval '1 second' where singleton;
-- Une string à zéro initial ne doit pas compter comme une autre identité bigint.
create temp table alternate_fixture as select
  jsonb_set(rows,'{0,osm_id}','"0999999999991"') as rows, owner,
  jsonb_set(manifest,'{batches}',jsonb_build_array(
    jsonb_build_object('count',1,'sha256',store_sync.payload_digest(rows::text)),
    jsonb_build_object('count',1,'sha256',store_sync.payload_digest(jsonb_set(rows,'{0,osm_id}','"0999999999991"')::text))
  )) as manifest
from duplicate_fixture;
select tests.begin_sync(manifest,owner)->>'id' as alternate_run from alternate_fixture \gset
select tests.batch_sync(:'alternate_run',owner,0,rows) from fixture;
select throws_ok(format('select tests.batch_sync(%L,%L,1,%L)',:'alternate_run',owner,rows),
  '22023','invalid_store','représentation string alternative d’une identité refusée') from alternate_fixture;
select is((select next_batch from store_sync.runs where id=:'alternate_run'),1,'identité alternative sans avancement du checkpoint');

select * from finish();
rollback;
