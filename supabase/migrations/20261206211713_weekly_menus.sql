-- #158 : calendriers de menus, recettes et courses. Seules les RPC constituent l'API d'écriture.
create schema if not exists menus;
revoke all on schema menus from public, anon, authenticated;

create table if not exists menus.calendars (
 id uuid primary key default gen_random_uuid(), owner_id uuid not null references auth.users on delete cascade,
 name text not null check (char_length(name) between 1 and 100), created_at timestamptz not null default now()
);
create index if not exists calendars_owner_id_idx on menus.calendars(owner_id);
create table if not exists menus.members (
 calendar_id uuid not null references menus.calendars on delete cascade,
 user_id uuid not null references auth.users on delete cascade,
 role text not null check(role in ('editor','viewer')), primary key(calendar_id,user_id)
);
create index if not exists members_user_id_idx on menus.members(user_id);
create table if not exists menus.invitations (
 id uuid primary key default gen_random_uuid(), calendar_id uuid not null references menus.calendars on delete cascade,
 email text not null check(char_length(email) between 3 and 254), role text not null check(role in ('editor','viewer')),
 expires_at timestamptz not null default now()+interval '7 days', unique(calendar_id,email)
);
create table if not exists menus.entries (
 id uuid primary key default gen_random_uuid(), calendar_id uuid not null references menus.calendars on delete cascade,
 date date not null, position integer not null check(position>=0), servings numeric(8,3) check(servings>0 and servings<=1000),
 recipe jsonb not null, revision bigint not null default 1, updated_at timestamptz not null default now()
);
create index if not exists entries_calendar_id_date_position_id_idx on menus.entries(calendar_id,date,position,id);
create table if not exists menus.batches (
 id uuid primary key default gen_random_uuid(), calendar_id uuid not null references menus.calendars on delete cascade,
 list_id uuid references public.lists on delete set null, start_date date not null, end_date date not null,
 completed_at timestamptz, created_at timestamptz not null default now(), check(end_date>=start_date)
);
create index if not exists batches_calendar_id_end_date_idx on menus.batches(calendar_id,end_date);
create table if not exists menus.sources (
 batch_id uuid not null references menus.batches on delete cascade, entry_id uuid not null references menus.entries on delete cascade,
 revision bigint not null, servings numeric not null, recipe jsonb not null, primary key(batch_id,entry_id)
);
create index if not exists sources_entry_id_idx on menus.sources(entry_id);
create table if not exists menus.inherited_members (
 list_id uuid not null references public.lists on delete cascade, user_id uuid not null references auth.users on delete cascade,
 primary key(list_id,user_id)
);
alter table menus.inherited_members enable row level security;
create table if not exists menus.agent_grants (
 user_id uuid not null references auth.users on delete cascade, client_id text not null,
 calendar_id uuid not null references menus.calendars on delete cascade, writable boolean not null default false,
 primary key(user_id,client_id,calendar_id)
);
create table if not exists menus.requests (
 user_id uuid not null references auth.users on delete cascade, request_id uuid not null,
 payload jsonb not null, result jsonb not null, created_at timestamptz not null default now(), primary key(user_id,request_id)
);
-- Schéma non exposé ; RLS en défense supplémentaire. Aucune table ouverte aux clients.
alter table menus.calendars enable row level security;
alter table menus.members enable row level security;
alter table menus.invitations enable row level security;
alter table menus.entries enable row level security;
alter table menus.batches enable row level security;
alter table menus.sources enable row level security;
alter table menus.agent_grants enable row level security;
alter table menus.requests enable row level security;

create or replace function menus.access(p_user uuid,p_calendar uuid,p_write boolean default false) returns boolean
language sql stable security definer set search_path='' as $$
 select exists(select 1 from menus.calendars c where c.id=p_calendar and
 (c.owner_id=p_user or exists(select 1 from menus.members m where m.calendar_id=c.id and m.user_id=p_user and (not p_write or m.role='editor'))))
 and (nullif(auth.jwt()->>'client_id','') is null or exists(select 1 from menus.agent_grants g
 where g.user_id=p_user and g.client_id=auth.jwt()->>'client_id' and g.calendar_id=p_calendar and (not p_write or g.writable)));
