-- Rayon choisi à la main (#186) : colonnes et droits, vote de l'appelant, « Autres » en abstention à la publication.
begin;
\ir 00_helpers.psql
select plan(59);

select tests.create_user('alice186@test.local') as alice \gset
select tests.create_user('bob186@test.local') as bob \gset
select tests.create_user('carol186@test.local') as carol \gset
select tests.create_user('dave186@test.local') as dave \gset
select tests.create_user(null, true) as yann \gset

create function tests.c186_published(p_norm text) returns boolean
language sql security definer set search_path = '' as $$
  select coalesce((select p.published_at is not null from public.products as p where p.normalized_name = p_norm), false)
$$;
create function tests.c186_vote(p_norm text, p_user uuid) returns text
language sql security definer set search_path = '' as $$
  select k.slug
  from catalog.product_claims as c
  join public.products as p on p.id = c.product_id
  join public.categories as k on k.id = c.category_id
  where p.normalized_name = p_norm and c.user_id = p_user
$$;
create function tests.c186_used(p_user uuid) returns integer
language sql security definer set search_path = '' as $$
  select coalesce(sum(p.created), 0)::integer from catalog.product_creations as p where p.user_id = p_user
$$;
grant execute on function tests.c186_published(text), tests.c186_vote(text, uuid), tests.c186_used(uuid) to authenticated;

-- 1. Colonnes : facultatives, écrites par les clients, fermées à anon. Fonction du déclencheur fermée.
select col_is_null('public', 'list_items', 'chosen_category_slug', 'rayon choisi facultatif');
select col_is_null('public', 'list_items', 'chosen_category_at', 'heure du choix facultative');
select ok(has_column_privilege('authenticated', 'public.list_items', c, 'INSERT')
          and has_column_privilege('authenticated', 'public.list_items', c, 'UPDATE')
          and has_column_privilege('authenticated', 'public.list_items', c, 'SELECT'), c || ' ouverte aux comptes')
from unnest(array['chosen_category_slug', 'chosen_category_at']) as c;
select ok(not has_function_privilege('authenticated', f, 'EXECUTE') and not has_function_privilege('anon', f, 'EXECUTE'), f || ' fermée aux clients')
from unnest(array['catalog.vote_chosen_category()', 'catalog.clamp_chosen_category_at()', 'catalog.clear_renamed_choice()']) as f;

-- Liste d'Alice, partagée : Bob éditeur, Carol lectrice ; Dave étranger.
insert into public.lists (id, owner_id, name) values ('00000000-0000-0000-0000-0000000186a0', :'alice', 'Courses');
insert into public.list_members (list_id, user_id, role) values
  ('00000000-0000-0000-0000-0000000186a0', :'bob', 'editor'),
  ('00000000-0000-0000-0000-0000000186a0', :'carol', 'viewer');

-- 2. Écriture d'une ancienne app : sans les colonnes, elles restent nulles.
select tests.authenticate_as(:'alice');
insert into public.list_items (id, list_id, label) values
  ('00000000-0000-0000-0000-0000000186a1', '00000000-0000-0000-0000-0000000186a0', 'Attrape-mouches');
select results_eq($$ select chosen_category_slug, chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186a1' $$,
                  $$ values (null::text, null::timestamptz) $$, 'ancienne app : aucun choix');

-- 3. Droits : ceux de l'article.
select tests.authenticate_as(:'bob');
update public.list_items set chosen_category_slug = 'household', chosen_category_at = '2026-12-20T10:00:00Z'
where id = '00000000-0000-0000-0000-0000000186a1';
select tests.authenticate_as(:'alice');
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186a1'), 'household',
          'choix de l''éditeur lu par la propriétaire');
select is((select updated_by from public.list_items where id = '00000000-0000-0000-0000-0000000186a1'), :'bob'::uuid,
          'le choix compte comme une modification');
select tests.authenticate_as(:'carol');
update public.list_items set chosen_category_slug = 'pets' where id = '00000000-0000-0000-0000-0000000186a1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186a1'), 'household',
          'lectrice : elle voit le choix, ne le change pas');
