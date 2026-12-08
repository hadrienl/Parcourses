-- Quarantaine des mots du catalogue signalés et récapitulatif horaire des signalements (#173 §12, décisions du
-- 8 décembre 2026).
-- 0. Quarantaine : moderation.product_reviews, moderation.approval_tokens, review_product (appelée par
--    report_content), ban_product et ban_expired, RPC moderation_preview et approve_product de la page /moderation/.
-- Les signalements ne partent plus un par un depuis l'Edge Function report-content : un seul e-mail par heure au plus,
-- tous types confondus, vers une adresse privée (secret MODERATION_EMAIL_TO des Edge Functions, jamais dans le dépôt).
-- 1. public.moderation_digest / moderation_digest_sent : signalements à envoyer, avec un jeton d'approbation par mot
--    en quarantaine, puis note de l'envoi (clé de service seulement, pour l'Edge Function moderation-digest).
-- 2. moderation.request_digest : appel de l'Edge Function par pg_net, avec l'URL et le secret partagé rangés dans Vault
--    (moderation_digest_url, moderation_digest_secret), sur le modèle de accounts.request_inactivity_notices.
-- 3. Job pg_cron moderation-hourly : bannissement des quarantaines échues, puis récapitulatif.
-- Délai de traitement : au plus une heure avant l'e-mail, l'engagement de 24 h tient. Plus de plafond global
-- d'e-mails : il en part un par heure au plus ; le plafond de 20 signalements par compte et par jour reste.

-- Signalements à envoyer : ouverts, pas encore partis.
create index if not exists reports_unsent_idx on moderation.reports (created_at, id)
where resolved_at is null and notified_at is null;

-- 0. Quarantaine des mots du catalogue signalés (#173 §12). Un mot signalé est masqué pour tout le monde dès le premier
-- signalement ; l'équipe le réapprouve d'un clic (lien du récapitulatif), sinon il est banni au bout de 30 jours.
-- Les 150 mots du catalogue de départ, relus par l'équipe, sont approuvés d'office : un signalement ne les masque pas
-- (garde contre un compte, anonyme ou non, qui signalerait les mots courants pour vider les suggestions).

-- Nouvelle raison de retrait : reported (quarantaine, puis bannissement). Comme admin, jamais annulée par
-- catalog.restore_unblocked ; seule moderation.approve_product la lève.
alter table catalog.product_unpublications drop constraint if exists product_unpublications_reason_check;
alter table catalog.product_unpublications add constraint product_unpublications_reason_check
check (reason in ('admin', 'blocked_term', 'reported'));

-- État d'un mot signalé. quarantined : masqué, en attente (quarantined_at) ; approved : réapprouvé par l'équipe ou
-- mot du catalogue de départ, les signalements suivants sont ignorés ; banned : quarantaine échue ou bannissement
-- manuel, le mot ne sera plus jamais publié (sa ligne de catalog.product_unpublications reste).
create table if not exists moderation.product_reviews (
  product_id      uuid primary key references public.products (id) on delete cascade,
  status          text not null check (status in ('quarantined', 'approved', 'banned')),
  quarantined_at  timestamptz,
  decided_at      timestamptz,
  check ((status = 'quarantined') = (decided_at is null)),
  check (status <> 'quarantined' or quarantined_at is not null)
);
create index if not exists product_reviews_quarantined_idx on moderation.product_reviews (quarantined_at)
where status = 'quarantined';

-- Jetons d'approbation : 32 octets aléatoires, envoyés une seule fois dans le récapitulatif, gardés ici sous leur
-- empreinte SHA-256. Un jeton vaut pour un seul mot, jusqu'à la fin de sa quarantaine (quarantined_at + 30 jours).
-- Un mot présent dans deux récapitulatifs a deux jetons valides. Gardés après l'approbation (un second clic dit « déjà
-- réapprouvé »), supprimés à leur expiration.
create table if not exists moderation.approval_tokens (
  token_hash  bytea primary key,
  product_id  uuid not null references moderation.product_reviews (product_id) on delete cascade,
  expires_at  timestamptz not null
);
create index if not exists approval_tokens_product_idx on moderation.approval_tokens (product_id);
create index if not exists approval_tokens_expires_idx on moderation.approval_tokens (expires_at);

