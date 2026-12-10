-- #181 : lien article → recettes gardé par shopping_generate, lu par list_recipes (recette actuelle, tout lecteur
-- de la liste), rattrapage des listes déjà générées.
begin;
\ir 00_helpers.psql
select plan(49);
grant usage on schema extensions to menu_agent;

create or replace function tests.recipe(p_name text,p_ingredients jsonb) returns jsonb language sql as $$
 select jsonb_build_object('@context','https://schema.org','@type','Recipe','name',p_name,
  'recipeYield',jsonb_build_object('@type','QuantitativeValue','value',1,'unitText','portion'),
  'recipeIngredient',(select jsonb_agg(jsonb_build_object('@type','PropertyValue','name',i->>0,'value',(i->>1)::numeric,'unitCode',i->>2)) from jsonb_array_elements(p_ingredients) i),
  'recipeInstructions',jsonb_build_array(jsonb_build_object('@type','HowToStep','text','Cuire.')));
$$;
grant usage on schema tests to authenticated;
grant execute on function tests.recipe(text,jsonb) to authenticated;

select tests.create_user('lr-owner@example.invalid') as owner \gset
select tests.create_user('lr-shopper@example.invalid') as shopper \gset
select tests.create_user('lr-stranger@example.invalid') as stranger \gset
select tests.create_user('lr-editor@example.invalid') as editor \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'shopper',:'stranger',:'editor');

select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Semaine','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
-- Ratatouille (4 parts) : 100 g de tomates par part. Salade (2 parts) : 0,15 kg de tomates par part, plus une
-- seconde ligne « tomates » (même identité, même unité), de l'huile en ml, et des tomates à la pièce.
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-02-02','servings',4,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Ratatouille','[["Tomates",100,"GRM"],["Courgettes",1,"C62"]]')))->'entry'->>'id' as rata \gset
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-02-01','servings',2,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Salade','[["Tomates ",0.15,"KGM"],["Huile",1,"CLT"],["Tomates",1,"C62"],["Tomates",25,"GRM"]]')))->'entry'->>'id' as salade \gset
-- Hors de la période générée : jamais renvoyée.
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-03-01','servings',1,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Secret','[["Tomates",1,"KGM"]]')))->'entry'->>'id' as secret \gset

select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-02-01','end_date','2027-02-07','request_id',gen_random_uuid())) as gen \gset
select (:'gen'::jsonb->>'list_id') as list,(:'gen'::jsonb->>'batch_id') as batch \gset

-- Liste produite inchangée : mêmes articles, mêmes quantités qu'avant #181.
select results_eq(format($$ select label,quantity from public.list_items where list_id=%L order by label,quantity $$,:'list'),
 $$ values ('Courgettes','4 pièce(s)'),('Huile','20 ml'),('Tomates','2 pièce(s)'),('Tomates','750 g') $$,
 'Articles et quantités identiques à la génération d''avant');
select id as tomates_g from public.list_items where list_id=:'list' and quantity='750 g' \gset
select id as tomates_p from public.list_items where list_id=:'list' and quantity='2 pièce(s)' \gset
select id as courgettes from public.list_items where list_id=:'list' and label='Courgettes' \gset
reset role;
select results_eq(format($$ select entry_id::text,ingredient_index,amount,unit from menus.item_sources where item_id=%L order by entry_id=%L,ingredient_index $$,:'tomates_g',:'rata'),
 format($$ values (%L,0,300.000::numeric,'g'),(%L,3,50.000::numeric,'g'),(%L,0,400.000::numeric,'g') $$,:'salade',:'salade',:'rata'),
 'Ligne fusionnée : un lien par ingrédient d''origine, parts et kg → g appliqués');
select is((select count(*) from menus.item_sources where item_id=:'tomates_p'),1::bigint,'Unité incompatible : article séparé, lien séparé');
select is((select sum(amount) from menus.item_sources where item_id=:'tomates_g'),750::numeric,'Somme des liens = quantité de la ligne');

