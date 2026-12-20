-- #235 : recettes favorites persistantes (conception révisée du 19/12 dans l'issue).
-- Un favori est une copie privée et immuable de la recette complète, avec son propre UUID : il survit au repas,
-- au calendrier et à la perte d'accès à la source. Seuls son propriétaire et les agents qu'il a explicitement
-- autorisés (agent_grants.read_favorites) le lisent. Rien n'est partagé implicitement (#287 publiera à part).

create table if not exists menus.recipe_favorites (
 id uuid primary key default gen_random_uuid(),
 user_id uuid not null references auth.users on delete cascade,
 recipe jsonb not null,
 servings numeric(8,3) check(servings>0 and servings<=1000),
 created_at timestamptz not null default now()
);
alter table menus.recipe_favorites enable row level security;
revoke all on menus.recipe_favorites from public,anon,authenticated,service_role,menu_agent;
create index if not exists recipe_favorites_owner on menus.recipe_favorites(user_id,created_at desc);
-- Un même contenu n'est enregistré qu'une fois par compte : l'égalité JSONB ignore l'ordre des clés et
-- l'écriture des nombres. Deux variantes de même nom restent deux favoris.
create index if not exists recipe_favorites_content on menus.recipe_favorites using hash(recipe);

-- Photos d'un favori (#288, docs/menu-images.md) : références autonomes, sans lien vers un calendrier, qui gardent
-- les fichiers tant que le favori existe. Table à part : menus.image_refs garde sa clé d'unicité, sur laquelle
-- s'appuie menu_image_service('attach').
create table if not exists menus.recipe_favorite_images (
 favorite_id uuid not null references menus.recipe_favorites on delete cascade,
 image_id text not null references menus.images,
 credit text,
 primary key(favorite_id,image_id)
);
create index if not exists recipe_favorite_images_image on menus.recipe_favorite_images(image_id);
alter table menus.recipe_favorite_images enable row level security;
revoke all on menus.recipe_favorite_images from public,anon,authenticated,service_role,menu_agent;

-- Consentement distinct, désactivé pour tous les mandats existants. Il est porté par chaque ligne du mandat :
-- l'agent perd la lecture des favoris quand il n'a plus aucun calendrier autorisé et accessible.
alter table menus.agent_grants add column if not exists read_favorites boolean not null default false;

create or replace function menus.favorites_readable(u uuid,cid text) returns boolean
language sql stable security definer set search_path='' as $$
 select u is not null and (cid is null or exists(select from menus.agent_grants g
  where g.user_id=u and g.client_id=cid and g.read_favorites and menus.access(u,g.calendar_id)));
$$;
revoke all on function menus.favorites_readable(uuid,text) from public,anon,authenticated,menu_agent;

-- Une image n'est orpheline que sans référence de calendrier, de liste ni de favori.
create or replace function menus.ref_changed() returns trigger language plpgsql security definer set search_path='' as $$
begin
 if tg_op='INSERT' then
  update menus.images set orphaned_at=null where id=new.image_id and orphaned_at is not null;
 else
  perform 1 from menus.images where id=old.image_id for update;
  update menus.images set orphaned_at=now() where id=old.image_id
   and not exists(select from menus.image_refs where image_id=old.image_id)
   and not exists(select from menus.recipe_favorite_images where image_id=old.image_id);
 end if;
 return null;
end $$;
revoke all on function menus.ref_changed() from public,anon,authenticated;
create or replace trigger ref_changed after insert or delete on menus.recipe_favorite_images for each row execute function menus.ref_changed();

-- Lecture d'une photo : celle de #288, plus les photos des favoris du compte, depuis l'app seulement.
create or replace function menus.can_read_image(path text) returns boolean language sql stable security definer set search_path='' as $$
 select path ~ '^[0-9a-f]{2}/[0-9a-f]{64}/(full|thumb)\.webp$' and left(path,2)=substr(path,4,2) and (
 exists(select from menus.image_refs r where r.image_id='sha256:'||split_part(path,'/',2)
 and (expires_at is null or expires_at>now())
 and ((r.calendar_id is not null and menus.access(auth.uid(),r.calendar_id))
 or (nullif(auth.jwt()->>'client_id','') is null and r.list_id is not null and exists(
 select from menus.item_sources link join public.list_items li on li.id=link.item_id and li.list_id=r.list_id
 join menus.sources src on src.batch_id=link.batch_id and src.entry_id=link.entry_id
 where link.batch_id=r.batch_id and link.entry_id=r.entry_id
 and src.recipe->'recipeIngredient'->link.ingredient_index->'image'->>'identifier'=r.image_id)
 and exists(select from menus.entries e cross join jsonb_array_elements(e.recipe->'recipeIngredient') v
  where e.id=r.entry_id and v->'image'->>'identifier'=r.image_id) and (
 exists(select from public.lists l where l.id=r.list_id and l.owner_id=auth.uid())
 or exists(select from public.list_members m where m.list_id=r.list_id and m.user_id=auth.uid())))))
 or (nullif(auth.jwt()->>'client_id','') is null and exists(select from menus.recipe_favorite_images fi
  join menus.recipe_favorites f on f.id=fi.favorite_id
  where fi.image_id='sha256:'||split_part(path,'/',2) and f.user_id=auth.uid())));
