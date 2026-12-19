begin;
\ir 00_helpers.psql
select plan(32);

select '{"@context":"https://schema.org","@type":"Recipe","name":"Bœuf mariné","prepTime":"PT20M","cookTime":"PT15M","totalTime":"PT12H35M",
"recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},
"recipeIngredient":[{"@type":"PropertyValue","name":"bavette de bœuf","value":150,"unitCode":"GRM"},{"@type":"PropertyValue","name":"sauce soja salée","value":30,"unitCode":"MLT"}],
"recipeInstructions":[
{"@type":"HowToStep","text":"Mélanger la sauce soja dans un plat creux et y retourner la bavette de bœuf pour bien l''enrober."},
{"@type":"HowToStep","text":"Couvrir et laisser mariner la bavette 12 h au réfrigérateur, en la retournant une fois."},
{"@type":"HowToStep","text":"Saisir la bavette dans une poêle très chaude, 3 min par face, puis la laisser reposer 2 min avant de la trancher."}]}' as marinated \gset
select ok(menus.validate_recipe(:'marinated'),'v1');
select ok(menus.validate_recipe(jsonb_set(:'marinated','{recipeInstructions,0,ingredientRefs}','[0,1]')),'indices distincts');
select ok(not menus.validate_recipe(jsonb_set(:'marinated','{recipeInstructions,0,ingredientRefs}',v::jsonb)),v)
from unnest(array['[0,0]','[-1]','[2]','[0.1]','["1"]']) v;
select is(menus.recipe_error(jsonb_set(:'marinated','{recipeInstructions,0,timeRequired}','"PT"')),'invalid_recipe: recipeInstructions[0].timeRequired','durée');
select ok(not menus.validate_recipe(jsonb_set(:'marinated','{image}','{"contentUrl":"https://example.org"}')),'adresse interdite');
select tests.create_user('image@example.org') as u \gset
insert into menus.calendars(owner_id,name) values(:'u','A') returning id as cal \gset
select jsonb_set(:'marinated','{image}',jsonb_build_object('@type','ImageObject','identifier','sha256:'||repeat('a',64),'width',800,'height',600,'creditText','exemple')) as photo \gset
select throws_ok(format('insert into menus.entries(calendar_id,date,position,recipe) values(%L,current_date,0,%L)',:'cal',:'photo'),'23514','invalid_recipe: image','empreinte inconnue');
insert into menus.images(id,bytes,width,height) values('sha256:'||repeat('a',64),1000,800,600);
insert into menus.image_refs(image_id,calendar_id,expires_at,credit) values('sha256:'||repeat('a',64),:'cal',now()+interval '1 hour','exemple');
insert into menus.entries(calendar_id,date,position,recipe) values(:'cal',current_date,0,:'photo');
select is((select count(*) from menus.image_refs where calendar_id=:'cal' and entry_id is not null),1::bigint,'référence permanente');
select is(public.menu_image_service('attach',jsonb_build_object('uid',:'u','calendar_id',:'cal',
 'identifier','sha256:'||repeat('a',64),'creditText','autre source'))->>'creditText','exemple','crédit stable si deux sources fournissent la même photo');
