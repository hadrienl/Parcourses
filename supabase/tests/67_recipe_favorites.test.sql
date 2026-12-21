-- #235 : recettes favorites persistantes, consentement des agents et photos des favoris.
begin;
\ir 00_helpers.psql
select plan(76);

select tests.create_user('fav-owner@example.invalid') as owner \gset
select tests.create_user('fav-viewer@example.invalid') as viewer \gset
select tests.create_user('fav-stranger@example.invalid') as stranger \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'viewer',:'stranger');
select '{"@context":"https://schema.org","@type":"Recipe","name":"Raclette","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},"recipeIngredient":[{"@type":"PropertyValue","name":"pommes de terre","value":250,"unitCode":"GRM"}],"recipeInstructions":[{"@type":"HowToStep","text":"Cuire les pommes de terre."}]}' as raclette \gset
select jsonb_set(:'raclette'::jsonb,'{recipeIngredient,0,value}','300') as variant \gset

insert into menus.calendars(owner_id,name) values(:'owner','Famille') returning id as cal \gset
insert into menus.calendars(owner_id,name) values(:'owner','Autre') returning id as other_cal \gset
insert into menus.members(calendar_id,user_id,role) values(:'cal',:'viewer','viewer');
insert into menus.entries(calendar_id,date,position,servings,recipe) values(:'cal','2027-01-04',0,4,:'raclette') returning id as entry \gset
insert into menus.entries(calendar_id,date,position,servings,recipe) values(:'cal','2027-01-11',0,2,:'raclette') returning id as same_entry \gset
insert into menus.entries(calendar_id,date,position,servings,recipe) values(:'cal','2027-01-18',0,3,:'variant') returning id as variant_entry \gset

-- Ajout depuis l'app : copie du repas à la révision affichée.
select tests.authenticate_as(:'owner');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'entry','expected_revision',2,'request_id',gen_random_uuid())),'40001','revision_conflict','Révision périmée refusée');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'entry','expected_revision',1)),'23514','request_id_required','request_id exigée');
select gen_random_uuid() as add_rid \gset
select public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'entry','expected_revision',1,'request_id',:'add_rid'))->>'favorite_id' as fav \gset
select ok(:'fav' is not null,'Favori créé avec un identifiant');
select is(public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'entry','expected_revision',1,'request_id',:'add_rid'))->>'favorite_id',:'fav','Rejeu : même favori');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'same_entry','expected_revision',1,'request_id',:'add_rid')),'23514','idempotency_conflict','Même request_id, autre demande');
select is(public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'same_entry','expected_revision',1,'request_id',gen_random_uuid()))->>'favorite_id',:'fav','Même contenu, autre repas : pas de doublon');
select public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'variant_entry','expected_revision',1,'request_id',gen_random_uuid()))->>'favorite_id' as variant_fav \gset
select isnt(:'variant_fav'::uuid,:'fav'::uuid,'Variante de même nom : favori distinct');
select public.menus_execute('snapshot') as snap \gset
select is(jsonb_array_length(:'snap'::jsonb->'favorites'),2,'Snapshot : deux favoris');
select is((select x->>'favorite_id' from jsonb_array_elements(:'snap'::jsonb->'entries') x where x->>'id'=:'same_entry'),:'fav','Snapshot : cœur plein sur chaque repas de même contenu');
select is((select x->>'favorite_id' from jsonb_array_elements(:'snap'::jsonb->'entries') x where x->>'id'=:'variant_entry'),:'variant_fav','Snapshot : cœur de la variante');
select is((select (f->>'servings')::numeric from jsonb_array_elements(:'snap'::jsonb->'favorites') f where f->>'id'=:'fav'),4::numeric,'Parts du repas d’origine conservées');
select ok(not (:'snap'::jsonb->'favorites'->0 ? 'user_id'),'Propriétaire non renvoyé');
select ok(:'snap'::jsonb ? 'calendars' and :'snap'::jsonb ? 'batches','Snapshot complet conservé');

