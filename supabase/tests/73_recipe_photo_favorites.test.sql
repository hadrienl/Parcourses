-- #423 : recette lue sur une photo, enregistrée directement dans les favoris du compte.
begin;
\ir 00_helpers.psql
select plan(19);

select tests.create_user('photo-owner@example.invalid') as owner \gset
select tests.create_user('photo-other@example.invalid') as other \gset
update auth.users set email_confirmed_at=now() where id in (:'owner',:'other');
select '{"@context":"https://schema.org","@type":"Recipe","name":"Gratin","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},"recipeIngredient":[{"@type":"PropertyValue","name":"courgettes","value":250,"unitCode":"GRM"}],"recipeInstructions":[{"@type":"HowToStep","text":"Faites gratiner."}]}' as gratin \gset

select tests.authenticate_as(:'owner');
select gen_random_uuid() as rid \gset
select jsonb_build_object('recipe',:'gratin'::jsonb,'servings',4,'request_id',:'rid') as args \gset
select public.menus_execute('favorite_import',:'args')->>'favorite_id' as fav \gset
select ok(:'fav' is not null,'Favori créé sans plat ni calendrier');
select is(public.menus_execute('favorite_import',:'args')->>'favorite_id',:'fav','Rejeu : même favori');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',jsonb_set(:'args','{servings}','6')),'23514','idempotency_conflict','Même request_id, autre demande');
select is(public.menus_execute('favorite_import',jsonb_set(:'args','{request_id}',to_jsonb(gen_random_uuid())))->>'favorite_id',:'fav','Même recette et mêmes parts : pas de doublon');
select is(public.menus_execute('favorite_get',jsonb_build_object('id',:'fav'))->'favorite'->'recipe',:'gratin'::jsonb,'Recette conservée telle quelle');
select is((select (f->>'servings')::numeric from jsonb_array_elements(public.menus_execute('snapshot')->'favorites') f where f->>'id'=:'fav'),4::numeric,'Parts de la source conservées');
select is(public.menus_execute('calendars_list')->'calendars' is not null,true,'Les autres actions passent toujours');

-- Arguments refusés.
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'::jsonb-'request_id'),'23514','request_id_required','request_id exigée');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'::jsonb-'servings'),'23514','invalid_servings','Parts exigées');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',jsonb_set(:'args','{servings}','0')),'23514','invalid_servings','Zéro part refusé');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'::jsonb-'recipe'),'23514','invalid_arguments','Recette exigée');
select throws_ok('select public.menus_execute(''favorite_import'',''[]'')','23514','invalid_arguments','Objet exigé');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',jsonb_set(:'args','{recipe,recipeIngredient}','[]')),'23514',null,'Recette invalide refusée');
select throws_like(format('select public.menus_execute(''favorite_import'',%L::jsonb)',jsonb_set(:'args','{recipe,image}','{"@type":"ImageObject","identifier":"sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","width":960,"height":720,"creditText":"Photo"}')),'invalid_recipe: image%','Aucune photo ne peut être jointe');

-- Autre compte, agent, anonyme et plafond.
select tests.authenticate_as(:'other');
select is(jsonb_array_length(public.menus_execute('favorites_list')->'favorites'),0,'Favori invisible d’un autre compte');
select tests.authenticate_as(:'owner');
select set_config('request.jwt.claims',jsonb_build_object('sub',:'owner','role','menu_agent','client_id','00000000-0423-4000-8000-000000000001')::text,true);
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'),'42501','agent_action_denied','Agent : aucune écriture de favori');
select tests.authenticate_as_anon();
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'),'42501',null,'Sans compte : refusé');
select tests.clear_authentication();
select ok(not has_function_privilege('authenticated','menus.import_favorite(jsonb)','execute'),'Fonction interne non appelable directement');
insert into menus.recipe_favorites(user_id,recipe) select :'other',jsonb_set(:'gratin'::jsonb,'{name}',to_jsonb('R'||g)) from generate_series(1,200) g;
select tests.authenticate_as(:'other');
select throws_ok(format('select public.menus_execute(''favorite_import'',%L::jsonb)',:'args'),'23514','favorite_limit','Plafond de favoris');

select * from finish();
rollback;
