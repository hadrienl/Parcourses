-- Signaler et bloquer le contenu d'autres comptes (#173, lot 1 ; App Review, guideline 1.2).
-- Conception : issue #173 (§4 modèle et RPC, §5 e-mail à l'équipe, §6 effets d'un blocage).
--
-- 1. sharing.blocks : qui a bloqué qui. Supprimé avec l'un ou l'autre compte.
-- 2. moderation.reports : les signalements, avec la photo de ce que voyait la personne. Gardés sans reporter_id quand
--    son compte est supprimé. Jamais lus par un client.
-- 3. sharing.apply_block : les effets d'un blocage, immédiats (§6) :
--    - invitations en attente du bloqué vers le bloqueur refusées, et celles du bloqueur vers le bloqué révoquées ;
--    - le bloqueur quitte les listes et calendriers du bloqué, le bloqué quitte ceux du bloqueur ;
--    - listes et calendriers d'une tierce personne : rien ne change (décision Q3).
--    Après le blocage, une invitation entre les deux comptes, dans un sens ou dans l'autre, est « muette » : la RPC
--    répond comme d'habitude, mais l'invitation n'apparaît pas chez l'invité (my_invitations, menus.run('snapshot')),
--    ne s'accepte pas, et les Edge Functions n'envoient pas l'e-mail (public.invitation_mail_muted, clé de service).
-- 4. RPC des apps : block_user, report_content (l'Edge Function report-content l'appelle avec le JWT de l'utilisateur,
--    puis lit report_mail avec la clé de service pour écrire à l'équipe).
-- 5. Côté équipe (rôle postgres, éditeur SQL) : moderation.resolve_report. Débloquer : supprimer la ligne de
--    sharing.blocks (docs/hosted-supabase.md, « Modération »).

create schema if not exists moderation;
revoke all on schema moderation from public, anon, authenticated;

-- 1. Blocages.
create table if not exists sharing.blocks (
  blocker_id  uuid not null references auth.users (id) on delete cascade,
  blocked_id  uuid not null references auth.users (id) on delete cascade,
  created_at  timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);
create index if not exists blocks_blocked_idx on sharing.blocks (blocked_id);
revoke all on sharing.blocks from public, anon, authenticated;
alter table sharing.blocks enable row level security;

-- 2. Signalements. target_id : id de la liste, du calendrier, de l'invitation (de liste ou de calendrier), du compte ou
-- du produit, sans clé étrangère (la cible peut disparaître, le signalement reste). reported_user_id : résolu par le
-- serveur (propriétaire de la liste ou du calendrier, expéditeur de l'invitation, membre), nul pour un produit.
create table if not exists moderation.reports (
  id                uuid primary key default gen_random_uuid(),
  created_at        timestamptz not null default now(),
  reporter_id       uuid references auth.users (id) on delete set null,
  kind              text not null check (kind in ('list', 'calendar', 'invitation', 'member', 'product')),
  target_id         uuid not null,
  reported_user_id  uuid references auth.users (id) on delete set null,
  snapshot          jsonb not null default '{}'::jsonb,
  blocked           boolean not null default false,
  mail_wanted       boolean not null default true,  -- faux au-delà des plafonds globaux d'e-mails (report_content)
  notified_at       timestamptz,  -- e-mail à l'équipe parti (report_mail_sent)
  resolved_at       timestamptz,
  resolution        text check (resolution in ('removed', 'banned', 'dismissed')),
  check ((resolved_at is null) = (resolution is null))
);
create index if not exists reports_reporter_idx on moderation.reports (reporter_id);
create index if not exists reports_reported_user_idx on moderation.reports (reported_user_id);
create index if not exists reports_open_idx on moderation.reports (created_at) where resolved_at is null;
-- Un seul signalement ouvert par compte et par cible : deux appels simultanés n'en créent pas deux.
create unique index if not exists reports_open_target_idx on moderation.reports (reporter_id, kind, target_id)
where resolved_at is null;
revoke all on moderation.reports from public, anon, authenticated;
alter table moderation.reports enable row level security;

-- Vrai si l'un des deux comptes a bloqué l'autre.
create or replace function sharing.blocked_between(p_a uuid, p_b uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from sharing.blocks as b
    where (b.blocker_id = p_a and b.blocked_id = p_b) or (b.blocker_id = p_b and b.blocked_id = p_a)
  );
$$;

-- Adresse confirmée d'un compte e-mail, en minuscules ; nulle pour un compte anonyme ou non confirmé.
create or replace function sharing.confirmed_email(p_user_id uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
  select lower(u.email) from auth.users as u
  where u.id = p_user_id and not coalesce(u.is_anonymous, false) and u.email is not null
    and u.email_confirmed_at is not null;
$$;

-- Vrai si les deux comptes partagent une liste ou un calendrier (propriétaire ou membre), quel qu'en soit le
-- propriétaire.
create or replace function sharing.shares_with(p_me uuid, p_other uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  with my_lists as (
    select l.id from public.lists as l where l.owner_id = p_me
    union
    select m.list_id from public.list_members as m where m.user_id = p_me
  ),
  my_calendars as (
    select c.id from menus.calendars as c where c.owner_id = p_me
    union
    select m.calendar_id from menus.members as m where m.user_id = p_me
  )
  select exists (
    select 1 from my_lists as ml inner join public.lists as l on l.id = ml.id where l.owner_id = p_other
  ) or exists (
    select 1 from my_lists as ml inner join public.list_members as m on m.list_id = ml.id where m.user_id = p_other
  ) or exists (
    select 1 from my_calendars as mc inner join menus.calendars as c on c.id = mc.id where c.owner_id = p_other
  ) or exists (
    select 1 from my_calendars as mc inner join menus.members as m on m.calendar_id = mc.id
    where m.user_id = p_other
  );
$$;

-- Vrai si p_other a envoyé à p_me une invitation encore vivante (liste ou calendrier dont il est propriétaire).
create or replace function sharing.invited_by(p_me uuid, p_other uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (
    select 1 from sharing.list_invitations as i
    inner join public.lists as l on l.id = i.list_id
    where i.invitee_email = sharing.confirmed_email(p_me) and (l.owner_id = p_other or i.inviter_id = p_other)
      and i.accepted_at is null and i.declined_at is null and i.revoked_at is null and i.expires_at > now()
  ) or exists (
    select 1 from menus.invitations as i
    inner join menus.calendars as c on c.id = i.calendar_id
    where i.email = sharing.confirmed_email(p_me) and c.owner_id = p_other and i.expires_at > now()
  );
$$;

-- Nom d'une liste ou d'un calendrier que les deux comptes partagent (le premier par ordre alphabétique), pour la photo
-- d'un membre signalé.
create or replace function sharing.shared_name(p_me uuid, p_other uuid)
returns text
language sql
stable
security definer
set search_path = ''
as $$
  with my_lists as (
    select l.id, l.name, l.owner_id from public.lists as l
    where l.owner_id = p_me
      or exists (select 1 from public.list_members as m where m.list_id = l.id and m.user_id = p_me)
  ),
  my_calendars as (
    select c.id, c.name, c.owner_id from menus.calendars as c
    where c.owner_id = p_me
      or exists (select 1 from menus.members as m where m.calendar_id = c.id and m.user_id = p_me)
  ),
  shared as (
    select x.name from my_lists as x
    where x.owner_id = p_other
      or exists (select 1 from public.list_members as m where m.list_id = x.id and m.user_id = p_other)
    union all
    select x.name from my_calendars as x
    where x.owner_id = p_other
      or exists (select 1 from menus.members as m where m.calendar_id = x.id and m.user_id = p_other)
  )
  select min(shared.name) from shared;
$$;

-- 3. Effets d'un blocage de p_blocked par p_blocker (§6). Rejouable : sans effet de plus au second appel.
create or replace function sharing.apply_block(p_blocker uuid, p_blocked uuid)
returns void
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_blocker_email text := sharing.confirmed_email(p_blocker);
  v_blocked_email text := sharing.confirmed_email(p_blocked);
begin
  insert into sharing.blocks (blocker_id, blocked_id) values (p_blocker, p_blocked)
  on conflict on constraint blocks_pkey do nothing;

  -- Invitations de listes en attente : du bloqué vers le bloqueur, refusées ; du bloqueur vers le bloqué, révoquées.
  update sharing.list_invitations as i set declined_at = now()
  from public.lists as l
  where l.id = i.list_id and (l.owner_id = p_blocked or i.inviter_id = p_blocked)
    and i.invitee_email = v_blocker_email
    and i.accepted_at is null and i.declined_at is null and i.revoked_at is null;
  update sharing.list_invitations as i set revoked_at = now()
  from public.lists as l
  where l.id = i.list_id and (l.owner_id = p_blocker or i.inviter_id = p_blocker)
    and i.invitee_email = v_blocked_email
    and i.accepted_at is null and i.declined_at is null and i.revoked_at is null;
  -- Invitations de calendriers : refusées ou révoquées, c'est-à-dire supprimées (comme menus.run).
  delete from menus.invitations as i
  using menus.calendars as c
  where c.id = i.calendar_id
    and ((c.owner_id = p_blocked and i.email = v_blocker_email) or (c.owner_id = p_blocker and i.email = v_blocked_email));

  -- Listes : le bloqueur quitte celles du bloqué, le bloqué quitte celles du bloqueur. Les signaux temps réel partent
  -- des déclencheurs de list_members. L'appartenance héritée d'un calendrier (menus.inherited_members) part avec.
  with gone as (
    delete from public.list_members as m
    using public.lists as l
    where l.id = m.list_id
      and ((l.owner_id = p_blocked and m.user_id = p_blocker) or (l.owner_id = p_blocker and m.user_id = p_blocked))
    returning m.list_id, m.user_id
  )
  delete from menus.inherited_members as im
  using gone
  where im.list_id = gone.list_id and im.user_id = gone.user_id;

  -- Calendriers : même règle, et les accès d'agents du membre retiré partent avec (comme menus.run('member_remove')).
  with gone as (
    delete from menus.members as m
    using menus.calendars as c
    where c.id = m.calendar_id
      and ((c.owner_id = p_blocked and m.user_id = p_blocker) or (c.owner_id = p_blocker and m.user_id = p_blocked))
    returning m.calendar_id, m.user_id
  )
  delete from menus.agent_grants as g
  using gone
  where g.calendar_id = gone.calendar_id and g.user_id = gone.user_id;

  -- Les autres appareils du bloqueur rechargent leurs invitations. Le bloqué n'est pas prévenu.
  perform sharing.notify(p_blocker, null, 'invitations');
end;
$$;

revoke all on function sharing.blocked_between(uuid, uuid) from public, anon, authenticated;
revoke all on function sharing.confirmed_email(uuid) from public, anon, authenticated;
revoke all on function sharing.shares_with(uuid, uuid) from public, anon, authenticated;
revoke all on function sharing.invited_by(uuid, uuid) from public, anon, authenticated;
revoke all on function sharing.shared_name(uuid, uuid) from public, anon, authenticated;
revoke all on function sharing.apply_block(uuid, uuid) from public, anon, authenticated;

-- 4. Bloquer un compte (contrat figé de #173 §4) : seulement un compte avec qui l'appelant partage une liste ou un
-- calendrier, ou qui lui a envoyé une invitation encore vivante. Rejouable : bloquer un compte déjà bloqué ne fait rien.
-- Erreurs (P0001, message exact) : not_found (appelant non connecté, compte inconnu ou que l'appelant ne peut pas
-- bloquer, sans dire lequel), invalid_block (soi-même).
create or replace function public.block_user(p_user_id uuid)
returns void
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_me uuid := (select auth.uid());
begin
  if v_me is null or p_user_id is null then
    raise exception 'not_found';
  end if;
  if p_user_id = v_me then
    raise exception 'invalid_block';
  end if;
  if exists (select 1 from sharing.blocks as b where b.blocker_id = v_me and b.blocked_id = p_user_id) then
    return;
  end if;
  if not (sharing.shares_with(v_me, p_user_id) or sharing.invited_by(v_me, p_user_id)) then
    raise exception 'not_found';
  end if;
  perform sharing.apply_block(v_me, p_user_id);
end;
$$;

-- Signaler un contenu que l'appelant voit, avec une photo de ce contenu (§5), puis bloquer son auteur si p_block
-- (contrat figé de #173 §4). p_kind et p_target_id, photo (snapshot) :
--   list       : une liste dont l'appelant est membre (pas propriétaire) ; auteur : son propriétaire ;
--                { name, items : jusqu'à 50 libellés } ;
--   calendar   : un calendrier dont l'appelant est membre (pas propriétaire) ; auteur : son propriétaire ;
--                { name, recipes : jusqu'à 50 noms de recettes } ;
--   invitation : une invitation en attente adressée à l'adresse de l'appelant, de liste puis de calendrier ; auteur :
--                son expéditeur (inviter_id, ou propriétaire du calendrier) ; { kind, target_name, sender_name } ;
--   member     : un compte avec qui l'appelant partage une liste ou un calendrier ; auteur : ce compte ;
--                { display_name, list_or_calendar_name } (une liste ou un calendrier en commun) ;
--   product    : un produit publié du catalogue, ouvert aussi aux comptes anonymes ; pas d'auteur ;
--                { name, category_id }.
-- Idempotente : la même cible signalée à nouveau par le même compte, tant que le premier signalement n'est pas clos,
-- renvoie l'id existant (sans compter dans le plafond ; le blocage demandé est tout de même appliqué).
-- Au plus 20 signalements par compte et par jour (Europe/Paris). Renvoie l'id du signalement.
-- Erreurs (P0001, message exact) : invalid_kind, not_found (appelant non connecté, cible absente ou invisible),
-- invalid_block (p_block pour un produit), report_limit.
create or replace function public.report_content(p_kind text, p_target_id uuid, p_block boolean default false)
returns uuid
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  c_daily_per_account constant integer := 20;
  -- E-mails à l'équipe, tous comptes confondus (#173, revue) : les comptes anonymes se créent à volonté et la clé
  -- Resend est celle des invitations. Au-delà, le signalement est enregistré sans e-mail (notified = false), et la
  -- requête « Signalements ouverts » de docs/hosted-supabase.md le retrouve.
  c_daily_mails constant integer := 50;         -- signalements de listes, calendriers, invitations, membres
  c_daily_product_mails constant integer := 20; -- signalements de produits (ouverts aux comptes anonymes)
  c_max_labels constant integer := 50;
  v_me uuid := (select auth.uid());
  v_block boolean := coalesce(p_block, false);
  v_email text;
  v_reported uuid;
  v_snapshot jsonb;
  v_id uuid;
  v_mail boolean;
begin
  if p_kind is null or p_kind not in ('list', 'calendar', 'invitation', 'member', 'product') then
    raise exception 'invalid_kind';
  end if;
  if v_block and p_kind = 'product' then
    raise exception 'invalid_block';
  end if;
  if v_me is null or p_target_id is null then
    raise exception 'not_found';
  end if;

  -- Signalement déjà ouvert de cette cible par ce compte : même id, sans nouveau contrôle de visibilité (une reprise
  -- après « Signaler et bloquer » ne voit plus la liste), sans doublon ni compte dans le plafond. Le blocage demandé
  -- n'est appliqué qu'aux conditions de block_user (déjà bloqué, ou encore un partage ou une invitation en commun).
  select r.id, r.reported_user_id into v_id, v_reported from moderation.reports as r
  where r.reporter_id = v_me and r.kind = p_kind and r.target_id = p_target_id and r.resolved_at is null
  for update;
  if v_id is not null then
    if v_block and v_reported is not null and v_reported <> v_me and (
      exists (select 1 from sharing.blocks as b where b.blocker_id = v_me and b.blocked_id = v_reported)
      or sharing.shares_with(v_me, v_reported) or sharing.invited_by(v_me, v_reported)
    ) then
      update moderation.reports as r set blocked = true where r.id = v_id and not r.blocked;
      perform sharing.apply_block(v_me, v_reported);
    end if;
    return v_id;
  end if;

  v_email := sharing.confirmed_email(v_me);

  if p_kind = 'list' then
    select l.owner_id, jsonb_build_object(
        'name', l.name,
        'items', coalesce((
          -- Les 50 plus récents (l'article en cause est souvent le dernier ajouté), remis dans l'ordre d'ajout.
          select jsonb_agg(x.label order by x.created_at, x.id)
          from (
            select i.label, i.created_at, i.id from public.list_items as i
            where i.list_id = l.id order by i.created_at desc, i.id desc limit c_max_labels
          ) as x
        ), '[]'::jsonb))
      into v_reported, v_snapshot
    from public.lists as l
    where l.id = p_target_id
      and exists (select 1 from public.list_members as m where m.list_id = l.id and m.user_id = v_me);
  elsif p_kind = 'calendar' then
    select c.owner_id, jsonb_build_object(
        'name', c.name,
        'recipes', coalesce((
          select jsonb_agg(x.label order by x.date, x.position, x.id)
          from (
            -- Les 50 plus récemment modifiées, remises dans l'ordre du calendrier.
            select left(e.recipe ->> 'name', 200) as label, e.date, e.position, e.id from menus.entries as e
            where e.calendar_id = c.id order by e.updated_at desc, e.id desc limit c_max_labels
          ) as x
        ), '[]'::jsonb))
      into v_reported, v_snapshot
    from menus.calendars as c
    where c.id = p_target_id
      and exists (select 1 from menus.members as m where m.calendar_id = c.id and m.user_id = v_me);
  elsif p_kind = 'invitation' then
    select i.inviter_id, jsonb_build_object('kind', 'list', 'target_name', l.name, 'sender_name', p.display_name)
      into v_reported, v_snapshot
    from sharing.list_invitations as i
    inner join public.lists as l on l.id = i.list_id
    left join public.profiles as p on p.user_id = i.inviter_id
    where i.id = p_target_id and i.invitee_email = v_email
      and i.accepted_at is null and i.declined_at is null and i.revoked_at is null and i.expires_at > now();
    if v_snapshot is null then
      select c.owner_id, jsonb_build_object('kind', 'calendar', 'target_name', c.name, 'sender_name', p.display_name)
        into v_reported, v_snapshot
      from menus.invitations as i
      inner join menus.calendars as c on c.id = i.calendar_id
      left join public.profiles as p on p.user_id = c.owner_id
      where i.id = p_target_id and i.email = v_email and i.expires_at > now();
    end if;
  elsif p_kind = 'member' then
    if p_target_id <> v_me and sharing.shares_with(v_me, p_target_id) then
      v_reported := p_target_id;
      select jsonb_build_object(
          'display_name', p.display_name,
          'list_or_calendar_name', sharing.shared_name(v_me, p_target_id))
        into v_snapshot
      from (select 1) as one
      left join public.profiles as p on p.user_id = p_target_id;
    end if;
  else
    select jsonb_build_object('name', p.name, 'category_id', p.category_id) into v_snapshot
    from public.products as p
    where p.id = p_target_id and p.published_at is not null;
  end if;

  if v_snapshot is null then
    raise exception 'not_found';
  end if;

  if not sharing.within_limit('report', v_me::text, 'day', c_daily_per_account) then
    raise exception 'report_limit';
  end if;
  -- Un seul e-mail par produit tant qu'un signalement de ce produit est ouvert, quel que soit le signalant ; puis les
  -- plafonds globaux du jour.
  if p_kind = 'product' then
    v_mail := not exists (
      select 1 from moderation.reports as r
      where r.kind = 'product' and r.target_id = p_target_id and r.resolved_at is null
    );
    if v_mail then
      v_mail := sharing.within_limit('report_mail_product', 'all', 'day', c_daily_product_mails);
    end if;
  else
    v_mail := sharing.within_limit('report_mail', 'all', 'day', c_daily_mails);
  end if;
  -- Appel simultané pour la même cible : l'index unique garde le premier, dont l'id est rendu.
  insert into moderation.reports as r (reporter_id, kind, target_id, reported_user_id, snapshot, blocked, mail_wanted)
  values (v_me, p_kind, p_target_id, v_reported, v_snapshot, v_block, v_mail)
  on conflict (reporter_id, kind, target_id) where resolved_at is null do nothing
  returning r.id into v_id;
  if v_id is null then
    select r.id into v_id from moderation.reports as r
    where r.reporter_id = v_me and r.kind = p_kind and r.target_id = p_target_id and r.resolved_at is null;
    if v_block then
      update moderation.reports as r set blocked = true where r.id = v_id and not r.blocked;
    end if;
  end if;

  -- La photo est prise avant le blocage, qui retire l'accès à la liste ou au calendrier. Mêmes effets que block_user.
  if v_block and v_reported is not null and v_reported <> v_me then
    perform sharing.apply_block(v_me, v_reported);
  end if;
  return v_id;
end;
$$;

-- Expéditeur d'une invitation en attente adressée à l'appelant (#173 §2 : « Bloquer {prénom} » depuis une invitation
-- reçue, sans signaler). my_invitations ne peut pas porter cette colonne (son type de retour est figé par
-- 20261114120001, que la CI rejoue). Même contrôle que report_content('invitation') : invitation de liste en attente
-- (son inviter_id), puis invitation de calendrier (son propriétaire). Erreur (P0001) : not_found.
create or replace function public.invitation_sender(p_invitation_id uuid)
returns uuid
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_email text := sharing.confirmed_email((select auth.uid()));
  v_sender uuid;
begin
  select i.inviter_id into v_sender from sharing.list_invitations as i
  where i.id = p_invitation_id and i.invitee_email = v_email
    and i.accepted_at is null and i.declined_at is null and i.revoked_at is null and i.expires_at > now();
  if v_sender is null then
    select c.owner_id into v_sender from menus.invitations as i
    inner join menus.calendars as c on c.id = i.calendar_id
    where i.id = p_invitation_id and i.email = v_email and i.expires_at > now();
  end if;
  if v_sender is null then
    raise exception 'not_found';
  end if;
  return v_sender;
end;
$$;

revoke all on function public.invitation_sender(uuid) from public, anon, authenticated;
grant execute on function public.invitation_sender(uuid) to authenticated;
revoke all on function public.block_user(uuid) from public, anon, authenticated;
revoke all on function public.report_content(text, uuid, boolean) from public, anon, authenticated;
grant execute on function public.block_user(uuid) to authenticated;
grant execute on function public.report_content(text, uuid, boolean) to authenticated;

-- Pour les Edge Functions (clé de service seulement) : vrai si l'e-mail d'invitation ne doit pas partir, parce que le
-- propriétaire de la liste ou du calendrier et le compte qui porte cette adresse se sont bloqués. La réponse faite à
-- l'expéditeur reste celle d'un envoi réussi : il n'apprend pas qu'il est bloqué. p_kind : list ou calendar.
create or replace function public.invitation_mail_muted(p_kind text, p_target_id uuid, p_email text)
returns boolean
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_owner uuid;
begin
  if p_kind = 'list' then
    select l.owner_id into v_owner from public.lists as l where l.id = p_target_id;
  elsif p_kind = 'calendar' then
    select c.owner_id into v_owner from menus.calendars as c where c.id = p_target_id;
  else
    raise exception 'invalid_kind';
  end if;
  return v_owner is not null and exists (
    select 1 from auth.users as u
    where u.email = lower(btrim(coalesce(p_email, ''))) and sharing.blocked_between(v_owner, u.id)
  );
end;
$$;

-- Pour l'Edge Function report-content (clé de service seulement) : le signalement tel que l'équipe le reçoit par
-- e-mail. Jamais d'adresse e-mail : des ids de comptes seulement. already_notified : l'e-mail est déjà parti (signalement
-- renvoyé tel quel par report_content) ; il ne repart pas. mail_wanted : faux au-delà des plafonds globaux, l'e-mail ne
-- part pas. Nul si l'id est inconnu.
-- Le contrat (#173 §4) la nomme moderation.report_mail : elle est dans public parce que PostgREST n'expose pas le
-- schéma moderation (l'Edge Function l'appelle par /rest/v1/rpc), et reste fermée à anon et authenticated.
create or replace function public.report_mail(p_report_id uuid)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select jsonb_build_object(
    'id', r.id,
    'created_at', r.created_at,
    'kind', r.kind,
    'target_id', r.target_id,
    'reporter_id', r.reporter_id,
    'reported_user_id', r.reported_user_id,
    'snapshot', r.snapshot,
    'blocked', r.blocked,
    'reporter_is_review_account', accounts.is_review_account(r.reporter_id),
    'already_notified', r.notified_at is not null,
    'mail_wanted', r.mail_wanted
  )
  from moderation.reports as r
  where r.id = p_report_id;
$$;

-- Après un envoi accepté par le fournisseur : l'e-mail ne repartira plus. Un envoi refusé n'est pas noté, il repart à
-- la reprise du signalement. Deux envois simultanés portent la même clé d'idempotence (Resend : un seul e-mail).
create or replace function public.report_mail_sent(p_report_id uuid)
returns void
language sql
volatile
security definer
set search_path = ''
as $$
  update moderation.reports as r set notified_at = now() where r.id = p_report_id and r.notified_at is null;
$$;

revoke all on function public.invitation_mail_muted(text, uuid, text) from public, anon, authenticated;
revoke all on function public.report_mail(uuid) from public, anon, authenticated;
revoke all on function public.report_mail_sent(uuid) from public, anon, authenticated;
grant execute on function public.invitation_mail_muted(text, uuid, text) to service_role;
grant execute on function public.report_mail(uuid) to service_role;
grant execute on function public.report_mail_sent(uuid) to service_role;

-- 5. Côté équipe (éditeur SQL, rôle postgres) : clore un signalement. removed : contenu retiré (liste supprimée,
-- produit dépublié) ; banned : compte banni ; dismissed : sans suite. Renvoie faux si l'id est inconnu ou déjà clos.
create or replace function moderation.resolve_report(p_id uuid, p_resolution text)
returns boolean
language plpgsql
volatile
set search_path = ''
as $$
begin
  if p_resolution is null or p_resolution not in ('removed', 'banned', 'dismissed') then
    raise exception 'invalid_resolution' using errcode = '22023';
  end if;
  update moderation.reports as r set resolved_at = now(), resolution = p_resolution
  where r.id = p_id and r.resolved_at is null;
  return found;
end;
$$;

revoke all on function moderation.resolve_report(uuid, text) from public, anon, authenticated, service_role;

-- Invitations de liste vivantes adressées à l'appelant (#87), sans celles d'un propriétaire bloqué ou qui a bloqué
-- l'appelant (#173 : invitation muette). Même type de retour qu'en 20261114120001 : le contrôle d'idempotence de la
-- CI rejoue cette migration, dont le « create or replace » échouerait sur un type changé. Pas de colonne inviter_id :
-- « Bloquer » depuis une invitation passe par report_content('invitation', id, true).
create or replace function public.my_invitations()
returns table (id uuid, list_id uuid, list_name text, inviter_name text, role text, expires_at timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_me record;
begin
  select a.user_id, a.email into v_me from sharing.email_account() as a;
  return query
  select i.id, i.list_id, l.name, p.display_name, i.role, i.expires_at
  from sharing.list_invitations as i
  inner join public.lists as l on l.id = i.list_id
  left join public.profiles as p on p.user_id = l.owner_id
  where i.invitee_email = v_me.email
    and i.accepted_at is null and i.declined_at is null and i.revoked_at is null and i.expires_at > now()
    and l.owner_id <> v_me.user_id
    and not exists (select 1 from public.list_members as m where m.list_id = i.list_id and m.user_id = v_me.user_id)
    and not sharing.blocked_between(l.owner_id, v_me.user_id)
  order by i.created_at desc, i.id;
end;
$$;

revoke all on function public.my_invitations() from public, anon, authenticated;
grant execute on function public.my_invitations() to authenticated;

-- Aperçu d'une invitation ouverte par son lien (#87), repris de 20261114120001_list_sharing.sql. Seul ajout (#173) :
-- entre un propriétaire et un compte qui se sont bloqués, l'invitation est « expired », sans nom de liste.
create or replace function public.preview_invitation(p_token text)
returns table (
  status text, invitation_id uuid, list_id uuid, list_name text, inviter_name text, role text,
  email_matches boolean, invited_email_masked text, expires_at timestamptz
)
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  c_hourly_attempts constant integer := 30;
  v_me record;
  v_inv record;
  v_member boolean;
  v_blocked boolean;
begin
  select a.user_id, a.email into v_me from sharing.email_account() as a;
  if not sharing.within_limit('invitation_attempt', v_me.user_id::text, 'hour', c_hourly_attempts) then
    return query select 'rate_limited'::text, null::uuid, null::uuid, null::text, null::text, null::text,
      null::boolean, null::text, null::timestamptz;
    return;
  end if;

  select i.*, l.owner_id, l.name as list_name into v_inv
  from sharing.list_invitations as i inner join public.lists as l on l.id = i.list_id
  where i.token_hash = sharing.token_hash(p_token);
  if v_inv.id is null then
    return query select 'invalid'::text, null::uuid, null::uuid, null::text, null::text, null::text,
      null::boolean, null::text, null::timestamptz;
    return;
  end if;

  v_member := v_inv.owner_id = v_me.user_id
    or exists (select 1 from public.list_members as m where m.list_id = v_inv.list_id and m.user_id = v_me.user_id);
  v_blocked := not v_member and sharing.blocked_between(v_inv.owner_id, v_me.user_id);

  return query select
    case
      when v_member then 'member'
      when v_blocked then 'expired'
      when v_inv.accepted_at is not null then 'used'
      when v_inv.declined_at is not null or v_inv.revoked_at is not null or v_inv.expires_at <= now() then 'expired'
      else 'pending'
    end,
    v_inv.id,
    case when v_member then v_inv.list_id end,
    case when v_member or (v_inv.invitee_email = v_me.email and not v_blocked) then v_inv.list_name end,
    (select p.display_name from public.profiles as p where p.user_id = v_inv.owner_id),
    v_inv.role,
    v_inv.invitee_email = v_me.email,
    sharing.masked_email(v_inv.invitee_email),
    v_inv.expires_at;
end;
$$;

-- Acceptation d'une invitation (#87), reprise de 20261114120001_list_sharing.sql. Seul ajout (#173) : entre le
-- propriétaire de la liste et l'appelant qui se sont bloqués, l'invitation est « expired » (ou « used »).
create or replace function public.accept_invitation(p_token text default null, p_invitation_id uuid default null)
returns table (status text, list_id uuid, role text)
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  c_hourly_attempts constant integer := 30;
  v_me record;
  v_inv record;
  v_role text;
begin
  select a.user_id, a.email into v_me from sharing.email_account() as a;
  if (p_token is null) = (p_invitation_id is null) then
    raise exception 'exactly one of p_token and p_invitation_id' using errcode = '22023';
  end if;
  if not sharing.within_limit('invitation_attempt', v_me.user_id::text, 'hour', c_hourly_attempts) then
    return query select 'rate_limited'::text, null::uuid, null::text;
    return;
  end if;

  select i.*, l.owner_id into v_inv
  from sharing.list_invitations as i inner join public.lists as l on l.id = i.list_id
  where (p_token is not null and i.token_hash = sharing.token_hash(p_token))
     or (p_invitation_id is not null and i.id = p_invitation_id and i.invitee_email = v_me.email)
  for update of i;
  if v_inv.id is null then
    return query select 'invalid'::text, null::uuid, null::text;
    return;
  end if;

  if v_inv.owner_id = v_me.user_id then
    return query select 'member'::text, v_inv.list_id, 'owner'::text;
    return;
  end if;
  select m.role into v_role from public.list_members as m where m.list_id = v_inv.list_id and m.user_id = v_me.user_id;
  -- Invitation close : un membre (celui qui l'a acceptée, ou membre par une autre voie) retrouve sa liste ; les autres
  -- apprennent seulement qu'elle a servi, ou qu'elle n'est plus valable.
  if v_inv.accepted_at is not null or v_inv.declined_at is not null or v_inv.revoked_at is not null
     or v_inv.expires_at <= now() or (v_role is null and sharing.blocked_between(v_inv.owner_id, v_me.user_id)) then
    if v_role is not null then
      return query select 'member'::text, v_inv.list_id, v_role;
    elsif v_inv.accepted_at is not null then
      return query select 'used'::text, null::uuid, null::text;
    else
      return query select 'expired'::text, null::uuid, null::text;
    end if;
    return;
  end if;

  -- Déjà membre par une autre invitation : le rôle le plus élevé des deux est gardé.
  insert into public.list_members as m (list_id, user_id, role, added_by)
  values (v_inv.list_id, v_me.user_id, v_inv.role, v_inv.inviter_id)
  on conflict on constraint list_members_pkey do update
    set role = case when m.role = 'editor' or excluded.role = 'editor' then 'editor' else 'viewer' end
  returning m.role into v_role;

  update sharing.list_invitations as i set accepted_at = now(), accepted_by = v_me.user_id where i.id = v_inv.id;
  return query select 'accepted'::text, v_inv.list_id, v_role;
end;
$$;
