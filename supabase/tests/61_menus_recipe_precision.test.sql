-- #180 : avertissements de précision des recettes (jamais bloquants) et erreurs de recette nommées.
begin;
\ir 00_helpers.psql
select plan(49);

-- Exemples de l'issue : la mauvaise bolognaise, puis la bonne.
select '{"@context":"https://schema.org","@type":"Recipe","name":"Bolognaise","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},
"recipeIngredient":[{"@type":"PropertyValue","name":"bœuf","value":125,"unitCode":"GRM"},{"@type":"PropertyValue","name":"tomates","value":200,"unitCode":"GRM"},
{"@type":"PropertyValue","name":"oignon","value":0.5,"unitCode":"C62"},{"@type":"PropertyValue","name":"pâtes","value":100,"unitCode":"GRM"}],
"recipeInstructions":[{"@type":"HowToStep","text":"Couper les ingrédients."},{"@type":"HowToStep","text":"Les faire cuire."}]}' as bad \gset
select '{"@context":"https://schema.org","@type":"Recipe","name":"Spaghetti bolognaise","prepTime":"PT10M","cookTime":"PT25M","totalTime":"PT35M","recipeYield":{"@type":"QuantitativeValue","value":1,"unitText":"portion"},
"recipeIngredient":[{"@type":"PropertyValue","name":"bœuf haché 5 % MG","value":125,"unitCode":"GRM"},{"@type":"PropertyValue","name":"tomates concassées en conserve","value":200,"unitCode":"GRM"},
{"@type":"PropertyValue","name":"oignon jaune","value":0.5,"unitCode":"C62"},{"@type":"PropertyValue","name":"gousse d''ail","value":1,"unitCode":"C62"},
{"@type":"PropertyValue","name":"huile d''olive","value":10,"unitCode":"MLT"},{"@type":"PropertyValue","name":"spaghetti","value":100,"unitCode":"GRM"}],
"recipeInstructions":[
{"@type":"HowToStep","text":"Éplucher l''oignon jaune et le couper en dés de 5 mm ; éplucher la gousse d''ail et la hacher finement."},
{"@type":"HowToStep","text":"Chauffer l''huile d''olive dans une sauteuse à feu moyen. Ajouter l''oignon et l''ail, 4 min, en remuant, jusqu''à ce que l''oignon soit translucide, sans coloration."},
{"@type":"HowToStep","text":"Monter à feu vif, ajouter le bœuf haché et le faire dorer 5 à 6 min en l''émiettant à la spatule, jusqu''à ce qu''il n''y ait plus de rose."},
{"@type":"HowToStep","text":"Ajouter les tomates concassées, saler, poivrer. Laisser mijoter à couvert 20 min à feu doux, en remuant de temps en temps, jusqu''à ce que la sauce ait épaissi."},
{"@type":"HowToStep","text":"Pendant ce temps, cuire les spaghetti dans une grande casserole d''eau bouillante salée le temps indiqué sur le paquet, jusqu''à ce qu''ils soient al dente. Égoutter."},
{"@type":"HowToStep","text":"Servir les spaghetti nappés de sauce."}]}' as good \gset

create temporary table codes on commit drop as
select w->>'code' as code,w->>'path' as path from jsonb_array_elements(menus.recipe_warnings(:'bad'::jsonb)) w;
select is(menus.recipe_warnings(:'good'::jsonb),'[]'::jsonb,'Bonne bolognaise : aucun avertissement');
select is((select count(*) from codes where code='ingredient_generic'),3::bigint,'Mauvaise : bœuf, tomates et pâtes trop génériques');
select is((select array_agg(path order by path) from codes where code='ingredient_generic'),array['recipeIngredient[0].name','recipeIngredient[1].name','recipeIngredient[3].name'],'Chemins des noms génériques');
select is((select count(*) from codes where code='steps_too_few'),1::bigint,'Mauvaise : deux étapes seulement');
select is((select count(*) from codes where code='step_too_short'),2::bigint,'Mauvaise : deux étapes trop courtes');
select is((select count(*) from codes where code='step_vague'),1::bigint,'Mauvaise : « les ingrédients » sans les nommer');
select is((select path from codes where code='step_vague'),'recipeInstructions[0].text','Chemin de l’étape vague');
select is((select count(*) from codes where code='ingredient_unused'),4::bigint,'Mauvaise : aucun ingrédient nommé dans les étapes');
select is((select count(*) from codes where code='time_missing'),3::bigint,'Mauvaise : trois temps absents (#225)');
select is((select count(*) from codes),14::bigint,'Mauvaise : quatorze avertissements en tout');
select ok((select bool_and(w ?& array['code','path','message'] and char_length(w->>'message')>20) from jsonb_array_elements(menus.recipe_warnings(:'bad'::jsonb)) w),'Chaque avertissement porte code, chemin et message');
select matches((select w->>'message' from jsonb_array_elements(menus.recipe_warnings(:'bad'::jsonb)) w where w->>'path'='recipeIngredient[0].name' and w->>'code'='ingredient_generic'),'^« bœuf » est trop générique','Message cité avec le nom tel qu’écrit');

