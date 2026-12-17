-- #180 : avertissements qui poussaient l'agent à gonfler les durées ou à rallonger des étapes simples.
-- Reprise de 20261213100001_menus_recipe_times (#225), seule menus.recipe_warnings change :
-- - `step_too_short` admet un geste élémentaire de préparation (« Peler et hacher l'ail »), pas une cuisson ;
-- - `wait_not_counted` se déclenche comme avant, mais ne demande d'ajouter la durée que si l'attente allonge la recette.
-- Droits conservés par `create or replace`, rappelés en fin de fichier.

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
 -- De même pour un geste élémentaire de préparation qui nomme son produit (« Peler et hacher l'ail »), à l'infinitif ou à
 -- l'impératif (« Pelez » est lu « peler », « Battez » « batter »). Listes de mots seulement : dans le doute, on avertit.
 prep_ok constant text[]:=array['peler','eplucher','laver','rincer','essuyer','eponger','essorer','egoutter','hacher','ciseler',
  'emincer','raper','presser','zester','ecraser','concasser','mixer','trancher','denoyauter','epepiner','equeuter','effeuiller',
  'ecosser','evider','parer','ecaler','casser','battre','batter','fouetter','melanger','ajouter','beurrer','huiler','fariner',
  'couper','tailler','detailler'];
 -- Une coupe dit aussi sa forme ou sa taille : « Couper l'oignon » ne suffit pas, « Couper l'oignon en dés » suffit.
 cuts constant text[]:=array['couper','tailler','detailler'];
 cut_forms constant text[]:=array['en','finement','grossierement'];
 -- Mots qui ne nomment pas de produit (« Mélanger le tout », « Couper en deux »), dans la forme de menus.recipe_words
 -- (« deux » → « deu ») ; s'y ajoutent adverbes et nombres.
 fillers constant text[]:=array['tout','reste','bien','tre','pui','ensuite','ensemble','encore','reserver','dan','sur','sou',
  'main','fouet','cuillere','fourchette','spatule','couteau','mixeur','robot','planche','bol','saladier','neige',
  'morceau','tranche','rondelle','lamelle','laniere','cube','quartier','baton','batonnet','julienne','brunoise','troncon',
  'moitie','bouchee','deu','troi','quatre','six','huit','petit','petite','gro','grosse','grand','grande','fin','fine','epaisse'];
 -- Cuisson ou attente : feu, durée et signe y comptent, même après un geste simple (« Peler et cuire l'ail »).
 process constant text[]:=array['faire','faite','laisser','cuire','precuire','cuisson','chauffer','rechauffer','prechauffer',
  'bouillir','ebullition','ebouillanter','fremir','mijoter','mitonner','compoter','confire','revenir','suer','dorer','roussir',
  'brunir','saisir','sauter','poeler','rissoler','fondre','frire','griller','rotir','braiser','pocher','blanchir','etuver',
  'enfourner','reduire','deglacer','colorer','carameliser','gratiner','flamber','fumer','toaster','torrefier','feu','gaz','four',
  'micro','onde','vapeur','marie','grill','barbecue','tremper','degorger','infuser','gonfler','secher','attendre','reposer',
  'mariner','macerer','lever','pousser','tiedir','refroidir','refrigerer','refrigerateur','frigo','congeler','surgeler',
  'decongeler','congelateur','minute','heure','nuit'];
 -- Ustensile de cuisson : signe d'une cuisson, sauf si l'étape ne fait que le préparer (« Huiler la poêle »).
 cookware constant text[]:=array['poele','casserole','sauteuse','cocotte','marmite','wok','plancha','plaque'];
 cookware_prep constant text[]:=array['beurrer','huiler','fariner','essuyer'];
 prep text[]; simple boolean;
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
   select coalesce(array_agg(regexp_replace(x,'ez$','er') order by o),'{}') into prep from unnest(words) with ordinality u(x,o);
   simple:=coalesce(prep[1]=any(prep_ok),false)
    and not prep&&process
    -- « au frais » fait attendre, « le persil frais » non ; une durée chiffrée annonce une cuisson ou une attente.
    and array_to_string(prep,' ')!~'\mau (frai|froid|chaud)\M|[0-9] ?(min|mn|h|sec|seconde)\M'
    and (not prep&&cookware or prep[1]=any(cookware_prep))
    and (not prep&&cuts or prep&&cut_forms)
    -- Un autre impératif est inconnu de ces listes (« Pelez et cuisez l'ail ») : dans le doute, avertir.
    and not exists(select 1 from unnest(words) x where x~'ez$' and regexp_replace(x,'ez$','er')<>all(prep_ok||fillers))
    and exists(select 1 from unnest(prep) x where x<>all(prep_ok||fillers||stopwords) and x!~'(ement|amment|[0-9].*)$');
   if char_length(t)<25 and not coalesce(words[1]=any(short_ok),false) and not simple then
    w:=w||jsonb_build_object('code','step_too_short','path','recipeInstructions['||n||'].text','message',
     format('« %s » est trop succinct : nommez le produit ; pour une cuisson, dites le feu ou le four, la durée et le signe que c''est prêt ; pour une coupe, la forme ou la taille. Un geste simple de préparation n''a besoin ni de durée ni de signe.',quoted));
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
 -- Temps (#225) : un avertissement par temps absent ; une attente écrite dans les étapes et un total
 -- sans marge. Le serveur ne sait pas si elle est parallèle à une autre étape : le message laisse l'agent en juger.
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
    format('Les étapes mentionnent une attente (« %s ») et totalTime égale préparation + cuisson. Ajoutez sa durée à totalTime seulement si elle allonge vraiment la recette ; si elle se déroule pendant une autre étape (une cuisson, par exemple), elle est déjà comptée : ne changez rien.',quoted));
  end if;
 end if;
 return w;
end $$;

revoke all on function menus.recipe_warnings(jsonb) from public,anon,authenticated;