-- Lecteur du calendrier : son propre favori, invisible du propriétaire. Inconnu : refusé.
select tests.authenticate_as(:'viewer');
select public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'entry','expected_revision',1,'request_id',gen_random_uuid()))->>'favorite_id' as viewer_fav \gset
select isnt(:'viewer_fav'::uuid,:'fav'::uuid,'Lecteur : favori à son nom');
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),1,'Lecteur : seulement ses favoris');
select is((select x->>'favorite_id' from jsonb_array_elements(public.menus_execute('snapshot')->'entries') x where x->>'id'=:'entry'),:'viewer_fav','Snapshot du lecteur : son propre favori');
select tests.authenticate_as(:'stranger');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'entry','expected_revision',1,'request_id',gen_random_uuid())),'P0002','entry_not_found','Sans accès au calendrier : refusé');
select is(public.menus_execute('favorite_remove',jsonb_build_object('favorite_id',:'fav','request_id',gen_random_uuid()))->'removed','false'::jsonb,'Retrait d’un favori d’autrui sans effet');
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),0,'Inconnu : aucun favori');
select throws_ok(format('select public.menus_execute(''favorite_get'',%L::jsonb)',jsonb_build_object('id',:'fav')),'P0002','favorite_not_found','Favori d’autrui illisible');
select throws_ok('select public.menus_execute(''favorite_get'',''{"id":"x"}'')','23514','invalid_arguments','Identifiant mal formé');
select tests.authenticate_as(:'owner');
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),2,'Propriétaire : favoris intacts');

-- La copie survit à la modification, à la suppression du repas et à la perte d'accès.
select tests.clear_authentication();
update menus.entries set recipe=jsonb_set(recipe,'{name}','"Raclette savoyarde"'),revision=revision+1 where id=:'entry';
delete from menus.entries where id=:'same_entry';
delete from menus.members where calendar_id=:'cal' and user_id=:'viewer';
select tests.authenticate_as(:'owner');
select is(public.menus_execute('favorite_get',jsonb_build_object('id',:'fav'))->'favorite'->'recipe'->>'name','Raclette','Copie inchangée après modification du repas');
select is((select f->'ingredients' from jsonb_array_elements(public.menus_execute('favorites_list')->'favorites') f where f->>'id'=:'fav'),'["pommes de terre"]'::jsonb,'Liste : résumé avec les noms des ingrédients');
select ok(not (public.menus_execute('favorites_list')->'favorites'->0 ? 'recipe'),'Liste : sans recette complète');
select ok(not (select x ? 'favorite_id' from jsonb_array_elements(public.menus_execute('snapshot')->'entries') x where x->>'id'=:'entry'),'Repas modifié : cœur vide');
select tests.authenticate_as(:'viewer');
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),1,'Lecteur retiré du calendrier : favori conservé');

