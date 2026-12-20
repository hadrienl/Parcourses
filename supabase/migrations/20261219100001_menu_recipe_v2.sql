-- #180 et #182. Forme persistée uniquement. Les droits dépendent du calendrier et sont contrôlés à l'écriture.
create or replace function menus.valid_refs(refs jsonb, size integer) returns boolean
language sql immutable set search_path='' as $$
 select case when refs is null then true when jsonb_typeof(refs)<>'array' then false else
 (select count(*)=count(distinct v) and coalesce(bool_and(jsonb_typeof(v)='number'
 and v::text ~ '^[0-9]+$' and v<to_jsonb(size)),true) from jsonb_array_elements(refs) v) end;
$$;

create or replace function menus.valid_image(i jsonb) returns boolean
language sql immutable set search_path='' as $$
 select case when i is null then true when jsonb_typeof(i)<>'object' then false else coalesce(
 i-array['@type','identifier','creditText','caption','width','height']='{}'::jsonb
 and i->>'@type'='ImageObject' and i->>'identifier' ~ '^sha256:[0-9a-f]{64}$'
 and jsonb_typeof(i->'creditText')='string' and length(i->>'creditText')<=253
 and (not i ? 'caption' or (jsonb_typeof(i->'caption')='string' and length(i->>'caption')<=200))
 and i->'width' between '1'::jsonb and '1280'::jsonb and (i->'width')::text ~ '^[0-9]+$'
 and i->'height' between '1'::jsonb and '1280'::jsonb and (i->'height')::text ~ '^[0-9]+$',false) end;
$$;
revoke all on function menus.valid_image(jsonb), menus.valid_refs(jsonb,integer) from public,anon,authenticated;

create or replace function menus.validate_recipe(r jsonb) returns boolean language plpgsql immutable set search_path='' as $$
declare i jsonb; s jsonb;
begin
 if not menus.valid_image(r->'image') then return false; end if;
 if exists(select 1 from jsonb_object_keys(r) k where k not in ('image','@context','@type','name','description','prepTime','cookTime','totalTime','recipeYield','recipeIngredient','recipeInstructions')) then return false; end if;
 if jsonb_typeof(r)<>'object' or octet_length(r::text)>100000 or r->>'@type' is distinct from 'Recipe'
 or r->>'@context' is distinct from 'https://schema.org' or char_length(coalesce(r->>'name','')) not between 1 and 200
 or (r->'recipeYield'->>'value') is distinct from '1'
 or r->'recipeYield'->>'@type' is distinct from 'QuantitativeValue'
 or r->'recipeYield'->>'unitText' is distinct from 'portion' then return false; end if;
 if jsonb_typeof(r->'recipeIngredient') is distinct from 'array' or jsonb_typeof(r->'recipeInstructions') is distinct from 'array' then return false; end if;
 if jsonb_array_length(r->'recipeIngredient') not between 1 and 100 or jsonb_array_length(r->'recipeInstructions') not between 1 and 100 then return false; end if;
 if exists(select 1 from jsonb_object_keys(r->'recipeYield') k where k not in ('@type','value','unitText')) then return false; end if;
 for i in select value from jsonb_array_elements(r->'recipeIngredient') loop
  if not menus.valid_image(i->'image') then return false; end if;
  if exists(select 1 from jsonb_object_keys(i) k where k not in ('image','@type','name','value','unitCode')) then return false; end if;
  if i->>'@type' is distinct from 'PropertyValue' or char_length(coalesce(i->>'name','')) not between 1 and 200
  or jsonb_typeof(i->'value') is distinct from 'number' or (i->>'value')::numeric<=0 or (i->>'value')::numeric>1000000
  or coalesce(i->>'unitCode','') not in ('GRM','KGM','MLT','CLT','LTR','C62')
  or (i->>'value')::numeric<>round((i->>'value')::numeric,3) then return false; end if;
 end loop;
 for s in select value from jsonb_array_elements(r->'recipeInstructions') loop
  if exists(select 1 from jsonb_object_keys(s) k where k not in ('image','timeRequired','ingredientRefs','@type','text')) then return false; end if;
  if s ? 'timeRequired' and menus.recipe_minutes(s->'timeRequired') is null then return false; end if;
  if not menus.valid_refs(s->'ingredientRefs',jsonb_array_length(r->'recipeIngredient')) then return false; end if;
  if not menus.valid_image(s->'image') then return false; end if;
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
 select min(x) into k from jsonb_object_keys(r) x where x not in ('image','@context','@type','name','description','prepTime','cookTime','totalTime','recipeYield','recipeIngredient','recipeInstructions');
 if k is not null then return 'invalid_recipe: '||k; end if;
 if octet_length(r::text)>100000 then return 'invalid_recipe: recipe'; end if;
 if not menus.valid_image(r->'image') then return 'invalid_recipe: image'; end if;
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
  if not menus.valid_image(i->'image') then return p||'.image'; end if;
  select min(x) into k from jsonb_object_keys(i) x where x not in ('image','@type','name','value','unitCode');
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
  select min(x) into k from jsonb_object_keys(s) x where x not in ('image','timeRequired','ingredientRefs','@type','text');
  if s ? 'timeRequired' and menus.recipe_minutes(s->'timeRequired') is null then return p||'.timeRequired'; end if;
  if not menus.valid_refs(s->'ingredientRefs',jsonb_array_length(r->'recipeIngredient')) then return p||'.ingredientRefs'; end if;
  if not menus.valid_image(s->'image') then return p||'.image'; end if;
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
   if not exists(select from jsonb_array_elements(r->'recipeInstructions') step
      where step->'ingredientRefs' @> jsonb_build_array(n))
    and (not exists(select from jsonb_array_elements(r->'recipeInstructions') step where not step ? 'ingredientRefs')
      or (cardinality(words)>0 and not exists(
    select 1 from unnest(words) iw cross join unnest(step_words) sw
    where left(sw,length(iw))=iw or (iw='sel' and sw like 'sal%')
   ))) then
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

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values ('menu-images','menu-images',false,2097152,array['image/webp']),
 ('menu-images-incoming','menu-images-incoming',false,10485760,array['image/jpeg','image/png','image/webp'])