revoke all on moderation.product_reviews, moderation.approval_tokens from public, anon, authenticated;
alter table moderation.product_reviews enable row level security;
alter table moderation.approval_tokens enable row level security;

-- Vrai si la forme normalisée est celle d'un mot du catalogue de départ.
create or replace function moderation.is_starter(p_normalized_name text)
returns boolean
language sql
stable
set search_path = ''
as $$
  select exists (
    select 1 from jsonb_array_elements(catalog.starter_catalog()) as e
    where public.normalize_label(e ->> 'label') = p_normalized_name
  );
$$;

-- Appelée par report_content pour un produit signalé, après les contrôles : rend l'état du mot. Premier signalement
-- d'un mot publié : quarantaine (dépublié, raison reported). Mot du catalogue de départ : approuvé d'office. Sinon
-- l'état existant, inchangé. Verrous : le produit, puis son état (même ordre que approve_product). Nul si le produit
-- est inconnu, ou ni publié ni suivi.
create or replace function moderation.review_product(p_product_id uuid)
returns text
language plpgsql
volatile
set search_path = ''
as $$
declare
  v_norm text;
  v_published boolean;
  v_status text;
begin
  select p.normalized_name, p.published_at is not null into v_norm, v_published
  from public.products as p
  where p.id = p_product_id
  for no key update;
  if not found then
    return null;
  end if;
  select r.status into v_status from moderation.product_reviews as r where r.product_id = p_product_id for update;
  if v_status is not null then
    return v_status;
  end if;
  if moderation.is_starter(v_norm) then
    insert into moderation.product_reviews (product_id, status, decided_at) values (p_product_id, 'approved', now());
    return 'approved';
  end if;
  if not v_published or not catalog.unpublish_product(p_product_id, 'reported') then
    return null;
  end if;
  insert into moderation.product_reviews (product_id, status, quarantined_at) values (p_product_id, 'quarantined', now());
  return 'quarantined';
end;
$$;

-- Bannit un mot en quarantaine : il reste retiré pour toujours, ses signalements ouverts sont clos (removed), ses
-- jetons supprimés. Pour l'équipe (éditeur SQL), sans attendre les 30 jours, et pour ban_expired. Faux si le mot n'est
-- pas en quarantaine.
create or replace function moderation.ban_product(p_product_id uuid)
returns boolean
language plpgsql
volatile
set search_path = ''
as $$
begin
  update moderation.product_reviews as r set status = 'banned', decided_at = now()
  where r.product_id = p_product_id and r.status = 'quarantined';
  if not found then
    return false;
  end if;
  update moderation.reports as r set resolved_at = now(), resolution = 'removed'
  where r.kind = 'product' and r.target_id = p_product_id and r.resolved_at is null;
  delete from moderation.approval_tokens as t where t.product_id = p_product_id;
  return true;
end;
$$;

-- Job horaire : bannit les mots en quarantaine depuis plus de 30 jours, puis supprime les jetons expirés. Rejouable.
-- Renvoie le nombre de mots bannis.
create or replace function moderation.ban_expired(p_now timestamptz default now())
returns integer
language plpgsql
volatile
set search_path = ''
as $$
declare
  v_id uuid;
  v_count integer := 0;
begin
  for v_id in
    select r.product_id from moderation.product_reviews as r
    where r.status = 'quarantined' and r.quarantined_at <= p_now - interval '30 days'
    order by r.product_id
  loop
    if moderation.ban_product(v_id) then
      v_count := v_count + 1;
    end if;
  end loop;
  delete from moderation.approval_tokens as t where t.expires_at <= p_now;
  return v_count;
end;
$$;

revoke all on function moderation.is_starter(text) from public, anon, authenticated, service_role;
revoke all on function moderation.review_product(uuid) from public, anon, authenticated, service_role;
revoke all on function moderation.ban_product(uuid) from public, anon, authenticated, service_role;
revoke all on function moderation.ban_expired(timestamptz) from public, anon, authenticated, service_role;

