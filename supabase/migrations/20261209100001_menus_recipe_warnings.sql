-- #180 : avertir l'agent d'une recette trop vague, sans jamais la refuser, et nommer le champ
-- fautif d'une recette invalide. Pas de changement de format ni de reprise des recettes existantes.

-- Mots d'un libellé : forme de public.normalize_label, ponctuation retirée, chaque mot au
-- singulier par les règles simples du classeur partagé (« tomates » → « tomate », « choux » → « chou »).
create or replace function menus.recipe_words(p_text text) returns text[]
language sql immutable parallel safe set search_path='' as $$
 select coalesce(array_agg(case when w ~ '(eu|au|ou)x$' then left(w,-1) when length(w)>3 and w ~ 's$' then left(w,-1) else w end order by o),'{}')
 from unnest(regexp_split_to_array(btrim(regexp_replace(coalesce(public.normalize_label(p_text),''),'[^a-z0-9]+',' ','g')),' ')) with ordinality as x(w,o)
 where w<>'';
$$;

-- Premier champ fautif, dans l'ordre des contrôles de menus.validate_recipe, sous la forme
-- « invalid_recipe: recipeIngredient[3].unitCode » ; null si la recette est valide. La contrainte
-- entries_recipe_valid reste le dernier rempart : cette fonction ne fait que nommer l'erreur.
create or replace function menus.recipe_error(r jsonb) returns text
language plpgsql stable set search_path='' as $$
declare i jsonb; s jsonb; n bigint; k text; p text;
begin
 if jsonb_typeof(r) is distinct from 'object' then return 'invalid_recipe: recipe'; end if;
 select min(x) into k from jsonb_object_keys(r) x where x not in ('@context','@type','name','description','prepTime','cookTime','recipeYield','recipeIngredient','recipeInstructions');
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
 -- Filet : un contrôle de la contrainte que les lignes ci-dessus n'auraient pas nommé.
 if not menus.validate_recipe(r) then return 'invalid_recipe: recipe'; end if;
 return null;
exception when others then return 'invalid_recipe: recipe';
end $$;

-- Avertissements d'une recette trop vague pour la liste de courses ou devant les fourneaux :
-- [{"code","path","message"}], liste vide si rien. Fonction pure, jamais bloquante.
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
 return w;
end $$;

revoke all on function menus.recipe_words(text),menus.recipe_error(jsonb),menus.recipe_warnings(jsonb) from public,anon,authenticated;

