-- Rétention des signalements : un an après leur création (#315, décision du 22 décembre 2026).
-- moderation.reports garde qui signale, qui est signalé et une copie du contenu signalé. Un signalement part au bout
-- d'un an, clos ou encore ouvert, envoyé ou non dans un récapitulatif. Copies en base : le lot en attente
-- (moderation.digest_batches.payload), effacé d'ordinaire à la note de l'envoi, et les ids gardés par les lots notés.
-- L'état d'un mot du catalogue (moderation.product_reviews) reste : il ne désigne personne. Les e-mails déjà reçus par
-- l'équipe ne sont pas couverts : ils s'effacent à la main (docs/hosted-supabase.md, « Modération »).

-- Supprime les signalements créés il y a un an ou plus. Rejouable ; renvoie le nombre de signalements supprimés.
-- Un lot resté en attente (envoi en panne) qui en contient un est supprimé avec lui : ses signalements plus récents,
-- pas encore notés envoyés, repartent dans un lot neuf à l'heure suivante. Les lots notés partent à 30 jours, ici aussi
-- et non plus seulement à la création du lot suivant. Même verrou que public.moderation_digest : aucun lot ne se fige
-- pendant la purge. Appelée par pg_cron sous le rôle postgres.
create or replace function moderation.purge_reports(p_now timestamptz default now())
returns integer
language plpgsql
volatile
set search_path = ''
as $$
declare
  v_deleted integer;
begin
  perform pg_advisory_xact_lock(hashtext('moderation.digest'));
  delete from moderation.digest_batches as b
  where b.sent_at < p_now - interval '30 days'
    or (b.sent_at is null and exists (
      select 1 from jsonb_array_elements(b.payload -> 'reports') as e
      where (e ->> 'created_at')::timestamptz <= p_now - interval '1 year'
    ));
  delete from moderation.reports as r where r.created_at <= p_now - interval '1 year';
  get diagnostics v_deleted = row_count;
  return v_deleted;
end;
$$;

revoke all on function moderation.purge_reports(timestamptz) from public, anon, authenticated, service_role;

-- Une fois par nuit, à 04:57 UTC, hors des minutes des autres jobs. cron.schedule remplace un job du même nom :
-- idempotent.
select cron.schedule('moderation-reports-purge', '57 4 * * *', 'select moderation.purge_reports()');