-- Agent OAuth : aucun accès aux favoris sans consentement explicite.
select tests.clear_authentication();
insert into auth.oauth_clients(id,registration_type,redirect_uris,grant_types,client_name,token_endpoint_auth_method)
values('00000000-0235-4000-8000-000000000001','dynamic','https://agent.example.invalid/cb','authorization_code','Agent','none');
insert into auth.sessions(id,user_id,created_at,updated_at) values('00000000-0235-4000-8000-000000000002',:'owner',now(),now());
select tests.authenticate_as(:'owner');
select throws_ok(format('select public.menus_execute(''agent_grant'',%L::jsonb)',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','calendars',jsonb_build_array(jsonb_build_object('id',:'cal')),'read_favorites','yes','request_id',gen_random_uuid())),'23514','invalid_arguments','Consentement non booléen refusé');
select public.menus_execute('agent_grant',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','calendars',jsonb_build_array(jsonb_build_object('id',:'cal')),'request_id',gen_random_uuid()));
select tests.clear_authentication();
select is((select read_favorites from menus.agent_grants where client_id='00000000-0235-4000-8000-000000000001'),false,'Sans choix : favoris fermés');
select tests.authenticate_as(:'owner');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','00000000-0235-4000-8000-000000000001','session_id','00000000-0235-4000-8000-000000000002')::text,true);
select throws_ok('select public.menus_execute(''favorites_list'')','42501','favorites_access_denied','Agent sans consentement : refusé');
select tests.authenticate_as(:'owner');
select gen_random_uuid() as grant_rid \gset
select jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','calendars',jsonb_build_array(jsonb_build_object('id',:'cal')),'read_favorites',true,'request_id',:'grant_rid') as grant_args \gset
select public.menus_execute('agent_grant',:'grant_args'::jsonb);
select is(public.menus_execute('agent_grants')->'grants'->0->'read_favorites','true'::jsonb,'Consentement visible dans les agents autorisés');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','00000000-0235-4000-8000-000000000001','session_id','00000000-0235-4000-8000-000000000002')::text,true);
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),2,'Agent autorisé : favoris du compte seulement');
select is(public.menus_execute('favorite_get',jsonb_build_object('id',:'fav'))->'favorite'->>'id',:'fav','Agent autorisé : recette complète d’un favori');
select is(public.menus_execute('calendars_list')->'calendars'->0->'shared','false'::jsonb,'Calendrier sans autre membre : non partagé');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'entry','expected_revision',2,'request_id',gen_random_uuid())),'42501','agent_action_denied','Agent : aucune écriture de favori');
select throws_ok(format('select public.menus_execute(''favorite_remove'',%L::jsonb)',jsonb_build_object('favorite_id',:'fav','request_id',gen_random_uuid())),'42501','agent_action_denied','Agent : aucun retrait de favori');
select throws_ok('select public.menus_execute(''snapshot'')','42501','agent_action_denied','Agent : snapshot toujours refusé');
-- Nouveau consentement sans favoris, puis rejeu de l'ancien : le rejeu ne rouvre pas l'accès.
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_grant',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','calendars',jsonb_build_array(jsonb_build_object('id',:'cal')),'read_favorites',false,'request_id',gen_random_uuid()));
select public.menus_execute('agent_grant',:'grant_args'::jsonb);
select tests.clear_authentication();
select is((select read_favorites from menus.agent_grants where client_id='00000000-0235-4000-8000-000000000001'),false,'Rejeu d’un ancien consentement sans effet');
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_grant',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','calendars',jsonb_build_array(jsonb_build_object('id',:'cal')),'read_favorites',true,'request_id',gen_random_uuid()));
-- Session OAuth révoquée, puis plus aucun calendrier accessible : accès fermé.
select tests.clear_authentication();
delete from auth.sessions where id='00000000-0235-4000-8000-000000000002';
select tests.authenticate_as(:'owner');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','00000000-0235-4000-8000-000000000001','session_id','00000000-0235-4000-8000-000000000002')::text,true);
select throws_ok('select public.menus_execute(''favorites_list'')','42501','session_revoked','Session révoquée : refusé');
select tests.clear_authentication();
insert into auth.sessions(id,user_id,created_at,updated_at) values('00000000-0235-4000-8000-000000000002',:'owner',now(),now());
select ok(menus.favorites_readable(:'owner','00000000-0235-4000-8000-000000000001'),'Mandat avec calendrier : lecture permise');
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_favorites_set',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','read_favorites',false,'request_id',gen_random_uuid()));
select tests.clear_authentication();
select ok(not menus.favorites_readable(:'owner','00000000-0235-4000-8000-000000000001'),'Lecture des favoris retirée seule, mandat gardé');
select is((select count(*) from menus.agent_grants where client_id='00000000-0235-4000-8000-000000000001'),1::bigint,'Calendriers du mandat intacts');
select tests.authenticate_as(:'owner');
select throws_ok(format('select public.menus_execute(''agent_favorites_set'',%L::jsonb)',jsonb_build_object('client_id','inconnu','read_favorites',true,'request_id',gen_random_uuid())),'P0002','agent_not_found','Agent inconnu');
select throws_ok(format('select public.menus_execute(''agent_favorites_set'',%L::jsonb)',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','read_favorites','oui','request_id',gen_random_uuid())),'23514','invalid_arguments','Choix non booléen refusé');
select public.menus_execute('agent_favorites_set',jsonb_build_object('client_id','00000000-0235-4000-8000-000000000001','read_favorites',true,'request_id',gen_random_uuid()));
select tests.clear_authentication();
select ok(not menus.favorites_readable(:'viewer','00000000-0235-4000-8000-000000000001'),'Mandat d’un autre compte : refusé');
delete from menus.agent_grants where client_id='00000000-0235-4000-8000-000000000001';
select ok(not menus.favorites_readable(:'owner','00000000-0235-4000-8000-000000000001'),'Mandat révoqué : refusé');

-- Jeton personnel : même consentement, décoché par défaut.
select tests.authenticate_as(:'owner');
select public.menus_execute('token_create',jsonb_build_object('name','Sans favoris','days',30,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'cal'))))->>'token' as closed_token \gset
select jsonb_build_object('name','Avec favoris','days',30,'read_favorites',true,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'cal'))) as token_args \gset
select public.menus_execute('token_create',:'token_args'::jsonb) as open_created \gset
select :'open_created'::jsonb->>'token' as open_token, :'open_created'::jsonb->>'client_id' as open_client \gset
select public.menus_execute('agent_favorites_set',jsonb_build_object('client_id',:'open_client','read_favorites',false,'request_id',gen_random_uuid()));
select public.menus_execute('token_create',:'token_args'::jsonb);
select tests.clear_authentication();
select ok(not menus.favorites_readable(:'owner',:'open_client'),'Rejeu de token_create : consentement retiré non rouvert');
select tests.authenticate_as(:'owner');
select public.menus_execute('agent_favorites_set',jsonb_build_object('client_id',:'open_client','read_favorites',true,'request_id',gen_random_uuid()));
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_token_execute(%L,''favorites_list'')',:'closed_token'),'42501','favorites_access_denied','Jeton sans consentement : refusé');
select is(jsonb_array_length(public.menus_token_execute(:'open_token','favorites_list')->'favorites'),2,'Jeton autorisé : favoris du compte');
select throws_ok(format('select public.menus_token_execute(%L,''favorite_remove'',%L::jsonb)',:'open_token',jsonb_build_object('favorite_id',:'fav','request_id',gen_random_uuid())),'42501','agent_action_denied','Jeton : aucun retrait');

