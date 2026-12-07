begin;
\ir 00_helpers.psql
select plan(33);
grant usage on schema extensions to menu_agent;
select tests.create_user('menus-owner@example.invalid') as owner \gset
select tests.create_user('menus-other@example.invalid') as other \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'other');
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Menus test','request_id',gen_random_uuid())) as created \gset
select (:'created'::jsonb->>'calendar_id') as calendar \gset
select is((public.menus_execute('calendars_list')->'calendars'->0->>'name'),'Menus test','Calendrier visible au propriétaire');
select public.menus_execute('entry_create', jsonb_build_object('calendar_id',:'calendar','date','2027-01-04','servings',3,'request_id','00000000-0158-4000-8000-000000000001','recipe',
'{"@context":"https://schema.org","@type":"Recipe","name":"Raclette","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},"recipeIngredient":[{"@type":"PropertyValue","name":"Pommes de terre","value":250,"unitCode":"GRM"}],"recipeInstructions":[{"@type":"HowToStep","text":"Cuire les pommes de terre."}]}'::jsonb)) as entry \gset
select (:'entry'::jsonb->'entry'->>'id') as entry_id \gset
select is((:'entry'::jsonb->'entry'->>'position')::integer,0,'Premier plat au rang zéro');
select is((public.menus_execute('entry_get',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id'))->'entry'->>'servings')::numeric,3::numeric,'Parts enregistrées');
select throws_ok(format('select public.menus_execute(''entry_update'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','request_id',gen_random_uuid(),'expected_revision',99,'servings',4)), '40001','revision_conflict','Conflit de révision refusé');
select throws_ok(format('select public.menus_execute(''entry_update'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','request_id',gen_random_uuid(),'expected_revision',1,'recipe','{}'::jsonb)), '23514',null,'Recette invalide refusée');
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-01-04','end_date','2027-01-10','request_id','00000000-0158-4000-8000-000000000002')) as batch \gset
select (:'batch'::jsonb->>'list_id') as list_id,(:'batch'::jsonb->>'batch_id') as batch_id \gset
select is((public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-01-04','end_date','2027-01-10','request_id','00000000-0158-4000-8000-000000000002'))->>'list_id'),:'list_id','Génération idempotente');
select is((select quantity from public.list_items where list_id=:'list_id'),'750 g','Quantité calculée exactement');
select throws_ok(format('select public.menus_execute(''shopping_complete'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'batch_id','request_id',gen_random_uuid())),'23514','unchecked_items','Confirmation nécessaire si achats non cochés');
select public.menus_execute('shopping_complete',jsonb_build_object('calendar_id',:'calendar','id',:'batch_id','confirm_missing',true,'request_id',gen_random_uuid()));
select is((public.menus_execute('snapshot')->'entries'->0->>'ready')::boolean,true,'Plat prêt après fin des courses');
select public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','expected_revision',1,'servings',4,'request_id',gen_random_uuid()));
select is((public.menus_execute('snapshot')->'entries'->0->>'ready')::boolean,false,'Modification invalide la couverture');
select is((public.menus_execute('snapshot')->'entries'->0->>'shopping_outdated')::boolean,true,'Couverture obsolète signalée');
select throws_ok(format('select public.menus_execute(''entry_update'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','request_id',gen_random_uuid(),'expected_revision',2,'servings',1.0001)), '23514','invalid_parts_precision','Parts trop précises refusées sans arrondi silencieux');
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-01-04','end_date','2027-01-10','request_id',gen_random_uuid()));
select is((public.menus_execute('snapshot')->'entries'->0->>'shopping_outdated')::boolean,false,'Nouvelle génération couvre la recette modifiée');
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-01-04','position',0,'servings',3,'request_id',gen_random_uuid(),'recipe',:'entry'::jsonb->'entry'->'recipe'));
select is((public.menus_execute('entry_get',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id'))->'entry'->>'position')::integer,1,'Insertion au début décale les plats existants');
-- Agrégation de plusieurs plats et conversion kg/g, sans toucher les listes déjà générées.
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-01-05','servings',2,'request_id',gen_random_uuid(),'recipe',jsonb_set(:'entry'::jsonb->'entry'->'recipe','{recipeIngredient}','[{"@type":"PropertyValue","name":"Pommes de terre","value":0.125,"unitCode":"KGM"}]'::jsonb)));
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-01-04','end_date','2027-01-05','request_id',gen_random_uuid()))->>'list_id' as combined_list \gset
select is((select quantity from public.list_items where list_id=:'combined_list'),'2000 g','Plusieurs plats : parts et conversion kg/g agrégées');
select is((select quantity from public.list_items where list_id=:'list_id'),'750 g','Liste précédente conservée comme instantané');
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-01-06','request_id',gen_random_uuid(),'recipe',:'entry'::jsonb->'entry'->'recipe'));
select throws_ok(format('select public.menus_execute(''shopping_generate'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','start_date','2027-01-06','end_date','2027-01-06','request_id',gen_random_uuid())),'23514','parts_required','Parts inconnues bloquent les courses');
select throws_ok(format('select public.menus_execute(''invite'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','email','menus-owner@example.invalid','request_id',gen_random_uuid())),'23514','self_invitation','Auto-invitation refusée');
select public.menus_execute('invite',jsonb_build_object('calendar_id',:'calendar','email','menus-other@example.invalid','role','viewer','request_id',gen_random_uuid()));
select tests.authenticate_as(:'other');
select is(jsonb_array_length(public.menus_execute('calendars_list')->'calendars'),0,'Invitation non acceptée sans accès');
select public.menus_execute('snapshot')->'invitations'->0->>'id' as invitation \gset
select public.menus_execute('invitation_accept',jsonb_build_object('id',:'invitation','request_id',gen_random_uuid()));
select is(jsonb_array_length(public.menus_execute('calendars_list')->'calendars'),1,'Invitation acceptée donne accès');
select is((select count(*) from public.list_items where list_id=:'list_id'),1::bigint,'Liste dérivée accessible au nouveau membre');
select throws_ok(format('select public.menus_execute(''entry_delete'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','expected_revision',2,'request_id',gen_random_uuid())),'42501','calendar_access_denied','Lecteur ne supprime pas de plat');
select tests.authenticate_as(:'owner');
select throws_ok(format('select public.menus_execute(''invite'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','email','menus-other@example.invalid','request_id',gen_random_uuid())),'23514','already_member','Invitation ne change pas le rôle d’un membre existant');
select tests.clear_authentication();
select is(has_function_privilege('menu_agent','public.delete_my_account()','execute'),false,'Agent ne peut pas supprimer le compte');
select is(has_table_privilege('menu_agent','public.lists','select'),false,'Agent ne peut pas lire les listes directement');
select is(has_function_privilege('menu_agent','public.menus_execute(text,jsonb)','execute'),true,'Agent limité au point d’entrée menus');
select is(public.menus_access_token_hook('{"claims":{"role":"authenticated","client_id":"agent"}}')->'claims'->>'role','menu_agent','Hook isole le rôle agent');
select is(public.menus_access_token_hook('{"claims":{"role":"authenticated"}}')->'claims'->>'role','authenticated','Hook préserve les sessions mobiles');
insert into auth.sessions(id,user_id,created_at,updated_at) values('00000000-0158-4000-8000-000000000003',:'owner',now(),now());
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','test-client','session_id','00000000-0158-4000-8000-000000000003')::text,true);
set local role menu_agent;
select is(jsonb_array_length(public.menus_execute('calendars_list')->'calendars'),0,'Agent sans consentement ne voit aucun calendrier');
select throws_ok($$ select public.menus_execute('snapshot') $$,'42501','agent_action_denied','Agent ne peut pas appeler le dashboard mobile');
reset role;
insert into menus.agent_grants values(:'owner','test-client',:'calendar',false);
set local role menu_agent;
select is(jsonb_array_length(public.menus_execute('calendars_list')->'calendars'),1,'Consentement ouvre le seul calendrier accordé');
select throws_ok(format('select public.menus_execute(''entry_delete'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','id',:'entry_id','expected_revision',2,'request_id',gen_random_uuid())),'42501','calendar_access_denied','Agent en lecture seule ne modifie pas');
reset role;
delete from menus.agent_grants where user_id=:'owner';
set local role menu_agent;
select is(jsonb_array_length(public.menus_execute('calendars_list')->'calendars'),0,'Retrait du consentement immédiatement effectif');
reset role;
select * from finish();
rollback;