$$;

create or replace function menus.validate_recipe(r jsonb) returns boolean language plpgsql immutable set search_path='' as $$
declare i jsonb; s jsonb;
begin
 if exists(select 1 from jsonb_object_keys(r) k where k not in ('@context','@type','name','description','prepTime','cookTime','recipeYield','recipeIngredient','recipeInstructions')) then return false; end if;
 if jsonb_typeof(r)<>'object' or octet_length(r::text)>100000 or r->>'@type' is distinct from 'Recipe'
 or r->>'@context' is distinct from 'https://schema.org' or char_length(coalesce(r->>'name','')) not between 1 and 200
 or (r->'recipeYield'->>'value') is distinct from '1' then return false; end if;
 if jsonb_typeof(r->'recipeIngredient') is distinct from 'array' or jsonb_typeof(r->'recipeInstructions') is distinct from 'array' then return false; end if;
 if jsonb_array_length(r->'recipeIngredient') not between 1 and 100 or jsonb_array_length(r->'recipeInstructions') not between 1 and 100 then return false; end if;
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
alter table menus.entries drop constraint if exists entries_recipe_valid;
alter table menus.entries add constraint entries_recipe_valid check(menus.validate_recipe(recipe));

create or replace function menus.run(p_action text,p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid(); cid text:=nullif(auth.jwt()->>'client_id',''); cal uuid; eid uuid; rid uuid;
 v jsonb; result jsonb; old menus.entries; c menus.calendars; inv menus.invitations; batch_row menus.batches;
 start_day date; end_day date; lid uuid; bid uuid; own uuid; pos integer; req menus.requests; snapshot jsonb;
 new_recipe jsonb; new_servings numeric; row_count integer;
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
      exists(select 1 from menus.sources s join menus.batches b on b.id=s.batch_id where s.entry_id=e.id and s.revision<>e.revision and b.list_id is not null) as shopping_outdated
    from menus.entries e where menus.access(u,e.calendar_id)
   ) x;
   result:=result||jsonb_build_object('entries',v);
   select coalesce(jsonb_agg(to_jsonb(x) order by x.created_at desc),'[]') into v from (
    select b.* from menus.batches b where menus.access(u,b.calendar_id)
   ) x;
   result:=result||jsonb_build_object('batches',v);
   select coalesce(jsonb_agg(jsonb_build_object('id',i.id,'name',ca.name,'role',i.role)),'[]') into v
   from menus.invitations i join menus.calendars ca on ca.id=i.calendar_id join auth.users au on au.id=u
   where lower(au.email)=i.email and i.expires_at>now() and cid is null;
   result:=result||jsonb_build_object('invitations',v,'account_id',u);
  end if;
  return result;
 elsif p_action='calendar_create' then
  if cid is not null then raise insufficient_privilege; end if;
  insert into menus.calendars(owner_id,name) values(u,btrim(p_args->>'name')) returning * into c;
  result:=jsonb_build_object('calendar_id',c.id,'calendar',to_jsonb(c));
 elsif p_action='invitation_accept' or p_action='invitation_decline' then
  if cid is not null then raise insufficient_privilege; end if;
  select i.* into inv from menus.invitations i join auth.users au on au.id=u where i.id=(p_args->>'id')::uuid and i.email=lower(au.email) and i.expires_at>now() for update of i;
  if not found then raise insufficient_privilege; end if;
  if p_action='invitation_accept' then
   insert into menus.members values(inv.calendar_id,u,inv.role) on conflict(calendar_id,user_id) do update set role=excluded.role;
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
   select coalesce(jsonb_agg(to_jsonb(g)),'[]') into v from menus.agent_grants g where user_id=u;
   return jsonb_build_object('grants',v);
  end if;
  if p_action='agent_revoke' then
   update auth.oauth_consents set revoked_at=now() where user_id=u and client_id::text=p_args->>'client_id';
   delete from menus.agent_grants where user_id=u and client_id=p_args->>'client_id';
  else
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
   select coalesce(jsonb_agg(to_jsonb(e) order by e.date,e.position,e.id),'[]') into v from menus.entries e
    where calendar_id=cal and date between (p_args->>'start_date')::date and (p_args->>'end_date')::date;
   return jsonb_build_object('entries',v);
  elsif p_action='entry_get' then
   select to_jsonb(e) into v from menus.entries e where calendar_id=cal and id=(p_args->>'id')::uuid;
   if v is null then raise no_data_found using message='entry_not_found'; end if;
   return jsonb_build_object('entry',v);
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
    new_servings:=case when p_args ? 'servings' then (p_args->>'servings')::numeric else old.servings end;
    start_day:=coalesce((p_args->>'date')::date,old.date);
    if p_args ? 'position' then pos:=(p_args->>'position')::integer;
    elsif p_action='entry_create' or start_day<>old.date then select coalesce(max(position)+1,0) into pos from menus.entries where calendar_id=cal and date=start_day;
    else pos:=old.position; end if;
    if pos not between 0 and 100000 then raise check_violation using message='invalid_position'; end if;
    if p_action='entry_create' then
     if (select count(*) from menus.entries where calendar_id=cal)>2000 then raise check_violation using message='calendar_full'; end if;
     insert into menus.entries(calendar_id,date,position,servings,recipe) values(cal,start_day,pos,new_servings,new_recipe) returning to_jsonb(entries.*) into v;
    else update menus.entries set date=start_day,position=pos,servings=new_servings,recipe=new_recipe,revision=revision+1,updated_at=now() where id=eid returning to_jsonb(entries.*) into v; end if;
    result:=jsonb_build_object('calendar_id',cal,'entry',v);
   end if;
  elsif p_action='sharing' then
   select coalesce(jsonb_agg(jsonb_build_object('user_id',m.user_id,'role',m.role,'name',p.display_name)),'[]') into v
   from menus.members m left join public.profiles p on p.user_id=m.user_id where m.calendar_id=cal;
   return jsonb_build_object('members',v,'owner_id',c.owner_id);
  elsif p_action in ('invite','member_remove','invitation_revoke') then
   if cid is not null or c.owner_id<>u then raise insufficient_privilege; end if;
   if p_action='invite' then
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

create or replace function public.menus_execute(p_action text,p_args jsonb default '{}') returns jsonb
language sql security definer set search_path='' as $$ select menus.run(p_action,p_args); $$;
revoke all on all functions in schema menus from public,anon,authenticated;
revoke all on function public.menus_execute(text,jsonb) from public,anon;
grant execute on function public.menus_execute(text,jsonb) to authenticated;

-- Rôle dédié : les jetons agents ne peuvent appeler les RPC applicatives privilégiées.
do $$ begin
 if not exists(select 1 from pg_roles where rolname='menu_agent') then create role menu_agent nologin noinherit; end if;
end $$;
grant menu_agent to authenticator;
grant usage on schema public to menu_agent;
grant execute on function public.menus_execute(text,jsonb) to menu_agent;
create or replace function public.menus_access_token_hook(event jsonb) returns jsonb
language plpgsql stable set search_path='' as $$
begin
 if nullif(event->'claims'->>'client_id','') is not null then
  event:=jsonb_set(event,'{claims,role}','"menu_agent"');
 end if;
 return event;
end $$;
revoke all on function public.menus_access_token_hook(jsonb) from public,anon,authenticated;
grant execute on function public.menus_access_token_hook(jsonb) to supabase_auth_admin;
