-- #385 : agents connectés dans l'instantané des menus.
begin;
\ir 00_helpers.psql
select plan(20);

select tests.create_user('agents-owner@example.invalid') as owner \gset
select tests.create_user('agents-member@example.invalid') as member \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'member');
insert into menus.calendars(id,owner_id,name) values('00000000-0385-4000-8000-00000000000b',:'owner','Famille') returning id as cal \gset
insert into menus.calendars(id,owner_id,name) values('00000000-0385-4000-8000-00000000000a',:'owner','Autre') returning id as other_cal \gset
insert into menus.members(calendar_id,user_id,role) values(:'cal',:'member','editor');
insert into auth.oauth_clients(id,registration_type,redirect_uris,grant_types,client_name,token_endpoint_auth_method) values
 ('00000000-0385-4000-8000-000000000002','dynamic','https://agent.example.invalid/cb','authorization_code','Claude','none'),
 ('00000000-0385-4000-8000-000000000001','dynamic','https://agent.example.invalid/cb','authorization_code',null,'none'),
 ('00000000-0385-4000-8000-000000000003','dynamic','https://agent.example.invalid/cb','authorization_code','Jamais connecté','none');

create function tests.agents() returns jsonb language sql as $$ select public.menus_execute('snapshot')->'agents' $$;
create function tests.grant_agent(client text,calendars jsonb) returns jsonb language sql as $$
 select public.menus_execute('agent_grant',jsonb_build_object('client_id',client,'calendars',calendars,'request_id',gen_random_uuid())) $$;
grant execute on function tests.agents(),tests.grant_agent(text,jsonb) to authenticated;

select tests.authenticate_as(:'owner');
select is(tests.agents(),'[]'::jsonb,'Aucun agent : liste vide, jamais absente');
select ok(public.menus_execute('snapshot') ?& array['calendars','entries','batches','invitations','favorites'],'Les autres champs restent');
select tests.grant_agent('00000000-0385-4000-8000-000000000002',jsonb_build_array(jsonb_build_object('id',:'cal','writable',false),jsonb_build_object('id',:'other_cal','writable',true)));
select is(tests.agents(),jsonb_build_array(jsonb_build_object('client_id','00000000-0385-4000-8000-000000000002','name','Claude','kind','oauth','calendars',
 jsonb_build_array(jsonb_build_object('id',:'other_cal','writable',true),jsonb_build_object('id',:'cal','writable',false)))),'Client OAuth : nom, droits par calendrier, triés');
select tests.grant_agent('00000000-0385-4000-8000-000000000001',jsonb_build_array(jsonb_build_object('id',:'cal')));
select is(tests.agents()->0->>'client_id','00000000-0385-4000-8000-000000000001','Agents triés par identifiant');
select is(tests.agents()->0->'name','null'::jsonb,'Client sans nom : null');
select is(jsonb_array_length(tests.agents()),2,'Client jamais autorisé : absent');
select is(tests.agents(),tests.agents(),'Deux lectures sans changement sont identiques');

-- Droit d'écriture donné depuis l'app : les autres calendriers sont renvoyés avec lui.
select tests.grant_agent('00000000-0385-4000-8000-000000000002',jsonb_build_array(jsonb_build_object('id',:'other_cal','writable',true),jsonb_build_object('id',:'cal','writable',true)));
select is(tests.agents()->1->'calendars',jsonb_build_array(jsonb_build_object('id',:'other_cal','writable',true),jsonb_build_object('id',:'cal','writable',true)),'Écriture donnée par agent_grant : visible aussitôt');

-- Jetons personnels.
select public.menus_execute('token_create',jsonb_build_object('name','Maison','days',30,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'cal','writable',true)))) as created \gset
select is(tests.agents()->2,jsonb_build_object('client_id',:'created'::jsonb->>'client_id','name','Maison','kind','token','calendars',jsonb_build_array(jsonb_build_object('id',:'cal','writable',true))),'Jeton valide');
select ok(tests.agents()::text not like '%'||(:'created'::jsonb->>'token')||'%' and not (tests.agents()->2 ? 'hint'),'Ni jeton ni indice');
select tests.clear_authentication();
update menus.agent_tokens set expires_at=now()-interval '1 second' where user_id=:'owner';
select tests.authenticate_as(:'owner');
select is(jsonb_array_length(tests.agents()),2,'Jeton expiré : absent');
select is(jsonb_array_length(public.menus_execute('agent_grants')->'grants'),4,'agent_grants inchangé : une ligne par droit, jeton expiré compris');
select tests.clear_authentication();
update menus.agent_tokens set expires_at=now()+interval '1 day' where user_id=:'owner';
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_revoke',jsonb_build_object('client_id',:'created'::jsonb->>'client_id','request_id',gen_random_uuid()));
select is(jsonb_array_length(tests.agents()),2,'Jeton révoqué : absent');

-- Autre membre : ses agents seulement, avec ses droits actuels.
select tests.authenticate_as(:'member');
select is(tests.agents(),'[]'::jsonb,'Les agents du propriétaire ne sont pas révélés à un membre');
select tests.grant_agent('00000000-0385-4000-8000-000000000002',jsonb_build_array(jsonb_build_object('id',:'cal','writable',true)));
select is(tests.agents()->0->'calendars'->0->'writable','true'::jsonb,'Éditeur : écriture');
select tests.clear_authentication();
update menus.members set role='viewer' where user_id=:'member';
select tests.authenticate_as(:'member');
select is(tests.agents()->0->'calendars'->0->'writable','false'::jsonb,'Éditeur devenu lecteur : plus d’écriture');
select tests.clear_authentication();
delete from menus.members where user_id=:'member';
select tests.authenticate_as(:'member');
select is(tests.agents()->0->'calendars','[]'::jsonb,'Calendrier quitté : agent sans calendrier');

-- Fonction interne, et révocation d'un client OAuth.
select tests.clear_authentication();
select ok(not has_function_privilege('anon','menus.connected_agents(uuid)','execute') and not has_function_privilege('authenticated','menus.connected_agents(uuid)','execute')
 and not has_function_privilege('menu_agent','menus.connected_agents(uuid)','execute'),'Fonction interne fermée aux clients');
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_revoke',jsonb_build_object('client_id','00000000-0385-4000-8000-000000000002','request_id',gen_random_uuid()));
select is(jsonb_array_length(tests.agents()),1,'Client révoqué : absent');
select tests.clear_authentication();
update auth.oauth_clients set deleted_at=now() where id='00000000-0385-4000-8000-000000000001';
select tests.authenticate_as(:'owner');
select is(tests.agents(),'[]'::jsonb,'Client supprimé chez Auth : absent');
select * from finish();
rollback;
