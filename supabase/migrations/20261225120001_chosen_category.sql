-- Rayon choisi à la main pour un article (#186, lot serveur).
-- 1. list_items.chosen_category_slug et chosen_category_at : le choix voyage avec l'article, donc vers les autres
--    appareils et les autres membres de la liste. Nul : rayon automatique, calculé par l'appareil comme avant. Les
--    versions installées des apps n'écrivent ni ne lisent ces colonnes : rien ne change pour elles.
-- 2. Le rayon choisi devient le vote du compte qui écrit l'article, pour ce mot, dans le catalogue commun.
-- 3. « Autres » est une abstention : un mot que personne n'a rangé reste privé, au lieu d'être publié dans « Autres ».
-- Aucune ligne existante n'est modifiée.

-- « bio » est refusé : ce rayon dépend du magasin (#28). chosen_category_at est l'heure de l'appareil au moment du
-- choix : elle ne sert qu'aux apps, pour retenir le choix le plus récent d'un même mot. L'index suit la clé étrangère.
-- Derrière une transaction longue, le verrou exclusif bloquerait aussi les lectures : mieux vaut échouer et
-- recommencer.
set lock_timeout = '5s';
alter table public.list_items
  add column if not exists chosen_category_slug text
    constraint list_items_chosen_category_slug_fkey
    references public.categories (slug) on update cascade on delete set null
    constraint list_items_chosen_category_not_bio check (chosen_category_slug <> 'bio'),
  add column if not exists chosen_category_at timestamptz;
create index if not exists list_items_chosen_category_slug_idx
  on public.list_items (chosen_category_slug) where chosen_category_slug is not null;

-- Une horloge en avance ferait gagner son choix pour toujours, puis de copie en copie : une heure future est ramenée à
-- celle du serveur. Sans erreur : un refus bloquerait la file d'envoi de l'appareil.
create or replace function catalog.clamp_chosen_category_at()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  new.chosen_category_at := now();
  return new;
end;
$$;
revoke all on function catalog.clamp_chosen_category_at() from public, anon, authenticated;

drop trigger if exists list_items_clamp_chosen_category_at on public.list_items;
create trigger list_items_clamp_chosen_category_at
  before insert or update of chosen_category_at on public.list_items
  for each row
  when (new.chosen_category_at > now())
  execute function catalog.clamp_chosen_category_at();

-- Une ancienne app qui renomme un article déjà rangé ignore le choix : il vaudrait pour le nouveau mot, sur les
-- nouvelles apps et dans le vote. Il est donc effacé quand le mot change et que le choix ne change pas dans la même
-- écriture. Toutes les apps envoient product_id (nul, ou déjà résolu) avec le libellé quand le mot change, et le
-- libellé
-- seul pour le même mot : « update of product_id » ne regarde que les colonnes envoyées, quelle que soit leur valeur.
-- Une nouvelle app envoie toujours le choix du nouveau mot, même vide.
-- La comparaison des mots protège un cas rare : même mot renommé et produit résolu, envoyés ensemble. Elle ignore s
-- et x
-- de fin de mot, ponctuation et espaces, que public.normalize_label garde ; restent « d' », quantités et « -aux ».
create or replace function catalog.clear_renamed_choice()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  if regexp_replace(public.normalize_label(new.label), '[sx]\M|[^[:alnum:]]+', '', 'g')
    is distinct from regexp_replace(public.normalize_label(old.label), '[sx]\M|[^[:alnum:]]+', '', 'g')
  then
    new.chosen_category_slug := null;
    new.chosen_category_at := null;
  end if;
  return new;
end;
$$;
revoke all on function catalog.clear_renamed_choice() from public, anon, authenticated;

drop trigger if exists list_items_clear_renamed_choice on public.list_items;
create trigger list_items_clear_renamed_choice
  before update of product_id on public.list_items
  for each row
  when (
    old.chosen_category_slug is not null
    and new.label is distinct from old.label
    and new.chosen_category_slug is not distinct from old.chosen_category_slug
    and new.chosen_category_at is not distinct from old.chosen_category_at
  )
  execute function catalog.clear_renamed_choice();

-- Mêmes colonnes ouvertes que label ou quantity ; la RLS de list_items limite l'écriture au propriétaire et aux
-- éditeurs de la liste. Le select, accordé sur la table, couvre déjà les nouvelles colonnes.
grant insert (chosen_category_slug, chosen_category_at) on public.list_items to authenticated;
grant update (chosen_category_slug, chosen_category_at) on public.list_items to authenticated;

-- Le choix devient le vote de l'appelant, qu'il l'ait fait ou qu'il pose le produit d'un article déjà rangé : sa
-- revendication sur le produit de l'article, et elle seule, prend le rayon choisi. La première catégorie envoyée à
-- resolve_products, souvent « other », n'est donc plus définitive. Sans effet sans session, sans produit ou sans
-- choix, si le compte n'a pas revendiqué le produit, ou si
-- le produit est publié (ses revendications sont supprimées). Rien n'est renvoyé au client ni compté dans les
-- quotas : aucun oracle sur le catalogue. La publication qu'un vote rend possible attend le job nocturne
-- (catalog.publish_matured) : écrire un article ne verrouille aucun produit.
-- SECURITY DEFINER, justifié : les clients n'ont aucun droit sur catalog.product_claims.
create or replace function catalog.vote_chosen_category()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  update catalog.product_claims as c
  set category_id = k.id
  from public.categories as k
  where k.slug = new.chosen_category_slug
    and c.product_id = new.product_id
    and c.user_id = (select auth.uid())
    and c.category_id is distinct from k.id;
  return null;
end;
$$;
revoke all on function catalog.vote_chosen_category() from public, anon, authenticated;

-- À l'insertion aussi : un article créé, résolu et rangé hors ligne arrive en une seule fois.
drop trigger if exists list_items_vote_chosen_category on public.list_items;
create trigger list_items_vote_chosen_category
  after insert or update of chosen_category_slug, product_id on public.list_items
  for each row
  when (new.chosen_category_slug is not null and new.product_id is not null)
  execute function catalog.vote_chosen_category();

-- Publication (#47, #138). Inchangée, sauf (#186) : « other » est une abstention. Le seuil reste de 3 comptes établis
-- qui ont saisi le mot, mais le rayon est le plus voté parmi les autres catégories ; un seul vote utile suffit. Sans
-- vote utile, le produit reste privé, et ses revendications sont gardées pour la nuit où quelqu'un l'aura rangé.
create or replace function catalog.publish_claimed(p_product_ids uuid[])
returns integer
language plpgsql
volatile
set search_path = ''
as $$
declare
  v_product record;
  v_label text;
  v_category smallint;
  v_published integer := 0;
begin
  for v_product in
    select p.id, p.normalized_name
    from public.products as p
    where p.id = any (p_product_ids) and p.published_at is null
      and not exists (select 1 from catalog.product_unpublications as u where u.product_id = p.id)
    order by p.normalized_name
    for no key update
  loop
    continue when not catalog.is_publishable(v_product.normalized_name);
    perform 1 from catalog.product_claims as c where c.product_id = v_product.id order by c.user_id for update;
    continue when (
      select count(*) from catalog.product_claims as c
      where c.product_id = v_product.id and catalog.is_established(c.user_id)
    ) < catalog.min_publish_accounts();

    -- Sans vote utile, aucune ligne : v_category est nul.
    select c.category_id into v_category
    from catalog.product_claims as c
    inner join public.categories as k on k.id = c.category_id
    where c.product_id = v_product.id and k.slug <> 'other' and catalog.is_established(c.user_id)
    group by c.category_id
    order by count(*) desc, c.category_id
    limit 1;
    continue when v_category is null;

    -- Libellé en tête seulement s'il l'est seul, sinon la forme normalisée.
    select case when count(*) filter (where v.n = v.top) = 1
                then max(v.label) filter (where v.n = v.top)
                else left(v_product.normalized_name, 200) end
    into v_label
    from (
      select c.label, count(*) as n, max(count(*)) over () as top
      from catalog.product_claims as c
      where c.product_id = v_product.id and catalog.is_established(c.user_id)
      group by c.label
    ) as v;

    -- Libellé publié : caractères de contrôle et espaces répétés ramenés à un espace.
    update public.products as p
    set published_at = now(),
        name = btrim(regexp_replace(v_label, '[[:cntrl:][:space:]]+', ' ', 'g')),
        category_id = v_category
    where p.id = v_product.id;

    delete from catalog.product_claims as c where c.product_id = v_product.id;
    v_published := v_published + 1;
  end loop;
  return v_published;
end;
$$;

-- Publication nocturne (job catalog-claims-publish, #47, #138). Inchangée, sauf (#186) : un produit sans vote utile
-- n'est pas repris chaque nuit pour rien.
create or replace function catalog.publish_matured()
returns integer
language plpgsql
volatile
set search_path = ''
as $$
begin
  return catalog.publish_claimed(array(
    select c.product_id
    from catalog.product_claims as c
    inner join public.products as p on p.id = c.product_id and p.published_at is null
    left join public.categories as k on k.id = c.category_id
    where catalog.is_publishable(p.normalized_name) and catalog.is_established(c.user_id)
      and not exists (select 1 from catalog.product_unpublications as u where u.product_id = p.id)
    group by c.product_id
    having count(*) >= catalog.min_publish_accounts() and bool_or(k.slug <> 'other')
  ));
end;
$$;

revoke all on function catalog.publish_claimed(uuid[]) from public, anon, authenticated;
revoke all on function catalog.publish_matured() from public, anon, authenticated;

reset lock_timeout;
