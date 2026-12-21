-- #158, lot 2 : approuver une connexion OAuth depuis l'app (docs/design/158-lot2-approbation-app.md).
-- La page /oauth/ ouvre un jumelage pour une demande d'Auth ; l'app le prend en charge (QR ou code court) puis décide.
-- Lire une demande par l'API d'Auth l'attribue au premier compte qui la lit : le serveur lit donc le client et
-- l'adresse de retour ici, sans la consommer, et n'appelle Auth qu'au moment de l'accord.

create table if not exists menus.oauth_pairings (
 id uuid primary key,
 authorization_id text not null,
 poll_hash bytea not null,
 claim_hash bytea not null,
 code_hash bytea not null,
 client_id uuid not null,
 redirect_uri text not null,
 scope text not null,
 state text not null default 'pending'
  check (state in ('pending','claimed','deciding','approved','denied','delivered','cancelled','failed')),
 claimed_user_id uuid references auth.users on delete cascade,
 attempt_id uuid,
 calendars jsonb,
 -- URL de retour (code OAuth) chiffrée par la fonction, effacée à l'accusé de réception ou au balayage.
 redirect_ciphertext text,
 created_at timestamptz not null default now(),
 expires_at timestamptz not null
);
create unique index if not exists oauth_pairings_authorization on menus.oauth_pairings(authorization_id)
 where state in ('pending','claimed','deciding','approved','denied');
create unique index if not exists oauth_pairings_claim on menus.oauth_pairings(claim_hash);
create unique index if not exists oauth_pairings_code on menus.oauth_pairings(code_hash)
 where state in ('pending','claimed','deciding');
alter table menus.oauth_pairings enable row level security;
revoke all on menus.oauth_pairings from public,anon,authenticated,service_role,menu_agent;

-- Appelée par la seule Edge Function oauth-pairing. Les refus sont rendus en JSON : une exception annulerait le
-- compteur de tentatives qu'ils doivent alimenter.
create or replace function public.oauth_pairing_service(op text,p jsonb) returns jsonb
language plpgsql security definer set search_path='' as $$
declare
 u uuid:=(p->>'user_id')::uuid; pid uuid:=(p->>'id')::uuid; attempt uuid:=(p->>'attempt_id')::uuid;
 j menus.oauth_pairings; a record; ip text:=coalesce(p->>'ip','unknown'); cal jsonb; consented boolean;
 by_code boolean:=p ? 'code_hash';