-- Reprise de menus.run (20261208100002_moderation_menus, #176) : contrôles de blocage conservés,
-- erreur de recette nommée, warnings à l'écriture et à la lecture.
create or replace function menus.run(p_action text,p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid(); cid text:=nullif(auth.jwt()->>'client_id',''); cal uuid; eid uuid; rid uuid;
 v jsonb; result jsonb; old menus.entries; c menus.calendars; inv menus.invitations; batch_row menus.batches;
 start_day date; end_day date; lid uuid; bid uuid; pos integer; req menus.requests;
 new_recipe jsonb; new_servings numeric; recipe_issue text;
begin
 if u is null then raise insufficient_privilege using message='authentication_required'; end if;
 if not exists(select 1 from auth.users where id=u and not is_anonymous and email_confirmed_at is not null) then
 raise insufficient_privilege using message='email_account_required'; end if;
 if cid is not null and p_action not in ('calendars_list','entries_list','entry_get','entry_create','entry_update','entry_delete') then raise insufficient_privilege using message='agent_action_denied'; end if;
 if cid is not null and not exists(select 1 from auth.sessions where id::text=auth.jwt()->>'session_id' and user_id=u) then
 raise insufficient_privilege using message='session_revoked'; end if;
 if p_args is null or jsonb_typeof(p_args)<>'object' or octet_length(p_args::text)>150000 then raise check_violation using message='invalid_arguments'; end if;
 if p_action not in ('snapshot','calendars_list','entries_list','entry_get','sharing','agent_grants') then
  rid:=(p_args->>'request_id')::uuid;
  if rid is null then raise check_violation using message='request_id_required'; end if;
  perform pg_advisory_xact_lock(hashtextextended(u::text||rid::text,0));
  select * into req from menus.requests where user_id=u and request_id=rid;
  if found then
   if req.payload<>jsonb_build_object('action',p_action,'args',p_args,'client',cid) then raise check_violation using message='idempotency_conflict'; end if;
   -- Un ancien résultat ne contourne jamais un retrait de droit.
   if req.result ? 'calendar_id' and not menus.access(u,(req.result->>'calendar_id')::uuid) then raise insufficient_privilege; end if;
   return req.result;
  end if;
 end if;
 if p_action in ('snapshot','calendars_list') then
  select coalesce(jsonb_agg(to_jsonb(x) order by x.created_at),'[]') into v from (
   select ca.*,case when ca.owner_id=u then 'owner' else (select role from menus.members where calendar_id=ca.id and user_id=u) end as role,
   (select max(end_date)+1 from menus.batches where calendar_id=ca.id and list_id is not null) as suggested_start
   from menus.calendars ca where menus.access(u,ca.id)
  ) x;
  result:=jsonb_build_object('calendars',v);
  if p_action='snapshot' then
   select coalesce(jsonb_agg(to_jsonb(x) order by x.date,x.position,x.id),'[]') into v from (
    select e.*,exists(select 1 from menus.sources s join menus.batches b on b.id=s.batch_id
       where s.entry_id=e.id and s.revision=e.revision and b.completed_at is not null and b.list_id is not null) as ready,
      exists(select 1 from menus.sources s join menus.batches b on b.id=s.batch_id where s.entry_id=e.id and s.revision<>e.revision and b.list_id is not null) and not exists(select 1 from menus.sources fresh join menus.batches fb on fb.id=fresh.batch_id where fresh.entry_id=e.id and fresh.revision=e.revision and fb.list_id is not null) as shopping_outdated
    from menus.entries e where menus.access(u,e.calendar_id)
   ) x;
   result:=result||jsonb_build_object('entries',v);
   select coalesce(jsonb_agg(to_jsonb(x) order by x.created_at desc),'[]') into v from (
    select b.* from menus.batches b where menus.access(u,b.calendar_id)
   ) x;
   result:=result||jsonb_build_object('batches',v);
   select coalesce(jsonb_agg(jsonb_build_object('id',i.id,'name',ca.name,'role',i.role,'owner_id',ca.owner_id,
    'owner_name',(select pr.display_name from public.profiles pr where pr.user_id=ca.owner_id))),'[]') into v
   from menus.invitations i join menus.calendars ca on ca.id=i.calendar_id join auth.users au on au.id=u
   where lower(au.email)=i.email and i.expires_at>now() and cid is null and not sharing.blocked_between(ca.owner_id,u);
   result:=result||jsonb_build_object('invitations',v,'account_id',u);
  end if;
  return result;
 elsif p_action='calendar_create' then
  if cid is not null then raise insufficient_privilege; end if;
  insert into menus.calendars(owner_id,name) values(u,btrim(p_args->>'name')) returning * into c;
  result:=jsonb_build_object('calendar_id',c.id,'calendar',to_jsonb(c));
 elsif p_action='invitation_accept' or p_action='invitation_decline' then
  if cid is not null then raise insufficient_privilege; end if;
  select i.* into inv from menus.invitations i join auth.users au on au.id=u join menus.calendars ca on ca.id=i.calendar_id
  where i.id=(p_args->>'id')::uuid and i.email=lower(au.email) and i.expires_at>now() and not sharing.blocked_between(ca.owner_id,u) for update of i;
  if not found then raise insufficient_privilege; end if;
  if p_action='invitation_accept' then
   insert into menus.members(calendar_id,user_id,role) values(inv.calendar_id,u,inv.role) on conflict(calendar_id,user_id) do update set role=excluded.role;
   -- Les listes dérivées héritent des membres du calendrier, y compris les ajouts ultérieurs.
   with inserted as (insert into public.list_members(list_id,user_id,role,added_by)
    select b.list_id,u,inv.role,ca.owner_id from menus.batches b join menus.calendars ca on ca.id=b.calendar_id
    where b.calendar_id=inv.calendar_id and b.list_id is not null and ca.owner_id<>u on conflict(list_id,user_id) do nothing returning list_id,user_id) insert into menus.inherited_members select * from inserted;
  end if;
  delete from menus.invitations where id=inv.id;
  result:=jsonb_build_object('accepted',p_action='invitation_accept');
 elsif p_action in ('agent_grant','agent_revoke','agent_grants') then
  if cid is not null then raise insufficient_privilege; end if;
  if p_action='agent_grants' then
   select coalesce(jsonb_agg(to_jsonb(g)||jsonb_build_object('client_name',oc.client_name)),'[]') into v from menus.agent_grants g join auth.oauth_clients oc on oc.id::text=g.client_id where g.user_id=u;
   return jsonb_build_object('grants',v);
  end if;
  if p_action='agent_revoke' then
   update auth.oauth_consents set revoked_at=now() where user_id=u and client_id::text=p_args->>'client_id';
   delete from menus.agent_grants where user_id=u and client_id=p_args->>'client_id';
  else
   delete from menus.agent_grants where user_id=u and client_id=p_args->>'client_id';
   if not exists(select 1 from auth.oauth_clients where id::text=p_args->>'client_id') then raise check_violation using message='unknown_oauth_client'; end if;
   for v in select value from jsonb_array_elements(p_args->'calendars') loop
    cal:=(v->>'id')::uuid;
    if not menus.access(u,cal,coalesce((v->>'writable')::boolean,false)) then raise insufficient_privilege; end if;
    insert into menus.agent_grants values(u,p_args->>'client_id',cal,coalesce((v->>'writable')::boolean,false))
    on conflict(user_id,client_id,calendar_id) do update set writable=excluded.writable;
   end loop;
  end if;
  result:=jsonb_build_object('ok',true);
 else
  cal:=(p_args->>'calendar_id')::uuid;
  if not menus.access(u,cal,p_action not in ('entries_list','entry_get','sharing')) then raise insufficient_privilege using message='calendar_access_denied'; end if;
  -- Sérialise ordre, génération, parts et modifications des accès d'un calendrier.
  perform pg_advisory_xact_lock(hashtextextended(cal::text,0));
  select * into c from menus.calendars where id=cal;
  if p_action='entries_list' then
   if (p_args->>'end_date')::date-(p_args->>'start_date')::date not between 0 and 366 then raise check_violation using message='invalid_period'; end if;
   -- Nombre d'avertissements seulement, pour garder la liste courte : le détail est dans entry_get.
   select coalesce(jsonb_agg(to_jsonb(e)||jsonb_build_object('warnings_count',jsonb_array_length(menus.recipe_warnings(e.recipe))) order by e.date,e.position,e.id),'[]') into v from menus.entries e
    where calendar_id=cal and date between (p_args->>'start_date')::date and (p_args->>'end_date')::date;
   return jsonb_build_object('entries',v);
  elsif p_action='entry_get' then
   select to_jsonb(e) into v from menus.entries e where calendar_id=cal and id=(p_args->>'id')::uuid;
   if v is null then raise no_data_found using message='entry_not_found'; end if;
   return jsonb_build_object('entry',v,'warnings',menus.recipe_warnings(v->'recipe'));
  elsif p_action in ('entry_create','entry_update','entry_delete') then
   eid:=(p_args->>'id')::uuid;
   if p_action<>'entry_create' then
    select * into old from menus.entries where id=eid and calendar_id=cal for update;
    if not found then raise no_data_found using message='entry_not_found'; end if;
    if old.revision<>coalesce((p_args->>'expected_revision')::bigint,-1) then raise serialization_failure using message='revision_conflict'; end if;
   end if;
   if p_action='entry_delete' then delete from menus.entries where id=eid;
    result:=jsonb_build_object('calendar_id',cal,'deleted',true);
   else
    new_recipe:=case when p_args ? 'recipe' then p_args->'recipe' else old.recipe end;
    -- Une recette refusée nomme son premier champ fautif ; la contrainte reste le dernier rempart.
    if p_action='entry_create' or p_args ? 'recipe' then
     recipe_issue:=menus.recipe_error(new_recipe);
     if recipe_issue is not null then raise check_violation using message=recipe_issue; end if;
    end if;
    new_servings:=case when p_args ? 'servings' then (p_args->>'servings')::numeric else old.servings end;
    if p_args ? 'servings' and jsonb_typeof(p_args->'servings') not in ('number','null') then raise check_violation using message='invalid_parts'; end if;
    if new_servings is not null and new_servings<>round(new_servings,3) then raise check_violation using message='invalid_parts_precision'; end if;
    start_day:=coalesce((p_args->>'date')::date,old.date);
    if p_args ? 'position' then pos:=(p_args->>'position')::integer;
    elsif p_action='entry_create' or start_day<>old.date then select coalesce(max(position)+1,0) into pos from menus.entries where calendar_id=cal and date=start_day;
    else pos:=old.position; end if;
    if pos not between 0 and 100000 then raise check_violation using message='invalid_position'; end if;
    if p_action='entry_create' or p_args ? 'position' or start_day<>old.date then
     update menus.entries set position=position+1 where calendar_id=cal and date=start_day and position>=pos and id is distinct from eid;
    end if;
    if p_action='entry_create' then
     if (select count(*) from menus.entries where calendar_id=cal)>2000 then raise check_violation using message='calendar_full'; end if;
     insert into menus.entries(calendar_id,date,position,servings,recipe) values(cal,start_day,pos,new_servings,new_recipe) returning to_jsonb(entries.*) into v;
    else update menus.entries set date=start_day,position=pos,servings=new_servings,recipe=new_recipe,revision=revision+1,updated_at=now() where id=eid returning to_jsonb(entries.*) into v; end if;
    -- Avertissements jamais bloquants, gardés dans le résultat rejoué pour la même request_id.
    result:=jsonb_build_object('calendar_id',cal,'entry',v,'warnings',menus.recipe_warnings(new_recipe));
   end if;
  elsif p_action='sharing' then
   select coalesce(jsonb_agg(jsonb_build_object('user_id',m.user_id,'role',m.role,'name',p.display_name)),'[]') into v
   from menus.members m left join public.profiles p on p.user_id=m.user_id where m.calendar_id=cal;
   return jsonb_build_object('members',v,'owner_id',c.owner_id,
    'owner_name',(select pr.display_name from public.profiles pr where pr.user_id=c.owner_id));
  elsif p_action in ('invite','member_remove','invitation_revoke') then
   if cid is not null or c.owner_id<>u then raise insufficient_privilege; end if;
   if p_action='invite' then
    if lower(btrim(p_args->>'email'))=(select lower(email) from auth.users where id=u) then raise check_violation using message='self_invitation'; end if;
    if exists(select 1 from menus.members m join auth.users au on au.id=m.user_id where m.calendar_id=cal and lower(au.email)=lower(btrim(p_args->>'email'))) then raise check_violation using message='already_member'; end if;
    if not sharing.within_limit('menu-invite-owner',u::text,'day',20) or not sharing.within_limit('menu-invite-recipient',md5(lower(btrim(p_args->>'email'))),'day',3) then raise check_violation using message='invitation_limit'; end if;
    if coalesce(p_args->>'email','') !~ '^[^[:space:]@]+@[^[:space:]@]+\.[^[:space:]@]+$' then raise check_violation using message='invalid_email'; end if;
    if (select count(*) from menus.invitations where calendar_id=cal)+(select count(*) from menus.members where calendar_id=cal)>=10 then raise check_violation using message='calendar_full'; end if;
    insert into menus.invitations(calendar_id,email,role) values(cal,lower(btrim(p_args->>'email')),coalesce(p_args->>'role','editor')) on conflict(calendar_id,email) do update set expires_at=now()+interval '7 days',role=excluded.role;
   elsif p_action='member_remove' then
    delete from menus.members where calendar_id=cal and user_id=(p_args->>'user_id')::uuid;
    delete from menus.agent_grants where calendar_id=cal and user_id=(p_args->>'user_id')::uuid;
    -- Les accès hérités sont gérés séparément pour ne pas enlever un partage direct.
    delete from public.list_members lm where lm.user_id=(p_args->>'user_id')::uuid and lm.list_id in(select list_id from menus.batches where calendar_id=cal) and exists(select 1 from menus.inherited_members im where im.list_id=lm.list_id and im.user_id=lm.user_id);
    delete from menus.inherited_members where user_id=(p_args->>'user_id')::uuid and list_id in(select list_id from menus.batches where calendar_id=cal);
   else delete from menus.invitations where calendar_id=cal and id=(p_args->>'id')::uuid; end if;
   result:=jsonb_build_object('calendar_id',cal,'ok',true);
   if p_action='invite' then
    result:=result||jsonb_build_object('email',lower(btrim(p_args->>'email')),'role',coalesce(p_args->>'role','editor'),'calendar_name',c.name,'sender_name',sharing.mail_safe_name(u),'mail_id',rid,'mail_expires_at',now()+interval '10 minutes');
   end if;
  elsif p_action='shopping_generate' then
   if cid is not null then raise insufficient_privilege; end if;
   start_day:=(p_args->>'start_date')::date; end_day:=(p_args->>'end_date')::date;
   if start_day is null or end_day is null or end_day-start_day not between 0 and 31 then raise check_violation using message='invalid_period'; end if;
   if not exists(select 1 from menus.entries where calendar_id=cal and date between start_day and end_day) then raise check_violation using message='empty_period'; end if;
   if exists(select 1 from menus.entries where calendar_id=cal and date between start_day and end_day and servings is null) then raise check_violation using message='parts_required'; end if;
   insert into public.lists(owner_id,name) values(c.owner_id,'Courses du '||to_char(start_day,'DD/MM/YYYY')||' au '||to_char(end_day,'DD/MM/YYYY')) returning id into lid;
   insert into public.list_members(list_id,user_id,role,added_by) select lid,user_id,role,c.owner_id from menus.members where calendar_id=cal and user_id<>c.owner_id;
   insert into menus.inherited_members select list_id,user_id from public.list_members where list_id=lid;
   insert into menus.batches(calendar_id,list_id,start_date,end_date) values(cal,lid,start_day,end_day) returning id into bid;
   insert into menus.sources select bid,id,revision,servings,recipe from menus.entries where calendar_id=cal and date between start_day and end_day;
   -- Identité conservative : libellé complet sans réduction linguistique, unités compatibles seulement.
   insert into public.list_items(list_id,label,quantity)
   select lid,min(name),rtrim(to_char(sum(amount),'FM999999999999990.999999'),'.')||' '||unit from (
    select btrim(i->>'name') as name,lower(btrim(i->>'name')) as identity,
     (i->>'value')::numeric*s.servings*case i->>'unitCode' when 'KGM' then 1000 when 'LTR' then 1000 when 'CLT' then 10 else 1 end as amount,
     case i->>'unitCode' when 'KGM' then 'g' when 'GRM' then 'g' when 'LTR' then 'ml' when 'CLT' then 'ml' when 'MLT' then 'ml' else 'pièce(s)' end as unit
    from menus.sources s cross join lateral jsonb_array_elements(s.recipe->'recipeIngredient') i where s.batch_id=bid
   ) x group by identity,unit;
   result:=jsonb_build_object('calendar_id',cal,'list_id',lid,'batch_id',bid);
  elsif p_action='shopping_complete' then
   if cid is not null then raise insufficient_privilege; end if;
   select * into batch_row from menus.batches where id=(p_args->>'id')::uuid and calendar_id=cal for update;
   if not found or batch_row.list_id is null then raise check_violation using message='batch_missing'; end if;
   if exists(select 1 from public.list_items where list_id=batch_row.list_id and checked_at is null) and coalesce((p_args->>'confirm_missing')::boolean,false) is not true then raise check_violation using message='unchecked_items'; end if;
   update menus.batches set completed_at=coalesce(completed_at,now()) where id=batch_row.id;
   result:=jsonb_build_object('calendar_id',cal,'ok',true);
  else raise check_violation using message='unknown_action'; end if;
 end if;
 if rid is not null then insert into menus.requests values(u,rid,jsonb_build_object('action',p_action,'args',p_args,'client',cid),result,now()); end if;
 return result;
end $$;
