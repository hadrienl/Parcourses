begin;
\ir 00_helpers.psql
select plan(36);

select ok(not has_schema_privilege('authenticated', 'store_sync', 'USAGE'), 'journal privé');
select ok(not has_function_privilege('anon', 'public.store_sync_begin(text,jsonb,uuid)', 'EXECUTE'), 'anon refusé');
select ok(not has_function_privilege('authenticated', 'public.store_sync_batch(uuid,uuid,integer,jsonb)', 'EXECUTE'), 'client refusé');
select ok(has_function_privilege('service_role', 'public.store_sync_health()', 'EXECUTE'), 'health serveur');
select is_empty($$select relname from pg_class where relnamespace='store_sync'::regnamespace and relkind='r' and not relrowsecurity$$, 'RLS sur le journal');
select is((public.store_sync_health() ->> 'healthy')::boolean, false, 'aucun succès national initial');

-- Magasin existant avec toutes les familles de données à protéger.
select tests.create_user('sync@test.local') as user_id \gset
insert into public.stores (osm_type, osm_id, name, location, organic_aisle)
values ('node', 999999999991, 'Ancien nom', 'SRID=4326;POINT(1 43)', true) returning id as store_id \gset
insert into public.lists (owner_id, name) values (:'user_id', 'Liste préservée') returning id as list_id \gset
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
  'batches','[{"count":1}]'::jsonb) where manifest is null;
select public.store_sync_begin(repeat('a',64), manifest, owner)->>'id' as run_id from fixture \gset
select is((select next_batch from store_sync.runs where id=:'run_id'),0,'checkpoint initial');
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('b',64),manifest,gen_random_uuid()),
  '55P03','sync_busy','concurrence refusée') from fixture;
select throws_ok(format('select public.store_sync_finish(%L,%L)',:'run_id',owner),
  '22023','incomplete_run','fin prématurée refusée') from fixture;
select throws_ok(format('select public.store_sync_batch(%L,%L,1,%L)',:'run_id',owner,rows),
  '22023','batch_out_of_order','ordre de lots contrôlé') from fixture;
select throws_ok(format('select public.store_sync_batch(%L,%L,0,%L)',:'run_id',owner,
    jsonb_set(rows,'{0,lat}','91')), '22023','invalid_store','lot invalide refusé') from fixture;
select is((select next_batch from store_sync.runs where id=:'run_id'),0,'échec sans checkpoint');
select is((select name from public.stores where id=:'store_id'),'Ancien nom','échec sans écriture partielle');

-- Appel avec les vrais privilèges du serveur ; aucune fonction SECURITY DEFINER.
grant select on fixture to service_role;
set local role service_role;
select is((select public.store_sync_batch(:'run_id',owner,0,rows) from fixture),1,'lot et checkpoint atomiques');
select is((select public.store_sync_batch(:'run_id',owner,0,rows) from fixture),1,'réponse perdue : replay identique');
reset role;
select throws_ok(format('select public.store_sync_batch(%L,%L,0,%L)',:'run_id',owner,
    jsonb_set(rows,'{0,name}','"Altéré"')), '22023','batch_changed','replay modifié refusé') from fixture;
select is((select id from public.stores where osm_id=999999999991),:'store_id'::uuid,'UUID préservé');
select is((select organic_aisle from public.stores where id=:'store_id'),true,'rayon bio préservé');
select is((select name from public.stores where id=:'store_id'),'Nouveau nom','métadonnées OSM actualisées');
select is((select processed from store_sync.runs where id=:'run_id'),1,'replay non recompté');

-- Une interruption libère le travail à échéance du bail, sans perdre le checkpoint.
update store_sync.lease set expires_at=now()-interval '1 second';
update fixture set owner=gen_random_uuid() where owner is not null;
select is((select public.store_sync_begin(repeat('a',64),manifest,owner)->>'next_batch' from fixture),'1','reprise après expiration du bail');
select is((select public.store_sync_finish(:'run_id',owner)->>'status' from fixture),'partial','Corse seule jamais succès national');
select is((select public.store_sync_finish(:'run_id',owner)->>'status' from fixture),'partial','fin idempotente');
select is((public.store_sync_health()->>'healthy')::boolean,false,'partiel ne rend pas le health vert');
select is((select public.store_sync_begin(repeat('a',64),manifest,owner)->>'status' from fixture),'partial','instantané déjà appliqué reconnu');

create temp table after_data as
select 'visits' as name, jsonb_agg(to_jsonb(t)) as data from public.visits as t where store_id=:'store_id'
union all select 'lists', jsonb_agg(to_jsonb(t)) from public.lists as t where id=:'list_id'
union all select 'stats', jsonb_agg(to_jsonb(t)) from public.store_stats as t where store_id=:'store_id'
union all select 'edges', jsonb_agg(to_jsonb(t)) from public.store_edges as t where store_id=:'store_id'
union all select 'entries', jsonb_agg(to_jsonb(t)) from public.store_entries as t where store_id=:'store_id'
union all select 'snapshots', jsonb_agg(to_jsonb(t)) from public.store_graph_snapshots as t where store_id=:'store_id';
select results_eq('select * from before_data order by name','select * from after_data order by name','listes/visites/graphes strictement inchangés');
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('b',64),
  jsonb_set(manifest,'{sources,0,source_at}','"2000-01-01T00:00:00Z"'),owner),
  '22023','unsafe_source','source périmée refusée') from fixture;
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('b',64),
  jsonb_set(manifest,'{sources,0,rejected}','1'),owner),
  '22023','unsafe_source','rejets interdisent la validation du territoire') from fixture;
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('b',64),
  jsonb_set(manifest,'{sources,0,count}','0'),owner),
  '22023','unsafe_source','zéro inattendu refusé') from fixture;
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('a',64),
  jsonb_set(manifest,'{extra}','true'),owner),
  '22023','manifest_changed','même empreinte ne peut désigner deux manifestes') from fixture;
-- Baisse significative refusée même si le client oublie le contrôle.
update store_sync.runs set manifest=jsonb_set(manifest,'{sources,0,count}','10') where id=:'run_id';
select throws_ok(format('select public.store_sync_begin(%L,%L,%L)',repeat('b',64),manifest,owner),
  '22023','source_volume_drop','baisse supérieure à 20 % refusée') from fixture;
update store_sync.runs set manifest=jsonb_set(manifest,'{sources,0,count}','1') where id=:'run_id';
-- Un instantané ancien repris ne remplace jamais une mise à jour plus récente.
update public.stores set name='Plus récent', osm_seen_at=now()+interval '1 minute' where id=:'store_id';
select public.store_sync_begin(repeat('c',64),manifest,owner)->>'id' as second_run from fixture \gset
select is((select public.store_sync_batch(:'second_run',owner,0,rows) from fixture),1,'réapplication idempotente');
select is((select inserted from store_sync.runs where id=:'second_run'),0,'aucun nouvel UUID au second import');
select is((select name from public.stores where id=:'store_id'),'Plus récent','instantané plus récent préservé');
select public.store_sync_finish(:'second_run',owner) from fixture;
update public.stores set name='Nouveau nom' where id=:'store_id';
update public.stores set osm_seen_at=now()-interval '100 days' where id=:'store_id';
select isnt_empty($$select * from public.nearby_stores(43,1) where name='Nouveau nom'$$,'panne de source : proximité conservée');
select isnt_empty($$select * from public.search_stores('Nouveau nom')$$,'panne de source : recherche conservée');

select * from finish();
rollback;