select tests.authenticate_as(:'dave');
update public.list_items set chosen_category_slug = 'pets' where id = '00000000-0000-0000-0000-0000000186a1';
select is_empty($$ select 1 from public.list_items where id = '00000000-0000-0000-0000-0000000186a1' $$, 'étranger : article invisible');
select tests.authenticate_as(:'alice');
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186a1'), 'household',
          'étranger : choix intact');
select throws_ok($$ update public.list_items set chosen_category_slug = 'bio' where id = '00000000-0000-0000-0000-0000000186a1' $$,
                 '23514', null, 'bio refusé : il dépend du magasin');
select throws_ok($$ update public.list_items set chosen_category_slug = 'inconnu' where id = '00000000-0000-0000-0000-0000000186a1' $$,
                 '23503', null, 'rayon inconnu refusé');
-- Ancienne app : une quantité ou une coche n'efface pas le choix.
update public.list_items set quantity = '2', checked_at = now() where id = '00000000-0000-0000-0000-0000000186a1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186a1'), 'household',
          'ancienne app : une autre modification garde le choix');
select lives_ok($$ update public.list_items set chosen_category_slug = null, chosen_category_at = null
                   where id = '00000000-0000-0000-0000-0000000186a1' $$, 'choix effaçable (renommage)');

-- 4. Vote : la revendication de l'appelant suit son choix, jamais celle d'un autre, sans quota.
select id as glue from public.resolve_products('[{"name": "Attrape-mouches", "category_slug": "other"}]') \gset
select tests.authenticate_as(:'bob');
select id as glue_bob from public.resolve_products('[{"name": "Attrape-mouches", "category_slug": "other"}]') \gset
select is(:'glue_bob'::uuid, :'glue'::uuid, 'même produit pour les deux comptes');
select tests.authenticate_as(:'alice');
select tests.c186_used(:'alice') as used_before \gset
update public.list_items set product_id = :'glue' where id = '00000000-0000-0000-0000-0000000186a1';
select is(tests.c186_vote('attrape-mouches', :'alice'), 'other', 'produit sans choix : vote inchangé');
update public.list_items set chosen_category_slug = 'household', chosen_category_at = now()
where id = '00000000-0000-0000-0000-0000000186a1';
select is(tests.c186_vote('attrape-mouches', :'alice'), 'household', 'choix après la résolution : le vote suit');
select is(tests.c186_vote('attrape-mouches', :'bob'), 'other', 'le vote d''un autre compte ne bouge pas');
select is(tests.c186_used(:'alice'), :used_before, 'aucun quota consommé');
update public.list_items set chosen_category_slug = null, chosen_category_at = null
where id = '00000000-0000-0000-0000-0000000186a1';
select is(tests.c186_vote('attrape-mouches', :'alice'), 'household', 'choix effacé : dernier vote gardé');

-- Produit posé après le choix.
update public.list_items set product_id = null, chosen_category_slug = 'pets' where id = '00000000-0000-0000-0000-0000000186a1';
select is(tests.c186_vote('attrape-mouches', :'alice'), 'household', 'choix sans produit : aucun vote');
update public.list_items set product_id = :'glue' where id = '00000000-0000-0000-0000-0000000186a1';
select is(tests.c186_vote('attrape-mouches', :'alice'), 'pets', 'produit posé après le choix : le vote suit');

-- Article arrivé en une seule insertion, déjà résolu et rangé (hors ligne).
select tests.authenticate_as(:'bob');
insert into public.list_items (id, list_id, label, product_id, chosen_category_slug, chosen_category_at) values
  ('00000000-0000-0000-0000-0000000186a2', '00000000-0000-0000-0000-0000000186a0', 'Attrape-mouches', :'glue', 'household', now());
select is(tests.c186_vote('attrape-mouches', :'bob'), 'household', 'insertion complète : le vote suit');

-- Compte sans revendication : rien n'est créé.
select tests.clear_authentication();
insert into public.lists (id, owner_id, name) values ('00000000-0000-0000-0000-0000000186d0', :'dave', 'Dave');
select tests.authenticate_as(:'dave');
insert into public.list_items (list_id, label, product_id, chosen_category_slug) values
  ('00000000-0000-0000-0000-0000000186d0', 'Attrape-mouches', :'glue', 'pets');