on conflict(id) do update set public=false,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;

create table if not exists menus.images(
 id text primary key check(id ~ '^sha256:[0-9a-f]{64}$'),
 bytes int not null check(bytes between 1 and 10485760),
 width int not null check(width between 1 and 1280),
 height int not null check(height between 1 and 1280),
 created_by uuid references auth.users on delete set null,
 created_at timestamptz not null default now(), orphaned_at timestamptz default now()
);
create table if not exists menus.image_refs(
 image_id text not null references menus.images,
 calendar_id uuid references menus.calendars on delete cascade,
 list_id uuid references public.lists on delete cascade,
 entry_id uuid references menus.entries on delete cascade,
 batch_id uuid references menus.batches on delete cascade,
 expires_at timestamptz,
 check(num_nonnulls(calendar_id,list_id)=1),
 unique nulls not distinct(image_id,calendar_id,list_id,entry_id,batch_id)
);
alter table menus.images enable row level security;
alter table menus.images add column if not exists deleting_at timestamptz;
alter table menus.images add column if not exists ready boolean not null default true;
alter table menus.image_refs add column if not exists credit text;
alter table menus.image_refs enable row level security;
create index if not exists image_refs_calendar on menus.image_refs(calendar_id,image_id);
create index if not exists image_refs_entry on menus.image_refs(entry_id);
create index if not exists image_refs_list on menus.image_refs(list_id);

-- La référence provisoire permet de rattacher une image importée avant l'écriture du plat.
create or replace function menus.track_images() returns trigger language plpgsql security definer set search_path='' as $$
declare cal uuid; lid uuid; eid uuid; bid uuid; img jsonb;
begin
 if tg_table_name='entries' then
  cal:=new.calendar_id; eid:=new.id;
 else
  eid:=new.entry_id; bid:=new.batch_id;
  select calendar_id,list_id into cal,lid from menus.batches where id=bid;
 end if;
 for img in select new.recipe->'image' union
   select v->'image' from jsonb_array_elements(new.recipe->'recipeIngredient') v union
   select v->'image' from jsonb_array_elements(new.recipe->'recipeInstructions') v loop
  if img is null then continue; end if;
  if not exists(select from menus.images i join menus.image_refs r on r.image_id=i.id
    where i.id=img->>'identifier' and r.calendar_id=cal and (r.expires_at is null or r.expires_at>now())
    and r.credit=img->>'creditText' and i.width=(img->>'width')::int and i.height=(img->>'height')::int) then
   raise check_violation using message='invalid_recipe: image';
  end if;
 end loop;
 delete from menus.image_refs where entry_id=eid and batch_id is not distinct from bid;
 -- Photo modifiée dans le plat : les listes déjà générées perdent l'accès à l'ancienne image, qui peut alors être
 -- balayée. Seules restent lisibles depuis une liste les images encore présentes dans les ingrédients du plat.
 if tg_table_name='entries' then
  delete from menus.image_refs r where r.entry_id=eid and r.list_id is not null
   and not exists(select from jsonb_array_elements(new.recipe->'recipeIngredient') v
    where v->'image'->>'identifier'=r.image_id);
 end if;
 insert into menus.image_refs(image_id,calendar_id,entry_id,batch_id,credit)
 select distinct on (v->'image'->>'identifier') v->'image'->>'identifier',cal,eid,bid,v->'image'->>'creditText'
 from jsonb_array_elements(jsonb_build_array(new.recipe)||(new.recipe->'recipeIngredient')||(new.recipe->'recipeInstructions')) v
 where v ? 'image';
 if lid is not null then
  insert into menus.image_refs(image_id,list_id,entry_id,batch_id)
  select distinct v->'image'->>'identifier',lid,eid,bid from jsonb_array_elements(new.recipe->'recipeIngredient') v where v ? 'image';
 end if;
 return new;