$$;
revoke all on function menus.can_read_image(text) from public,anon;
grant execute on function menus.can_read_image(text) to authenticated;

-- Actions des favoris, enrichissement du snapshot et consentement, devant menus.run. Les deux points d'entrée
-- (session de l'app ou OAuth via menus_execute, jeton personnel via menus_token_execute) passent par ici.
create or replace function menus.dispatch(p_action text,p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid(); cid text:=nullif(auth.jwt()->>'client_id','');
 result jsonb; e menus.entries; fid uuid; rid uuid; req menus.requests; replay boolean;
begin
 if p_action in ('agent_grant','token_create') then
  if p_args ? 'read_favorites' and jsonb_typeof(p_args->'read_favorites')<>'boolean' then
   raise check_violation using message='invalid_arguments';
  end if;
  -- Un rejeu ne réécrit pas le consentement : il a pu changer depuis la première demande. Même verrou que
  -- menus.run (réentrant), pris avant le test : deux envois simultanés de la même demande n'écrivent qu'une fois.
  replay:=false;
  if u is not null and coalesce(p_args->>'request_id','') ~* '^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$' then
   perform pg_advisory_xact_lock(hashtextextended(u::text||(p_args->>'request_id'),0));
   replay:=exists(select from menus.requests where user_id=u and request_id=(p_args->>'request_id')::uuid);
  end if;
  -- menus.run contrôle l'appelant, le client, les calendriers et le droit délégué.
  result:=menus.run(p_action,p_args);
  if not replay then
   update menus.agent_grants set read_favorites=coalesce((p_args->>'read_favorites')::boolean,false)
   where user_id=u and client_id=case when p_action='token_create' then result->>'client_id' else p_args->>'client_id' end;
  end if;
  return result;
 elsif p_action='calendars_list' then
  -- « shared » : un autre compte voit ce calendrier. L'agent sait ainsi quand demander l'accord avant d'y planifier
  -- un favori privé, sans rien apprendre des membres.
  result:=menus.run(p_action,p_args);
  return jsonb_set(result,'{calendars}',coalesce((
   select jsonb_agg(x||jsonb_build_object('shared',(x->>'owner_id')::uuid<>u
    or exists(select from menus.members m where m.calendar_id=(x->>'id')::uuid)) order by n)
   from jsonb_array_elements(result->'calendars') with ordinality as a(x,n)
  ),'[]'));
 elsif p_action='snapshot' then
  result:=menus.run(p_action,p_args);
  -- Le cœur d'un repas est calculé par le serveur sur la recette entière, sans perte au décodage mobile.
  return jsonb_set(result,'{entries}',coalesce((
   select jsonb_agg(case when f.id is null then x else x||jsonb_build_object('favorite_id',f.id) end order by n)
   from jsonb_array_elements(result->'entries') with ordinality as a(x,n)
   left join lateral (select id from menus.recipe_favorites where user_id=u and recipe=x->'recipe'
    order by created_at limit 1) f on true
  ),'[]'))||jsonb_build_object('favorites',coalesce((
   select jsonb_agg(to_jsonb(f)-'user_id' order by f.created_at desc,f.id)
   from menus.recipe_favorites f where f.user_id=u
  ),'[]'));
 elsif p_action not in ('favorite_add','favorite_remove','favorites_list','favorite_get','agent_favorites_set') then
  return menus.run(p_action,p_args);
 end if;

 -- Identité, compte e-mail confirmé, session OAuth ou jeton personnel : contrôles de menus.run.
 perform menus.run('calendars_list','{}');
 if p_args is null or jsonb_typeof(p_args)<>'object' or octet_length(p_args::text)>10000 then
  raise check_violation using message='invalid_arguments';
 end if;
 if p_action in ('favorites_list','favorite_get') then
  if not menus.favorites_readable(u,cid) then raise insufficient_privilege using message='favorites_access_denied'; end if;
  if p_action='favorite_get' then
   if coalesce(p_args->>'id','') !~* '^[0-9a-f]{8}-([0-9a-f]{4}-){3}[0-9a-f]{12}$' then
    raise check_violation using message='invalid_arguments';
   end if;
   select to_jsonb(f)-'user_id' into result from menus.recipe_favorites f where f.id=(p_args->>'id')::uuid and f.user_id=u;
   if result is null then raise no_data_found using message='favorite_not_found'; end if;
   return jsonb_build_object('favorite',result);
  end if;
  -- Résumé pour choisir sans charger toutes les recettes : nom, durée, parts et noms des ingrédients (allergies,
  -- exclusions). La recette complète se lit avec favorite_get.
  return jsonb_build_object('favorites',coalesce((
   select jsonb_agg(jsonb_build_object('id',f.id,'name',f.recipe->>'name','totalTime',f.recipe->>'totalTime',
    'servings',f.servings,'created_at',f.created_at,'has_image',f.recipe ? 'image',
    'ingredients',coalesce((select jsonb_agg(v->>'name' order by n) from jsonb_array_elements(f.recipe->'recipeIngredient')
     with ordinality as i(v,n)),'[]')) order by f.created_at desc,f.id)
   from menus.recipe_favorites f where f.user_id=u
  ),'[]'));
 end if;
 if cid is not null then raise insufficient_privilege using message='agent_action_denied'; end if;

 -- Mêmes règles d'idempotence que menus.run.
 rid:=(p_args->>'request_id')::uuid;
 if rid is null then raise check_violation using message='request_id_required'; end if;
 perform pg_advisory_xact_lock(hashtextextended(u::text||rid::text,0));
 select * into req from menus.requests where user_id=u and request_id=rid;
 if found then
  if req.payload<>jsonb_build_object('action',p_action,'args',p_args,'client',cid) then
   raise check_violation using message='idempotency_conflict';
  end if;
  return req.result;
 end if;
 -- Un seul ajout à la fois par compte : la recherche du doublon et l'insertion restent cohérentes.
 perform pg_advisory_xact_lock(hashtextextended('recipe_favorites:'||u::text,0));
 if p_action='favorite_add' then
  -- Copie de la version consultable : tout lecteur du calendrier, à la révision affichée.
  select * into e from menus.entries where id=(p_args->>'entry_id')::uuid for share;
  if not found or not menus.access(u,e.calendar_id) then raise no_data_found using message='entry_not_found'; end if;
  if e.revision<>coalesce((p_args->>'expected_revision')::bigint,-1) then
   raise serialization_failure using message='revision_conflict';
  end if;
  select id into fid from menus.recipe_favorites where user_id=u and recipe=e.recipe order by created_at limit 1;
  if fid is null then
   -- Les favoris complets voyagent dans chaque snapshot (cuisine hors connexion) : nombre borné.
   if (select count(*) from menus.recipe_favorites where user_id=u)>=200 then
    raise check_violation using message='favorite_limit';
   end if;
   insert into menus.recipe_favorites(user_id,recipe,servings) values(u,e.recipe,e.servings) returning id into fid;
   insert into menus.recipe_favorite_images(favorite_id,image_id,credit)
   select distinct on (v->'image'->>'identifier') fid,v->'image'->>'identifier',v->'image'->>'creditText'
   from jsonb_array_elements(jsonb_build_array(e.recipe)||coalesce(e.recipe->'recipeIngredient','[]')
    ||coalesce(e.recipe->'recipeInstructions','[]')) v
   where v->'image' ? 'identifier'
   order by v->'image'->>'identifier';
  end if;
  result:=jsonb_build_object('favorite_id',fid);
 elsif p_action='favorite_remove' then
  fid:=(p_args->>'favorite_id')::uuid;
  if fid is null then raise check_violation using message='invalid_arguments'; end if;
  delete from menus.recipe_favorites where id=fid and user_id=u;
  result:=jsonb_build_object('favorite_id',fid,'removed',found);
 else
  -- Ouvrir ou retirer la seule lecture des favoris d'un agent (client OAuth ou jeton personnel), depuis l'app.
  if jsonb_typeof(p_args->'read_favorites') is distinct from 'boolean' or jsonb_typeof(p_args->'client_id') is distinct from 'string' then
   raise check_violation using message='invalid_arguments';
  end if;
  update menus.agent_grants set read_favorites=(p_args->>'read_favorites')::boolean
  where user_id=u and client_id=p_args->>'client_id';
  if not found then raise no_data_found using message='agent_not_found'; end if;
  result:=jsonb_build_object('client_id',p_args->>'client_id','read_favorites',(p_args->>'read_favorites')::boolean);
 end if;
 insert into menus.requests(user_id,request_id,payload,result)
 values(u,rid,jsonb_build_object('action',p_action,'args',p_args,'client',cid),result);
 return result;
end $$;
revoke all on function menus.dispatch(text,jsonb) from public,anon,authenticated,menu_agent;

create or replace function public.menus_execute(p_action text,p_args jsonb default '{}') returns jsonb
language sql security definer set search_path='' as $$ select menus.dispatch(p_action,p_args); $$;

-- Copie de #158 lot 3, qui appelle désormais menus.dispatch au lieu de menus.run.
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
 else result:=menus.dispatch(p_action,p_args); end if;
 perform set_config('request.jwt.claims',coalesce(old_claims,''),true);
 perform set_config('request.jwt.claim.sub',coalesce(old_sub,''),true);
 perform set_config('menus.token_id','',true);
 return result;
end $$;
revoke all on function public.menus_token_execute(text,text,jsonb) from public,authenticated,menu_agent,service_role;
grant execute on function public.menus_token_execute(text,text,jsonb) to anon;


-- Copie de #182 (20261219100001_menu_recipe_v2.sql). Changent : « resolve » (photos des favoris), et « sweep » /
-- « remove », qui ne retiennent jamais une photo encore référencée par un favori.
create or replace function public.menu_image_service(op text,p jsonb) returns jsonb language plpgsql security definer set search_path='' as $$
declare u uuid:=(p->>'uid')::uuid; c uuid:=(p->>'calendar_id')::uuid; r uuid:=(p->>'request_id')::uuid;
 j menus.image_jobs; f menus.uploads; k text:=p->>'identifier'; res jsonb; n int;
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
    and not exists(select from menus.image_refs where image_id=menus.images.id)
    and not exists(select from menus.recipe_favorite_images where image_id=menus.images.id) limit 100)) into res;
  return res;
 elsif op='remove' then
  update menus.images set deleting_at=now() where id=k and (deleting_at is null or deleting_at<now()-interval '5 minutes') and orphaned_at<now()-interval '7 days' and not exists(select from menus.image_refs where image_id=k)
   and not exists(select from menus.recipe_favorite_images where image_id=k);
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
  -- #235 : la photo d'un favori du compte est rattachée au calendrier cible, comme un import (référence d'un
  -- jour, consommée par l'écriture du plat), si l'appelant peut lire les favoris. « client » est transmis par
  -- menu-images ; sans lui, rien n'est rattaché.
  if p ? 'client' and menus.favorites_readable(u,p->>'client') and exists(select from menus.recipe_favorite_images fi
    join menus.recipe_favorites rf on rf.id=fi.favorite_id where rf.user_id=u and p->'ids' ? fi.image_id) then
   perform 1 from menus.calendars where id=c for update;
   insert into menus.image_refs(image_id,calendar_id,expires_at,credit)
   select distinct on (fi.image_id) fi.image_id,c,now()+interval '1 day',fi.credit from menus.recipe_favorite_images fi
   join menus.recipe_favorites rf on rf.id=fi.favorite_id join menus.images i on i.id=fi.image_id
   where rf.user_id=u and p->'ids' ? fi.image_id and i.ready and i.deleting_at is null
    and not exists(select from menus.image_refs r where r.image_id=fi.image_id and r.calendar_id=c
     and (r.expires_at is null or r.expires_at>now()))
   order by fi.image_id,rf.created_at
   on conflict(image_id,calendar_id,list_id,entry_id,batch_id) do update set expires_at=excluded.expires_at,credit=coalesce(menus.image_refs.credit,excluded.credit);
   get diagnostics n=row_count;
   if n>0 and (select count(distinct image_id) from menus.image_refs where calendar_id=c)>2000 then
    raise check_violation using message='image_limit_reached';
   end if;
  end if;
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

