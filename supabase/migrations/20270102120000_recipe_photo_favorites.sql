-- #423 : création privée depuis l’app. Les photos de la source restent sur l’appareil.
create or replace function menus.import_favorite(p_args jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=auth.uid();
 rid uuid;
 input_recipe jsonb:=p_args->'recipe';
 parts numeric;
 problem text;
 fid uuid;
 req menus.requests;
 payload jsonb:=jsonb_build_object('action','favorite_import','args',p_args,'client',null);
 result jsonb;
begin
 if nullif(auth.jwt()->>'client_id','') is not null then
  raise insufficient_privilege using message='agent_action_denied';
 end if;
 perform menus.run('calendars_list','{}');
 if jsonb_typeof(p_args) is distinct from 'object' or octet_length(p_args::text)>105000
    or input_recipe is null then raise check_violation using message='invalid_arguments'; end if;
 problem:=menus.recipe_error(input_recipe);
 if problem is not null then raise check_violation using message=problem; end if;
 -- Aucune référence d’image distante ne peut être attachée par cette action.
 if input_recipe ? 'image' or exists (
  select from jsonb_array_elements((input_recipe->'recipeIngredient')||(input_recipe->'recipeInstructions')) as x(value)
  where value ? 'image'
 ) then raise check_violation using message='invalid_recipe: image'; end if;
 if jsonb_typeof(p_args->'servings') is distinct from 'number' then
  raise check_violation using message='invalid_servings';
 end if;
 parts:=(p_args->>'servings')::numeric;
 if parts<=0 or parts>1000 or parts<>round(parts,3) then
  raise check_violation using message='invalid_servings';
 end if;
 rid:=(p_args->>'request_id')::uuid;
 if rid is null then raise check_violation using message='request_id_required'; end if;
 perform pg_advisory_xact_lock(hashtextextended(u::text||rid::text,0));
 select * into req from menus.requests where user_id=u and request_id=rid;
 if found then
  if req.payload<>payload then raise check_violation using message='idempotency_conflict'; end if;
  return req.result;
 end if;
 perform pg_advisory_xact_lock(hashtextextended('recipe_favorites:'||u::text,0));
 select id into fid from menus.recipe_favorites
 where user_id=u and menus.recipe_favorites.recipe=input_recipe and servings=parts
 order by created_at,id limit 1;
 if fid is null then
  if (select count(*) from menus.recipe_favorites where user_id=u)>=200 then
   raise check_violation using message='favorite_limit';
  end if;
  insert into menus.recipe_favorites(user_id,recipe,servings) values(u,input_recipe,parts) returning id into fid;
 end if;
 result:=jsonb_build_object('favorite_id',fid);
 insert into menus.requests(user_id,request_id,payload,result) values(u,rid,payload,result);
 return result;
end $$;
revoke all on function menus.import_favorite(jsonb) from public,anon,authenticated,menu_agent;

create or replace function public.menus_execute(p_action text,p_args jsonb default '{}') returns jsonb
language sql security definer set search_path='' as $$
 select case when p_action='favorite_import' then menus.import_favorite(p_args)
             else menus.dispatch(p_action,p_args) end;
$$;