begin
 if op in ('claim','release','begin','finish') then
  if not exists(select 1 from auth.users where id=u and not is_anonymous and email_confirmed_at is not null
    and coalesce(banned_until,'-infinity')<=now())
   or not exists(select 1 from auth.sessions where id::text=p->>'session_id' and user_id=u) then
   return jsonb_build_object('error','account_required');
  end if;
 end if;

 if op='start' then
  select * into j from menus.oauth_pairings where id=pid;
  if found then
   if j.poll_hash<>decode(p->>'poll_hash','hex') or j.authorization_id<>p->>'authorization_id' then
    return jsonb_build_object('error','conflict'); end if;
   if j.expires_at<=now() or j.state not in ('pending','claimed','deciding','approved','denied') then
    return jsonb_build_object('error','not_found'); end if;
   return jsonb_build_object('expires_at',j.expires_at,'loopback',j.redirect_uri like 'http://%');
  end if;
  if not sharing.within_limit('pairing-start-ip',ip,'minute',10)
   or not sharing.within_limit('pairing-start','all','minute',300) then return jsonb_build_object('error','rate_limited'); end if;
  -- Seule une demande d'Auth en attente et encore lue par personne : aucune allocation sur un identifiant inventé.
  select o.client_id,o.redirect_uri,o.scope,o.expires_at into a from auth.oauth_authorizations o
   where o.authorization_id=p->>'authorization_id' and o.status='pending' and o.user_id is null and o.expires_at>now();
  if not found then return jsonb_build_object('error','not_found'); end if;
  if exists(select 1 from menus.oauth_pairings where authorization_id=p->>'authorization_id' and state in ('deciding','approved','denied')) then
   return jsonb_build_object('error','conflict'); end if;
  -- Nouvel onglet pour la même demande : l'ancien jumelage ne vaut plus. L'échéance reste celle d'Auth.
  update menus.oauth_pairings set state='cancelled' where authorization_id=p->>'authorization_id' and state in ('pending','claimed');
  insert into menus.oauth_pairings(id,authorization_id,poll_hash,claim_hash,code_hash,client_id,redirect_uri,scope,expires_at)
  values(pid,p->>'authorization_id',decode(p->>'poll_hash','hex'),decode(p->>'claim_hash','hex'),decode(p->>'code_hash','hex'),
   a.client_id,a.redirect_uri,a.scope,least(a.expires_at,now()+interval '285 seconds'))
  returning * into j;
  return jsonb_build_object('expires_at',j.expires_at,'loopback',j.redirect_uri like 'http://%');

 elsif op in ('poll','cancel','ack') then
  select * into j from menus.oauth_pairings where id=pid and poll_hash=decode(p->>'poll_hash','hex') for update;
  if not found or j.expires_at<=now() or j.state in ('cancelled','failed') then
   return jsonb_build_object('state',case when j.state='failed' then 'failed' else 'expired' end); end if;
  if op='cancel' then
   if j.state in ('pending','claimed') then
    update menus.oauth_pairings set state='cancelled' where id=pid;
    return jsonb_build_object('state','cancelled');
   end if;
  elsif op='ack' and j.state in ('approved','denied') then
   update menus.oauth_pairings set state='delivered',redirect_ciphertext=null where id=pid;
   return jsonb_build_object('state','delivered');
  end if;
  return jsonb_build_object('state',j.state,'redirect_ciphertext',j.redirect_ciphertext);

 elsif op='claim' then
  if not sharing.within_limit('pairing-claim',u::text,'minute',5)
   or not sharing.within_limit('pairing-claim-hour',u::text,'hour',30)
   or not sharing.within_limit('pairing-claim-ip',ip,'minute',20)
   or (by_code and not sharing.within_limit('pairing-code','all','hour',600)) then
   return jsonb_build_object('error','rate_limited'); end if;
  select * into j from menus.oauth_pairings
   where case when by_code then code_hash=decode(p->>'code_hash','hex') else claim_hash=decode(p->>'claim_hash','hex') end
    and expires_at>now() and (state='pending' or (state='claimed' and claimed_user_id=u))
   for update;
  -- Une seule réponse pour inconnu, expiré, annulé et pris par un autre compte.
  if not found then return jsonb_build_object('error','not_found'); end if;
  update menus.oauth_pairings set state='claimed',claimed_user_id=u,attempt_id=attempt where id=j.id;
  consented:=exists(select 1 from auth.oauth_consents where user_id=u and client_id=j.client_id and revoked_at is null);
  return jsonb_build_object('attempt_id',attempt,
   'client_name',(select client_name from auth.oauth_clients where id=j.client_id and deleted_at is null),
   'redirect_uri',j.redirect_uri,'scope',j.scope,'expires_at',j.expires_at,'already_consented',consented,
   'grants',coalesce((select jsonb_agg(jsonb_build_object('calendar_id',g.calendar_id,'writable',g.writable))
     from menus.agent_grants g where g.user_id=u and g.client_id=j.client_id::text),'[]'::jsonb));

 elsif op='release' then
  update menus.oauth_pairings set state='pending',claimed_user_id=null,attempt_id=null
   where attempt_id=attempt and claimed_user_id=u and state='claimed';
  return jsonb_build_object('ok',true);

 elsif op='begin' then
  select * into j from menus.oauth_pairings where attempt_id=attempt and claimed_user_id=u for update;
  if not found or j.expires_at<=now() then return jsonb_build_object('error','not_found'); end if;
  -- Décision déjà rendue : le rejeu rend le même résultat, sans rappeler Auth.
  if j.state in ('approved','denied','delivered') then
   return jsonb_build_object('done',case when j.calendars is null then 'denied' else 'approved' end); end if;
  if j.state='deciding' then return jsonb_build_object('error','in_progress'); end if;
  if j.state<>'claimed' then return jsonb_build_object('error','not_found'); end if;
  if p->>'decision'='approve' then
   if jsonb_typeof(p->'calendars') is distinct from 'array' or jsonb_array_length(p->'calendars') not between 1 and 100 then
    return jsonb_build_object('error','calendars_required'); end if;
   for cal in select value from jsonb_array_elements(p->'calendars') loop
    if not menus.access(u,(cal->>'id')::uuid,coalesce((cal->>'writable')::boolean,false)) then
     return jsonb_build_object('error','calendar_access_denied'); end if;
   end loop;
  end if;
  update menus.oauth_pairings set state='deciding',
   calendars=case when p->>'decision'='approve' then p->'calendars' end where id=j.id;
  return jsonb_build_object('id',j.id,'authorization_id',j.authorization_id,'client_id',j.client_id,'redirect_uri',j.redirect_uri);

 elsif op='finish' then
  select * into j from menus.oauth_pairings where attempt_id=attempt and claimed_user_id=u and state='deciding' for update;
  if not found or j.expires_at<=now() then return jsonb_build_object('error','not_found'); end if;
  -- Droits et résultat publiés ensemble : sans retour confirmé par Auth, aucun droit n'est écrit.
  if j.calendars is not null then
   perform set_config('request.jwt.claims',jsonb_build_object('sub',u,'role','authenticated')::text,true);
   perform set_config('request.jwt.claim.sub',u::text,true);
   -- La lecture des favoris (#235) ne se choisit pas dans l'app : un accord déjà donné à cet agent est gardé.
   perform menus.dispatch('agent_grant',jsonb_build_object('client_id',j.client_id::text,'calendars',j.calendars,'request_id',attempt,
    'read_favorites',exists(select 1 from menus.agent_grants g where g.user_id=u and g.client_id=j.client_id::text and g.read_favorites)));
  end if;
  update menus.oauth_pairings set state=case when j.calendars is null then 'denied' else 'approved' end,
   redirect_ciphertext=p->>'redirect_ciphertext' where id=j.id;
  return jsonb_build_object('ok',true);

 elsif op='fail' then
  update menus.oauth_pairings set state='failed' where attempt_id=attempt and state='deciding';
  return jsonb_build_object('ok',true);
 end if;
 raise invalid_parameter_value;
end $$;
revoke all on function public.oauth_pairing_service(text,jsonb) from public,anon,authenticated,menu_agent;
grant execute on function public.oauth_pairing_service(text,jsonb) to service_role;

-- Demandes périmées : elles portent encore des empreintes et, parfois, une URL de retour chiffrée.
select cron.schedule('oauth-pairing-sweep','*/10 * * * *',$$delete from menus.oauth_pairings where expires_at<now()$$);