-- Faux positifs à éviter et variantes à reconnaître.
create function pg_temp.codes_for(p_names text[],p_steps text[]) returns text[] language sql as $$
 select coalesce(array_agg(w->>'code' order by w->>'code'),'{}') from jsonb_array_elements(menus.recipe_warnings(jsonb_build_object(
  'prepTime','PT10M','cookTime','PT10M','totalTime','PT20M',
  'recipeIngredient',(select jsonb_agg(jsonb_build_object('@type','PropertyValue','name',n,'value',1,'unitCode','C62')) from unnest(p_names) n),
  'recipeInstructions',(select jsonb_agg(jsonb_build_object('@type','HowToStep','text',t)) from unnest(p_steps) t)))) w;
$$;
select is(pg_temp.codes_for(array['bœuf haché','sel','beurre doux','poivre noir moulu'],array[
 'Faire fondre le beurre doux dans une poêle à feu moyen, 1 min, jusqu''à ce qu''il mousse.',
 'Ajouter le bœuf haché et le faire dorer à feu vif 5 min, jusqu''à ce qu''il n''y ait plus de rose.',
 'Saler et poivrer.']),'{}'::text[],'« bœuf haché », « sel », « beurre », « Saler et poivrer. » : aucun avertissement');
select is(pg_temp.codes_for(array['Tomates'],array['Couper les tomates en quartiers sur une planche, au couteau d''office.','Servir.','Saler, poivrer.']),array['ingredient_generic'],'Pluriel et majuscule reconnus');
select is(pg_temp.codes_for(array['du Bœuf'],array['Faire revenir le bœuf à feu vif 5 min dans une cocotte.','Servir.','Saler et poivrer.']),array['ingredient_generic'],'Article retiré avant de comparer');
select is(pg_temp.codes_for(array['crème fraîche épaisse','riz basmati','parmesan râpé'],array['Cuire le riz basmati 11 min dans l''eau bouillante salée.','Ajouter la crème fraîche hors du feu.','Parsemer de parmesan et servir chaud.']),'{}'::text[],'Noms précis : aucun avertissement');
select is(pg_temp.codes_for(array['sel et poivre'],array['Saler et poivrer.','Servir.','Servir chaud.']),array['ingredient_combined'],'« sel et poivre » : un produit par ligne');
select is(pg_temp.codes_for(array['beurre ou huile'],array['Faire chauffer le beurre dans une poêle, 1 min.','Servir.','Servir chaud.']),array['ingredient_combined'],'« beurre ou huile » : un produit par ligne');
select is(pg_temp.codes_for(array['sel, poivre'],array['Saler et poivrer.','Servir.','Servir chaud.']),array['ingredient_combined'],'Virgule entre deux produits');
select is(pg_temp.codes_for(array['bœuf haché 5,5 % MG','farine T45 1/2 complète'],array['Faire dorer le bœuf haché 5 min à feu vif.','Fariner légèrement le plan de travail.','Servir.']),'{}'::text[],'Virgule décimale et fraction ne sont pas des listes');
select is(pg_temp.codes_for(array['oignon jaune','gousse d''ail'],array['Éplucher l''oignon et le couper en dés de 5 mm.','Faire suer l''oignon 4 min à feu moyen.','Servir.']),array['ingredient_unused'],'Ingrédient absent des étapes signalé');
select is(pg_temp.codes_for(array['pommes de terre à chair ferme'],array['Éplucher les pommes de terre et les couper en rondelles de 3 mm.','Faire cuire.','Servir.']),array['step_too_short'],'« Faire cuire. » trop courte, « Servir. » acceptée');
-- Retours d'usage : gestes élémentaires admis, cuissons, attentes, coupes sans forme et gestes sans produit avertis.
create function pg_temp.short_steps(p_steps text[]) returns text[] language sql as $$
 select coalesce(array_agg(p_steps[n+1] order by n),'{}') from (
  select substring(w->>'path' from '[0-9]+')::integer as n from jsonb_array_elements(menus.recipe_warnings(jsonb_build_object(
   'recipeInstructions',(select jsonb_agg(jsonb_build_object('@type','HowToStep','text',t)) from unnest(p_steps) t)))) w
  where w->>'code'='step_too_short') x;
