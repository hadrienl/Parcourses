begin;
\ir 00_helpers.psql
select plan(41);
select tests.create_user('pair-owner@example.invalid') as owner \gset
select tests.create_user('pair-other@example.invalid') as other \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'other');
insert into auth.sessions(id,user_id,created_at,updated_at) values
 ('00000000-0000-4000-8000-000000000001',:'owner',now(),now()),
 ('00000000-0000-4000-8000-000000000002',:'other',now(),now());
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Menus','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
select tests.clear_authentication();
insert into auth.oauth_clients(id,registration_type,redirect_uris,grant_types,client_name,client_type,token_endpoint_auth_method)
values('00000000-0000-4000-8000-00000000000c','dynamic','http://127.0.0.1:7777/cb','authorization_code','Proto','public','none');
insert into auth.oauth_authorizations(id,authorization_id,client_id,redirect_uri,scope,state,code_challenge,code_challenge_method,expires_at)
values(gen_random_uuid(),'auth-test-0001','00000000-0000-4000-8000-00000000000c','http://127.0.0.1:7777/cb','email','s','c','s256',now()+interval '3 minutes');

select is(has_function_privilege('authenticated','public.oauth_pairing_service(text,jsonb)','execute'),false,'RPC fermée aux comptes');
select is(has_function_privilege('anon','public.oauth_pairing_service(text,jsonb)','execute'),false,'RPC fermée à anon');

select jsonb_build_object('id','00000000-0000-4000-8000-0000000000a1','authorization_id','auth-test-0001','ip','1.2.3.4',
 'poll_hash','aa','claim_hash','bb','code_hash','cc') as start \gset
