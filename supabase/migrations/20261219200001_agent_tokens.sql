-- #158, lot 3 : jeton personnel d'agent (docs/design/158-lot3-jeton-personnel.md).
-- Un jeton « pcs_… » créé dans l'app remplace la connexion OAuth pour les clients qui l'acceptent (Codex, Claude
-- sur une offre individuelle). Ses droits sont des lignes de menus.agent_grants (client « pat:<id> ») : mêmes règles,
-- même rôle menu_agent et mêmes actions refusées qu'un client OAuth.

create table if not exists menus.agent_tokens (
 id uuid primary key default gen_random_uuid(),
 user_id uuid not null references auth.users on delete cascade,
 name text not null check (char_length(name) between 1 and 60),
 -- SHA-256 du jeton : le jeton lui-même n'est jamais stocké.
 token_hash bytea not null unique,
 -- « pcs_7Kf2… » : de quoi reconnaître le jeton dans la liste, sans le révéler.
 hint text not null,
 created_at timestamptz not null default now(),
 expires_at timestamptz not null,
 last_used_at timestamptz,
 revoked_at timestamptz
);
create index if not exists agent_tokens_user_idx on menus.agent_tokens(user_id);
alter table menus.agent_tokens enable row level security;
revoke all on menus.agent_tokens from public,anon,authenticated,service_role,menu_agent;