$$;
select is(pg_temp.short_steps(array['Peler et hacher l''ail','Peler et hacher l’ail.','Émincer l''oignon.','Rincer le riz.','Égoutter les pâtes.','Râper le comté.',
 'Couper l''oignon en dés.','Battre les œufs.','Beurrer le moule.']),'{}'::text[],'Gestes élémentaires de préparation : aucun avertissement');
select is(pg_temp.short_steps(array['Cuire les pâtes','Cuire les pâtes.','Faire revenir l''ail.','Peler et cuire l''ail.','Hacher et dorer l''ail.','Mélanger à feu doux.','Enfourner le plat.','Préchauffer le four.']),
 array['Cuire les pâtes','Cuire les pâtes.','Faire revenir l''ail.','Peler et cuire l''ail.','Hacher et dorer l''ail.','Mélanger à feu doux.','Enfourner le plat.','Préchauffer le four.'],'Cuissons courtes : toujours averties, même après un geste simple');
select is(pg_temp.short_steps(array['Laisser reposer.','Rincer et faire tremper.','Couper l''oignon.','Peler et couper l''ail.','Peler et hacher.','Mélanger.','Préparer les légumes.']),
 array['Laisser reposer.','Rincer et faire tremper.','Couper l''oignon.','Peler et couper l''ail.','Peler et hacher.','Mélanger.','Préparer les légumes.'],'Attente sans durée, coupe sans forme, geste sans produit : toujours avertis');
select is(pg_temp.short_steps(array['Mélanger à la poêle.','Mélanger sur le gaz.','Mélanger à ébullition.','Peler, confire l''ail.','Hacher, cuit 5 min.','Mélanger au micro-ondes.','Mélanger au frais.','Mélanger et congeler.','Ajouter l''ail, 5 min.','Ajouter l''ail au wok.']),
 array['Mélanger à la poêle.','Mélanger sur le gaz.','Mélanger à ébullition.','Peler, confire l''ail.','Hacher, cuit 5 min.','Mélanger au micro-ondes.','Mélanger au frais.','Mélanger et congeler.','Ajouter l''ail, 5 min.','Ajouter l''ail au wok.'],'Cuisson ou attente derrière un geste simple : avertie');
select is(pg_temp.short_steps(array['Mélanger bien.','Mélanger le tout.','Mélanger et réserver.','Émincer finement.','Couper en morceaux.','Couper en deux.','Couper en 4.','Couper en petits dés.','Ajouter le tout.']),
 array['Mélanger bien.','Mélanger le tout.','Mélanger et réserver.','Émincer finement.','Couper en morceaux.','Couper en deux.','Couper en 4.','Couper en petits dés.','Ajouter le tout.'],'Geste sans produit : averti');
select is(pg_temp.short_steps(array['Huiler la poêle.','Beurrer la plaque.','Ciseler le persil frais.','Hacher le piment.','Couper l''oignon finement.','Couper le pain en deux.','Fouetter la crème.','Mixer la soupe.','Éponger le tofu.','Ajouter la crème.','Ajouter le riz cuit.']),'{}'::text[],'Gestes simples admis, poêle à huiler et produit frais compris');
select is(pg_temp.short_steps(array['Pelez et hachez l''ail.','Battez les œufs.','Coupez l''oignon en dés.']),'{}'::text[],'Impératif admis comme l''infinitif');
select is(pg_temp.short_steps(array['Cuisez les pâtes.','Pelez et cuisez l''ail.','Hachez et poêlez l''ail.','Pelez, faites suer.','Coupez l''oignon.','Mélangez bien.']),
 array['Cuisez les pâtes.','Pelez et cuisez l''ail.','Hachez et poêlez l''ail.','Pelez, faites suer.','Coupez l''oignon.','Mélangez bien.'],'Impératif : cuisson, coupe sans forme et geste sans produit avertis');
select is(pg_temp.codes_for(array['lait demi-écrémé'],array['Verser tous les ingrédients dans un saladier et mélanger au fouet 1 min.','Faire chauffer le lait 3 min à feu doux.','Servir.']),array['step_vague'],'« tous les ingrédients » signalé même dans une étape longue');
select is(menus.recipe_warnings('"pas une recette"'::jsonb),'[]'::jsonb,'Entrée non objet : liste vide, sans erreur');

