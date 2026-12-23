-- #335 : « delivered » veut dire que l'agent est connecté, et non que la page a accusé réception de son retour. Cet
-- accusé se perd quand la page part vers l'agent, et il ne dit rien de l'échange du code. Remplace la seule fonction
-- lue par l'app : aucune donnée, aucun droit et aucun appelant ne changent (docs/design/158-lot2-approbation-app.md, §8).
create or replace function public.oauth_pairing_status(p jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=(p->>'user_id')::uuid; j menus.oauth_pairings;
begin
 if not exists(select 1 from auth.users where id=u and not is_anonymous and email_confirmed_at is not null
   and coalesce(banned_until,'-infinity')<=now())
  or not exists(select 1 from auth.sessions where id::text=p->>'session_id' and user_id=u) then
  return jsonb_build_object('error','account_required');
 end if;
 -- L'app lit toutes les 2 s, 285 s au plus : le double par minute, pour une reprise ou un second appareil.
 if not sharing.within_limit('pairing-status',u::text,'minute',60)
  or not sharing.within_limit('pairing-status-ip',coalesce(p->>'ip','unknown'),'minute',240) then
  return jsonb_build_object('error','rate_limited'); end if;
 select * into j from menus.oauth_pairings
  where attempt_id=(p->>'attempt_id')::uuid and claimed_user_id=u and expires_at>now();
 -- Une seule réponse pour inconnue, expirée, rendue et prise par un autre compte.
 if not found then return jsonb_build_object('error','not_found'); end if;
 if j.state not in ('approved','denied','delivered') then return jsonb_build_object('state',j.state); end if;
 if j.calendars is null then return jsonb_build_object('state','denied'); end if;
 -- Auth supprime la demande d'autorisation dans la transaction qui échange son code et ouvre la session de l'agent. Les
 -- deux ensemble : la session seule pourrait venir d'une autre connexion du même agent, faite en même temps.
 return jsonb_build_object('state',case
  when not exists(select 1 from auth.oauth_authorizations where authorization_id=j.authorization_id)
   and exists(select 1 from auth.sessions where user_id=u and created_at>=j.created_at and oauth_client_id=j.client_id)
  then 'delivered' else 'approved' end);
end $$;
revoke all on function public.oauth_pairing_status(jsonb) from public,anon,authenticated,menu_agent;
grant execute on function public.oauth_pairing_status(jsonb) to service_role;
