-- #335 : l'app lit l'état d'une demande qu'elle a prise en charge, pour n'annoncer « connecté » qu'une fois le retour
-- remis à la page de connexion (docs/design/158-lot2-approbation-app.md, §8). Elle ne change pas la demande ; seul le
-- compteur de débit est écrit. Appelée par la seule Edge Function oauth-pairing. Fonction à part : `oauth_pairing_service` et ses appelants ne changent pas.
create or replace function public.oauth_pairing_status(p jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=(p->>'user_id')::uuid; found_state text;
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
 select state into found_state from menus.oauth_pairings
  where attempt_id=(p->>'attempt_id')::uuid and claimed_user_id=u and expires_at>now();
 -- Une seule réponse pour inconnue, expirée, rendue et prise par un autre compte.
 if not found then return jsonb_build_object('error','not_found'); end if;
 return jsonb_build_object('state',found_state);
end $$;
revoke all on function public.oauth_pairing_status(jsonb) from public,anon,authenticated,menu_agent;
grant execute on function public.oauth_pairing_status(jsonb) to service_role;
