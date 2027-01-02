-- Suggestions personnelles masquées (#191, lot 1) : droits, RLS, le changed_at le plus récent l'emporte, plafond et recyclage,
-- lecture par différence, erreurs, cascade à la suppression du compte.
begin;
\ir 00_helpers.psql
select plan(54);

-- Droits.
select ok(has_function_privilege('authenticated', 'public.set_suggestion_hidden(jsonb)', 'EXECUTE'), 'écriture : authenticated');
select ok(has_function_privilege('authenticated', 'public.hidden_suggestions(timestamptz)', 'EXECUTE'), 'lecture : authenticated');
select ok(not has_function_privilege('anon', 'public.set_suggestion_hidden(jsonb)', 'EXECUTE'), 'écriture : pas anon');
select ok(not has_function_privilege('anon', 'public.hidden_suggestions(timestamptz)', 'EXECUTE'), 'lecture : pas anon');
select ok(not has_table_privilege('authenticated', 'public.suggestion_hides', 'INSERT,UPDATE,DELETE,TRUNCATE'),
          'table non modifiable par authenticated');
select ok(not has_table_privilege('anon', 'public.suggestion_hides', 'SELECT'), 'table illisible par anon');
select ok((select c.relrowsecurity from pg_class as c where c.oid = 'public.suggestion_hides'::regclass), 'RLS active');
select ok((select bool_and(p.prosecdef and p.proconfig = array['search_path=""']) from pg_proc as p
           where p.oid in ('public.set_suggestion_hidden(jsonb)'::regprocedure, 'public.hidden_suggestions(timestamptz)'::regprocedure)),
          'SECURITY DEFINER, search_path vide');
select fk_ok('public', 'suggestion_hides', 'user_id', 'auth', 'users', 'id');

select tests.create_user(null, true) as alice \gset
select tests.create_user('bob191@test.local') as bob \gset

-- 1. Masquer, compte anonyme compris : l'état enregistré revient.
select tests.authenticate_as(:'alice');
select results_eq(
  $$ select normalized_name, hidden, changed_at from public.set_suggestion_hidden(
       '[{"normalized_name": "tomate", "hidden": true, "changed_at": "2026-12-01T10:00:00Z"},
         {"normalized_name": "pain", "hidden": true, "changed_at": "2026-12-01T10:00:00Z"}]') $$,
  $$ values ('pain', true, '2026-12-01T10:00:00Z'::timestamptz), ('tomate', true, '2026-12-01T10:00:00Z'::timestamptz) $$,
  'deux formes masquées, renvoyées dans l''ordre');
select is((select count(*)::int from public.suggestion_hides), 2, 'alice lit ses deux lignes');
select is((select updated_at from public.suggestion_hides where normalized_name = 'pain'), now(), 'updated_at : heure du serveur');

-- 2. RLS : bob ne voit ni n'écrit chez alice.
select tests.authenticate_as(:'bob');
select is_empty($$ select 1 from public.suggestion_hides $$, 'bob ne lit pas les lignes d''alice');
select is_empty($$ select 1 from public.hidden_suggestions() $$, 'hidden_suggestions de bob : vide');
select throws_ok($$ insert into public.suggestion_hides (user_id, normalized_name, hidden, changed_at)
                    values ('$$ || :'alice' || $$', 'x', true, now()) $$, '42501', null, 'insertion directe refusée');
select throws_ok($$ update public.suggestion_hides set hidden = false $$, '42501', null, 'mise à jour directe refusée');
select throws_ok($$ delete from public.suggestion_hides $$, '42501', null, 'suppression directe refusée');
select is((select count(*)::int from public.set_suggestion_hidden(
  '[{"normalized_name": "tomate", "hidden": false, "changed_at": "2026-12-09T10:00:00Z"}]')), 0,
  'bob réaffiche « tomate » : rien chez lui, rien renvoyé');
select tests.clear_authentication();
select is((select hidden from public.suggestion_hides where user_id = :'alice' and normalized_name = 'tomate'), true,
          'la ligne d''alice est intacte');

-- 3. Le changed_at le plus récent l'emporte.
select tests.authenticate_as(:'alice');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "tomate", "hidden": false, "changed_at": "2026-11-30T10:00:00Z"}]')), true,
  'réaffichage plus ancien : ignoré, l''état enregistré revient');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "tomate", "hidden": false, "changed_at": "2026-12-01T10:00:00Z"}]')), true,
  'à égalité : la ligne enregistrée reste');
select results_eq(
  $$ select hidden, changed_at from public.set_suggestion_hidden(
       '[{"normalized_name": "tomate", "hidden": false, "changed_at": "2026-12-02T10:00:00Z"}]') $$,
  $$ values (false, '2026-12-02T10:00:00Z'::timestamptz) $$, 'réaffichage plus récent : appliqué');