-- Page /moderation/ du site (jeton dans le fragment de l'URL). Ouvertes à anon : la page n'a que la clé publishable.
-- Le jeton, 256 bits aléatoires, est le seul accès. { name, status } ; erreur not_found (P0001) si le jeton est
-- inconnu ou expiré.
-- Lecture seule : un préchargement de la page (client de messagerie, antivirus) ne change rien.
create or replace function public.moderation_preview(p_token text)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_result jsonb;
begin
  select jsonb_build_object('name', coalesce(u.published_name, p.name), 'status', r.status) into v_result
  from moderation.approval_tokens as t
  inner join moderation.product_reviews as r on r.product_id = t.product_id
  inner join public.products as p on p.id = t.product_id
  left join catalog.product_unpublications as u on u.product_id = t.product_id
  where t.token_hash = sharing.token_hash(p_token) and t.expires_at > now();
  if v_result is null then
    raise exception 'not_found';
  end if;
  return v_result;
end;
$$;

-- Le bouton « Réapprouver » de la page. Mot en quarantaine : republié sous son libellé d'avant (nouvelle date de
-- publication : le catalogue incrémental des apps le relit, et sa ligne de retrait disparaît), état approved, ses
-- signalements ouverts clos (dismissed). Les signalements suivants sont ignorés. Déjà approuvé ou banni : rien ne
-- change. { name, status } ; erreur not_found (P0001) si le jeton est inconnu ou expiré.
create or replace function public.approve_product(p_token text)
returns jsonb
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_product uuid;
  v_status text;
  v_name text;
begin
  select t.product_id into v_product from moderation.approval_tokens as t
  where t.token_hash = sharing.token_hash(p_token) and t.expires_at > now();
  if v_product is null then
    raise exception 'not_found';
  end if;
  perform 1 from public.products as p where p.id = v_product for no key update;
  select r.status into v_status from moderation.product_reviews as r where r.product_id = v_product for update;
  if v_status = 'quarantined' then
    delete from catalog.product_unpublications as u
    where u.product_id = v_product and u.reason = 'reported'
    returning u.published_name into v_name;
    -- Sans ligne reported (retiré entre-temps par un administrateur), le mot reste retiré.
    if v_name is not null then
      update public.products as p set published_at = now(), name = v_name where p.id = v_product;
      delete from catalog.product_claims as c where c.product_id = v_product;
    end if;
    update moderation.product_reviews as r set status = 'approved', decided_at = now() where r.product_id = v_product;
    update moderation.reports as r set resolved_at = now(), resolution = 'dismissed'
    where r.kind = 'product' and r.target_id = v_product and r.resolved_at is null;
  end if;
  return public.moderation_preview(p_token);
end;
$$;

revoke all on function public.moderation_preview(text) from public;
revoke all on function public.approve_product(text) from public;
grant execute on function public.moderation_preview(text) to anon, authenticated, service_role;
grant execute on function public.approve_product(text) to anon, authenticated, service_role;

-- 1. Signalements ouverts pas encore envoyés, les plus anciens d'abord, p_limit au plus (1 à 500) : le reste part
-- l'heure suivante. Jamais d'adresse e-mail : des ids de comptes et la photo. Pour chaque mot en quarantaine parmi
-- eux, un jeton d'approbation neuf (seule son empreinte est gardée) : un envoi refusé laisse des jetons jamais vus, qui
-- expirent avec la quarantaine. Un envoi refusé n'est pas noté : les signalements repartent au récapitulatif suivant.
-- { reports: [{ id, created_at, kind, target_id, reporter_id, reported_user_id, snapshot, blocked,
--               reporter_is_review_account }],
--   products: [{ product_id, name, category_id, reports, quarantined_at, banned_at, token }] }
create or replace function public.moderation_digest(p_limit integer default 200)
returns jsonb
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_reports jsonb;
  v_products jsonb := '[]'::jsonb;
  v_row record;
  v_token text;