end $$;
revoke all on function menus.track_images() from public,anon,authenticated;
create or replace trigger track_images after insert or update of recipe on menus.entries for each row execute function menus.track_images();
create or replace trigger track_images after insert or update of recipe on menus.sources for each row execute function menus.track_images();

create or replace function menus.can_read_image(path text) returns boolean language sql stable security definer set search_path='' as $$
 select exists(select from menus.image_refs r where r.image_id='sha256:'||split_part(path,'/',2)
 and path ~ '^[0-9a-f]{2}/[0-9a-f]{64}/(full|thumb)\.webp$'
 and left(path,2)=substr(path,4,2) and (expires_at is null or expires_at>now())
 and ((r.calendar_id is not null and menus.access(auth.uid(),r.calendar_id))
 or (nullif(auth.jwt()->>'client_id','') is null and r.list_id is not null and exists(
 select from menus.item_sources link join public.list_items li on li.id=link.item_id and li.list_id=r.list_id
 join menus.sources src on src.batch_id=link.batch_id and src.entry_id=link.entry_id
 where link.batch_id=r.batch_id and link.entry_id=r.entry_id
 and src.recipe->'recipeIngredient'->link.ingredient_index->'image'->>'identifier'=r.image_id)
 and exists(select from menus.entries e cross join jsonb_array_elements(e.recipe->'recipeIngredient') v
  where e.id=r.entry_id and v->'image'->>'identifier'=r.image_id) and (
 exists(select from public.lists l where l.id=r.list_id and l.owner_id=auth.uid())
 or exists(select from public.list_members m where m.list_id=r.list_id and m.user_id=auth.uid())))));
$$;
revoke all on function menus.can_read_image(text) from public,anon;
grant execute on function menus.can_read_image(text) to authenticated;
drop policy if exists menu_image_read on storage.objects;
create policy menu_image_read on storage.objects for select to authenticated
using(bucket_id='menu-images' and menus.can_read_image(name));

create or replace function menus.ref_changed() returns trigger language plpgsql security definer set search_path='' as $$
begin
 if tg_op='INSERT' then
  update menus.images set orphaned_at=null where id=new.image_id;
 else
  perform 1 from menus.images where id=old.image_id for update;
  update menus.images set orphaned_at=now() where id=old.image_id and not exists(select from menus.image_refs where image_id=old.image_id);
 end if;
 return null;
end $$;
revoke all on function menus.ref_changed() from public,anon,authenticated;
create or replace trigger ref_changed after insert or delete on menus.image_refs for each row execute function menus.ref_changed();

create table if not exists menus.image_jobs(
 uid uuid not null references auth.users on delete cascade, rid uuid not null,
 cal uuid not null references menus.calendars on delete cascade, fingerprint text not null,
 result jsonb, created_at timestamptz not null default now(), primary key(uid,rid)
);
alter table menus.image_jobs add column if not exists prepared jsonb;
alter table menus.image_jobs enable row level security;
create table if not exists menus.uploads(
 id uuid primary key default gen_random_uuid(), uid uuid not null references auth.users on delete cascade,
 cal uuid not null references menus.calendars on delete cascade, mime text not null, bytes integer not null check(bytes between 1 and 10485760),
 expires_at timestamptz not null default now()+interval '10 minutes', used boolean not null default false
);
alter table menus.uploads add column if not exists completed_by uuid;
-- Réservation d'un envoi en cours : le lien n'est consommé (used) qu'après réception valide et stockage.
alter table menus.uploads add column if not exists lease uuid;
alter table menus.uploads add column if not exists lease_until timestamptz;
alter table menus.uploads enable row level security;