-- Calendrier partagé : signalé à l'agent ; retirer le membre ferme les favoris à ses agents.
select tests.clear_authentication();
insert into menus.members(calendar_id,user_id,role) values(:'cal',:'stranger','viewer');
select tests.authenticate_as(:'owner');
select is(public.menus_execute('calendars_list')->'calendars'->0->'shared','true'::jsonb,'Calendrier avec un membre : partagé');
select tests.authenticate_as(:'stranger');
select is(public.menus_execute('calendars_list')->'calendars'->0->'shared','true'::jsonb,'Calendrier d’autrui : partagé');
select public.menus_execute('token_create',jsonb_build_object('name','Membre','days',30,'read_favorites',true,'request_id',gen_random_uuid(),'calendars',jsonb_build_array(jsonb_build_object('id',:'cal'))))->>'client_id' as member_client \gset
select tests.clear_authentication();
select ok(menus.favorites_readable(:'stranger',:'member_client'),'Membre : son agent lit ses favoris');
-- Plafond de 200 favoris par compte.
insert into menus.recipe_favorites(user_id,recipe) select :'stranger',jsonb_set(:'raclette'::jsonb,'{name}',to_jsonb('R'||g)) from generate_series(1,200) g;
select tests.authenticate_as(:'stranger');
select throws_ok(format('select public.menus_execute(''favorite_add'',%L::jsonb)',jsonb_build_object('entry_id',:'entry','expected_revision',2,'request_id',gen_random_uuid())),'23514','favorite_limit','Plafond de favoris');
select tests.authenticate_as(:'owner');
select public.menus_execute('member_remove',jsonb_build_object('calendar_id',:'cal','user_id',:'stranger','request_id',gen_random_uuid()));
select tests.clear_authentication();
select ok(not menus.favorites_readable(:'stranger',:'member_client'),'Membre retiré du seul calendrier du mandat : favoris fermés');

