-- #181 : consulter depuis la liste la ou les recettes dont vient un article.
-- Lien article → recette gardé à la génération des courses, lu par l'action list_recipes de menus_execute.
-- Décisions du 10 décembre 2026 : recette actuelle (pas l'instantané), lisible par tout membre de la liste,
-- même hors du calendrier. Aucune politique RLS élargie : la lecture passe par menus.run (security definer).

-- Une ligne par ingrédient d'une recette de lot ayant produit l'article. ingredient_index et identity désignent
-- l'ingrédient dans l'instantané (menus.sources) ; amount et unit sont sa part dans la quantité de la liste.
create table if not exists menus.item_sources (
 item_id uuid not null references public.list_items on delete cascade,
 batch_id uuid not null, entry_id uuid not null,
 ingredient_index integer not null check(ingredient_index>=0),
 identity text not null, amount numeric not null, unit text not null check(unit in ('g','ml','pièce(s)')),
 primary key(item_id,batch_id,entry_id,ingredient_index),
 -- Recette retirée du calendrier : l'instantané part (cascade de menus.entries), le lien aussi.
 foreign key(batch_id,entry_id) references menus.sources(batch_id,entry_id) on delete cascade
);
create index if not exists item_sources_batch_id_entry_id_idx on menus.item_sources(batch_id,entry_id);
alter table menus.item_sources enable row level security;
revoke all on table menus.item_sources from public,anon,authenticated;

-- Texte d'une quantité de liste : même forme que list_items.quantity à la génération (« 500 g », « 1.5 pièce(s) »).
create or replace function menus.quantity_text(p_amount numeric,p_unit text) returns text
language sql immutable set search_path='' as $$
 select rtrim(to_char(p_amount,'FM999999999999990.999999'),'.')||' '||p_unit;
$$;

-- Unité normalisée d'un unitCode de recette (g, ml, pièce(s)), et facteur vers cette unité.
create or replace function menus.unit_of(p_code text) returns text
language sql immutable set search_path='' as $$
 select case p_code when 'KGM' then 'g' when 'GRM' then 'g' when 'LTR' then 'ml' when 'CLT' then 'ml' when 'MLT' then 'ml' else 'pièce(s)' end;
$$;

-- Ingrédients d'un instantané, avec leur identité de fusion, leur part et leur unité normalisée.
-- Seul endroit où ces règles sont écrites : shopping_generate et le rattrapage s'en servent.
create or replace function menus.source_lines(p_batch uuid)
returns table(entry_id uuid,ingredient_index integer,name text,identity text,amount numeric,unit text)
language sql stable set search_path='' as $$
 select s.entry_id,(i.ord-1)::integer,btrim(i.value->>'name'),lower(btrim(i.value->>'name')),
  (i.value->>'value')::numeric*s.servings*case i.value->>'unitCode' when 'KGM' then 1000 when 'LTR' then 1000 when 'CLT' then 10 else 1 end,
  menus.unit_of(i.value->>'unitCode')
 from menus.sources s cross join lateral jsonb_array_elements(s.recipe->'recipeIngredient') with ordinality i(value,ord)
 where s.batch_id=p_batch;
$$;

-- Index, dans la recette actuelle, de l'ingrédient d'origine : l'index gardé s'il désigne toujours la même
-- identité dans la même unité normalisée, sinon tous les ingrédients de cette identité et de cette unité, sinon
-- aucun (recette réécrite). Une même identité comptée dans une autre unité appartient à un autre article.
create or replace function menus.current_indexes(p_recipe jsonb,p_index integer,p_identity text,p_unit text) returns integer[]
language sql immutable set search_path='' as $$
 select case when lower(btrim(p_recipe->'recipeIngredient'->p_index->>'name'))=p_identity
   and menus.unit_of(p_recipe->'recipeIngredient'->p_index->>'unitCode')=p_unit then array[p_index]
  else coalesce((select array_agg((i.ord-1)::integer order by i.ord)
   from jsonb_array_elements(p_recipe->'recipeIngredient') with ordinality i(value,ord)
   where lower(btrim(i.value->>'name'))=p_identity and menus.unit_of(i.value->>'unitCode')=p_unit),'{}') end;
$$;
revoke all on function menus.unit_of(text),menus.quantity_text(numeric,text),menus.source_lines(uuid),
 menus.current_indexes(jsonb,integer,text,text) from public,anon,authenticated;

-- Rattrapage des listes déjà générées. Un article n'est relié que s'il a été créé par la génération (même
-- created_at que le lot, même transaction ; colonne non modifiable par les clients : un article ajouté à la main
-- n'est jamais relié), si son libellé a encore l'identité de la génération, et si sa quantité finit par la même
-- unité ou si cette identité n'a qu'une unité dans le lot. Articles renommés : sans lien. Lignes d'instantané
-- incomplètes (antérieures à la validation, sans nom ni quantité) ignorées, pour ne jamais faire échouer la
-- migration. Un seul passage par lot (pas de sous-requête par ligne). Rejouable ; renvoie le nombre de liens créés.
create or replace function menus.backfill_item_sources() returns bigint
language plpgsql set search_path='' as $$
declare n bigint;
begin
 with lines as materialized (
  select b.id as batch_id,b.list_id,b.created_at,x.entry_id,x.ingredient_index,x.identity,x.amount,x.unit
  from menus.batches b cross join lateral menus.source_lines(b.id) x
  where b.list_id is not null and x.amount is not null and x.identity is not null and x.identity<>''
 ), units as (
  select l.batch_id,l.identity,count(distinct l.unit) as n from lines l group by l.batch_id,l.identity
 ), generated as (
  select li.id,li.list_id,lower(btrim(li.label)) as identity,li.quantity,b.id as batch_id
  from menus.batches b join public.list_items li on li.list_id=b.list_id and li.created_at=b.created_at
  where b.list_id is not null
 )
 insert into menus.item_sources(item_id,batch_id,entry_id,ingredient_index,identity,amount,unit)
 select g.id,l.batch_id,l.entry_id,l.ingredient_index,l.identity,l.amount,l.unit
 from lines l
 join generated g on g.batch_id=l.batch_id and g.identity=l.identity
 join units un on un.batch_id=l.batch_id and un.identity=l.identity
 where g.quantity like '% '||l.unit or un.n=1
 on conflict do nothing;
 get diagnostics n=row_count;
 return n;
end $$;
revoke all on function menus.backfill_item_sources() from public,anon,authenticated;
select menus.backfill_item_sources();

-- Reprise de menus.run (20261209100001_menus_recipe_warnings, #180) : shopping_generate garde le lien de chaque
-- article à ses ingrédients d'origine ; nouvelle action en lecture list_recipes.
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
 if p_action not in ('snapshot','calendars_list','entries_list','entry_get','sharing','agent_grants','list_recipes') then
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
 elsif p_action='list_recipes' then
  -- #181 : recettes actuelles liées aux articles d'une liste, pour tout lecteur de la liste (membre du calendrier
  -- ou non). Rien d'autre du calendrier n'est renvoyé. Agents MCP refusés plus haut.
  lid:=(p_args->>'list_id')::uuid;
  if lid is null or not (exists(select 1 from public.lists l where l.id=lid and l.owner_id=u)
   or exists(select 1 from public.list_members m where m.list_id=lid and m.user_id=u)) then
   raise insufficient_privilege using message='list_access_denied'; end if;
  with links as (
   -- Lien valable seulement si le lot a produit cette liste : un article déplacé vers une autre liste n'y
   -- emporte pas l'accès aux recettes (sinon un membre retiré du calendrier garderait une porte d'entrée).
   select s.item_id,s.entry_id,s.amount,s.unit,menus.current_indexes(e.recipe,s.ingredient_index,s.identity,s.unit) as idx
   from menus.item_sources s join menus.batches b on b.id=s.batch_id and b.list_id=lid
   join public.list_items li on li.id=s.item_id and li.list_id=lid join menus.entries e on e.id=s.entry_id
  ), uses as (
   select l.item_id,l.entry_id,l.unit,sum(l.amount) as amount,
    coalesce((select array_agg(distinct ix.n order by ix.n) from links l2 cross join unnest(l2.idx) ix(n)
     where l2.item_id=l.item_id and l2.entry_id=l.entry_id),'{}'::integer[]) as idx
   from links l group by l.item_id,l.entry_id,l.unit
  )
  select jsonb_build_object('list_id',lid,
   'recipes',coalesce((select jsonb_agg(jsonb_build_object('entry_id',e.id,'date',e.date,'position',e.position,
     'servings',e.servings,'revision',e.revision,'recipe',e.recipe) order by e.date,e.position,e.id)
    from menus.entries e where e.id in (select us.entry_id from uses us)),'[]'::jsonb),
   'uses',coalesce((select jsonb_agg(jsonb_build_object('item_id',us.item_id,'entry_id',us.entry_id,
     'ingredient_indexes',to_jsonb(us.idx),'amount',trim_scale(us.amount),'unit',us.unit,
     'quantity',menus.quantity_text(us.amount,us.unit)) order by e.date,e.position,e.id,us.item_id)
    from uses us join menus.entries e on e.id=us.entry_id),'[]'::jsonb))
  into result;
  return result;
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
   -- #181 : chaque article garde ses ingrédients d'origine (menus.item_sources) ; liste produite inchangée.
   with lines as materialized (select * from menus.source_lines(bid)),
   grouped as materialized (
    select gen_random_uuid() as id,x.identity,x.unit,min(x.name) as label,sum(x.amount) as amount
    from lines x group by x.identity,x.unit
   ), inserted as (
    insert into public.list_items(id,list_id,label,quantity)
    select g.id,lid,g.label,menus.quantity_text(g.amount,g.unit) from grouped g returning id
   )
   insert into menus.item_sources(item_id,batch_id,entry_id,ingredient_index,identity,amount,unit)
   select g.id,bid,x.entry_id,x.ingredient_index,x.identity,x.amount,x.unit
   from lines x join grouped g on g.identity=x.identity and g.unit=x.unit join inserted i on i.id=g.id;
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
