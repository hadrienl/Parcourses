begin;
\ir 00_helpers.psql
select plan(17);
select tests.create_user('review-owner@example.invalid') as owner \gset
select tests.create_user('review-other@example.invalid') as other \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'other');
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Menus','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
select tests.clear_authentication();
insert into auth.oauth_clients(id,registration_type,redirect_uris,grant_types,client_name,client_type,token_endpoint_auth_method)
values('00000000-0000-4000-8000-00000000000c','dynamic','https://agent.example.invalid/cb','authorization_code','Agent','public','none');
insert into auth.oauth_authorizations(id,authorization_id,client_id,redirect_uri,scope,state,code_challenge,code_challenge_method,expires_at)
values(gen_random_uuid(),'review-test-1','00000000-0000-4000-8000-00000000000c','https://agent.example.invalid/cb','email','etat-secret','defi-secret','s256',now()+interval '3 minutes');

select is(has_function_privilege('authenticated','public.oauth_request_review(text)','execute'),true,'Ouverte aux comptes');
select is(has_function_privilege('anon','public.oauth_request_review(text)','execute'),false,'Fermée à anon');
select is(has_function_privilege('menu_agent','public.oauth_request_review(text)','execute'),false,'Fermée aux agents');

select tests.authenticate_as(:'owner');
select is(public.oauth_request_review('review-test-1'),null,'Agent jamais autorisé : première connexion');
select tests.clear_authentication();
insert into auth.oauth_consents(id,user_id,client_id,scopes,granted_at)
values(gen_random_uuid(),:'owner','00000000-0000-4000-8000-00000000000c','openid email',now());
insert into menus.agent_grants(user_id,client_id,calendar_id,writable)
values(:'owner','00000000-0000-4000-8000-00000000000c',:'calendar',true);

select tests.authenticate_as(:'owner');
select is(public.oauth_request_review('review-test-1'),jsonb_build_object('client_id','00000000-0000-4000-8000-00000000000c',
 'client_name','Agent','redirect_uri','https://agent.example.invalid/cb','scope','email',
 'grants',jsonb_build_array(jsonb_build_object('calendar_id',:'calendar','writable',true))),
 'Agent déjà autorisé : client, retour, portées et droits, sans état ni défi PKCE');
select is(public.oauth_request_review('review-inconnue'),null,'Demande inconnue');
select is(public.oauth_request_review(null),null,'Sans identifiant');
select tests.clear_authentication();
select ok((select status='pending' and user_id is null and authorization_code is null from auth.oauth_authorizations
 where authorization_id='review-test-1'),'La lecture n’approuve rien et ne lie pas la demande');
select is((select count(*) from menus.agent_grants where user_id=:'owner'),1::bigint,'La lecture n’écrit aucun droit');

select tests.authenticate_as(:'other');
select is(public.oauth_request_review('review-test-1'),null,'Autre compte, sans accord : rien');
select tests.clear_authentication();

select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','authenticated','client_id','00000000-0000-4000-8000-00000000000c')::text,true);
select is(public.oauth_request_review('review-test-1'),null,'Jeton d’agent : rien, même avec le rôle d’un compte');
select tests.clear_authentication();

update auth.oauth_authorizations set scope='email phone' where authorization_id='review-test-1';
select tests.authenticate_as(:'owner');
select is(public.oauth_request_review('review-test-1'),null,'Nouvelle portée demandée : nouvel accord');
select tests.clear_authentication();
update auth.oauth_authorizations set scope='email openid',user_id=:'owner' where authorization_id='review-test-1';
select tests.authenticate_as(:'owner');
select is(public.oauth_request_review('review-test-1'),null,'Demande déjà liée à un compte');
select tests.clear_authentication();
update auth.oauth_authorizations set user_id=null where authorization_id='review-test-1';
select tests.authenticate_as(:'owner');
select isnt(public.oauth_request_review('review-test-1'),null,'Portées couvertes, dans un autre ordre');
select tests.clear_authentication();
update auth.oauth_authorizations set created_at=now()-interval '10 minutes',expires_at=now()-interval '1 second' where authorization_id='review-test-1';
select tests.authenticate_as(:'owner');
select is(public.oauth_request_review('review-test-1'),null,'Demande expirée');
select tests.clear_authentication();
update auth.oauth_authorizations set expires_at=now()+interval '3 minutes' where authorization_id='review-test-1';
select tests.authenticate_as(:'owner');
select isnt(public.oauth_request_review('review-test-1'),null,'Témoin : de nouveau lisible');
select public.menus_execute('agent_revoke',jsonb_build_object('client_id','00000000-0000-4000-8000-00000000000c','request_id',gen_random_uuid()));
select is(public.oauth_request_review('review-test-1'),null,'Accord révoqué dans l’app : première connexion');
select * from finish();
rollback;