-- Erreurs de recette nommées, cohérentes avec la contrainte.
select is(menus.recipe_error(:'good'::jsonb),null,'Recette valide : aucune erreur');
select is(menus.recipe_error(:'bad'::jsonb),null,'Recette vague mais valide : aucune erreur, jamais de refus');
select is(menus.recipe_error(jsonb_set(:'good'::jsonb,'{recipeIngredient,3,unitCode}','"cuillère"')),'invalid_recipe: recipeIngredient[3].unitCode','Unité inconnue nommée');
select is(menus.recipe_error(jsonb_set(:'good'::jsonb,'{recipeInstructions,1,timeRequired}','"PT4M"')),'invalid_recipe: recipeInstructions[1].timeRequired','Champ inconnu nommé');
select is(menus.recipe_error(jsonb_set(:'good'::jsonb,'{recipeIngredient,0,value}','0.0001')),'invalid_recipe: recipeIngredient[0].value','Quantité trop précise nommée');
select is(menus.recipe_error('{}'::jsonb),'invalid_recipe: @context','Recette vide : premier champ manquant');
select is(menus.recipe_error(jsonb_set(:'good'::jsonb,'{recipeYield,value}','4')),'invalid_recipe: recipeYield.value','Recette pour plusieurs personnes nommée');

-- Bout en bout par le point d'entrée de l'agent.
select tests.create_user('menus-precision@example.invalid') as owner \gset
update auth.users set email_confirmed_at=now() where id=:'owner';
select tests.authenticate_as(:'owner');
select public.menus_execute('calendar_create',jsonb_build_object('name','Précision','request_id',gen_random_uuid()))->>'calendar_id' as calendar \gset
select public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-02-01','servings',2,'request_id','00000000-0180-4000-8000-000000000001','recipe',:'bad'::jsonb)) as created \gset
select is(jsonb_array_length(:'created'::jsonb->'warnings'),14,'Création enregistrée avec ses avertissements');
select is(public.menus_execute('entry_create',jsonb_build_object('calendar_id',:'calendar','date','2027-02-01','servings',2,'request_id','00000000-0180-4000-8000-000000000001','recipe',:'bad'::jsonb))->'warnings',:'created'::jsonb->'warnings','Rejeu de la même request_id : mêmes avertissements');
select is(jsonb_array_length(public.menus_execute('entry_get',jsonb_build_object('calendar_id',:'calendar','id',:'created'::jsonb->'entry'->>'id'))->'warnings'),14,'Relecture : avertissements recalculés');
select is((public.menus_execute('entries_list',jsonb_build_object('calendar_id',:'calendar','start_date','2027-02-01','end_date','2027-02-07'))->'entries'->0->>'warnings_count')::integer,14,'Liste : nombre d’avertissements par plat');
select is(public.menus_execute('entry_update',jsonb_build_object('calendar_id',:'calendar','id',:'created'::jsonb->'entry'->>'id','expected_revision',1,'request_id',gen_random_uuid(),'recipe',:'good'::jsonb))->'warnings','[]'::jsonb,'Recette corrigée : plus d’avertissement');
select throws_ok(format('select public.menus_execute(''entry_create'',%L::jsonb)',jsonb_build_object('calendar_id',:'calendar','date','2027-02-02','request_id',gen_random_uuid(),'recipe',jsonb_set(:'good'::jsonb,'{recipeIngredient,3,unitCode}','"cuillère"'))),
 '23514','invalid_recipe: recipeIngredient[3].unitCode','Création refusée avec le champ fautif');
-- menus.run repris de #176 : les contrôles de blocage tiennent toujours après cette migration.
select tests.clear_authentication();
select tests.create_user('menus-precision-blocked@example.invalid') as blocked \gset
update auth.users set email_confirmed_at=now() where id=:'blocked';
select tests.authenticate_as(:'owner');
select public.menus_execute('invite',jsonb_build_object('calendar_id',:'calendar','email','menus-precision-blocked@example.invalid','role','viewer','request_id',gen_random_uuid()));
select is((public.menus_execute('sharing',jsonb_build_object('calendar_id',:'calendar'))->>'owner_id')::uuid,:'owner'::uuid,'Partage : réponse de #176 conservée');
-- Blocage inscrit directement : l'invitation reste en base, seul menus.run doit la filtrer.
select tests.clear_authentication();
select id as invitation from menus.invitations where calendar_id=:'calendar' \gset
select is((select count(*) from menus.invitations where id=:'invitation'),1::bigint,'Invitation toujours en base');
insert into sharing.blocks(blocker_id,blocked_id) values(:'blocked',:'owner');
select tests.authenticate_as(:'blocked');
select is(jsonb_array_length(public.menus_execute('snapshot')->'invitations'),0,'Blocage : invitation du compte bloqué masquée');
select throws_ok(format('select public.menus_execute(''invitation_accept'',%L::jsonb)',jsonb_build_object('id',:'invitation','request_id',gen_random_uuid())),'42501',null,'Blocage : invitation du compte bloqué refusée');
select tests.clear_authentication();
select * from finish();
rollback;
