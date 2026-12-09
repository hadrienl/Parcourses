-- Signaler et bloquer (#173, contrat figé §4) : droits, visibilité des cibles, photo, idempotence, plafond, effets du
-- blocage (invitations, listes et calendriers selon le propriétaire, tierce liste intacte), invitations muettes dans
-- les deux sens, réservé à la clé de service, compte de revue, suppression des comptes.
begin;
\ir 00_helpers.psql
select plan(127);

create or replace function tests.email_user(p_email text, p_name text) returns uuid language plpgsql as $$
declare v_id uuid := tests.create_user(p_email);
begin
  update auth.users set email_confirmed_at = now() where id = v_id;
  insert into public.profiles (user_id, display_name) values (v_id, p_name);
  return v_id;
end;
$$;
grant execute on all functions in schema tests to anon, authenticated;

select tests.email_user('alice@m173.test', 'Alice') as a \gset
select tests.email_user('bruno@m173.test', 'Bruno') as b \gset
select tests.email_user('claire@m173.test', 'Claire') as c \gset
select tests.email_user('sacha@m173.test', 'Sacha') as s \gset
select tests.create_user(null, true) as anon \gset

-- Listes : L1 de Bruno (Alice membre), L2 d'Alice (Bruno membre), L3 de Claire (les deux membres), L4 de Bruno
-- (invitation en attente pour Alice), L5 d'Alice (invitation en attente pour Bruno).
insert into public.lists (id, owner_id, name) values
  ('00000000-0000-4000-8000-000000173001', :'b', 'Liste de Bruno'),
  ('00000000-0000-4000-8000-000000173002', :'a', 'Liste d''Alice'),
  ('00000000-0000-4000-8000-000000173003', :'c', 'Liste de Claire'),
  ('00000000-0000-4000-8000-000000173004', :'b', 'Apéro de Bruno'),
  ('00000000-0000-4000-8000-000000173005', :'a', 'Pique-nique d''Alice');
insert into public.list_members (list_id, user_id, role) values
  ('00000000-0000-4000-8000-000000173001', :'a', 'editor'),
  ('00000000-0000-4000-8000-000000173002', :'b', 'editor'),
  ('00000000-0000-4000-8000-000000173003', :'a', 'editor'),
  ('00000000-0000-4000-8000-000000173003', :'b', 'viewer');
insert into public.list_items (list_id, label, created_at)
select '00000000-0000-4000-8000-000000173001', 'Article ' || lpad(n::text, 2, '0'), now() - (100 - n) * interval '1 minute'
from generate_series(1, 60) as n;
insert into sharing.list_invitations (id, list_id, inviter_id, invitee_email, role, token_hash, expires_at) values
  ('00000000-0000-4000-8000-0000001734a1', '00000000-0000-4000-8000-000000173004', :'b', 'alice@m173.test', 'editor',
   sharing.token_hash('jeton-173-l4'), now() + interval '7 days'),
  ('00000000-0000-4000-8000-0000001735a1', '00000000-0000-4000-8000-000000173005', :'a', 'bruno@m173.test', 'editor',
   sharing.token_hash('jeton-173-l5'), now() + interval '7 days');

-- Calendriers : K1 de Bruno (Alice membre), K2 d'Alice (Bruno membre), K3 de Claire (les deux), K4 de Bruno
-- (invitation en attente pour Alice).
insert into menus.calendars (id, owner_id, name) values
  ('00000000-0000-4000-8000-0000001730c1', :'b', 'Menus de Bruno'),
  ('00000000-0000-4000-8000-0000001730c2', :'a', 'Menus d''Alice'),
  ('00000000-0000-4000-8000-0000001730c3', :'c', 'Menus de Claire'),
  ('00000000-0000-4000-8000-0000001730c4', :'b', 'Dîners de Bruno');
insert into menus.members (calendar_id, user_id, role) values
  ('00000000-0000-4000-8000-0000001730c1', :'a', 'editor'),
  ('00000000-0000-4000-8000-0000001730c2', :'b', 'editor'),
  ('00000000-0000-4000-8000-0000001730c3', :'a', 'editor'),
  ('00000000-0000-4000-8000-0000001730c3', :'b', 'viewer');
insert into menus.entries (calendar_id, date, position, recipe) values
  ('00000000-0000-4000-8000-0000001730c1', '2027-01-04', 0,
   '{"@context":"https://schema.org","@type":"Recipe","name":"Raclette","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},"recipeIngredient":[{"@type":"PropertyValue","name":"Pommes de terre","value":250,"unitCode":"GRM"}],"recipeInstructions":[{"@type":"HowToStep","text":"Cuire les pommes de terre."}]}');
insert into menus.invitations (id, calendar_id, email, role) values
  ('00000000-0000-4000-8000-0000001734c1', '00000000-0000-4000-8000-0000001730c4', 'alice@m173.test', 'viewer');

-- Produits : un publié, un privé.
insert into public.products (id, name, normalized_name, published_at) values
  ('00000000-0000-4000-8000-0000001730f1', 'Mot choquant', 'mot choquant 173', now()),
  ('00000000-0000-4000-8000-0000001730f2', 'mot prive 173', 'mot prive 173', null);

-- 1. Droits.
select ok(not has_table_privilege(r, t, 'SELECT,INSERT,UPDATE,DELETE'), t || ' fermée à ' || r)
from unnest(array['anon', 'authenticated']) as r, unnest(array['sharing.blocks', 'moderation.reports']) as t;
select ok(not has_schema_privilege(r, 'moderation', 'USAGE'), 'schéma moderation fermé à ' || r)
from unnest(array['anon', 'authenticated']) as r;
select ok(has_function_privilege('authenticated', f, 'EXECUTE') and not has_function_privilege('anon', f, 'EXECUTE')
          and not has_function_privilege('menu_agent', f, 'EXECUTE'), f || ' : authenticated seulement')
from unnest(array['public.block_user(uuid)', 'public.report_content(text, uuid, boolean)']) as f;
select ok(has_function_privilege('service_role', f, 'EXECUTE') and not has_function_privilege('authenticated', f, 'EXECUTE')
          and not has_function_privilege('anon', f, 'EXECUTE'), f || ' : clé de service seulement')
from unnest(array['public.invitation_mail_muted(text, uuid, text)', 'public.moderation_digest(integer)',
                  'public.moderation_digest_sent(uuid)']) as f;
select ok(not has_function_privilege('service_role', 'moderation.request_digest()', 'EXECUTE')
          and not has_function_privilege('authenticated', 'moderation.request_digest()', 'EXECUTE'),
  'moderation.request_digest : job pg_cron seulement');
select ok(not has_function_privilege(r, f, 'EXECUTE'), f || ' fermée à ' || r)
from unnest(array['anon', 'authenticated']) as r,
     unnest(array['moderation.resolve_report(uuid, text)', 'sharing.apply_block(uuid, uuid)',
                  'sharing.blocked_between(uuid, uuid)', 'sharing.shares_with(uuid, uuid)']) as f;

-- 2. Signaler : ce qu'on voit seulement.
select tests.authenticate_as(:'a');
select throws_ok($$ select public.report_content('photo', '00000000-0000-4000-8000-000000173001') $$,
  'P0001', 'invalid_kind', 'type inconnu');
select throws_ok($$ select public.report_content('list', '00000000-0000-4000-8000-000000173002') $$,
  'P0001', 'not_found', 'sa propre liste : pas un signalement de liste');
select throws_ok($$ select public.report_content('list', '00000000-0000-4000-8000-000000173004') $$,
  'P0001', 'not_found', 'liste dont on n''est pas membre');
select throws_ok($$ select public.report_content('list', gen_random_uuid()) $$, 'P0001', 'not_found', 'liste inconnue');
select public.report_content('list', '00000000-0000-4000-8000-000000173001') as r1 \gset
select is(public.report_content('list', '00000000-0000-4000-8000-000000173001'), :'r1'::uuid,
  'même cible, signalement ouvert : même id');
select tests.clear_authentication();
select is((select count(*)::int from moderation.reports where target_id = '00000000-0000-4000-8000-000000173001'), 1,
  'pas de doublon');
select results_eq(format($$ select reporter_id, reported_user_id, kind, blocked from moderation.reports where id = %L $$, :'r1'),
  format($$ values (%L::uuid, %L::uuid, 'list'::text, false) $$, :'a', :'b'), 'signalement : auteur = propriétaire');
select is((select snapshot ->> 'name' from moderation.reports where id = :'r1'), 'Liste de Bruno', 'photo : nom');
select is((select jsonb_array_length(snapshot -> 'items') from moderation.reports where id = :'r1'), 50,
  'photo : 50 libellés au plus');
select is((select snapshot -> 'items' ->> 0 from moderation.reports where id = :'r1'), 'Article 11',
  'photo : les 50 plus récents, dans l''ordre d''ajout');
select is((select snapshot -> 'items' ->> 49 from moderation.reports where id = :'r1'), 'Article 60',
  'photo : le dernier article ajouté y figure (revue, point 3)');
select ok((select not (snapshot::text ~ '@') from moderation.reports where id = :'r1'), 'photo : aucune adresse');

select tests.authenticate_as(:'a');
select public.report_content('calendar', '00000000-0000-4000-8000-0000001730c1') as rk \gset
select throws_ok($$ select public.report_content('calendar', '00000000-0000-4000-8000-0000001730c2') $$,
  'P0001', 'not_found', 'son propre calendrier');
select public.report_content('member', :'c') as rm \gset
select throws_ok(format('select public.report_content(%L, %L)', 'member', :'s'), 'P0001', 'not_found',
  'compte sans rien en commun');
select throws_ok(format('select public.report_content(%L, %L)', 'member', :'a'), 'P0001', 'not_found', 'soi-même');
select public.report_content('invitation', '00000000-0000-4000-8000-0000001734a1') as ri \gset
select public.report_content('invitation', '00000000-0000-4000-8000-0000001734c1') as ric \gset
select throws_ok($$ select public.report_content('invitation', '00000000-0000-4000-8000-0000001735a1') $$,
  'P0001', 'not_found', 'invitation adressée à un autre');
select tests.clear_authentication();
select is((select snapshot from moderation.reports where id = :'rk'),
  '{"name": "Menus de Bruno", "recipes": ["Raclette"]}'::jsonb, 'photo d''un calendrier');
select is((select snapshot from moderation.reports where id = :'rm'),
  '{"display_name": "Claire", "list_or_calendar_name": "Liste de Claire"}'::jsonb, 'photo d''un membre');
select results_eq(format($$ select reported_user_id, snapshot from moderation.reports where id = %L $$, :'ri'),
  format($$ values (%L::uuid, '{"kind": "list", "target_name": "Apéro de Bruno", "sender_name": "Bruno"}'::jsonb) $$, :'b'),
  'invitation de liste : auteur = expéditeur');
select results_eq(format($$ select reported_user_id, snapshot from moderation.reports where id = %L $$, :'ric'),
  format($$ values (%L::uuid, '{"kind": "calendar", "target_name": "Dîners de Bruno", "sender_name": "Bruno"}'::jsonb) $$, :'b'),
  'invitation de calendrier : auteur = propriétaire');

-- Produits : ouverts aux comptes anonymes, publiés seulement, jamais bloqués.
select tests.authenticate_as(:'anon');
select public.report_content('product', '00000000-0000-4000-8000-0000001730f1') as rp \gset
select throws_ok($$ select public.report_content('product', '00000000-0000-4000-8000-0000001730f2') $$,
  'P0001', 'not_found', 'produit privé');
select throws_ok($$ select public.report_content('product', '00000000-0000-4000-8000-0000001730f1', true) $$,
  'P0001', 'invalid_block', 'pas de blocage pour un produit');
select tests.authenticate_as_anon();
select throws_ok($$ select public.report_content('product', '00000000-0000-4000-8000-0000001730f1') $$,
  '42501', null, 'rôle anon refusé');
select tests.clear_authentication();
select results_eq(format($$ select reported_user_id, snapshot ->> 'name', blocked from moderation.reports where id = %L $$, :'rp'),
  $$ values (null::uuid, 'Mot choquant'::text, false) $$, 'produit : pas d''auteur');

-- Plafond : 20 par compte et par jour ; un signalement déjà ouvert ne compte pas.
insert into sharing.rate_counters as rc (scope, subject, window_start, count)
values ('report', :'a', date_trunc('day', now(), 'Europe/Paris'), 20)
on conflict (scope, subject, window_start) do update set count = 20;
select tests.authenticate_as(:'a');
select throws_ok($$ select public.report_content('list', '00000000-0000-4000-8000-000000173003') $$,
  'P0001', 'report_limit', 'plafond de 20 par jour');
select is(public.report_content('list', '00000000-0000-4000-8000-000000173001'), :'r1'::uuid,
  'au plafond, le signalement ouvert reste rendu');
select tests.clear_authentication();
delete from sharing.rate_counters where scope = 'report';

-- Même produit, autre signalant : un autre signalement, regroupé dans le récapitulatif (plus de plafond global).
select tests.authenticate_as(:'c');
select public.report_content('product', '00000000-0000-4000-8000-0000001730f1') as rp2 \gset
select tests.clear_authentication();
select isnt(:'rp2'::uuid, :'rp'::uuid, 'même produit, autre signalant : autre signalement');

-- 3. Avant le blocage : l'expéditeur est identifiable pour « Bloquer {prénom} ».
select tests.authenticate_as(:'a');
select is((select inviter_name from public.my_invitations() where id = '00000000-0000-4000-8000-0000001734a1'), 'Bruno',
  'my_invitations : invitation de Bruno visible avant le blocage');
select is(public.menus_execute('snapshot') -> 'invitations' -> 0 ->> 'owner_id', :'b', 'menus : owner_id de l''invitation');
-- « Bloquer {prénom} » depuis une invitation, sans signaler (revue, point 2).
select is(public.invitation_sender('00000000-0000-4000-8000-0000001734a1'), :'b'::uuid, 'expéditeur d''une invitation de liste');
select is(public.invitation_sender('00000000-0000-4000-8000-0000001734c1'), :'b'::uuid, 'expéditeur d''une invitation de calendrier');
select throws_ok($$ select public.invitation_sender('00000000-0000-4000-8000-0000001735a1') $$, 'P0001', 'not_found',
  'invitation adressée à un autre : not_found');
select is(public.menus_execute('snapshot') -> 'invitations' -> 0 ->> 'owner_name', 'Bruno', 'menus : owner_name');
select is(public.menus_execute('sharing', jsonb_build_object('calendar_id', '00000000-0000-4000-8000-0000001730c1'))
  ->> 'owner_name', 'Bruno', 'menus sharing : owner_name');

-- 4. Bloquer : qui peut l'être.
select throws_ok(format('select public.block_user(%L)', :'a'), 'P0001', 'invalid_block', 'se bloquer soi-même');
select throws_ok(format('select public.block_user(%L)', :'s'), 'P0001', 'not_found', 'un inconnu');
select throws_ok($$ select public.block_user(gen_random_uuid()) $$, 'P0001', 'not_found', 'un compte inexistant');
select tests.authenticate_as(:'anon');
select throws_ok(format('select public.block_user(%L)', :'b'), 'P0001', 'not_found', 'compte anonyme : not_found');
select tests.authenticate_as(:'a');
select tests.authenticate_as(:'s');
select throws_ok(format('select public.block_user(%L)', :'b'), 'P0001', 'not_found', 'sans rien en commun');
-- Seulement une invitation : l'expéditeur peut être bloqué.
select tests.clear_authentication();
insert into public.lists (id, owner_id, name) values ('00000000-0000-4000-8000-000000173006', :'c', 'Invitation de Claire');
insert into sharing.list_invitations (list_id, inviter_id, invitee_email, role, token_hash, expires_at)
values ('00000000-0000-4000-8000-000000173006', :'c', 'sacha@m173.test', 'viewer', sharing.token_hash('jeton-173-l6'),
        now() + interval '7 days');
select tests.authenticate_as(:'s');
select lives_ok(format('select public.block_user(%L)', :'c'), 'l''expéditeur d''une invitation reçue');
select tests.clear_authentication();
select ok((select declined_at is not null from sharing.list_invitations where list_id = '00000000-0000-4000-8000-000000173006'),
  'son invitation est refusée');

-- 5. Alice bloque Bruno.
select tests.authenticate_as(:'a');
select lives_ok(format('select public.block_user(%L)', :'b'), 'Alice bloque Bruno');
select lives_ok(format('select public.block_user(%L)', :'b'), 'rejouable');
select tests.clear_authentication();
select is((select count(*)::int from sharing.blocks where blocker_id = :'a'), 1, 'un blocage enregistré');
select ok((select declined_at is not null and revoked_at is null from sharing.list_invitations
           where id = '00000000-0000-4000-8000-0000001734a1'), 'invitation de Bruno vers Alice : refusée');
select ok((select revoked_at is not null from sharing.list_invitations
           where id = '00000000-0000-4000-8000-0000001735a1'), 'invitation d''Alice vers Bruno : révoquée');
select ok(not exists (select 1 from menus.invitations where id = '00000000-0000-4000-8000-0000001734c1'),
  'invitation de calendrier de Bruno : supprimée');
select ok(not exists (select 1 from public.list_members where list_id = '00000000-0000-4000-8000-000000173001' and user_id = :'a'),
  'Alice quitte la liste de Bruno');
select ok(not exists (select 1 from public.list_members where list_id = '00000000-0000-4000-8000-000000173002' and user_id = :'b'),
  'Bruno quitte la liste d''Alice');
select is((select count(*)::int from public.list_members where list_id = '00000000-0000-4000-8000-000000173003'), 2,
  'liste de Claire : rien ne change');
select ok(not exists (select 1 from menus.members where calendar_id = '00000000-0000-4000-8000-0000001730c1' and user_id = :'a'),
  'Alice quitte le calendrier de Bruno');
select ok(not exists (select 1 from menus.members where calendar_id = '00000000-0000-4000-8000-0000001730c2' and user_id = :'b'),
  'Bruno quitte le calendrier d''Alice');
select is((select count(*)::int from menus.members where calendar_id = '00000000-0000-4000-8000-0000001730c3'), 2,
  'calendrier de Claire : rien ne change');
select tests.authenticate_as(:'a');
select is((select count(*)::int from public.lists where id = '00000000-0000-4000-8000-000000173001'), 0,
  'la liste de Bruno n''est plus lisible par Alice');
select lives_ok(format('select public.block_user(%L)', :'b'), 'déjà bloqué, après les sorties de listes : sans erreur');

-- 6. Invitations muettes, dans les deux sens.
select tests.authenticate_as(:'b');
select invitation_id as muted, token as muted_token
from public.create_invitation('00000000-0000-4000-8000-000000173001', 'alice@m173.test') \gset
select ok(:'muted'::uuid is not null, 'Bruno invite Alice : réponse ordinaire');
select lives_ok(format('select public.menus_execute(%L, %L::jsonb)', 'invite', jsonb_build_object(
  'calendar_id', '00000000-0000-4000-8000-0000001730c1', 'email', 'alice@m173.test', 'request_id', gen_random_uuid())),
  'Bruno invite Alice à un calendrier : réponse ordinaire');
select tests.authenticate_as(:'a');
select is((select count(*)::int from public.my_invitations()), 0, 'rien n''apparaît chez Alice (listes)');
select is(jsonb_array_length(public.menus_execute('snapshot') -> 'invitations'), 0, 'rien n''apparaît chez Alice (menus)');
select is((select status from public.accept_invitation(p_invitation_id => :'muted')), 'expired', 'acceptation par id : refusée');
select is((select status from public.accept_invitation(p_token => :'muted_token')), 'expired', 'acceptation par le lien : refusée');
select results_eq(format($$ select status, list_name from public.preview_invitation(%L) $$, :'muted_token'),
  $$ values ('expired'::text, null::text) $$, 'aperçu : expirée, sans nom de liste');
select tests.clear_authentication();
select id as muted_calendar from menus.invitations where calendar_id = '00000000-0000-4000-8000-0000001730c1' \gset
select tests.authenticate_as(:'a');
select throws_ok(format('select public.menus_execute(%L, %L::jsonb)', 'invitation_accept', jsonb_build_object(
  'id', :'muted_calendar', 'request_id', gen_random_uuid())), '42501', null, 'invitation de calendrier muette : introuvable');
select is((select count(*)::int from public.list_members where list_id = '00000000-0000-4000-8000-000000173001' and user_id = :'a'), 0,
  'Alice n''est pas revenue dans la liste de Bruno');
-- Dans l'autre sens : Alice invite Bruno.
select invitation_id as reverse from public.create_invitation('00000000-0000-4000-8000-000000173002', 'bruno@m173.test') \gset
select tests.authenticate_as(:'b');
select is((select count(*)::int from public.my_invitations() where list_id = '00000000-0000-4000-8000-000000173002'), 0,
  'rien n''apparaît chez Bruno');
select tests.clear_authentication();
select ok(public.invitation_mail_muted('list', '00000000-0000-4000-8000-000000173001', ' Alice@M173.test '),
  'e-mail muet : Bruno vers Alice');
select ok(public.invitation_mail_muted('list', '00000000-0000-4000-8000-000000173002', 'bruno@m173.test'),
  'e-mail muet : Alice vers Bruno');
select ok(public.invitation_mail_muted('calendar', '00000000-0000-4000-8000-0000001730c1', 'alice@m173.test'),
  'e-mail muet : calendrier');
select ok(not public.invitation_mail_muted('list', '00000000-0000-4000-8000-000000173001', 'claire@m173.test'),
  'e-mail ordinaire pour un autre compte');
select ok(not public.invitation_mail_muted('list', '00000000-0000-4000-8000-000000173001', 'inconnu@m173.test'),
  'e-mail ordinaire pour une adresse sans compte');
select throws_ok($$ select public.invitation_mail_muted('photo', gen_random_uuid(), 'x@m173.test') $$,
  'P0001', 'invalid_kind', 'type inconnu');

-- 7. Signaler et bloquer : la photo est prise avant le blocage.
select tests.authenticate_as(:'c');
select public.report_content('member', :'b', true) as rcb \gset
select is(public.report_content('member', :'b', true), :'rcb'::uuid, 'reprise après le blocage : même id');
select tests.clear_authentication();
select ok((select blocked from moderation.reports where id = :'rcb'), 'signalement : bloqué aussi');
select ok(exists (select 1 from sharing.blocks where blocker_id = :'c' and blocked_id = :'b'), 'Claire a bloqué Bruno');
select ok(not exists (select 1 from public.list_members where list_id = '00000000-0000-4000-8000-000000173003' and user_id = :'b'),
  'Bruno quitte la liste de Claire');
select ok(not exists (select 1 from menus.members where calendar_id = '00000000-0000-4000-8000-0000001730c3' and user_id = :'b'),
  'Bruno quitte le calendrier de Claire');
select ok(exists (select 1 from public.list_members where list_id = '00000000-0000-4000-8000-000000173003' and user_id = :'a'),
  'Alice reste dans la liste de Claire');

-- 8. Récapitulatif horaire (clé de service) : lots figés de signalements ouverts pas encore envoyés, notés après
-- l'envoi. Un lot en attente est rendu à l'identique (clé d'idempotence de Resend stable).
select set_config('role', 'service_role', true);
select public.moderation_digest(1) as d1 \gset
select is(jsonb_array_length((:'d1'::jsonb) -> 'reports'), 1, 'au plus p_limit signalements');
select is(public.moderation_digest(), :'d1'::jsonb, 'lot en attente : rendu à l''identique (même id, même contenu)');
select is(public.moderation_digest_sent((:'d1'::jsonb ->> 'batch_id')::uuid), 1, 'envoi noté');
select is(public.moderation_digest_sent((:'d1'::jsonb ->> 'batch_id')::uuid), 0, 'noté une seule fois');
select public.moderation_digest() as d2 \gset
select isnt(:'d2'::jsonb ->> 'batch_id', :'d1'::jsonb ->> 'batch_id', 'lot suivant : nouvel id');
select ok(((:'d1'::jsonb) -> 'reports') || ((:'d2'::jsonb) -> 'reports') @> jsonb_build_array(jsonb_build_object('id', :'r1')),
  'récapitulatif : signalement à envoyer');
select is((select e ->> 'reported_user_id'
           from jsonb_array_elements(((:'d1'::jsonb) -> 'reports') || ((:'d2'::jsonb) -> 'reports')) as e
           where e ->> 'id' = :'r1'), :'b', 'ids des comptes');
select ok(not ((:'d1' || :'d2') ~ '@'), 'aucune adresse e-mail');
select ok(public.moderation_digest_sent((:'d2'::jsonb ->> 'batch_id')::uuid) > 0, 'second lot noté');
select is(public.moderation_digest(), '{"batch_id": null, "reports": [], "products": []}'::jsonb,
  'tout est envoyé : rien à envoyer, aucun lot');
reset role;
select ok(not exists (select 1 from moderation.digest_batches where payload is not null),
  'lots notés : contenu et jetons en clair effacés');
select ok(not moderation.request_digest(), 'sans secret dans Vault : aucun appel');
select ok(exists (select 1 from cron.job where jobname = 'moderation-hourly' and schedule = '7 * * * *'),
  'job pg_cron horaire');

-- 9. Côté équipe : clore.
select ok(moderation.resolve_report(:'r1', 'dismissed'), 'clos');
select ok(not moderation.resolve_report(:'r1', 'removed'), 'déjà clos');
select throws_ok(format('select moderation.resolve_report(%L, %L)', :'rk', 'oublié'), '22023', null, 'issue inconnue');

-- 10. Suppression des comptes : blocages supprimés, signalements gardés sans les ids.
delete from auth.users where id = :'b';
select is((select count(*)::int from sharing.blocks where blocked_id = :'b' or blocker_id = :'b'), 0,
  'blocages supprimés avec le compte bloqué');
select is((select count(*)::int from moderation.reports where id in (:'r1', :'ri', :'rcb') and reported_user_id is null), 3,
  'signalements gardés, compte signalé effacé');
delete from auth.users where id = :'a';
select is((select count(*)::int from moderation.reports where id in (:'r1', :'rk', :'rm') and reporter_id is null), 3,
  'signalements gardés, signalant effacé');
select is((select count(*)::int from sharing.blocks where blocker_id = :'a'), 0, 'blocages supprimés avec le bloqueur');

-- 11. Compte de revue : invitation de liste en attente de Camille (l'app v1.0 n'a pas de Menus), blocages remis à zéro.
insert into public.stores (id, name, address, location)
values ('00000000-0000-4000-8000-000000173149', 'Magasin 173', '1 rue du Test, 32000 Auch',
        extensions.st_setsrid(extensions.st_makepoint(0.58, 43.64), 4326)::extensions.geography);
select accounts.setup_review_account('revue-m173abc@test.local', 'camille-173@test.local',
  '00000000-0000-4000-8000-000000173149') is not null;
select user_id as review, partner_id as partner from accounts.review_access \gset
select tests.authenticate_as(:'review');
select results_eq($$ select list_name, inviter_name, role from public.my_invitations() $$,
  $$ values ('Pique-nique'::text, 'Camille'::text, 'editor'::text) $$, 'invitation de Camille en attente, visible');
select is((select count(*)::int from public.my_invitations()), 1, 'une seule invitation');
select ok((select expires_at > now() + interval '29 days' from public.my_invitations()), 'valable 30 jours');
select public.report_content('invitation', (select id from public.my_invitations()), true) is not null;
select is((select count(*)::int from public.my_invitations()), 0, 'signaler et bloquer : invitation refusée');
select tests.clear_authentication();
select ok(exists (select 1 from sharing.blocks where blocker_id = :'review' and blocked_id = :'partner'), 'Camille bloquée');
select is((select count(*)::int from public.list_members where user_id in (:'review', :'partner')), 0,
  'listes de démonstration quittées dans les deux sens');
select lives_ok($$ select accounts.reset_review_account(false) $$, 'remise à zéro');
select is((select count(*)::int from sharing.blocks where blocker_id = :'review'), 0, 'blocage effacé');
select is((select count(*)::int from sharing.list_invitations where invitee_email = 'revue-m173abc@test.local'
           and accepted_at is null and declined_at is null and revoked_at is null), 1, 'invitation recréée, une seule');
select is((select count(*)::int from public.list_members where user_id in (:'review', :'partner')), 2,
  'listes de démonstration partagées à nouveau');

select * from finish();
rollback;