-- Lecture par le propriétaire.
select tests.authenticate_as(:'owner');
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as r \gset
select is(:'r'::jsonb->>'list_id',:'list','list_id renvoyé');
select is((select jsonb_agg(x->>'entry_id') from jsonb_array_elements(:'r'::jsonb->'recipes') x),jsonb_build_array(:'salade',:'rata'),'Recettes triées par date puis position, période seulement');
select is((select jsonb_agg(x->'recipe'->>'name') from jsonb_array_elements(:'r'::jsonb->'recipes') x),'["Salade","Ratatouille"]','Recette complète renvoyée');
select is((:'r'::jsonb->'recipes'->0) ?& array['entry_id','date','position','servings','revision','recipe'],true,'Champs d''une recette');
select is((:'r'::jsonb->'recipes'->0) ? 'calendar_id',false,'Rien d''autre du calendrier');
select is(jsonb_array_length(:'r'::jsonb->'uses'),5,'Un usage par article et par recette');
select is((select x from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g' and x->>'entry_id'=:'salade'),
 jsonb_build_object('item_id',:'tomates_g','entry_id',:'salade','ingredient_indexes',jsonb_build_array(0,3),'amount',350,'unit','g','quantity','350 g'),
 'Deux lignes d''une recette pour un article : une entrée, somme et index');
select is((select x->>'quantity' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g' and x->>'entry_id'=:'rata'),'400 g','Quantité de la recette mise en forme');
select is((select x->>'quantity' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'entry_id'=:'salade' and x->>'unit'='ml'),'20 ml','cl → ml');
select is((select jsonb_agg(x->>'entry_id') from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g'),jsonb_build_array(:'salade',:'rata'),'Usages dans l''ordre des recettes');

-- Surlignage dans l'unité de l'article : un ingrédient ajouté en tête décale les index ; « Tomates » compté à la
-- pièce appartient à l'autre article.
select public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'salade','expected_revision',1,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Salade','[["Oignon",1,"C62"],["Tomates ",0.15,"KGM"],["Huile",1,"CLT"],["Tomates",1,"C62"],["Tomates",25,"GRM"]]')));
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as r \gset
select is((select x->'ingredient_indexes' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g' and x->>'entry_id'=:'salade'),'[1, 4]','Index retrouvés dans la même unité seulement (g)');
select is((select x->'ingredient_indexes' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_p'),'[3]','… et à la pièce pour l''autre article');

-- Article renommé, coché, quantité changée : liens gardés.
update public.list_items set label='Tomates grappe',quantity='1 kg',checked_at=now() where id=:'tomates_g';
select is((select count(*)::int from jsonb_array_elements(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list'))->'uses') x where x->>'item_id'=:'tomates_g'),2,'Article renommé et coché : liens gardés');

-- Recette actuelle (décision 3) : nom, parts, ingrédients réordonnés.
select public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'rata','expected_revision',1,'servings',6,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Ratatouille d''été','[["Aubergine",1,"C62"],["Courgettes",1,"C62"],["TOMATES",120,"GRM"]]')));
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as r \gset
select is((select x->'recipe'->>'name' from jsonb_array_elements(:'r'::jsonb->'recipes') x where x->>'entry_id'=:'rata'),'Ratatouille d''été','Recette actuelle, pas l''instantané');
select is((select (x->>'servings')::numeric from jsonb_array_elements(:'r'::jsonb->'recipes') x where x->>'entry_id'=:'rata'),6::numeric,'Parts actuelles');
select is((select (x->>'revision')::int from jsonb_array_elements(:'r'::jsonb->'recipes') x where x->>'entry_id'=:'rata'),2,'Révision actuelle');
select is((select x->'ingredient_indexes' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g' and x->>'entry_id'=:'rata'),'[2]','Ingrédient déplacé retrouvé par son identité');
select is((select x->'ingredient_indexes' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'courgettes'),'[1]','Ingrédient déplacé retrouvé (pièces)');
select is((select x->>'quantity' from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'item_id'=:'tomates_g' and x->>'entry_id'=:'rata'),'400 g','Part de la liste inchangée (calculée à la génération)');
select public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'rata','expected_revision',2,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Ratatouille d''été','[["Aubergine",1,"C62"]]')));
select is((select x->'ingredient_indexes' from jsonb_array_elements(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list'))->'uses') x where x->>'item_id'=:'courgettes'),'[]','Ingrédient retiré de la recette : aucun surlignage, usage gardé');

-- Membre de la liste hors du calendrier (décision 2).
reset role;
insert into public.list_members(list_id,user_id,role,added_by) values(:'list',:'shopper','viewer',:'owner');
select tests.authenticate_as(:'shopper');
select throws_ok(format('select public.menus_execute(''entries_list'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','start_date','2027-02-01','end_date','2027-03-31')),'42501','calendar_access_denied','Le membre de la liste ne lit pas le calendrier');
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as r \gset
select is((select jsonb_agg(x->'recipe'->>'name') from jsonb_array_elements(:'r'::jsonb->'recipes') x),'["Salade","Ratatouille d''été"]','Membre de la liste hors calendrier : recettes liées seulement');
select is(jsonb_array_length(:'r'::jsonb->'uses'),5,'… et leurs usages');

-- Article déplacé vers une autre liste puis membre retiré du calendrier : aucun accès emporté.
select tests.authenticate_as(:'owner');
select public.menus_execute('invite',jsonb_build_object('calendar_id',:'calendar','email','lr-editor@example.invalid','role','editor','request_id',gen_random_uuid()));
select tests.authenticate_as(:'editor');
select public.menus_execute('snapshot')->'invitations'->0->>'id' as inv \gset
select public.menus_execute('invitation_accept',jsonb_build_object('id',:'inv','request_id',gen_random_uuid()));
select is((select role from public.list_members where list_id=:'list' and user_id=:'editor'),'editor','Éditeur du calendrier : éditeur hérité de la liste générée');
reset role;
insert into public.lists(owner_id,name) values(:'editor','Perso') returning id as own_list \gset
select tests.authenticate_as(:'editor');
update public.list_items set list_id=:'own_list' where id=:'courgettes';
select is((select list_id::text from public.list_items where id=:'courgettes'),:'own_list','Article déplacé par l''éditeur vers sa liste');
select is(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'own_list')),jsonb_build_object('list_id',:'own_list','recipes','[]'::jsonb,'uses','[]'::jsonb),'Article déplacé : aucun lien ni recette emportés');
select tests.authenticate_as(:'owner');
select is((select count(*)::int from jsonb_array_elements(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list'))->'uses') x where x->>'item_id'=:'courgettes'),0,'… et il ne compte plus dans la liste d''origine');
select public.menus_execute('member_remove',jsonb_build_object('calendar_id',:'calendar','user_id',:'editor','request_id',gen_random_uuid()));
select tests.authenticate_as(:'editor');
select throws_ok(format('select public.menus_execute(''list_recipes'',%L::jsonb)',jsonb_build_object('list_id',:'list')),'42501','list_access_denied','Membre retiré du calendrier : liste générée refusée');
select is(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'own_list'))->'recipes','[]'::jsonb,'Membre retiré : sa propre liste ne donne aucune recette');

-- Membre retiré de la liste, puis compte bloqué par le propriétaire (#173).
reset role;
delete from public.list_members where list_id=:'list' and user_id=:'shopper';
select tests.authenticate_as(:'shopper');
select throws_ok(format('select public.menus_execute(''list_recipes'',%L::jsonb)',jsonb_build_object('list_id',:'list')),'42501','list_access_denied','Membre retiré de la liste refusé');
reset role;
insert into public.list_members(list_id,user_id,role,added_by) values(:'list',:'shopper','viewer',:'owner');
select tests.authenticate_as(:'owner');
select public.block_user(:'shopper');
select tests.authenticate_as(:'shopper');
select throws_ok(format('select public.menus_execute(''list_recipes'',%L::jsonb)',jsonb_build_object('list_id',:'list')),'42501','list_access_denied','Compte bloqué par le propriétaire refusé');

-- Nouvelle génération sur une période qui chevauche la précédente : deux listes, liens séparés.
select tests.authenticate_as(:'owner');
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as before_overlap \gset
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-02-01','end_date','2027-02-02','request_id',gen_random_uuid()))->>'list_id' as list2 \gset
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list2')) as r \gset
select is((select jsonb_agg(x->'recipe'->>'name') from jsonb_array_elements(:'r'::jsonb->'recipes') x),'["Salade","Ratatouille d''été"]','Période chevauchante : mêmes recettes');
select is((select bool_and(i.list_id=:'list2') from jsonb_array_elements(:'r'::jsonb->'uses') x join public.list_items i on i.id=(x->>'item_id')::uuid),true,'… usages sur les articles de la nouvelle liste seulement');
select is(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')),:'before_overlap'::jsonb,'… liste précédente inchangée');

-- Étranger, liste inconnue, agent MCP, accès direct.
select tests.authenticate_as(:'stranger');
select throws_ok(format('select public.menus_execute(''list_recipes'',%L::jsonb)',jsonb_build_object('list_id',:'list')),'42501','list_access_denied','Non-membre refusé');
select throws_ok($$ select public.menus_execute('list_recipes','{}') $$,'42501','list_access_denied','list_id manquant refusé');
select throws_ok($$ select * from menus.item_sources $$,'42501',null,'Table de liens inaccessible directement');
reset role;
insert into auth.sessions(id,user_id,created_at,updated_at) values('00000000-0181-4000-8000-000000000001',:'owner',now(),now());
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','test-client','session_id','00000000-0181-4000-8000-000000000001')::text,true);
set local role menu_agent;
select throws_ok(format('select public.menus_execute(''list_recipes'',%L::jsonb)',jsonb_build_object('list_id',:'list')),'42501','agent_action_denied','Agent MCP refusé');
reset role;

-- Liste faite à la main : tableaux vides.
insert into public.lists(owner_id,name) values(:'owner','À la main') returning id as manual \gset
insert into public.list_items(list_id,label) values(:'manual','Tomates');
select tests.authenticate_as(:'owner');
select is(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'manual')),jsonb_build_object('list_id',:'manual','recipes','[]'::jsonb,'uses','[]'::jsonb),'Liste manuelle : vide');

-- Article supprimé, recette retirée : liens partis.
delete from public.list_items where id=:'tomates_p';
select is((select count(*)::int from jsonb_array_elements(public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list'))->'uses') x where x->>'item_id'=:'tomates_p'),0,'Article supprimé : lien parti');
select public.menus_execute('entry_delete',jsonb_build_object('calendar_id',:'calendar','id',:'salade','expected_revision',2,'request_id',gen_random_uuid()));
select public.menus_execute('list_recipes',jsonb_build_object('list_id',:'list')) as r \gset
select is((select jsonb_agg(x->>'entry_id') from jsonb_array_elements(:'r'::jsonb->'recipes') x),jsonb_build_array(:'rata'),'Recette retirée du calendrier : plus renvoyée');
select is((select count(*)::int from jsonb_array_elements(:'r'::jsonb->'uses') x where x->>'entry_id'=:'salade'),0,'… ni ses usages');

-- Rattrapage d'une liste générée avant #181.
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-04-01','servings',2,'request_id',gen_random_uuid(),
 'recipe',tests.recipe('Soupe','[["Poireaux",2,"C62"],["Lait",10,"CLT"],["Lait",1,"C62"],["Sel",1,"GRM"],["Persil",1,"C62"]]')))->'entry'->>'id' as soupe \gset
select public.menus_execute('shopping_generate',jsonb_build_object('calendar_id',:'calendar','start_date','2027-04-01','end_date','2027-04-01','request_id',gen_random_uuid()))->>'list_id' as old_list \gset
reset role;
delete from menus.item_sources s using public.list_items li where li.id=s.item_id and li.list_id=:'old_list';
-- Poireaux renommé (sans lien) ; Lait en deux unités, quantité de l'un modifiée (sans lien) ; Sel, quantité modifiée,
-- seul de son identité (lien gardé).
update public.list_items set label='Poireaux bio' where list_id=:'old_list' and label='Poireaux';
update public.list_items set quantity='1 brique' where list_id=:'old_list' and label='Lait' and quantity='2 pièce(s)';
update public.list_items set quantity='1 pincée' where list_id=:'old_list' and label='Sel';
-- Persil généré supprimé puis ajouté à la main, même libellé et même unité : jamais relié (créé après le lot).
delete from public.list_items where list_id=:'old_list' and label='Persil';
insert into public.list_items(list_id,label,quantity,created_at) values(:'old_list','persil','2 pièce(s)',clock_timestamp()+interval '1 second');
-- Instantané d'avant la validation : ingrédient sans quantité, ignoré sans faire échouer le rattrapage.
update menus.sources s set recipe=jsonb_set(s.recipe,'{recipeIngredient}',(s.recipe->'recipeIngredient')||'[{"@type":"PropertyValue","name":"Sel"}]')
from menus.batches b where b.id=s.batch_id and b.list_id=:'old_list';
select is(menus.backfill_item_sources(),2::bigint,'Rattrapage : deux liens recréés');
select results_eq(format($$ select li.label,li.quantity,s.unit from menus.item_sources s join public.list_items li on li.id=s.item_id where li.list_id=%L order by li.label $$,:'old_list'),
 $$ values ('Lait','200 ml','ml'),('Sel','1 pincée','g') $$,'Rattrapage : libellé intact, unité concordante ou identité unique');
select is(menus.backfill_item_sources(),0::bigint,'Rattrapage rejouable sans doublon');

select * from finish();
rollback;
