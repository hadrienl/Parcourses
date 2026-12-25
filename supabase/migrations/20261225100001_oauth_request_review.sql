-- #237 : revoir les calendriers d'un agent déjà autorisé quand il se reconnecte (docs/design/237-calendriers-autorises.md).
-- Lire une demande auprès d'Auth l'approuve d'office dès qu'un accord existe : la page /oauth/ passe d'abord par ici.
-- Lecture seule : la demande n'est ni liée au compte, ni approuvée. Une seule réponse, null, pour une demande inconnue,
-- expirée, déjà liée à un compte, d'un agent que l'appelant n'a pas autorisé, ou qui demande de nouvelles portées : la
-- page suit alors le parcours d'une première connexion.
create or replace function public.oauth_request_review(p_authorization_id text) returns jsonb
language sql stable security definer set search_path='' as $$
 select jsonb_build_object('client_id',o.client_id,'client_name',c.client_name,'redirect_uri',o.redirect_uri,'scope',o.scope,
  'grants',coalesce((select jsonb_agg(jsonb_build_object('calendar_id',g.calendar_id,'writable',g.writable) order by g.calendar_id)
   from menus.agent_grants g where g.user_id=k.user_id and g.client_id=o.client_id::text),'[]'::jsonb))
 from auth.oauth_authorizations o
 join auth.oauth_clients c on c.id=o.client_id and c.deleted_at is null
 join auth.oauth_consents k on k.client_id=o.client_id and k.user_id=auth.uid() and k.revoked_at is null
 where o.authorization_id=p_authorization_id and o.status='pending' and o.user_id is null and o.expires_at>now()
  -- Même règle qu'Auth : l'accord couvre toutes les portées demandées.
  and regexp_split_to_array(btrim(o.scope),'\s+') <@ regexp_split_to_array(btrim(k.scopes),'\s+')
  -- Session de la personne seulement, jamais le jeton d'un agent.
  and nullif(auth.jwt()->>'client_id','') is null;
$$;
revoke all on function public.oauth_request_review(text) from public,anon,service_role,menu_agent;
grant execute on function public.oauth_request_review(text) to authenticated;
