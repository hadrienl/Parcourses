-- #225 : temps de préparation, de cuisson et avant de passer à table. Un temps absent est un avertissement, une
-- forme invalide ou un total trop court un refus.
begin;
\ir 00_helpers.psql
select plan(35);

select '{"@context":"https://schema.org","@type":"Recipe","name":"Bœuf mariné","prepTime":"PT20M","cookTime":"PT15M","totalTime":"PT12H35M",
"recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},
"recipeIngredient":[{"@type":"PropertyValue","name":"bavette de bœuf","value":150,"unitCode":"GRM"},{"@type":"PropertyValue","name":"sauce soja salée","value":30,"unitCode":"MLT"}],
"recipeInstructions":[
{"@type":"HowToStep","text":"Mélanger la sauce soja dans un plat creux et y retourner la bavette de bœuf pour bien l''enrober."},
{"@type":"HowToStep","text":"Couvrir et laisser mariner la bavette 12 h au réfrigérateur, en la retournant une fois."},
{"@type":"HowToStep","text":"Saisir la bavette dans une poêle très chaude, 3 min par face, puis la laisser reposer 2 min avant de la trancher."}]}' as marinated \gset

-- Minutes d'une durée.
select is(menus.recipe_minutes('"PT20M"'),20,'« PT20M » : 20 min');
select is(menus.recipe_minutes('"PT1H5M"'),65,'« PT1H5M » : 65 min');
select is(menus.recipe_minutes('"PT2H"'),120,'« PT2H » : 120 min');
select is(menus.recipe_minutes('"PT0M"'),0,'« PT0M » : zéro, plat sans cuisson');
select is(menus.recipe_minutes('"PT100H"'),6000,'100 h : plafond admis');
select is(menus.recipe_minutes('"PT101H"'),null,'Au-delà de 100 h : refusé');
select is(menus.recipe_minutes('"PT1.5H"'),null,'Décimale : refusée');
select is(menus.recipe_minutes('"PT90S"'),null,'Secondes : refusées');
select is(menus.recipe_minutes('"P1D"'),null,'Jours : refusés');
select is(menus.recipe_minutes('"PT"'),null,'« PT » vide : refusé');
select is(menus.recipe_minutes('20'),null,'Nombre : refusé');