select tests.create_user('stranger@example.org') as stranger \gset
insert into menus.calendars(owner_id,name) values(:'stranger','B') returning id as other \gset
select throws_ok(format('insert into menus.entries(calendar_id,date,position,recipe) values(%L,current_date,0,%L)',:'other',:'photo'),'23514','invalid_recipe: image','autre calendrier');
select 'aa/'||repeat('a',64)||'/full.webp' as path \gset
insert into storage.objects(bucket_id,name) values('menu-images',:'path'),('menu-images-incoming',:'path');
select tests.authenticate_as(:'u');
select is((select count(*) from storage.objects where name=:'path'),1::bigint,'lecture du dérivé uniquement');
reset role;
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),0::bigint,'aucune lecture étrangère');
reset role;
update auth.users set email_confirmed_at=now() where id in (:'u',:'stranger');
update menus.entries set servings=2,recipe=jsonb_set(recipe,'{recipeIngredient,0,image}',recipe->'image') where calendar_id=:'cal';
select tests.authenticate_as(:'u');
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'cal','start_date',current_date,'end_date',current_date,'request_id',gen_random_uuid()))->>'list_id' as lid \gset
reset role;
insert into public.list_members(list_id,user_id,role,added_by) values(:'lid',:'stranger','editor',:'u');
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),1::bigint,'photo de l’ingrédient pour le membre de la liste');
reset role;
delete from public.list_members where list_id=:'lid' and user_id=:'stranger';
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),0::bigint,'révocation immédiate');
reset role;
-- Photo modifiée dans le plat : la liste déjà générée perd l'accès à l'ancienne image (relecture #288).
insert into public.list_members(list_id,user_id,role,added_by) values(:'lid',:'stranger','editor',:'u');
insert into menus.images(id,bytes,width,height) values('sha256:'||repeat('b',64),1000,800,600);
insert into menus.image_refs(image_id,calendar_id,expires_at,credit) values('sha256:'||repeat('b',64),:'cal',now()+interval '1 hour','exemple');
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),1::bigint,'membre de nouveau lecteur');
reset role;
update menus.entries set recipe=jsonb_set(recipe,'{recipeIngredient,0,image,identifier}',to_jsonb('sha256:'||repeat('b',64))) where calendar_id=:'cal';
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),0::bigint,'ancienne photo de l’ingrédient illisible depuis la liste');
reset role;
select is((select count(*) from menus.image_refs where list_id=:'lid' and image_id='sha256:'||repeat('a',64)),0::bigint,'référence de liste retirée');
select is((select count(*) from menus.image_refs where calendar_id=:'cal' and entry_id is not null and batch_id is null and image_id='sha256:'||repeat('a',64)),1::bigint,'photo du plat toujours référencée');
-- Défense en profondeur : une référence de liste restée en place ne donne aucun droit sans l'image dans le plat.
insert into menus.image_refs(image_id,list_id,entry_id,batch_id)
 select 'sha256:'||repeat('a',64),:'lid',entry_id,batch_id from menus.item_sources limit 1;
select tests.authenticate_as(:'stranger');
select is((select count(*) from storage.objects where name=:'path'),0::bigint,'référence périmée sans effet');
reset role;
delete from menus.image_refs where list_id=:'lid' and image_id='sha256:'||repeat('a',64);
delete from public.list_members where list_id=:'lid' and user_id=:'stranger';

-- Lien d'envoi : réservé pendant la réception, consommé seulement après réception valide (relecture #288).
insert into menus.uploads(uid,cal,mime,bytes) values(:'u',:'cal','image/png',1000) returning id as up \gset
select public.menu_image_service('claim',jsonb_build_object('upload_id',:'up'))->>'lease' as lease \gset
select throws_ok(format('select public.menu_image_service(''claim'',%L)',jsonb_build_object('upload_id',:'up')),'23514','request_in_progress','envoi concurrent refusé');
select throws_ok(format('select public.menu_image_service(''complete'',%L)',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',gen_random_uuid(),'upload_id',:'up')),'23514','upload_missing','rien à valider avant réception');
select public.menu_image_service('unclaim',jsonb_build_object('upload_id',:'up','lease',:'lease'));
select ok(not (select used from menus.uploads where id=:'up'),'envoi refusé : lien non consommé');
select public.menu_image_service('claim',jsonb_build_object('upload_id',:'up'))->>'lease' as lease \gset
select throws_ok(format('select public.menu_image_service(''received'',%L)',jsonb_build_object('upload_id',:'up','lease',gen_random_uuid())),'23514','upload_expired','bail étranger refusé');
select public.menu_image_service('received',jsonb_build_object('upload_id',:'up','lease',:'lease'));
select ok((select used and lease is null from menus.uploads where id=:'up'),'consommé après réception');
select throws_ok(format('select public.menu_image_service(''claim'',%L)',jsonb_build_object('upload_id',:'up')),'23514','upload_expired','lien à usage unique');

-- Erreur transitoire : rien n'est mémorisé, la même requête reprend aussitôt (relecture #288).
select gen_random_uuid() as rid \gset
select is(public.menu_image_service('begin',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',:'rid','fingerprint','f1')),'{}'::jsonb,'première tentative');
select public.menu_image_service('prepared',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',:'rid','prepared','{"recipe":{}}'::jsonb));
select throws_ok(format('select public.menu_image_service(''begin'',%L)',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',:'rid','fingerprint','f1')),'23514','request_in_progress','tentative en cours protégée');
select public.menu_image_service('release',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',:'rid'));
select is(public.menu_image_service('begin',jsonb_build_object('uid',:'u','calendar_id',:'cal','request_id',:'rid','fingerprint','f1')),'{"prepared":{"recipe":{}}}'::jsonb,'reprise immédiate avec la recette préparée');
delete from menus.image_refs where calendar_id=:'cal' and expires_at is not null;
delete from menus.entries where calendar_id=:'cal';
select is((select orphaned_at from menus.images where id='sha256:'||repeat('a',64)),now(),'début des sept jours');
select * from finish();
rollback;
