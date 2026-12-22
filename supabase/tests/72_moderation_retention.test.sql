-- Rétention des signalements à un an (#315) : signalements, lot en attente qui en garde une copie, lots notés.
begin;
\ir 00_helpers.psql
select plan(17);

select ok(not has_function_privilege('anon', 'moderation.purge_reports(timestamptz)', 'EXECUTE'),
  'purge non exécutable par anon');
select ok(not has_function_privilege('authenticated', 'moderation.purge_reports(timestamptz)', 'EXECUTE'),
  'purge non exécutable par authenticated');
select ok(not has_function_privilege('service_role', 'moderation.purge_reports(timestamptz)', 'EXECUTE'),
  'purge non exécutable par service_role');
select is((select proconfig from pg_proc where oid = 'moderation.purge_reports(timestamptz)'::regprocedure),
  array['search_path=""'], 'search_path vide');
select is((select schedule || ' ' || command || ' ' || username from cron.job where jobname = 'moderation-reports-purge'),
  '57 4 * * * select moderation.purge_reports() postgres', 'purge planifiée chaque nuit, sous postgres');

delete from moderation.digest_batches;
delete from moderation.reports;
select tests.create_user('alice@m315.test') as a \gset
select tests.create_user('bruno@m315.test') as b \gset

-- Un an pile (ouvert), plus d'un an (clos), un an moins une seconde (ouvert), aujourd'hui (clos).
insert into moderation.reports
  (id, created_at, reporter_id, kind, target_id, reported_user_id, snapshot, notified_at, resolved_at, resolution)
values
  ('00000000-0000-4000-8000-000000315001', now() - interval '1 year', :'a', 'member', :'b', :'b',
   '{"display_name": "Bruno"}', null, null, null),
  ('00000000-0000-4000-8000-000000315002', now() - interval '14 months', null, 'list', gen_random_uuid(), :'b',
   '{"name": "Vieille liste"}', now() - interval '14 months', now(), 'removed'),
  ('00000000-0000-4000-8000-000000315003', now() - interval '1 year' + interval '1 second', :'a', 'list',
   gen_random_uuid(), :'b', '{"name": "Liste récente"}', null, null, null),
  ('00000000-0000-4000-8000-000000315004', now(), :'a', 'list', gen_random_uuid(), :'b', '{"name": "Liste du jour"}',
   now(), now(), 'dismissed');

-- Lot jamais noté envoyé : il garde une copie des deux signalements ouverts. Lots notés : 31 et 29 jours.
select (public.moderation_digest() ->> 'batch_id')::uuid as pending \gset
select is((select cardinality(report_ids) from moderation.digest_batches where id = :'pending'), 2,
  'lot en attente : les deux signalements ouverts');
insert into moderation.digest_batches (id, created_at, report_ids, sent_at) values
  ('00000000-0000-4000-8000-000000315031', now() - interval '31 days',
   array['00000000-0000-4000-8000-000000315002'::uuid], now() - interval '31 days'),
  ('00000000-0000-4000-8000-000000315029', now() - interval '29 days',
   array['00000000-0000-4000-8000-000000315004'::uuid], now() - interval '29 days');

select is(moderation.purge_reports(), 2, 'deux signalements d''un an ou plus supprimés');
select results_eq($$ select id from moderation.reports order by id $$,
  $$ values ('00000000-0000-4000-8000-000000315003'::uuid), ('00000000-0000-4000-8000-000000315004'::uuid) $$,
  'signalements de moins d''un an gardés, ouvert ou clos');
select is((select count(*)::int from moderation.digest_batches where id = :'pending'), 0,
  'lot en attente supprimé avec le signalement qu''il copiait');
select is((select count(*)::int from moderation.digest_batches where id = '00000000-0000-4000-8000-000000315031'), 0,
  'lot noté depuis plus de 30 jours supprimé');
select is((select count(*)::int from moderation.digest_batches where id = '00000000-0000-4000-8000-000000315029'), 1,
  'lot noté depuis moins de 30 jours gardé');

-- Le signalement récent du lot supprimé n'est pas perdu : il repart dans un lot neuf, seul.
select public.moderation_digest() as digest \gset
select isnt((:'digest'::jsonb ->> 'batch_id')::uuid, :'pending'::uuid, 'lot neuf');
select is(jsonb_path_query_array(:'digest'::jsonb, '$.reports[*].id'),
  '["00000000-0000-4000-8000-000000315003"]'::jsonb, 'le signalement récent repart, sans l''ancien');

-- Rejouée le même jour : rien de plus, le lot en attente sans signalement d'un an est gardé.
select is(moderation.purge_reports(), 0, 'rejouée : rien à supprimer');
select is((select count(*)::int from moderation.digest_batches where sent_at is null), 1, 'lot en attente récent gardé');
-- Un jour de plus : le 29 février, un an plus tard moins un an donne le 28.
select is(moderation.purge_reports(now() + interval '1 year 1 day'), 2, 'un an plus tard : tout est parti');
select is((select count(*)::int from moderation.digest_batches), 0, 'et aucune copie ne reste dans les lots');

select * from finish();
rollback;
