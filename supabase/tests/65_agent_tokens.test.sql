begin;
\ir 00_helpers.psql
select plan(33);
select tests.create_user('token-owner@example.invalid') as owner \gset
select tests.create_user('token-member@example.invalid') as member \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'member');
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Menus test','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
select public.menus_execute('calendar_create',jsonb_build_object('name','Privé','request_id',gen_random_uuid()))->>'calendar_id' as private_calendar \gset
select jsonb_build_object('name','Codex','days',90,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'calendar','writable',false))) as args \gset
select public.menus_execute('token_create',:'args'::jsonb) as created \gset
select :'created'::jsonb->>'token' as token, :'created'::jsonb->>'id' as token_id, :'created'::jsonb->>'client_id' as client_id \gset
select ok(:'token' ~ '^pcs_[A-Za-z0-9_-]{43}$','Format du jeton');
select is((:'created'::jsonb->>'expires_at')::timestamptz,now()+interval '90 days','Expiration à 90 jours');
select is(public.menus_execute('token_create',:'args'::jsonb)->'token','null'::jsonb,'Rejeu sans secret');
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_build_object('name','X','days',1,'request_id',gen_random_uuid(),'calendars',:'args'::jsonb->'calendars')),'23514','invalid_token_duration','Durée incorrecte');
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_build_object('name','X','days',30,'request_id',gen_random_uuid())),'23514','calendars_required','Calendriers absents');
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_build_object('name','X','days',30,'request_id',gen_random_uuid(),'calendars','[]'::jsonb)),'23514','calendars_required','Calendriers vides');
select is(public.menus_execute('agent_grants')->'grants'->0->>'kind','token','Jeton visible dans les agents');
select tests.clear_authentication();
select ok(not exists(select 1 from menus.requests where result::text like '%'||:'token'||'%' or payload::text like '%'||:'token'||'%'),'Secret absent des requêtes');
select is((select token_hash from menus.agent_tokens where id=:'token_id'),extensions.digest(:'token','sha256'),'Seul le hachage est stocké');
select is(has_function_privilege('authenticated','public.menus_token_execute(text,text,jsonb)','execute'),false,'RPC réservée à anon');
select is(has_function_privilege('service_role','public.menus_token_execute(text,text,jsonb)','execute'),false,'RPC non accordée au rôle service');
select tests.authenticate_as_anon();
select is(jsonb_array_length(public.menus_token_execute(:'token','calendars_list')->'calendars'),1,'Un seul calendrier autorisé');
select throws_ok(format('select public.menus_token_execute(%L,''entry_delete'',%L::jsonb)',:'token',jsonb_build_object('calendar_id',:'calendar','id',gen_random_uuid(),'expected_revision',1,'request_id',gen_random_uuid())),'42501','calendar_access_denied','Lecture seule');
select throws_ok(format('select public.menus_token_execute(%L,''image_access'',%L::jsonb)',:'token',jsonb_build_object('calendar_id',:'calendar')),'42501',null,'Photo refusée en lecture seule');
select tests.clear_authentication();
update menus.agent_grants set writable=true where client_id=:'client_id';
select tests.authenticate_as_anon();
select is(public.menus_token_execute(:'token','image_access',jsonb_build_object('calendar_id',:'calendar'))->>'client',:'client_id','Photo permise en écriture, au nom du jeton');
select tests.clear_authentication();
update menus.agent_grants set writable=false where client_id=:'client_id';
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''snapshot'')',:'token'),'42501','agent_action_denied','Action réservée à l’app');
select throws_ok('select public.menus_token_execute(''pcs_invalid'',''calendars_list'')','42501','invalid_token','Jeton inconnu');
select tests.clear_authentication();
select ok((select last_used_at is not null from menus.agent_tokens where id=:'token_id'),'Dernière utilisation renseignée');
update menus.agent_tokens set last_used_at=now()-interval '30 minutes' where id=:'token_id';
select tests.authenticate_as_anon();
select public.menus_token_execute(:'token','calendars_list');
select tests.clear_authentication();
select is((select last_used_at from menus.agent_tokens where id=:'token_id'),now()-interval '30 minutes','Pas de réécriture avant une heure');
update auth.users set banned_until=now()+interval '1 hour' where id=:'owner';
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''calendars_list'')',:'token'),'42501','invalid_token','Compte suspendu');
select tests.clear_authentication();
update auth.users set banned_until=null where id=:'owner';
update menus.agent_tokens set expires_at=now()-interval '1 second' where id=:'token_id';
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''calendars_list'')',:'token'),'42501','invalid_token','Jeton expiré');
select tests.clear_authentication();
update menus.agent_tokens set expires_at=now()+interval '90 days' where id=:'token_id';
select tests.authenticate_as(:'owner');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','authenticated','client_id',:'client_id')::text,true);
select throws_ok('select public.menus_execute(''calendars_list'')','42501','session_revoked','Identité pat simulée refusée');
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_revoke',jsonb_build_object('client_id',:'client_id','request_id',gen_random_uuid()));
select is(jsonb_array_length(public.menus_execute('agent_grants')->'grants'),0,'Révocation retire le jeton de la liste');
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''calendars_list'')',:'token'),'42501','invalid_token','Jeton révoqué');
-- Le membre ne peut déléguer que ses droits ; le jeton reste révocable une fois son accès retiré.
select tests.clear_authentication();
insert into menus.members(calendar_id,user_id,role) values(:'calendar',:'member','viewer');
select tests.authenticate_as(:'member');
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_build_object('name','X','days',30,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'calendar','writable',true)))),'42501',null,'Un lecteur ne délègue pas l’écriture');
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_build_object('name','X','days',30,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'private_calendar','writable',false)))),'42501',null,'Calendrier privé inaccessible');
select tests.clear_authentication();
update menus.members set role='editor' where calendar_id=:'calendar' and user_id=:'member';
select tests.authenticate_as(:'member');
select public.menus_execute('token_create',jsonb_build_object('name','Editeur','days',30,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'calendar','writable',true)))) as editor_created \gset
select :'editor_created'::jsonb->>'token' as editor_token \gset
select tests.authenticate_as_anon();
select public.menus_token_execute(:'editor_token','entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-01-04','servings',2,'request_id',gen_random_uuid(),'recipe','{"@context":"https://schema.org","@type":"Recipe","name":"Raclette","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},"recipeIngredient":[{"@type":"PropertyValue","name":"Pommes de terre","value":250,"unitCode":"GRM"}],"recipeInstructions":[{"@type":"HowToStep","text":"Cuire les pommes de terre."}]}'::jsonb)) as editor_entry \gset
select is((:'editor_entry'::jsonb->'entry'->>'servings')::numeric,2::numeric,'Écriture autorisée');
select tests.authenticate_as(:'owner');
select public.menus_execute('member_remove',jsonb_build_object('calendar_id',:'calendar','user_id',:'member','request_id',gen_random_uuid()));
select tests.authenticate_as_anon();
select is(jsonb_array_length(public.menus_token_execute(:'editor_token','calendars_list')->'calendars'),0,'Retrait du membre : aucun accès');
select throws_ok(format('select public.menus_token_execute(%L,''entry_get'',%L::jsonb)',:'editor_token',jsonb_build_object('calendar_id',:'calendar','id',:'editor_entry'::jsonb->'entry'->>'id')),'42501','calendar_access_denied','Retrait du membre : recette inaccessible');
select tests.authenticate_as(:'member');
select is(jsonb_array_length(public.menus_execute('agent_grants')->'grants'),1,'Jeton sans droits toujours révocable');
select public.menus_execute('agent_revoke',jsonb_build_object('client_id',:'editor_created'::jsonb->>'client_id','request_id',gen_random_uuid()));
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''calendars_list'')',:'editor_token'),'42501','invalid_token','Jeton du membre révoqué');
select tests.authenticate_as(:'owner');
select count(*) from (select public.menus_execute('token_create',jsonb_set(:'args'::jsonb,'{request_id}',to_jsonb(gen_random_uuid()))) from generate_series(1,10)) t;
select throws_ok(format('select public.menus_execute(''token_create'',%L::jsonb)',jsonb_set(:'args'::jsonb,'{request_id}',to_jsonb(gen_random_uuid()))),'23514','token_limit','Plafond de dix jetons');
select tests.clear_authentication();
delete from auth.users where id=:'owner';
select is((select count(*) from menus.agent_tokens where user_id=:'owner'),0::bigint,'Suppression du compte en cascade');
select * from finish();
rollback;