-- Photos : la copie garde ses fichiers après la disparition du calendrier source.
select tests.clear_authentication();
insert into menus.images(id,bytes,width,height) values('sha256:'||repeat('c',64),1000,800,600);
insert into menus.image_refs(image_id,calendar_id,expires_at,credit) values('sha256:'||repeat('c',64),:'other_cal',now()+interval '1 hour','exemple');
insert into menus.entries(calendar_id,date,position,servings,recipe)
values(:'other_cal','2027-02-01',0,2,jsonb_set(:'raclette'::jsonb,'{image}',jsonb_build_object('@type','ImageObject','identifier','sha256:'||repeat('c',64),'width',800,'height',600,'creditText','exemple','caption','Raclette')))
returning id as photo_entry \gset
select tests.authenticate_as(:'owner');
select public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'photo_entry','expected_revision',1,'request_id',gen_random_uuid()))->>'favorite_id' as photo_fav \gset
select tests.clear_authentication();
select is((select credit from menus.recipe_favorite_images where favorite_id=:'photo_fav'),'exemple','Référence de photo du favori, avec son crédit');
delete from menus.calendars where id=:'other_cal';
select is((select orphaned_at from menus.images where id='sha256:'||repeat('c',64)),null,'Calendrier supprimé : photo gardée par le favori');
-- La politique de Storage appelle menus.can_read_image par son OID ; ici, rôle postgres avec les claims du compte.
select tests.authenticate_as(:'owner');
select set_config('role','postgres',true);
select ok(menus.can_read_image('cc/'||repeat('c',64)||'/thumb.webp'),'Propriétaire : photo du favori lisible');
select tests.authenticate_as(:'viewer');
select set_config('role','postgres',true);
select ok(not menus.can_read_image('cc/'||repeat('c',64)||'/thumb.webp'),'Autre compte : photo illisible');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','pat:x')::text,true);
select ok(not menus.can_read_image('cc/'||repeat('c',64)||'/thumb.webp'),'Agent : pas de lecture directe du fichier');

-- Réutilisation par un agent autorisé : rattachement au calendrier cible avant l'écriture du plat.
select tests.clear_authentication();
select is(public.menu_image_service('resolve',jsonb_build_object('uid',:'owner','calendar_id',:'cal','ids',jsonb_build_array('sha256:'||repeat('c',64)))),'{}'::jsonb,'Sans client transmis : rien de rattaché');
select is(public.menu_image_service('resolve',jsonb_build_object('uid',:'owner','calendar_id',:'cal','client','pat:'||(select id from menus.agent_tokens where name='Sans favoris'),'ids',jsonb_build_array('sha256:'||repeat('c',64)))),'{}'::jsonb,'Agent sans consentement : rien de rattaché');
select is(public.menu_image_service('resolve',jsonb_build_object('uid',:'owner','calendar_id',:'cal','client','pat:'||(select id from menus.agent_tokens where name='Avec favoris'),'ids',jsonb_build_array('sha256:'||repeat('c',64))))->('sha256:'||repeat('c',64))->>'creditText','exemple','Agent autorisé : photo rattachée avec son crédit');
select is((select count(*) from menus.image_refs where calendar_id=:'cal' and image_id='sha256:'||repeat('c',64) and expires_at>now()),1::bigint,'Référence provisoire dans le calendrier cible');
select throws_ok(format('select public.menu_image_service(''resolve'',%L::jsonb)',jsonb_build_object('uid',:'viewer','calendar_id',:'cal','client',null,'ids',jsonb_build_array('sha256:'||repeat('c',64)))),'42501',null,'Lecteur sans écriture : refusé');
insert into menus.calendars(owner_id,name) values(:'owner','Vacances') returning id as holiday \gset
select is(public.menu_image_service('resolve',jsonb_build_object('uid',:'owner','calendar_id',:'holiday','client',null,'ids',jsonb_build_array('sha256:'||repeat('c',64))))->('sha256:'||repeat('c',64))->>'creditText','exemple','App (client null) : photo de son favori rattachée');
-- Deuxième favori avec la même photo.
insert into menus.entries(calendar_id,date,position,servings,recipe)
values(:'cal','2027-02-08',0,2,jsonb_set(:'variant'::jsonb,'{image}',jsonb_build_object('@type','ImageObject','identifier','sha256:'||repeat('c',64),'width',800,'height',600,'creditText','exemple','caption','Raclette')))
returning id as photo_entry2 \gset
select tests.authenticate_as(:'owner');
select public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'photo_entry2','expected_revision',1,'request_id',gen_random_uuid()))->>'favorite_id' as photo_fav2 \gset