select results_eq(
  $$ select hidden, changed_at from public.set_suggestion_hidden(
       '[{"normalized_name": "tomate", "hidden": true, "changed_at": "2026-12-03T10:00:00Z"}]') $$,
  $$ values (true, '2026-12-03T10:00:00Z'::timestamptz) $$, 'masqué à nouveau, plus récent : appliqué');
select is((select changed_at from public.set_suggestion_hidden(
  '[{"normalized_name": "lait", "hidden": true, "changed_at": "2099-01-01T00:00:00Z"}]')), now(),
  'changed_at dans le futur ramené à l''heure du serveur');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "riz", "hidden": true, "changed_at": "2026-11-20T10:00:00Z"}]')), true, '« riz » masqué');
select results_eq(
  $$ select hidden, changed_at from public.set_suggestion_hidden(
       '[{"normalized_name": "riz", "hidden": true, "changed_at": "2026-12-01T10:00:00Z"},
         {"normalized_name": "riz", "hidden": false, "changed_at": "2026-12-05T10:00:00Z"},
         {"normalized_name": "riz", "hidden": true, "changed_at": "2026-12-04T10:00:00Z"}]') $$,
  $$ values (false, '2026-12-05T10:00:00Z'::timestamptz) $$, 'forme répétée dans un lot : l''entrée la plus récente');
select is((select count(*)::int from public.suggestion_hides where normalized_name = 'riz'), 1, '« riz » : une ligne');
select is_empty($$ select 1 from public.set_suggestion_hidden(
  '[{"normalized_name": "inconnu", "hidden": false, "changed_at": "2026-12-05T10:00:00Z"}]') $$,
  'réaffichage d''une forme sans ligne : non écrit');
select is((select count(*)::int from public.suggestion_hides where normalized_name = 'inconnu'), 0, 'aucune ligne « inconnu »');
select is_empty($$ select 1 from public.set_suggestion_hidden('[]') $$, 'lot vide : rien');

-- 4. Lecture par différence.
-- updated_at relatif à now() : « riz », réaffiché, doit rester sous le délai de recyclage de 30 jours (#425).
select tests.clear_authentication();
update public.suggestion_hides set updated_at = now() - interval '9 days' where user_id = :'alice' and normalized_name = 'pain';
update public.suggestion_hides set updated_at = now() - interval '8 days' where user_id = :'alice' and normalized_name = 'riz';
update public.suggestion_hides set updated_at = now() - interval '7 days' where user_id = :'alice' and normalized_name = 'tomate';
update public.suggestion_hides set updated_at = now() - interval '6 days' where user_id = :'alice' and normalized_name = 'lait';
select tests.authenticate_as(:'alice');
select results_eq($$ select normalized_name from public.hidden_suggestions() $$,
  $$ values ('pain'), ('tomate'), ('lait') $$, 'sans curseur : les formes masquées seules, par updated_at');
select results_eq($$ select normalized_name, hidden from public.hidden_suggestions(now() - interval '8 days') $$,
  $$ values ('riz', false), ('tomate', true), ('lait', true) $$, 'depuis le curseur (inclus) : masquées et réaffichées');
select is_empty($$ select 1 from public.hidden_suggestions(now() - interval '5 days') $$, 'rien après la dernière écriture');

-- 5. Plafond : 1 000 lignes par compte, masquées ou réaffichées.
select tests.clear_authentication();
insert into public.suggestion_hides (user_id, normalized_name, hidden, changed_at)
select :'alice', 'mot ' || g, true, '2026-11-01T00:00:00Z' from generate_series(1, 994) as g;
-- alice : pain, tomate, lait masqués, riz réaffiché + 994 = 998 lignes.
select tests.authenticate_as(:'alice');
select results_eq(
  $$ select normalized_name from public.set_suggestion_hidden(
       '[{"normalized_name": "c", "hidden": true, "changed_at": "2026-12-08T10:00:00Z"},
         {"normalized_name": "e", "hidden": false, "changed_at": "2026-12-01T10:00:00Z"},
         {"normalized_name": "a", "hidden": true, "changed_at": "2026-12-06T10:00:00Z"},
         {"normalized_name": "b", "hidden": true, "changed_at": "2026-12-07T10:00:00Z"},
         {"normalized_name": "pain", "hidden": true, "changed_at": "2026-12-08T10:00:00Z"}]') $$,
  $$ values ('a'), ('b'), ('pain') $$,
  'deux places : les deux nouveaux masquages les plus anciens ; « c » refusé et « e » non écrit, absents de la réponse');
select is((select count(*)::int from public.suggestion_hides), 1000, '1 000 lignes');
select is_empty($$ select 1 from public.set_suggestion_hidden(
  '[{"normalized_name": "d", "hidden": true, "changed_at": "2026-12-08T10:00:00Z"}]') $$,
  'plafond atteint, aucune ligne réaffichée ancienne : nouveau masquage ignoré, sans erreur');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "riz", "hidden": true, "changed_at": "2026-12-08T10:00:00Z"}]')), true,
  'plafond atteint : masquer à nouveau une forme réaffichée passe (pas de ligne en plus)');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "riz", "hidden": false, "changed_at": "2026-12-09T09:00:00Z"}]')), false, 'un réaffichage passe toujours');