select is(tests.c186_vote('attrape-mouches', :'dave'), null, 'sans revendication : aucun vote créé');

-- 5. Publication : « other » est une abstention. Trois « other » : privé, même la nuit.
select tests.authenticate_as(:'alice');
select id as wick from public.resolve_products('[{"name": "Goupillon", "category_slug": "other"}]') \gset
insert into public.list_items (id, list_id, label, product_id) values
  ('00000000-0000-0000-0000-0000000186a3', '00000000-0000-0000-0000-0000000186a0', 'Goupillon', :'wick');
select tests.authenticate_as(:'bob');
select * from public.resolve_products('[{"name": "Goupillon", "category_slug": "other"}]');
select tests.authenticate_as(:'carol');
select results_eq($$ select id is not null, category_slug from public.resolve_products('[{"name": "Goupillon", "category_slug": "other"}]') $$,
                  $$ values (true, 'other') $$, 'troisième « other » : réponse habituelle');
select ok(not tests.c186_published('goupillon'), 'trois « other » : privé');
select tests.clear_authentication();
select catalog.publish_matured();
select ok(not tests.c186_published('goupillon'), 'trois « other » : privé après la nuit aussi');
select is((select count(*)::int from catalog.product_claims where product_id = :'wick'), 3, 'revendications gardées');

-- Un seul compte range le mot : publié la nuit suivante, dans son rayon.
select tests.authenticate_as(:'alice');
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = now() where id = '00000000-0000-0000-0000-0000000186a3';
select ok(not tests.c186_published('goupillon'), 'le choix ne publie pas lui-même');
select tests.clear_authentication();
select catalog.publish_matured();
select results_eq($$ select k.slug from public.products as p join public.categories as k on k.id = p.category_id
                     where p.normalized_name = 'goupillon' and p.published_at is not null $$,
                  $$ values ('baby') $$, 'un vote utile sur trois : publié dans son rayon');
select tests.authenticate_as(:'alice');
select lives_ok($$ update public.list_items set chosen_category_slug = 'household' where id = '00000000-0000-0000-0000-0000000186a3' $$,
                'choix après la publication : accepté pour soi');
select results_eq($$ select k.slug from public.products as p join public.categories as k on k.id = p.category_id where p.normalized_name = 'goupillon' $$,
                  $$ values ('baby') $$, 'produit publié : son rayon ne change pas');

-- Vote utile déjà présent quand le troisième compte arrive : publié aussitôt ; « other » majoritaire ne gagne pas.
select * from public.resolve_products('[{"name": "Cure-pipes", "category_slug": "household"}]');
select tests.authenticate_as(:'bob');
select * from public.resolve_products('[{"name": "Cure-pipes", "category_slug": "other"}]');
select tests.authenticate_as(:'dave');
select results_eq($$ select category_slug from public.resolve_products('[{"name": "Cure-pipes", "category_slug": "other"}]') $$,
                  $$ values ('household') $$, 'deux « other », un « household » : publié en « household »');

-- Le vote d'un compte récent ne suffit pas : il ne compte pas encore.
select tests.authenticate_as(:'alice');
select * from public.resolve_products('[{"name": "Terreau", "category_slug": "other"}]');
select tests.authenticate_as(:'bob');
select * from public.resolve_products('[{"name": "Terreau", "category_slug": "other"}]');
select tests.authenticate_as(:'dave');
select * from public.resolve_products('[{"name": "Terreau", "category_slug": "other"}]');
select tests.authenticate_as(:'yann');
select * from public.resolve_products('[{"name": "Terreau", "category_slug": "household"}]');
select tests.clear_authentication();
select catalog.publish_matured();
select ok(not tests.c186_published('terreau'), 'seul vote utile d''un compte récent : privé');

-- Ancienne app qui renomme un article rangé : elle n'envoie pas le choix. Même mot : il reste. Autre mot : il est effacé,
-- et le vote pour le nouveau mot est le rayon affiché chez elle.
select tests.authenticate_as(:'alice');
insert into public.list_items (id, list_id, label, chosen_category_slug, chosen_category_at) values
  ('00000000-0000-0000-0000-0000000186b1', '00000000-0000-0000-0000-0000000186a0', 'Rince-bouteille', 'household', '2026-12-20T10:00:00Z');