-- Retirer le dernier favori libère la photo ; supprimer le compte emporte ses favoris.
select tests.clear_authentication();
delete from menus.image_refs where image_id='sha256:'||repeat('c',64);
select tests.authenticate_as(:'owner');
select public.menus_execute('favorite_remove',jsonb_build_object('favorite_id',:'photo_fav','request_id',gen_random_uuid()));
select tests.clear_authentication();
select is((select orphaned_at from menus.images where id='sha256:'||repeat('c',64)),null,'Photo encore dans un autre favori : gardée');
update menus.images set orphaned_at=now()-interval '8 days' where id='sha256:'||repeat('c',64);
select ok(not (public.menu_image_service('sweep','{}')->'images' ? ('sha256:'||repeat('c',64))),'Balayage : photo d’un favori épargnée');
select is(public.menu_image_service('remove',jsonb_build_object('identifier','sha256:'||repeat('c',64))),'false'::jsonb,'Suppression du fichier refusée');
update menus.images set orphaned_at=null where id='sha256:'||repeat('c',64);
select tests.authenticate_as(:'owner');
select public.menus_execute('favorite_remove',jsonb_build_object('favorite_id',:'photo_fav2','request_id',gen_random_uuid()));
select tests.clear_authentication();
select isnt((select orphaned_at from menus.images where id='sha256:'||repeat('c',64)),null,'Dernier favori retiré : photo orpheline');
-- Rejeu d'un ajout après retrait : même réponse, aucun favori recréé.
select tests.authenticate_as(:'owner');
select public.menus_execute('favorite_remove',jsonb_build_object('favorite_id',:'fav','request_id',gen_random_uuid()));
select is(public.menus_execute('favorite_add',jsonb_build_object('entry_id',:'entry','expected_revision',1,'request_id',:'add_rid'))->>'favorite_id',:'fav','Rejeu après retrait : réponse d’origine');
select throws_ok(format('select public.menus_execute(''favorite_get'',%L::jsonb)',jsonb_build_object('id',:'fav')),'P0002','favorite_not_found','Rejeu après retrait : favori non recréé');
select tests.clear_authentication();
delete from auth.users where id=:'viewer';
select is((select count(*) from menus.recipe_favorites where user_id=:'viewer'),0::bigint,'Compte supprimé : favoris supprimés');

-- Privilèges : aucune table ni fonction interne ouverte aux clients.
select is(has_table_privilege('authenticated','menus.recipe_favorites','select'),false,'Table privée');
select is(has_function_privilege('authenticated','menus.dispatch(text,jsonb)','execute'),false,'Aiguillage interne');
select is(has_function_privilege('menu_agent','menus.favorites_readable(uuid,text)','execute'),false,'Contrôle interne');

select * from finish();
rollback;