select is((select count(*)::int from public.suggestion_hides), 1000, 'masquer et réafficher en boucle : toujours 1 000 lignes');

-- Recyclage des lignes réaffichées depuis plus de 30 jours, les plus anciennes d'abord, hors formes du lot.
select tests.clear_authentication();
update public.suggestion_hides set hidden = false, updated_at = now() - interval '40 days'
where user_id = :'alice' and normalized_name = 'mot 1';
update public.suggestion_hides set updated_at = now() - interval '31 days' where user_id = :'alice' and normalized_name = 'riz';
update public.suggestion_hides set hidden = false, updated_at = now() - interval '29 days'
where user_id = :'alice' and normalized_name = 'mot 2';
select tests.authenticate_as(:'alice');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "d", "hidden": true, "changed_at": "2026-12-09T10:00:00Z"}]')), true,
  'la ligne réaffichée la plus ancienne laisse sa place');
select is((select count(*)::int from public.suggestion_hides where normalized_name in ('mot 1', 'riz', 'mot 2')), 2,
  '« mot 1 » recyclé, « riz » et « mot 2 » (moins de 30 jours) gardés');
select results_eq(
  $$ select normalized_name, hidden from public.set_suggestion_hidden(
       '[{"normalized_name": "f", "hidden": true, "changed_at": "2026-12-09T10:00:00Z"},
         {"normalized_name": "riz", "hidden": false, "changed_at": "2026-12-09T10:00:00Z"}]') $$,
  $$ values ('riz', false) $$, 'une forme du lot n''est pas recyclée : « f » refusé');
select is((select count(*)::int from public.suggestion_hides), 1000, 'toujours 1 000 lignes');
select tests.authenticate_as(:'bob');
select is((select hidden from public.set_suggestion_hidden(
  '[{"normalized_name": "d", "hidden": true, "changed_at": "2026-12-09T10:00:00Z"}]')), true, 'le plafond est par compte');

-- 6. Erreurs.
select throws_ok($$ select public.set_suggestion_hidden('{}') $$, '22023', null, 'pas un tableau');
select throws_ok($$ select public.set_suggestion_hidden(
  (select jsonb_agg(jsonb_build_object('normalized_name', 'm' || g, 'hidden', true, 'changed_at', '2026-12-01T00:00:00Z'))
   from generate_series(1, 101) as g)) $$, '22023', null, 'plus de 100 entrées');
select throws_ok($$ select public.set_suggestion_hidden('[{"normalized_name": "", "hidden": true, "changed_at": "2026-12-01T00:00:00Z"}]') $$,
  '22023', null, 'forme vide');
select throws_ok($$ select public.set_suggestion_hidden(jsonb_build_array(jsonb_build_object(
  'normalized_name', repeat('a', 201), 'hidden', true, 'changed_at', '2026-12-01T00:00:00Z'))) $$, '22023', null, 'forme de 201 caractères');
select throws_ok($$ select public.set_suggestion_hidden('[{"normalized_name": "x", "hidden": "true", "changed_at": "2026-12-01T00:00:00Z"}]') $$,
  '22023', null, 'hidden non booléen');
select throws_ok($$ select public.set_suggestion_hidden('[{"normalized_name": "x", "hidden": true, "changed_at": "hier"}]') $$,
  '22023', null, 'changed_at illisible');
select throws_ok($$ select public.set_suggestion_hidden('[{"normalized_name": "x", "hidden": true}]') $$,
  '22023', null, 'changed_at absent');
select tests.clear_authentication();
select throws_ok($$ select public.hidden_suggestions() $$, '42501', null, 'sans session : 42501');

-- 7. Cascade à la suppression du compte.
delete from auth.users where id = :'alice';
select is((select count(*)::int from public.suggestion_hides where user_id = :'alice'), 0, 'lignes d''alice effacées avec son compte');
select is((select count(*)::int from public.suggestion_hides where user_id = :'bob'), 1, 'lignes de bob intactes');

select * from finish();
rollback;
