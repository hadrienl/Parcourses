-- Récapitulatif horaire des signalements (#173 §12, décision du 8 décembre 2026).
-- Les signalements ne partent plus un par un depuis l'Edge Function report-content : un seul e-mail par heure au plus,
-- tous types confondus, vers une adresse privée (secret MODERATION_EMAIL_TO des Edge Functions, jamais dans le dépôt).
-- 1. public.moderation_digest / moderation_digest_sent : lecture des signalements à envoyer, puis note de l'envoi
--    (clé de service seulement, pour l'Edge Function moderation-digest).
-- 2. moderation.request_digest : appel de l'Edge Function par pg_net, avec l'URL et le secret partagé rangés dans Vault
--    (moderation_digest_url, moderation_digest_secret), sur le modèle de accounts.request_inactivity_notices.
-- 3. Job pg_cron moderation-hourly.
-- Délai de traitement : au plus une heure avant l'e-mail, l'engagement de 24 h tient. Plus de plafond global
-- d'e-mails : il en part un par heure au plus ; le plafond de 20 signalements par compte et par jour reste.

-- Signalements à envoyer : ouverts, pas encore partis.
create index if not exists reports_unsent_idx on moderation.reports (created_at, id)
where resolved_at is null and notified_at is null;

-- 1. Signalements ouverts pas encore envoyés, les plus anciens d'abord, p_limit au plus (1 à 500) : le reste part
-- l'heure suivante. Jamais d'adresse e-mail : des ids de comptes et la photo. Lecture seule : un envoi refusé n'est
-- pas noté, et le signalement repart au récapitulatif suivant.
-- { reports: [{ id, created_at, kind, target_id, reporter_id, reported_user_id, snapshot, blocked,
--               reporter_is_review_account }] }
create or replace function public.moderation_digest(p_limit integer default 200)
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
  select jsonb_build_object('reports', coalesce(jsonb_agg(jsonb_build_object(
      'id', r.id,
      'created_at', r.created_at,
      'kind', r.kind,
      'target_id', r.target_id,
      'reporter_id', r.reporter_id,
      'reported_user_id', r.reported_user_id,
      'snapshot', r.snapshot,
      'blocked', r.blocked,
      'reporter_is_review_account', accounts.is_review_account(r.reporter_id)
    ) order by r.created_at, r.id), '[]'::jsonb))
  from (
    select x.* from moderation.reports as x
    where x.resolved_at is null and x.notified_at is null
    order by x.created_at, x.id
    limit greatest(1, least(coalesce(p_limit, 200), 500))
  ) as r;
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
select cron.schedule('moderation-hourly', '7 * * * *', 'select moderation.request_digest();');