create or replace function menus.run(p_action text,p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid(); cid text:=nullif(auth.jwt()->>'client_id',''); cal uuid; eid uuid; rid uuid;
 v jsonb; result jsonb; old menus.entries; c menus.calendars; inv menus.invitations; batch_row menus.batches;
 start_day date; end_day date; lid uuid; bid uuid; pos integer; req menus.requests;
 new_recipe jsonb; new_servings numeric; recipe_issue text;
 new_token text; tid uuid; new_expiry timestamptz;
begin
 if u is null then raise insufficient_privilege using message='authentication_required'; end if;
 if not exists(select 1 from auth.users where id=u and not is_anonymous and email_confirmed_at is not null) then
 raise insufficient_privilege using message='email_account_required'; end if;
 if cid is not null and p_action not in ('calendars_list','entries_list','entry_get','entry_create','entry_update','entry_delete') then raise insufficient_privilege using message='agent_action_denied'; end if;
 -- #158, lot 3 : un jeton personnel (client « pat:<id> ») n'a pas de session OAuth ; il n'est reconnu que posé par
 -- menus_token_execute, qui l'a vérifié dans la même transaction. Un JWT qui porterait « pat: » est refusé.
 if cid like 'pat:%' then
  if cid<>'pat:'||coalesce(current_setting('menus.token_id',true),'') then raise insufficient_privilege using message='session_revoked'; end if;
 elsif cid is not null and not exists(select 1 from auth.sessions where id::text=auth.jwt()->>'session_id' and user_id=u) then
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
 elsif p_action in ('agent_grant','agent_revoke','agent_grants','token_create') then
  if cid is not null then raise insufficient_privilege; end if;
  if p_action='agent_grants' then
   -- Clients OAuth et jetons personnels (kind), un jeton avec son nom, son indice, son expiration et sa dernière
   -- utilisation. Le jeton lui-même n'est jamais relu.
   select coalesce(jsonb_agg(x),'[]') into v from (
    select to_jsonb(g)||jsonb_build_object('client_name',oc.client_name,'kind','oauth') as x
    from menus.agent_grants g join auth.oauth_clients oc on oc.id::text=g.client_id where g.user_id=u
    union all
    select coalesce(to_jsonb(g),'{}'::jsonb)||jsonb_build_object('client_id','pat:'||t.id::text,'client_name',t.name,'kind','token','hint',t.hint,'expires_at',t.expires_at,
     'last_used_at',t.last_used_at,'expired',t.expires_at<=now())
    from menus.agent_tokens t left join menus.agent_grants g on g.client_id='pat:'||t.id::text and g.user_id=t.user_id
    where t.user_id=u and t.revoked_at is null) s;
   return jsonb_build_object('grants',v);
  end if;
  if p_action='agent_revoke' and p_args->>'client_id' like 'pat:%' then
   update menus.agent_tokens set revoked_at=coalesce(revoked_at,now()) where user_id=u and 'pat:'||id::text=p_args->>'client_id';
   delete from menus.agent_grants where user_id=u and client_id=p_args->>'client_id';
  elsif p_action='agent_revoke' then
   update auth.oauth_consents set revoked_at=now() where user_id=u and client_id::text=p_args->>'client_id';
   delete from menus.agent_grants where user_id=u and client_id=p_args->>'client_id';
  elsif p_action='token_create' then
   -- Jeton tiré en base (256 bits), seul son SHA-256 est gardé. 30, 90 ou 365 jours ; 10 jetons actifs au plus.
   if jsonb_typeof(p_args->'name') is distinct from 'string' or char_length(btrim(p_args->>'name')) not between 1 and 60 then raise check_violation using message='invalid_token_name'; end if;
   if coalesce(p_args->>'days','') not in ('30','90','365') then raise check_violation using message='invalid_token_duration'; end if;
   if jsonb_typeof(p_args->'calendars') is distinct from 'array' then raise check_violation using message='calendars_required'; end if;
   if jsonb_array_length(p_args->'calendars')=0 then raise check_violation using message='calendars_required'; end if;
   perform pg_advisory_xact_lock(hashtextextended('agent_tokens:'||u::text,0));
   if (select count(*) from menus.agent_tokens where user_id=u and revoked_at is null and expires_at>now())>=10 then raise check_violation using message='token_limit'; end if;
   new_token:='pcs_'||translate(encode(extensions.gen_random_bytes(32),'base64'),'+/=','-_');
   insert into menus.agent_tokens(user_id,name,token_hash,hint,expires_at)
   values(u,btrim(p_args->>'name'),extensions.digest(new_token,'sha256'),left(new_token,8)||'…',now()+make_interval(days=>(p_args->>'days')::integer))
   returning id,expires_at into tid,new_expiry;
   for v in select value from jsonb_array_elements(p_args->'calendars') loop
    cal:=(v->>'id')::uuid;
    if not menus.access(u,cal,coalesce((v->>'writable')::boolean,false)) then raise insufficient_privilege; end if;
    insert into menus.agent_grants values(u,'pat:'||tid::text,cal,coalesce((v->>'writable')::boolean,false))
    on conflict(user_id,client_id,calendar_id) do update set writable=excluded.writable;
   end loop;
   result:=jsonb_build_object('id',tid,'client_id','pat:'||tid::text,'token',new_token,'hint',left(new_token,8)||'…','expires_at',new_expiry);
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
  if p_action<>'token_create' then result:=jsonb_build_object('ok',true); end if;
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
 if rid is not null then insert into menus.requests values(u,rid,jsonb_build_object('action',p_action,'args',p_args,'client',cid),
  case when p_action='token_create' then (result-'token')||jsonb_build_object('token',null,'replayed',true) else result end,now()); end if;
 return result;
end $$;


-- Point d'entrée des agents munis d'un jeton (menus-mcp, clé publique seule). Une seule erreur pour un jeton inconnu,
-- mal formé, expiré, révoqué ou d'un compte suspendu. Le jeton arrive dans le corps de la requête, jamais dans l'URL.
create or replace function public.menus_token_execute(p_token text,p_action text,p_args jsonb default '{}') returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 t menus.agent_tokens; result jsonb;
 -- Identité de l'appelant (anon), rendue après l'appel : le reste de la transaction ne parle pas au nom du jeton.
 old_claims text:=current_setting('request.jwt.claims',true); old_sub text:=current_setting('request.jwt.claim.sub',true);
begin
 if p_token is null or p_token !~ '^pcs_[A-Za-z0-9_-]{43}$' then raise insufficient_privilege using message='invalid_token'; end if;
 select * into t from menus.agent_tokens where token_hash=extensions.digest(p_token,'sha256');
 if not found or t.revoked_at is not null or t.expires_at<=now()
  or exists(select 1 from auth.users where id=t.user_id and banned_until>now()) then
  raise insufficient_privilege using message='invalid_token';
 end if;
 -- Dernière utilisation à l'heure près : pas une écriture par appel.
 if t.last_used_at is null or t.last_used_at<now()-interval '1 hour' then
  update menus.agent_tokens set last_used_at=now() where id=t.id
   and (last_used_at is null or last_used_at<now()-interval '1 hour');
 end if;
 perform set_config('request.jwt.claims',jsonb_build_object('sub',t.user_id,'role','menu_agent','client_id','pat:'||t.id::text)::text,true);
 perform set_config('request.jwt.claim.sub',t.user_id::text,true);
 perform set_config('menus.token_id',t.id::text,true);
 -- « image_access » : le contrôle que menu-images fait avant toute photo (écriture sur le calendrier).
 if p_action='image_access' then result:=public.menu_image_access((p_args->>'calendar_id')::uuid);
 else result:=menus.run(p_action,p_args); end if;
 perform set_config('request.jwt.claims',coalesce(old_claims,''),true);
 perform set_config('request.jwt.claim.sub',coalesce(old_sub,''),true);
 perform set_config('menus.token_id','',true);
 return result;
end $$;
revoke all on function public.menus_token_execute(text,text,jsonb) from public,authenticated,menu_agent,service_role;
grant execute on function public.menus_token_execute(text,text,jsonb) to anon;