update public.list_items set label = 'Rince-bouteilles' where id = '00000000-0000-0000-0000-0000000186b1';
select results_eq($$ select chosen_category_slug, chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b1' $$,
                  $$ values ('household', '2026-12-20T10:00:00Z'::timestamptz) $$, 'ancienne app, même mot : choix gardé');
update public.list_items set label = 'Tomme basque', product_id = null where id = '00000000-0000-0000-0000-0000000186b1';
select results_eq($$ select chosen_category_slug, chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b1' $$,
                  $$ values (null::text, null::timestamptz) $$, 'ancienne app, autre mot : choix effacé');
select id as tomme from public.resolve_products('[{"name": "Tomme basque", "category_slug": "cheese"}]') \gset
update public.list_items set product_id = :'tomme' where id = '00000000-0000-0000-0000-0000000186b1';
select is(tests.c186_vote('tomme basque', :'alice'), 'cheese', 'ancienne app : le vote est le rayon affiché, pas l''ancien choix');

-- Ancienne app en ligne : le produit du nouveau mot, résolu avant l'envoi, part avec le libellé.
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = '2026-12-20T10:00:00Z' where id = '00000000-0000-0000-0000-0000000186b1';
select id as raclette from public.resolve_products('[{"name": "Raclette fumée", "category_slug": "cheese"}]') \gset
update public.list_items set label = 'Raclette fumée', product_id = :'raclette' where id = '00000000-0000-0000-0000-0000000186b1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b1'), null, 'ancienne app, autre mot déjà résolu : choix effacé');
select is(tests.c186_vote('raclette fumee', :'alice'), 'cheese', 'et son vote ne prend pas l''ancien choix');

-- Même mot au pluriel et produit résolu, envoyés ensemble par une nouvelle app : le choix reste.
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = '2026-12-20T10:00:00Z', product_id = null where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set label = 'Raclettes fumées', product_id = :'raclette' where id = '00000000-0000-0000-0000-0000000186b1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b1'), 'baby', 'même mot et produit ensemble : choix gardé');

-- Toujours le même mot : x final et ponctuation avec le produit ; libellé envoyé seul, jamais regardé.
update public.list_items set label = 'Tuyau', product_id = null, chosen_category_slug = null, chosen_category_at = null where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set chosen_category_slug = 'baby' where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set label = 'Tuyaux', product_id = :'raclette' where id = '00000000-0000-0000-0000-0000000186b1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b1'), 'baby', 'x final : choix gardé');
update public.list_items set label = 'Attrape mouches', product_id = null, chosen_category_slug = null, chosen_category_at = null where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set chosen_category_slug = 'baby' where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set label = 'Attrape-mouches !', product_id = :'raclette' where id = '00000000-0000-0000-0000-0000000186b1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b1'), 'baby', 'ponctuation : choix gardé');
update public.list_items set label = 'Pain épices' where id = '00000000-0000-0000-0000-0000000186b1';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b1'), 'baby', 'libellé seul : choix gardé');

-- Nouvelle app : le choix envoyé avec le libellé vaut pour le nouveau mot, même rayon compris ; vidé, il part.
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = '2026-12-20T10:00:00Z' where id = '00000000-0000-0000-0000-0000000186b1';
update public.list_items set label = 'Nigelle', product_id = null, chosen_category_slug = 'baby', chosen_category_at = '2026-12-21T10:00:00Z'
where id = '00000000-0000-0000-0000-0000000186b1';
select results_eq($$ select chosen_category_slug, chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b1' $$,
                  $$ values ('baby', '2026-12-21T10:00:00Z'::timestamptz) $$, 'nouvelle app, autre mot et même rayon choisi : gardé');
update public.list_items set label = 'Terreau', chosen_category_slug = null, chosen_category_at = null where id = '00000000-0000-0000-0000-0000000186b1';
select results_eq($$ select chosen_category_slug, chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b1' $$,
                  $$ values (null::text, null::timestamptz) $$, 'nouvelle app, autre mot sans choix : vidé');