-- Réutilise les contrôles d'identité, de session et de mandat OAuth de menus.run.
create or replace function public.menu_image_access(cal uuid) returns jsonb language plpgsql security definer set search_path='' as $$
begin
 perform menus.run('calendars_list','{}');
 if not menus.access(auth.uid(),cal,true) then raise insufficient_privilege; end if;
 return jsonb_build_object('uid',auth.uid(),'client',auth.jwt()->>'client_id');
end $$;
revoke all on function public.menu_image_access(uuid) from public,anon;
grant execute on function public.menu_image_access(uuid) to authenticated,menu_agent;

-- Appelé uniquement côté serveur. Les empreintes des requêtes sont calculées avant transformation.
create or replace function public.menu_image_service(op text,p jsonb) returns jsonb language plpgsql security definer set search_path='' as $$
declare u uuid:=(p->>'uid')::uuid; c uuid:=(p->>'calendar_id')::uuid; r uuid:=(p->>'request_id')::uuid;
 j menus.image_jobs; f menus.uploads; k text:=p->>'identifier'; res jsonb;
begin
 if op='claim' then
  update menus.uploads set lease=gen_random_uuid(),lease_until=now()+interval '2 minutes'
   where id=(p->>'upload_id')::uuid and not used and expires_at>now() and (lease_until is null or lease_until<=now())
   returning * into f;
  if not found then
   if exists(select from menus.uploads where id=(p->>'upload_id')::uuid and not used and expires_at>now()) then
    raise check_violation using message='request_in_progress';
   end if;
   raise check_violation using message='upload_expired';
  end if;
  return to_jsonb(f);
 elsif op='received' then
  -- Le bail suffit : un envoi commencé avant l'expiration du lien peut se terminer.
  update menus.uploads set used=true,lease=null,lease_until=null
   where id=(p->>'upload_id')::uuid and lease=(p->>'lease')::uuid and not used and lease_until>now();
  if not found then raise check_violation using message='upload_expired'; end if;
  return '{}'::jsonb;
 elsif op='unclaim' then
  update menus.uploads set lease=null,lease_until=null where id=(p->>'upload_id')::uuid and lease=(p->>'lease')::uuid and not used;
  return '{}'::jsonb;
 elsif op='sweep' then
  delete from menus.image_refs where expires_at<=now();
  delete from menus.uploads where expires_at<now()-interval '50 minutes';
  delete from menus.image_jobs where created_at<now()-interval '30 days';
  select jsonb_build_object('files',array(select name from storage.objects where bucket_id='menu-images-incoming'
    and created_at<now()-interval '1 hour' limit 100),
    'images',array(select id from menus.images where orphaned_at<now()-interval '7 days'
    and not exists(select from menus.image_refs where image_id=menus.images.id) limit 100)) into res;
  return res;
 elsif op='remove' then
  update menus.images set deleting_at=now() where id=k and (deleting_at is null or deleting_at<now()-interval '5 minutes') and orphaned_at<now()-interval '7 days' and not exists(select from menus.image_refs where image_id=k);
  return to_jsonb(found);
 elsif op='removed' then
  delete from menus.images where id=k and deleting_at is not null;
  return to_jsonb(found);
 end if;
 if not menus.access(u,c,true) then raise insufficient_privilege; end if;
 if op='begin' then
  insert into menus.image_jobs(uid,rid,cal,fingerprint) values(u,r,c,p->>'fingerprint') on conflict do nothing;
  if not found then
   select * into j from menus.image_jobs where uid=u and rid=r for update;
   if j.fingerprint<>p->>'fingerprint' or j.cal<>c then raise check_violation using message='idempotency_conflict'; end if;
   if j.result is not null then return jsonb_build_object('cached',j.result); end if;
   if j.created_at>now()-interval '90 seconds' then raise check_violation using message='request_in_progress'; end if;
   update menus.image_jobs set created_at=now() where uid=u and rid=r;
   return jsonb_build_object('prepared',j.prepared);
  end if;
 elsif op='prepared' then
  update menus.image_jobs set prepared=p->'prepared' where uid=u and rid=r and cal=c;
 elsif op='release' then
  -- Erreur transitoire : rien n'est mémorisé, la même requête peut reprendre aussitôt avec la recette préparée.
  update menus.image_jobs set created_at=now()-interval '1 hour' where uid=u and rid=r and cal=c and result is null;
 elsif op='finish' then
  update menus.image_jobs set prepared=null,result=p->'result' where uid=u and rid=r and cal=c;
 elsif op in ('reserve','upload') then
  if not sharing.within_limit('menu-image',u::text,'day',100) then raise check_violation using message='image_limit_reached'; end if;
  if op='upload' then
   insert into menus.uploads(uid,cal,mime,bytes) values(u,c,p->>'content_type',(p->>'bytes')::int) returning * into f;
   return jsonb_build_object('upload_id',f.id,'expires_at',f.expires_at);
  end if;
 elsif op='complete' then
  select * into f from menus.uploads where id=(p->>'upload_id')::uuid and uid=u and cal=c for update;
  if not found or not f.used or (f.completed_by is not null and f.completed_by<>r) then raise check_violation using message='upload_missing'; end if;
  if f.expires_at<=now() then raise check_violation using message='upload_expired'; end if;
  update menus.uploads set completed_by=r where id=f.id;
  return to_jsonb(f);
 elsif op='resolve' then
  select jsonb_object_agg(image_id,metadata) into res from (
   select distinct on (ref.image_id) ref.image_id,jsonb_build_object('@type','ImageObject','identifier',i.id,
    'width',i.width,'height',i.height,'creditText',ref.credit) as metadata
   from menus.image_refs ref join menus.images i on ref.image_id=i.id
   where ref.calendar_id=c and (ref.expires_at is null or ref.expires_at>now())
     and p->'ids' ? ref.image_id order by ref.image_id,ref.expires_at nulls last
  ) t;
  return coalesce(res,'{}');
 elsif op='stage' then
  insert into menus.images(id,bytes,width,height,created_by,ready)
  values(k,(p->>'bytes')::int,(p->>'width')::int,(p->>'height')::int,u,false)
  on conflict(id) do update set orphaned_at=case when menus.images.orphaned_at is not null then now() end
    where menus.images.deleting_at is null;
  if not found then raise check_violation using message='request_in_progress'; end if;
 elsif op='lookup' then
  if (select count(distinct image_id) from menus.image_refs where calendar_id=c)>=2000
    and not exists(select from menus.image_refs where calendar_id=c and image_id=k) then raise check_violation using message='image_limit_reached'; end if;
  select jsonb_build_object('width',width,'height',height) into res from menus.images where id=k and ready and deleting_at is null;
  return coalesce(res,'{}');
 elsif op='attach' then
  perform 1 from menus.calendars where id=c for update;
  if (select count(distinct image_id) from menus.image_refs where calendar_id=c)>=2000
    and not exists(select from menus.image_refs where calendar_id=c and image_id=k) then raise check_violation using message='image_limit_reached'; end if;
  update menus.images set ready=true where id=k and deleting_at is null;
  if not found then raise check_violation using message='request_in_progress'; end if;
  insert into menus.image_refs(image_id,calendar_id,expires_at,credit) values(k,c,now()+interval '1 day',
    coalesce((select credit from menus.image_refs where image_id=k and calendar_id=c and credit is not null
      order by expires_at nulls last limit 1),p->>'creditText'))
   on conflict(image_id,calendar_id,list_id,entry_id,batch_id) do update set expires_at=excluded.expires_at,credit=coalesce(menus.image_refs.credit,excluded.credit)
   returning jsonb_build_object('creditText',credit) into res;
  return res;
 else raise invalid_parameter_value;
 end if;
 return '{}'::jsonb;
end $$;
revoke all on function public.menu_image_service(text,jsonb) from public,anon,authenticated,menu_agent;
grant execute on function public.menu_image_service(text,jsonb) to service_role;

-- Sans configuration Vault (CI, développement), aucun appel sortant.
create or replace function menus.sweep_images() returns void language plpgsql set search_path='' as $$
declare endpoint text; secret text;
begin
 select decrypted_secret into endpoint from vault.decrypted_secrets where name='menu_images_url';
 select decrypted_secret into secret from vault.decrypted_secrets where name='menu_images_secret';
 if endpoint is not null and secret is not null then
  perform net.http_post(url:=endpoint,body:='{}'::jsonb,
    headers:=jsonb_build_object('Authorization','Bearer '||secret,'Content-Type','application/json'),timeout_milliseconds:=60000);
 end if;
end $$;
revoke all on function menus.sweep_images() from public,anon,authenticated;
select cron.schedule('menu-images-cleanup','*/10 * * * *','select menus.sweep_images()');