select jsonb_build_object('user_id',:'owner','session_id','00000000-0000-4000-8000-000000000001') as me \gset
select jsonb_build_object('user_id',:'other','session_id','00000000-0000-4000-8000-000000000002') as them \gset
select is(public.oauth_pairing_service('start',:'start'::jsonb || '{"authorization_id":"inconnue-0001","id":"00000000-0000-4000-8000-0000000000a9"}')->>'error','not_found','Demande inventée refusée');
select ok((public.oauth_pairing_service('start',:'start'::jsonb)->>'expires_at')::timestamptz<=now()+interval '3 minutes','Échéance bornée par Auth');
select ok(public.oauth_pairing_service('start',:'start'::jsonb) ? 'expires_at','Rejeu du même start');
select is(public.oauth_pairing_service('claim',:'me'::jsonb||'{"code_hash":"dd","attempt_id":"00000000-0000-4000-8000-0000000000b1"}')->>'error','not_found','Mauvais code');
select is(public.oauth_pairing_service('claim',:'me'::jsonb||'{"code_hash":"cc","attempt_id":"00000000-0000-4000-8000-0000000000b1"}')->>'client_name','Proto','Prise en charge par le code');
select is(public.oauth_pairing_service('claim',:'them'::jsonb||'{"claim_hash":"bb","attempt_id":"00000000-0000-4000-8000-0000000000b2"}')->>'error','not_found','Déjà pris par un autre compte');
select ok((select user_id is null and status='pending' from auth.oauth_authorizations where authorization_id='auth-test-0001'),'La prise en charge ne consomme pas la demande');
select public.oauth_pairing_service('release',:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b1"}');
select is(public.oauth_pairing_service('claim',:'them'::jsonb||'{"claim_hash":"bb","attempt_id":"00000000-0000-4000-8000-0000000000b2"}')->>'client_name','Proto','Après libération, un autre compte');
select public.oauth_pairing_service('release',:'them'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b2"}');
select public.oauth_pairing_service('claim',:'me'::jsonb||'{"claim_hash":"bb","attempt_id":"00000000-0000-4000-8000-0000000000b3"}');
select jsonb_build_object('attempt_id','00000000-0000-4000-8000-0000000000b3','decision','approve',
 'calendars',jsonb_build_array(jsonb_build_object('id',:'calendar','writable',false))) as decision \gset
select is(public.oauth_pairing_service('begin',:'me'::jsonb||:'decision'::jsonb||'{"calendars":[]}')->>'error','calendars_required','Calendrier requis');
select is(public.oauth_pairing_service('begin',:'me'::jsonb||:'decision'::jsonb)->>'authorization_id','auth-test-0001','Décision engagée');
select is(public.oauth_pairing_service('begin',:'me'::jsonb||:'decision'::jsonb)->>'error','in_progress','Une seule décision à la fois');
select is(public.oauth_pairing_service('cancel','{"id":"00000000-0000-4000-8000-0000000000a1","poll_hash":"aa"}')->>'state','deciding','La page n’annule plus');
select is((select count(*) from menus.agent_grants where user_id=:'owner'),0::bigint,'Aucun droit avant le retour d’Auth');
select public.oauth_pairing_service('finish',:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3","redirect_ciphertext":"x.y"}');
select is((select count(*) from menus.agent_grants where user_id=:'owner' and not writable),1::bigint,'Droit écrit en lecture seule');
select is(public.oauth_pairing_service('poll','{"id":"00000000-0000-4000-8000-0000000000a1","poll_hash":"aa"}')->>'redirect_ciphertext','x.y','Le navigateur reçoit le retour');
select public.oauth_pairing_service('ack','{"id":"00000000-0000-4000-8000-0000000000a1","poll_hash":"aa"}');
select is((select redirect_ciphertext from menus.oauth_pairings where id='00000000-0000-4000-8000-0000000000a1'),null,'Effacé à l’accusé de réception');
select ok(menus.favorites_readable(:'owner','00000000-0000-4000-8000-00000000000c'),'Agent approuvé dans l’app : favoris lisibles, sans choix à part (#320)');
-- État lu par l'app (#335) : le compte qui a pris la demande en charge, l'état seul, une réponse neutre sinon.
select is(has_function_privilege('authenticated','public.oauth_pairing_status(jsonb)','execute'),false,'État fermé aux comptes');
select is(has_function_privilege('anon','public.oauth_pairing_status(jsonb)','execute'),false,'État fermé à anon');
select is(has_function_privilege('menu_agent','public.oauth_pairing_status(jsonb)','execute'),false,'État fermé aux agents');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"state":"approved"}'::jsonb,'Accusé reçu, code jamais échangé : pas encore connecté');
insert into auth.oauth_clients(id,registration_type,redirect_uris,grant_types,client_name,client_type,token_endpoint_auth_method)
values('00000000-0000-4000-8000-00000000000d','dynamic','http://127.0.0.1:7777/cb','authorization_code','Autre','public','none');
insert into auth.sessions(id,user_id,created_at,updated_at,oauth_client_id) values
 ('00000000-0000-4000-8000-0000000000e1',:'owner',now()-interval '1 hour',now(),'00000000-0000-4000-8000-00000000000c'),
 ('00000000-0000-4000-8000-0000000000e2',:'other',now(),now(),'00000000-0000-4000-8000-00000000000c'),
 ('00000000-0000-4000-8000-0000000000e3',:'owner',now(),now(),'00000000-0000-4000-8000-00000000000d');
delete from auth.oauth_authorizations where authorization_id='auth-test-0001';
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"state":"approved"}'::jsonb,'Sessions antérieure, d’un autre compte ou d’un autre client : pas connecté');
insert into auth.sessions(id,user_id,created_at,updated_at,oauth_client_id)
values('00000000-0000-4000-8000-0000000000e4',:'owner',now(),now(),'00000000-0000-4000-8000-00000000000c');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"state":"delivered"}'::jsonb,'Code échangé et session ouverte : connecté, état seul');
delete from auth.sessions where id='00000000-0000-4000-8000-0000000000e4';
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"state":"approved"}'::jsonb,'Session révoquée aussitôt : plus connecté');
insert into auth.sessions(id,user_id,created_at,updated_at,oauth_client_id)
values('00000000-0000-4000-8000-0000000000e5',:'owner',now(),now(),'00000000-0000-4000-8000-00000000000c');
select is((select state from menus.oauth_pairings where id='00000000-0000-4000-8000-0000000000a1'),'delivered','La demande elle-même ne change pas');
select is(public.oauth_pairing_status(:'them'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"error":"not_found"}'::jsonb,'Rien pour un autre compte');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000bf"}'),'{"error":"not_found"}'::jsonb,'Même réponse pour une tentative inconnue');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b1"}'),'{"error":"not_found"}'::jsonb,'Même réponse pour une tentative rendue');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3","session_id":"00000000-0000-4000-8000-000000000002"}')->>'error','account_required','Session d’un autre compte refusée');
select is(public.oauth_pairing_status('{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}')->>'error','account_required','Sans session');
update menus.oauth_pairings set expires_at=now()-interval '1 second' where id='00000000-0000-4000-8000-0000000000a1';
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b3"}'),'{"error":"not_found"}'::jsonb,'Même réponse pour une tentative expirée');
-- Nouvelle connexion du même agent.
insert into auth.oauth_authorizations(id,authorization_id,client_id,redirect_uri,scope,state,code_challenge,code_challenge_method,expires_at)
values(gen_random_uuid(),'auth-test-0002','00000000-0000-4000-8000-00000000000c','http://127.0.0.1:7777/cb','email','s','d','s256',now()+interval '3 minutes');
select public.oauth_pairing_service('start','{"id":"00000000-0000-4000-8000-0000000000a2","authorization_id":"auth-test-0002","ip":"1.2.3.4","poll_hash":"a2","claim_hash":"b2","code_hash":"c2"}');
select public.oauth_pairing_service('claim',:'me'::jsonb||'{"claim_hash":"b2","attempt_id":"00000000-0000-4000-8000-0000000000b4"}');
select public.oauth_pairing_service('begin',:'me'::jsonb||:'decision'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}');
select public.oauth_pairing_service('finish',:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4","redirect_ciphertext":"x.y"}');
select ok(menus.favorites_readable(:'owner','00000000-0000-4000-8000-00000000000c'),'Agent reconnecté : favoris toujours lisibles');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}'),'{"state":"approved"}'::jsonb,'Autre connexion du même agent au même moment : pas confondue');
delete from auth.oauth_authorizations where authorization_id='auth-test-0002';
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}'),'{"state":"delivered"}'::jsonb,'Connecté sans accusé de réception');
insert into auth.oauth_authorizations(id,authorization_id,client_id,redirect_uri,scope,state,code_challenge,code_challenge_method,expires_at)
values(gen_random_uuid(),'auth-test-0003','00000000-0000-4000-8000-00000000000c','http://127.0.0.1:7777/cb','email','s','e','s256',now()+interval '3 minutes');
select public.oauth_pairing_service('start','{"id":"00000000-0000-4000-8000-0000000000a3","authorization_id":"auth-test-0003","ip":"1.2.3.4","poll_hash":"a3","claim_hash":"b3","code_hash":"c3"}');
select public.oauth_pairing_service('claim',:'me'::jsonb||'{"claim_hash":"b3","attempt_id":"00000000-0000-4000-8000-0000000000b5"}');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b5"}'),'{"state":"claimed"}'::jsonb,'Demande ouverte, pas encore décidée');
select public.oauth_pairing_service('begin',:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b5","decision":"deny"}');
select public.oauth_pairing_service('finish',:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b5","redirect_ciphertext":"x.y"}');
select public.oauth_pairing_service('ack','{"id":"00000000-0000-4000-8000-0000000000a3","poll_hash":"a3"}');
delete from auth.oauth_authorizations where authorization_id='auth-test-0003';
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b5"}'),'{"state":"denied"}'::jsonb,'Refus : jamais connecté, même avec une session du même agent');
select is((select state from menus.oauth_pairings where id='00000000-0000-4000-8000-0000000000a2'),'approved','Lire l’état ne le change pas');
select public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}') from generate_series(1,48);
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}')->>'state','delivered','60e lecture de la minute acceptée');
select is(public.oauth_pairing_status(:'me'::jsonb||'{"attempt_id":"00000000-0000-4000-8000-0000000000b4"}')->>'error','rate_limited','61e refusée');
select * from finish();
rollback;