-- Produit posé par un autre membre que l'auteur du choix : c'est le membre qui vote.
select tests.authenticate_as(:'bob');
select id as rince from public.resolve_products('[{"name": "Rince-biberons", "category_slug": "other"}]') \gset
insert into public.list_items (id, list_id, label) values
  ('00000000-0000-0000-0000-0000000186b2', '00000000-0000-0000-0000-0000000186a0', 'Rince-biberons');
select tests.authenticate_as(:'alice');
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = '2026-12-20T10:00:00Z' where id = '00000000-0000-0000-0000-0000000186b2';
select tests.authenticate_as(:'bob');
update public.list_items set product_id = :'rince' where id = '00000000-0000-0000-0000-0000000186b2';
select is(tests.c186_vote('rince-biberons', :'bob'), 'baby', 'produit posé par un autre membre : son vote suit le choix');
select is(tests.c186_vote('rince-biberons', :'alice'), null, 'l''auteur du choix, sans revendication, ne vote pas');

-- « Autres » choisi exprès après un vote utile : retour à l'abstention.
update public.list_items set chosen_category_slug = 'other' where id = '00000000-0000-0000-0000-0000000186b2';
select is(tests.c186_vote('rince-biberons', :'bob'), 'other', '« Autres » choisi exprès : abstention');

-- Heure d'une horloge en avance ramenée à celle du serveur ; heure passée ou nulle gardée.
update public.list_items set chosen_category_slug = 'baby', chosen_category_at = '2999-01-01T00:00:00Z' where id = '00000000-0000-0000-0000-0000000186b2';
select is((select chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b2'), now(), 'heure future ramenée à maintenant');
insert into public.list_items (id, list_id, label, chosen_category_slug, chosen_category_at) values
  ('00000000-0000-0000-0000-0000000186b3', '00000000-0000-0000-0000-0000000186a0', 'Nigelle', 'baby', '2999-01-01T00:00:00Z');
select is((select chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b3'), now(), 'à l''insertion aussi');
update public.list_items set chosen_category_at = '2026-12-20T10:00:00Z' where id = '00000000-0000-0000-0000-0000000186b3';
select is((select chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b3'), '2026-12-20T10:00:00Z'::timestamptz, 'heure passée gardée');
update public.list_items set chosen_category_slug = null, chosen_category_at = null where id = '00000000-0000-0000-0000-0000000186b3';
select is((select chosen_category_at from public.list_items where id = '00000000-0000-0000-0000-0000000186b3'), null, 'choix retiré : aucune heure');

-- Catégorie renommée : les articles suivent.
select tests.clear_authentication();
update public.categories set slug = 'bebe' where slug = 'baby';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b2'), 'bebe', 'slug renommé : le choix suit');

-- Compte supprimé : le choix fait dans la liste d'un autre reste, ses votes partent.
delete from auth.users where id = :'bob';
select is((select chosen_category_slug from public.list_items where id = '00000000-0000-0000-0000-0000000186b2'), 'bebe', 'compte supprimé : le choix reste dans la liste partagée');
select is(tests.c186_vote('rince-biberons', :'bob'), null, 'compte supprimé : son vote part');

-- Rayon choisi parmi les votes des comptes établis seulement : deux comptes récents ne l'imposent pas.
select tests.clear_authentication();
select tests.create_user('erin186@test.local') as erin \gset
select tests.create_user('frank186@test.local') as frank \gset
select tests.create_user(null, true) as zoe \gset
select tests.authenticate_as(:'yann');
select * from public.resolve_products('[{"name": "Bidule", "category_slug": "pets"}]');
select tests.authenticate_as(:'zoe');
select * from public.resolve_products('[{"name": "Bidule", "category_slug": "pets"}]');
select tests.authenticate_as(:'alice');
select * from public.resolve_products('[{"name": "Bidule", "category_slug": "household"}]');
select tests.authenticate_as(:'erin');
select * from public.resolve_products('[{"name": "Bidule", "category_slug": "other"}]');
select tests.authenticate_as(:'frank');
select results_eq($$ select category_slug from public.resolve_products('[{"name": "Bidule", "category_slug": "other"}]') $$,
                  $$ values ('household') $$, 'deux votes récents ne choisissent pas le rayon');

select * from finish();
rollback;