begin
  select coalesce(jsonb_agg(jsonb_build_object(
      'id', r.id,
      'created_at', r.created_at,
      'kind', r.kind,
      'target_id', r.target_id,
      'reporter_id', r.reporter_id,
      'reported_user_id', r.reported_user_id,
      'snapshot', r.snapshot,
      'blocked', r.blocked,
      'reporter_is_review_account', accounts.is_review_account(r.reporter_id)
    ) order by r.created_at, r.id), '[]'::jsonb)
    into v_reports
  from (
    select x.* from moderation.reports as x
    where x.resolved_at is null and x.notified_at is null
    order by x.created_at, x.id
    limit greatest(1, least(coalesce(p_limit, 200), 500))
  ) as r;

  for v_row in
    select pr.product_id, pr.quarantined_at, coalesce(u.published_name, p.name) as name, p.category_id, n.reports
    from (
      select (e ->> 'target_id')::uuid as product_id, count(*)::integer as reports
      from jsonb_array_elements(v_reports) as e
      where e ->> 'kind' = 'product'
      group by 1
    ) as n
    inner join moderation.product_reviews as pr on pr.product_id = n.product_id
    inner join public.products as p on p.id = pr.product_id
    left join catalog.product_unpublications as u on u.product_id = pr.product_id
    where pr.status = 'quarantined'
    order by 3, 1
  loop
    v_token := sharing.new_token();
    insert into moderation.approval_tokens (token_hash, product_id, expires_at)
    values (sharing.token_hash(v_token), v_row.product_id, v_row.quarantined_at + interval '30 days');
    v_products := v_products || jsonb_build_object(
      'product_id', v_row.product_id,
      'name', v_row.name,
      'category_id', v_row.category_id,
      'reports', v_row.reports,
      'quarantined_at', v_row.quarantined_at,
      'banned_at', v_row.quarantined_at + interval '30 days',
      'token', v_token
    );
  end loop;
  return jsonb_build_object('reports', v_reports, 'products', v_products);
end;
$$;

-- Après un envoi accepté par le fournisseur : ces signalements ne repartiront plus. Rejouable ; renvoie le nombre de
-- signalements notés par cet appel.
create or replace function public.moderation_digest_sent(p_report_ids uuid[])
returns integer
language plpgsql
volatile
security definer
set search_path = ''
as $$
declare
  v_count integer;
begin
  update moderation.reports as r set notified_at = now()
  where r.id = any (coalesce(p_report_ids, '{}')) and r.notified_at is null;
  get diagnostics v_count = row_count;
  return v_count;
end;
$$;

revoke all on function public.moderation_digest(integer) from public, anon, authenticated;
revoke all on function public.moderation_digest_sent(uuid[]) from public, anon, authenticated;
grant execute on function public.moderation_digest(integer) to service_role;
grant execute on function public.moderation_digest_sent(uuid[]) to service_role;

-- 2. Appelle l'Edge Function moderation-digest, seulement s'il y a un signalement à envoyer. Sans URL ni secret dans
-- Vault (pile locale, CI), rien n'est appelé. pg_net envoie la requête après la validation de la transaction.
-- Renvoie vrai si l'appel est mis en file.
create or replace function moderation.request_digest()
returns boolean
language plpgsql
volatile
set search_path = ''
as $$
declare
  v_url text;
  v_secret text;
begin
  if not exists (
    select 1 from moderation.reports as r where r.resolved_at is null and r.notified_at is null
  ) then
    return false;
  end if;
  select s.decrypted_secret into v_url from vault.decrypted_secrets as s where s.name = 'moderation_digest_url';
  select s.decrypted_secret into v_secret from vault.decrypted_secrets as s where s.name = 'moderation_digest_secret';
  if v_url is null or v_secret is null then
    return false;
  end if;
  perform net.http_post(
    url := v_url,
    body := '{}'::jsonb,
    headers := jsonb_build_object('Authorization', 'Bearer ' || v_secret, 'Content-Type', 'application/json'),
    timeout_milliseconds := 60000
  );
  return true;
end;
$$;

revoke all on function moderation.request_digest() from public, anon, authenticated, service_role;

-- 3. À la minute 7 de chaque heure, hors des minutes des jobs nocturnes. cron.schedule remplace un job du même nom :
-- idempotent.
select cron.schedule(
  'moderation-hourly',
  '7 * * * *',
  'select moderation.ban_expired(); select moderation.request_digest();'
);
