-- #225 : temps de préparation, de cuisson et avant de passer à table (`prepTime`, `cookTime`, `totalTime`).
-- Un temps absent n'est jamais refusé : avertissement `time_missing`, à corriger par l'agent. Refus seulement pour une
-- forme invalide ou un total inférieur à préparation + cuisson. Pas de reprise des recettes existantes.

-- Minutes d'une durée ISO 8601 limitée aux heures et minutes entières (« PT20M », « PT1H5M », « PT0M ») ; null pour
-- toute autre forme (secondes, décimales, jours, valeur non textuelle) ou au-delà de 100 h, plafond lu par les apps.
create or replace function menus.recipe_minutes(p jsonb) returns integer
language sql immutable parallel safe set search_path='' as $$
 select case when m<=6000 then m end from (
  select case when jsonb_typeof(p)='string' and p#>>'{}' ~ '^PT([0-9]{1,4}H)?([0-9]{1,5}M)?$' and p#>>'{}'<>'PT'
   then coalesce(substring(p#>>'{}' from '([0-9]+)H')::integer,0)*60+coalesce(substring(p#>>'{}' from '([0-9]+)M')::integer,0)
  end as m
 ) x;
$$;

-- Reprise de 20261206234549_weekly_menus_hardening (#158) : seule la clé `totalTime` s'ajoute. La forme des temps
-- n'est pas contrôlée ici : la contrainte est réévaluée à chaque mise à jour d'une ligne, et une recette ancienne
-- (« PT1.5H ») doit pouvoir changer de jour sans être réécrite. menus.recipe_error la contrôle à l'écriture.
create or replace function menus.validate_recipe(r jsonb) returns boolean language plpgsql immutable set search_path='' as $$
declare i jsonb; s jsonb;
begin
 if exists(select 1 from jsonb_object_keys(r) k where k not in ('@context','@type','name','description','prepTime','cookTime','totalTime','recipeYield','recipeIngredient','recipeInstructions')) then return false; end if;
 if jsonb_typeof(r)<>'object' or octet_length(r::text)>100000 or r->>'@type' is distinct from 'Recipe'
 or r->>'@context' is distinct from 'https://schema.org' or char_length(coalesce(r->>'name','')) not between 1 and 200
 or (r->'recipeYield'->>'value') is distinct from '1'
 or r->'recipeYield'->>'@type' is distinct from 'QuantitativeValue'
 or r->'recipeYield'->>'unitText' is distinct from 'portion' then return false; end if;
 if jsonb_typeof(r->'recipeIngredient') is distinct from 'array' or jsonb_typeof(r->'recipeInstructions') is distinct from 'array' then return false; end if;
 if jsonb_array_length(r->'recipeIngredient') not between 1 and 100 or jsonb_array_length(r->'recipeInstructions') not between 1 and 100 then return false; end if;
 if exists(select 1 from jsonb_object_keys(r->'recipeYield') k where k not in ('@type','value','unitText')) then return false; end if;
 for i in select value from jsonb_array_elements(r->'recipeIngredient') loop
  if exists(select 1 from jsonb_object_keys(i) k where k not in ('@type','name','value','unitCode')) then return false; end if;
  if i->>'@type' is distinct from 'PropertyValue' or char_length(coalesce(i->>'name','')) not between 1 and 200
  or jsonb_typeof(i->'value') is distinct from 'number' or (i->>'value')::numeric<=0 or (i->>'value')::numeric>1000000
  or coalesce(i->>'unitCode','') not in ('GRM','KGM','MLT','CLT','LTR','C62')
  or (i->>'value')::numeric<>round((i->>'value')::numeric,3) then return false; end if;
 end loop;
 for s in select value from jsonb_array_elements(r->'recipeInstructions') loop
  if exists(select 1 from jsonb_object_keys(s) k where k not in ('@type','text')) then return false; end if;
  if s->>'@type' is distinct from 'HowToStep' or char_length(coalesce(s->>'text','')) not between 1 and 3000 then return false; end if;
 end loop;
 return true;
exception when others then return false;
end $$;

-- Reprise de 20261209100001_menus_recipe_warnings (#180) : clé `totalTime` admise, forme des trois temps et total
-- au moins égal à préparation + cuisson. Le contrôle des temps vient après celui de la recette, avant le filet.
create or replace function menus.recipe_error(r jsonb) returns text
language plpgsql stable set search_path='' as $$
declare i jsonb; s jsonb; n bigint; k text; p text; m integer;
begin
 if jsonb_typeof(r) is distinct from 'object' then return 'invalid_recipe: recipe'; end if;
 select min(x) into k from jsonb_object_keys(r) x where x not in ('@context','@type','name','description','prepTime','cookTime','totalTime','recipeYield','recipeIngredient','recipeInstructions');
 if k is not null then return 'invalid_recipe: '||k; end if;
 if octet_length(r::text)>100000 then return 'invalid_recipe: recipe'; end if;
 if r->>'@context' is distinct from 'https://schema.org' then return 'invalid_recipe: @context'; end if;
 if r->>'@type' is distinct from 'Recipe' then return 'invalid_recipe: @type'; end if;
 if char_length(coalesce(r->>'name','')) not between 1 and 200 then return 'invalid_recipe: name'; end if;
 if jsonb_typeof(r->'recipeYield') is distinct from 'object' then return 'invalid_recipe: recipeYield'; end if;
 if (r->'recipeYield'->>'value') is distinct from '1' then return 'invalid_recipe: recipeYield.value'; end if;
 if r->'recipeYield'->>'@type' is distinct from 'QuantitativeValue' then return 'invalid_recipe: recipeYield.@type'; end if;
 if r->'recipeYield'->>'unitText' is distinct from 'portion' then return 'invalid_recipe: recipeYield.unitText'; end if;
 select min(x) into k from jsonb_object_keys(r->'recipeYield') x where x not in ('@type','value','unitText');
 if k is not null then return 'invalid_recipe: recipeYield.'||k; end if;
 if jsonb_typeof(r->'recipeIngredient') is distinct from 'array' or jsonb_array_length(r->'recipeIngredient') not between 1 and 100 then return 'invalid_recipe: recipeIngredient'; end if;
 if jsonb_typeof(r->'recipeInstructions') is distinct from 'array' or jsonb_array_length(r->'recipeInstructions') not between 1 and 100 then return 'invalid_recipe: recipeInstructions'; end if;
 for i,n in select value,ordinality-1 from jsonb_array_elements(r->'recipeIngredient') with ordinality loop
  p:='invalid_recipe: recipeIngredient['||n||']';
  if jsonb_typeof(i) is distinct from 'object' then return p; end if;
  select min(x) into k from jsonb_object_keys(i) x where x not in ('@type','name','value','unitCode');
  if k is not null then return p||'.'||k; end if;
  if i->>'@type' is distinct from 'PropertyValue' then return p||'.@type'; end if;
  if char_length(coalesce(i->>'name','')) not between 1 and 200 then return p||'.name'; end if;
  if jsonb_typeof(i->'value') is distinct from 'number' or (i->>'value')::numeric<=0 or (i->>'value')::numeric>1000000
  or (i->>'value')::numeric<>round((i->>'value')::numeric,3) then return p||'.value'; end if;
  if coalesce(i->>'unitCode','') not in ('GRM','KGM','MLT','CLT','LTR','C62') then return p||'.unitCode'; end if;
 end loop;
 for s,n in select value,ordinality-1 from jsonb_array_elements(r->'recipeInstructions') with ordinality loop
  p:='invalid_recipe: recipeInstructions['||n||']';
  if jsonb_typeof(s) is distinct from 'object' then return p; end if;
  select min(x) into k from jsonb_object_keys(s) x where x not in ('@type','text');
  if k is not null then return p||'.'||k; end if;
  if s->>'@type' is distinct from 'HowToStep' then return p||'.@type'; end if;
  if char_length(coalesce(s->>'text','')) not between 1 and 3000 then return p||'.text'; end if;
 end loop;
 -- Temps : absents admis (avertissement time_missing), sinon forme « PT[nH][nM] », au plus 100 h ; la préparation
 -- dure au moins une minute, la cuisson peut être nulle (« PT0M », plat sans cuisson), le total aussi long que les deux.
 foreach k in array array['prepTime','cookTime','totalTime'] loop
  if r ? k then
   m:=menus.recipe_minutes(r->k);
   if m is null or (k<>'cookTime' and m<1) then return 'invalid_recipe: '||k; end if;
  end if;
 end loop;
 if r ? 'totalTime' and menus.recipe_minutes(r->'totalTime')
  <coalesce(menus.recipe_minutes(r->'prepTime'),0)+coalesce(menus.recipe_minutes(r->'cookTime'),0) then
  return 'invalid_recipe: totalTime < prepTime + cookTime';
 end if;
 -- Filet : un contrôle de la contrainte que les lignes ci-dessus n'auraient pas nommé.
 if not menus.validate_recipe(r) then return 'invalid_recipe: recipe'; end if;
 return null;
exception when others then return 'invalid_recipe: recipe';
end $$;

-- Reprise de 20261209100001_menus_recipe_warnings (#180) : avertissements des temps ajoutés à la fin.
create or replace function menus.recipe_warnings(r jsonb) returns jsonb
language plpgsql stable set search_path='' as $$
declare
 w jsonb:='[]'::jsonb; i jsonb; s jsonb; n bigint; label text; t text; quoted text; words text[]; step_words text[]:='{}'::text[]; steps bigint;
 -- Noms entiers trop génériques pour être achetés sans la recette (forme de menus.recipe_words).
 generic constant text[]:=array['boeuf','veau','porc','agneau','poulet','dinde','canard','viande','poisson','saumon','thon',
  'cabillaud','jambon','tomate','creme','fromage','riz','pate','chocolat','haricot','lentille','champignon','chou','courge',
  'huile','vinaigre','sucre','farine','herbe','epice','legume','fruit'];
 articles constant text[]:=array['de','du','des','la','le','les','l','d','un','une'];
 stopwords constant text[]:=array['de','du','des','la','le','les','l','d','un','une','au','aux','en','pour','et','ou','a','avec','san'];
 -- Une étape courte qui commence par l'un de ces verbes est complète (« Saler et poivrer. », « Servir. »).
 short_ok constant text[]:=array['saler','poivrer','assaisonner','rectifier','servir','deguster'];
begin
 if jsonb_typeof(r) is distinct from 'object' then return w; end if;
 if jsonb_typeof(r->'recipeInstructions')='array' then
  steps:=jsonb_array_length(r->'recipeInstructions');
  for s in select value from jsonb_array_elements(r->'recipeInstructions') loop
   step_words:=step_words||menus.recipe_words(s->>'text');
  end loop;
 end if;
 if jsonb_typeof(r->'recipeIngredient')='array' then
  for i,n in select value,ordinality-1 from jsonb_array_elements(r->'recipeIngredient') with ordinality loop
   label:=btrim(coalesce(i->>'name',''));
   words:=menus.recipe_words(label);
   while cardinality(words)>1 and words[1]=any(articles) loop words:=words[2:]; end loop;
   if array_to_string(words,' ')=any(generic) then
    w:=w||jsonb_build_object('code','ingredient_generic','path','recipeIngredient['||n||'].name','message',
     format('« %s » est trop générique pour la liste de courses, lue en magasin sans la recette : précisez l''espèce, le morceau ou la forme, la variété ou le conditionnement (ex. « bœuf haché 5 %% MG », « blanc de poulet », « tomates concassées en conserve », « riz basmati »).',label));
   end if;
   -- « 5,5 % » et « 1/2 » ne sont pas des listes de produits.
   if label ~ '([^0-9],|,[^0-9]|[^0-9]/|/[^0-9])' or label ~* '[^[:space:]][[:space:]]+(et|ou)[[:space:]]+[^[:space:]]' then
    w:=w||jsonb_build_object('code','ingredient_combined','path','recipeIngredient['||n||'].name','message',
     format('« %s » réunit plusieurs produits : un produit par ligne, chacun avec sa quantité.',label));
   end if;
  end loop;
 end if;
 if steps is not null and steps<3 then
  w:=w||jsonb_build_object('code','steps_too_few','path','recipeInstructions','message',
   format('La recette n''a que %s étape%s : une action par étape, dans l''ordre, de la préparation au service.',steps,case when steps>1 then 's' else '' end));
 end if;
 if steps is not null then
  for s,n in select value,ordinality-1 from jsonb_array_elements(r->'recipeInstructions') with ordinality loop
   t:=btrim(coalesce(s->>'text',''));
   quoted:=case when char_length(t)>80 then left(t,80)||'…' else t end;
   words:=menus.recipe_words(t);
   if char_length(t)<25 and not coalesce(words[1]=any(short_ok),false) then
    w:=w||jsonb_build_object('code','step_too_short','path','recipeInstructions['||n||'].text','message',
     format('« %s » ne dit ni comment, ni combien de temps, ni à quoi voir que c''est prêt.',quoted));
   end if;
   if coalesce(public.normalize_label(t),'') ~ '\mingredients\M' then
    w:=w||jsonb_build_object('code','step_vague','path','recipeInstructions['||n||'].text','message',
     format('« %s » parle des ingrédients sans les nommer : nommez ceux de l''étape, avec leur nom de la liste.',quoted));
   end if;
  end loop;
 end if;
 -- Ingrédient non utilisé : aucun de ses mots significatifs n'ouvre un mot des étapes
 -- (« beurre » → « beurrer », « poivre » → « poivrer » ; « sel » → « saler »).
 if steps is not null and jsonb_typeof(r->'recipeIngredient')='array' then
  for i,n in select value,ordinality-1 from jsonb_array_elements(r->'recipeIngredient') with ordinality loop
   label:=btrim(coalesce(i->>'name',''));
   select coalesce(array_agg(x),'{}') into words from unnest(menus.recipe_words(label)) x
    where length(x)>=3 and x!~'[0-9]' and x<>all(stopwords);
   if cardinality(words)>0 and not exists(
    select 1 from unnest(words) iw cross join unnest(step_words) sw
    where left(sw,length(iw))=iw or (iw='sel' and sw like 'sal%')
   ) then
    w:=w||jsonb_build_object('code','ingredient_unused','path','recipeIngredient['||n||'].name','message',
     format('« %s » n''est utilisé dans aucune étape : dites où il entre, comment et avec quoi.',label));
   end if;
  end loop;
 end if;
 -- Temps (#225) : un avertissement par temps absent ; une attente écrite dans les étapes mais absente du total.
 foreach t in array array['prepTime','cookTime','totalTime'] loop
  if not r ? t then
   w:=w||jsonb_build_object('code','time_missing','path',t,'message',case t
    when 'prepTime' then 'Temps de préparation absent : ajoutez prepTime, le travail actif (éplucher, couper, assembler), ex. « PT20M ».'
    when 'cookTime' then 'Temps de cuisson absent : ajoutez cookTime, ex. « PT30M », ou « PT0M » pour un plat sans cuisson.'
    else 'Temps avant de passer à table absent : ajoutez totalTime, préparation + cuisson + attentes (repos, marinade, levée, refroidissement, frais), ex. « PT1H5M ».' end);
  end if;
 end loop;
 if steps is not null and r ? 'totalTime' and r ? 'prepTime' and r ? 'cookTime'
 and menus.recipe_minutes(r->'totalTime')=menus.recipe_minutes(r->'prepTime')+menus.recipe_minutes(r->'cookTime') then
  select string_agg(public.normalize_label(x->>'text'),' ') into t from jsonb_array_elements(r->'recipeInstructions') x;
  quoted:=substring(t from '\m(repos|reposer|marinade|mariner|marinee?s?|macerer|maceration|lever|levee|pousser|refrigerateur|frigo|au frais|refroidir|congelateur|une nuit|la veille)\M');
  if quoted is not null then
   w:=w||jsonb_build_object('code','wait_not_counted','path','totalTime','message',
    format('Les étapes prévoient une attente (« %s ») mais totalTime ne compte que la préparation et la cuisson : ajoutez-y sa durée.',quoted));
  end if;
 end if;
 return w;
end $$;

revoke all on function menus.recipe_minutes(jsonb) from public,anon,authenticated;
