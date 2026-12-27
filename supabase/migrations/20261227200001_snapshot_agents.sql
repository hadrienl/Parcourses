-- #385 : les agents connectés voyagent avec l'instantané des menus. L'app sait ainsi, en une lecture et hors ligne,
-- s'il faut inviter à connecter un agent quand le calendrier est vide. Ajout seulement : aucune table, aucune donnée et
-- aucune autre action ne change ; les apps installées ignorent le champ.
-- Contrat : docs/design/385-aide-connexion-agent.md, § 12.

-- Clients OAuth ayant au moins un droit, et jetons ni révoqués ni expirés, du compte `u` seulement. Droits effectifs :
-- calendriers encore accessibles, écriture limitée au rôle actuel, comme pour l'agent lui-même. Ordre fixe : les apps
-- comparent deux lectures successives.
create or replace function menus.connected_agents(u uuid) returns jsonb
language sql stable security definer set search_path='' as $$
 select coalesce(jsonb_agg(jsonb_build_object('client_id',a.client_id,'name',a.name,'kind',a.kind,'calendars',coalesce((
   select jsonb_agg(jsonb_build_object('id',g.calendar_id,'writable',g.writable and menus.access(u,g.calendar_id,true))
    order by g.calendar_id)
   from menus.agent_grants g
   where g.user_id=u and g.client_id=a.client_id and menus.access(u,g.calendar_id)
  ),'[]')) order by a.client_id collate "C"),'[]')
 from (
  select oc.id::text as client_id,nullif(btrim(oc.client_name),'') as name,'oauth' as kind
  -- Part des droits du compte : relu toutes les 3 s, sans parcourir tous les clients enregistrés. Un jeton (« pat:… »)
  -- n'est pas un uuid, d'où le cast gardé.
  from (select distinct case when g.client_id ~ '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$' then g.client_id::uuid end as id
   from menus.agent_grants g where g.user_id=u) mine
  join auth.oauth_clients oc on oc.id=mine.id
  where oc.deleted_at is null
  union all
  select 'pat:'||t.id::text,nullif(btrim(t.name),''),'token'
  from menus.agent_tokens t where t.user_id=u and t.revoked_at is null and t.expires_at>now()
 ) a;
$$;
revoke all on function menus.connected_agents(uuid) from public,anon,authenticated,menu_agent;

-- Copie de 20261222120001_favorites_without_consent.sql ; seul « agents » s'ajoute à snapshot.
create or replace function menus.dispatch(p_action text,p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid(); cid text:=nullif(auth.jwt()->>'client_id','');
 result jsonb; e menus.entries; fid uuid; rid uuid; req menus.requests;
begin
 if p_action='calendars_list' then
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
  ),'[]'),'agents',menus.connected_agents(u));
 elsif p_action not in ('favorite_add','favorite_remove','favorites_list','favorite_get','agent_favorites_set') then
  return menus.run(p_action,p_args);
 end if;

 -- Identité, compte e-mail confirmé, session OAuth ou jeton personnel : contrôles de menus.run.
 perform menus.run('calendars_list','{}');
 if p_args is null or jsonb_typeof(p_args)<>'object' or octet_length(p_args::text)>10000 then
  raise check_violation using message='invalid_arguments';
 end if;
 if p_action in ('favorites_list','favorite_get') then
  if not menus.favorites_readable(u,cid) then raise insufficient_privilege using message='agent_action_denied'; end if;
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
 -- Ancien choix par agent, encore envoyé par des apps installées : accepté, sans effet.
 if p_action='agent_favorites_set' then return jsonb_build_object('client_id',p_args->>'client_id','read_favorites',true); end if;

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
 else
  fid:=(p_args->>'favorite_id')::uuid;
  if fid is null then raise check_violation using message='invalid_arguments'; end if;
  delete from menus.recipe_favorites where id=fid and user_id=u;
  result:=jsonb_build_object('favorite_id',fid,'removed',found);
 end if;
 insert into menus.requests(user_id,request_id,payload,result)
 values(u,rid,jsonb_build_object('action',p_action,'args',p_args,'client',cid),result);
 return result;
end $$;
revoke all on function menus.dispatch(text,jsonb) from public,anon,authenticated,menu_agent;
