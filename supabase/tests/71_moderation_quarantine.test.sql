-- Quarantaine des mots du catalogue signalés (#173 §12) : masqué pour tous au premier signalement, catalogue de départ
-- approuvé d'office, jeton d'approbation (empreinte seule, lié au mot, expiré avec la quarantaine), page de confirmation
-- en lecture seule, réapprobation qui ignore les signalements suivants, bannissement après 30 jours, rejouable.
begin;
\ir 00_helpers.psql
select plan(55);

create or replace function tests.email_user(p_email text, p_name text) returns uuid language plpgsql as $$
declare v_id uuid := tests.create_user(p_email);
begin
  update auth.users set email_confirmed_at = now() where id = v_id;
  insert into public.profiles (user_id, display_name) values (v_id, p_name);
  return v_id;
end;
$$;
grant execute on all functions in schema tests to anon, authenticated;

select tests.email_user('alice@m171.test', 'Alice') as a \gset
select tests.create_user(null, true) as u \gset

insert into public.products (id, name, normalized_name, published_at) values
  ('00000000-0000-4000-8000-0000001710f1', 'Mot 171', 'mot 171', now() - interval '2 days'),
  ('00000000-0000-4000-8000-0000001710f3', 'Autre 171', 'autre 171', now() - interval '2 days');
select id as pommes from public.products where normalized_name = public.normalize_label('Pommes') \gset
\set p1 '00000000-0000-4000-8000-0000001710f1'
\set p3 '00000000-0000-4000-8000-0000001710f3'

-- 1. Droits.
select ok(not has_table_privilege(r, t, 'SELECT,INSERT,UPDATE,DELETE'), t || ' fermée à ' || r)
from unnest(array['anon', 'authenticated']) as r,
     unnest(array['moderation.product_reviews', 'moderation.approval_tokens']) as t;
select ok(has_function_privilege('anon', f, 'EXECUTE') and has_function_privilege('authenticated', f, 'EXECUTE'),
  f || ' : ouverte à la page du site (anon)')
from unnest(array['public.moderation_preview(text)', 'public.approve_product(text)']) as f;
select ok(not has_function_privilege(r, f, 'EXECUTE'), f || ' fermée à ' || r)
from unnest(array['authenticated', 'service_role']) as r,
     unnest(array['moderation.review_product(uuid)', 'moderation.ban_product(uuid)',
                  'moderation.ban_expired(timestamptz)']) as f;
select ok(moderation.is_starter('pommes') and not moderation.is_starter('mot 171'), 'catalogue de départ reconnu');

-- 2. Premier signalement : quarantaine, masqué pour tous.
select tests.authenticate_as(:'a');
select public.report_content('product', :'p1') as r1 \gset
select tests.clear_authentication();
select is((select status from moderation.product_reviews where product_id = :'p1'), 'quarantined', 'en quarantaine');
select ok((select published_at is null from public.products where id = :'p1'), 'dépublié');
select is((select reason from catalog.product_unpublications where product_id = :'p1'), 'reported', 'raison reported');
select ok(exists (select 1 from public.unpublished_products() where id = :'p1'), 'signalé aux apps');
select is((select snapshot ->> 'name' from moderation.reports where id = :'r1'), 'Mot 171', 'photo : libellé publié');
select ok((select resolved_at is null from moderation.reports where id = :'r1'), 'signalement ouvert');

-- Second signalant (compte anonyme) : le mot, déjà retiré, reste signalable.
select tests.authenticate_as(:'u');
select public.report_content('product', :'p1') as r2 \gset
select tests.clear_authentication();
select is((select count(*)::int from moderation.reports where target_id = :'p1' and resolved_at is null), 2,
  'deux signalements ouverts');
select is((select snapshot ->> 'name' from moderation.reports where id = :'r2'), 'Mot 171',
  'photo : libellé d''avant la quarantaine');

-- 3. Catalogue de départ : approuvé d'office, le signalement est ignoré.
select tests.authenticate_as(:'a');
select public.report_content('product', :'pommes') as rs \gset
select tests.clear_authentication();
select ok((select published_at is not null from public.products where id = :'pommes'), 'mot de départ : reste publié');
select is((select status from moderation.product_reviews where product_id = :'pommes'), 'approved',
  'mot de départ : approuvé');
select is((select resolution from moderation.reports where id = :'rs'), 'dismissed', 'signalement clos, ignoré');

-- 4. Récapitulatif : un jeton par mot en quarantaine, gardé sous son empreinte.
select set_config('role', 'service_role', true);
select public.moderation_digest() as digest \gset
reset role;
select is((select (e ->> 'reports')::int from jsonb_array_elements((:'digest'::jsonb) -> 'products') as e
           where e ->> 'product_id' = :'p1'), 2, 'mot regroupé : deux signalements');
select is((select count(*)::int from jsonb_array_elements((:'digest'::jsonb) -> 'products') as e
           where e ->> 'product_id' = :'pommes'), 0, 'mot approuvé : absent du récapitulatif');
select ok(not ((:'digest'::jsonb) -> 'reports' @> jsonb_build_array(jsonb_build_object('id', :'rs'))),
  'signalement ignoré : jamais envoyé');
select e ->> 'token' as tok from jsonb_array_elements((:'digest'::jsonb) -> 'products') as e
where e ->> 'product_id' = :'p1' \gset
select ok(length(:'tok') >= 43, 'jeton de 32 octets');
select ok(exists (select 1 from moderation.approval_tokens where token_hash = sha256(convert_to(:'tok', 'UTF8'))
                  and product_id = :'p1'), 'empreinte SHA-256 gardée, liée au mot');
select ok(not exists (select 1 from moderation.approval_tokens where token_hash = convert_to(:'tok', 'UTF8')),
  'jeton jamais gardé en clair');
select ok((select expires_at = r.quarantined_at + interval '30 days'
           from moderation.approval_tokens as t inner join moderation.product_reviews as r using (product_id)
           where t.token_hash = sha256(convert_to(:'tok', 'UTF8'))), 'expire avec la quarantaine');

-- 5. Page de confirmation : l'aperçu ne change rien.
select tests.authenticate_as_anon();
select is(public.moderation_preview(:'tok'), '{"name": "Mot 171", "status": "quarantined"}'::jsonb, 'aperçu');
select is(public.moderation_preview(:'tok'), '{"name": "Mot 171", "status": "quarantined"}'::jsonb,
  'aperçu rejoué (préchargement) : rien ne change');
select throws_ok($$ select public.moderation_preview('faux') $$, 'P0001', 'not_found', 'jeton inconnu');
select throws_ok($$ select public.approve_product(null) $$, 'P0001', 'not_found', 'jeton nul');
select tests.clear_authentication();
select ok((select published_at is null from public.products where id = :'p1'), 'toujours masqué après l''aperçu');

-- 6. Réapprobation par le bouton.
select tests.authenticate_as_anon();
select is(public.approve_product(:'tok'), '{"name": "Mot 171", "status": "approved"}'::jsonb, 'réapprouvé');
select tests.clear_authentication();
select results_eq(format($$ select name, published_at is not null from public.products where id = %L $$, :'p1'),
  $$ values ('Mot 171'::text, true) $$, 'republié sous son libellé');
select ok(not exists (select 1 from catalog.product_unpublications where product_id = :'p1'), 'ligne de retrait levée');
select is((select count(*)::int from moderation.reports where target_id = :'p1' and resolution = 'dismissed'), 2,
  'signalements du mot clos');
select published_at as approved_at from public.products where id = :'p1' \gset
select tests.authenticate_as_anon();
select is(public.approve_product(:'tok'), '{"name": "Mot 171", "status": "approved"}'::jsonb, 'second clic');
select tests.clear_authentication();
select is((select published_at from public.products where id = :'p1'), :'approved_at'::timestamptz,
  'second clic : rien ne change');

-- Signalements suivants : ignorés.
select tests.authenticate_as(:'u');
select public.report_content('product', :'p1') as r3 \gset
select tests.clear_authentication();
select is((select resolution from moderation.reports where id = :'r3'), 'dismissed', 'mot approuvé : signalement ignoré');
select ok((select published_at is not null from public.products where id = :'p1'), 'mot approuvé : reste publié');

-- 7. Bannissement après 30 jours.
select tests.authenticate_as(:'a');
select public.report_content('product', :'p3') as r4 \gset
select tests.clear_authentication();
update moderation.product_reviews set quarantined_at = now() - interval '31 days' where product_id = :'p3';
select set_config('role', 'service_role', true);
select e ->> 'token' as tok3 from jsonb_array_elements(public.moderation_digest() -> 'products') as e
where e ->> 'product_id' = :'p3' \gset
reset role;
select tests.authenticate_as_anon();
select throws_ok(format('select public.approve_product(%L)', :'tok3'), 'P0001', 'not_found',
  'quarantine échue : jeton expiré');
select tests.clear_authentication();
select is(moderation.ban_expired(), 1, 'un mot banni');
select is(moderation.ban_expired(), 0, 'rejouable : rien de plus');
select is((select status from moderation.product_reviews where product_id = :'p3'), 'banned', 'banni');
select ok((select published_at is null from public.products where id = :'p3'), 'reste dépublié');
select ok(exists (select 1 from catalog.product_unpublications where product_id = :'p3'), 'retrait gardé pour toujours');
select is((select resolution from moderation.reports where id = :'r4'), 'removed', 'signalement clos : retiré');
select ok(not exists (select 1 from moderation.approval_tokens where product_id = :'p3'), 'jetons supprimés');
select ok(not moderation.ban_product(:'p1'), 'un mot approuvé ne se bannit pas ici');

-- Signalé de nouveau, un mot banni ne fait rien de plus.
select tests.authenticate_as(:'u');
select public.report_content('product', :'p3') as r5 \gset
select tests.clear_authentication();
select is((select resolution from moderation.reports where id = :'r5'), 'removed', 'mot banni : signalement clos');

-- 8. Job horaire : bannissement, puis récapitulatif.
select ok(exists (select 1 from cron.job where jobname = 'moderation-hourly'
                  and command like '%moderation.ban_expired()%moderation.request_digest()%'), 'job horaire');

select * from finish();
rollback;