-- Refus nommés.
select is(menus.recipe_error(:'marinated'::jsonb),null,'Recette complète : aucune erreur');
select is(menus.recipe_error(:'marinated'::jsonb-'prepTime'-'cookTime'-'totalTime'),null,'Temps absents : jamais de refus');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{prepTime}','"20 min"')),'invalid_recipe: prepTime','Forme invalide : prepTime nommé');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{prepTime}','"PT0M"')),'invalid_recipe: prepTime','Préparation nulle : refusée');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{cookTime}','"PT0M"')),null,'Cuisson nulle : plat sans cuisson admis');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{cookTime}','15')),'invalid_recipe: cookTime','Cuisson en nombre : refusée');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT30M"')),'invalid_recipe: totalTime < prepTime + cookTime','Total plus court que préparation + cuisson : refusé');
select is(menus.recipe_error(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT35M"')),null,'Total égal à préparation + cuisson : admis');
select ok(menus.validate_recipe(jsonb_set(:'marinated'::jsonb,'{prepTime}','"PT1.5H"')),'Contrainte : une recette ancienne à forme libre reste valide');

-- Avertissements.
select is(menus.recipe_warnings(:'marinated'::jsonb),'[]'::jsonb,'Marinade comptée dans le total : aucun avertissement');
select is((select array_agg(w->>'path' order by w->>'path') from jsonb_array_elements(menus.recipe_warnings(:'marinated'::jsonb-'prepTime'-'cookTime'-'totalTime')) w where w->>'code'='time_missing'),
 array['cookTime','prepTime','totalTime'],'Un avertissement time_missing par temps absent');
select is((select array_agg(w->>'path') from jsonb_array_elements(menus.recipe_warnings(:'marinated'::jsonb-'totalTime')) w),array['totalTime'],'Total seul absent');
select is((select array_agg(w->>'code') from jsonb_array_elements(menus.recipe_warnings(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT35M"'))) w),array['wait_not_counted'],'Marinade dans les étapes, absente du total : avertie');
select matches((select w->>'message' from jsonb_array_elements(menus.recipe_warnings(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT35M"'))) w),'« mariner »','Message : l''attente citée');
-- Retour d'usage : 5 min de repos pendant une cuisson, déjà comptées. Le serveur ne peut pas le savoir : il avertit
-- encore, mais le message ne demande la durée que si elle allonge la recette.
select jsonb_set(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT35M"'),'{recipeInstructions,1,text}',
 '"Pendant la cuisson du riz, laisser reposer la bavette 5 min hors du réfrigérateur."') as parallel \gset
select is((select array_agg(w->>'code') from jsonb_array_elements(menus.recipe_warnings(:'parallel'::jsonb)) w),array['wait_not_counted'],'Attente pendant une cuisson : avertissement maintenu');
select matches((select w->>'message' from jsonb_array_elements(menus.recipe_warnings(:'parallel'::jsonb)) w),'seulement si elle allonge vraiment la recette','Message : durée à ajouter seulement si elle allonge la recette');
select matches((select w->>'message' from jsonb_array_elements(menus.recipe_warnings(:'parallel'::jsonb)) w),'pendant une autre étape .*ne changez rien','Message : rien à changer pour une attente parallèle');
select is(menus.recipe_warnings(jsonb_set(jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT35M"'),'{recipeInstructions,1,text}','"Saler la bavette de bœuf sur les deux faces avec une pincée de sel fin."')
 #-'{recipeInstructions,2}'),
 '[{"code":"steps_too_few","path":"recipeInstructions","message":"La recette n''a que 2 étapes : une action par étape, dans l''ordre, de la préparation au service."}]'::jsonb,'Sans attente dans les étapes : total égal admis');

-- Bout en bout par le point d'entrée de l'agent.
select tests.create_user('menus-times@example.invalid') as owner \gset
update auth.users set email_confirmed_at=now() where id=:'owner';
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Temps','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-03-01','servings',2,'request_id',gen_random_uuid(),
 'recipe',:'marinated'::jsonb-'totalTime')) as created \gset
select is(:'created'::jsonb->'entry'->'recipe'->>'prepTime','PT20M','Création sans total : recette enregistrée');
select is(:'created'::jsonb->'warnings'->0->>'code','time_missing','Création sans total : avertissement time_missing');
select is(public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'created'::jsonb->'entry'->>'id','expected_revision',1,'request_id',gen_random_uuid(),
 'recipe',:'marinated'::jsonb))->'warnings','[]'::jsonb,'Total ajouté : plus d''avertissement');
select is(public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'created'::jsonb->'entry'->>'id','expected_revision',2,'request_id',gen_random_uuid(),
 'date','2027-03-02'))->'entry'->>'date','2027-03-02','Déplacement sans recette : temps conservés, aucun contrôle de forme');
select throws_ok(format('select public.menus_execute(''entry_create'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','date','2027-03-03','request_id',gen_random_uuid(),
 'recipe',jsonb_set(:'marinated'::jsonb,'{totalTime}','"PT10M"'))),'23514','invalid_recipe: totalTime < prepTime + cookTime','Création refusée : total trop court');
select throws_ok(format('select public.menus_execute(''entry_create'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','date','2027-03-03','request_id',gen_random_uuid(),
 'recipe',jsonb_set(:'marinated'::jsonb,'{cookTime}','"PT15M30S"'))),'23514','invalid_recipe: cookTime','Création refusée : secondes');
select tests.clear_authentication();
select * from finish();
rollback;
