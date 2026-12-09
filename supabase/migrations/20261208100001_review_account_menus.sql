-- Compte de revue (#149) et menus (#158) : le relecteur doit pouvoir vérifier « Menus » sans connecter d'agent IA.
-- Les recettes ne s'ajoutent que par un agent externe (MCP) : sans données, l'écran resterait vide. La remise à zéro
-- sème donc un calendrier « Menus du foyer », au compte de revue, partagé avec Camille (éditrice), avec quatre
-- recettes réalistes sur les sept jours qui suivent la remise à zéro (l'app affiche sept jours à partir d'aujourd'hui).
-- Chaque recette suit le contrat menu-recipe-v1 (une portion, quantités par portion) et chaque plat a ses parts :
-- « Faire les courses » marche tout de suite sur ces quatre plats.
-- Avant de semer, tout ce que les deux comptes ont dans les menus est effacé : calendriers possédés (plats, courses
-- préparées, invitations et autorisations d'agent en cascade), appartenances à d'autres calendriers, invitations
-- adressées à leurs adresses, autorisations d'agent, journal d'idempotence, et consentements OAuth.

create or replace function accounts.seed_review_menus(p_review uuid, p_partner uuid)
returns void
language plpgsql
volatile
set search_path = ''
set lock_timeout = '5s'
as $$
declare
  v_calendar uuid := gen_random_uuid();
  v_emails text[];
begin
  if p_review is null or p_partner is null then
    raise exception 'review accounts missing' using errcode = 'P0002';
  end if;
  select array_agg(lower(u.email)) into v_emails from auth.users as u where u.id in (p_review, p_partner);

  delete from menus.calendars as c where c.owner_id in (p_review, p_partner);
  delete from menus.members as m where m.user_id in (p_review, p_partner);
  delete from menus.invitations as i where i.email = any(v_emails);
  delete from menus.agent_grants as g where g.user_id in (p_review, p_partner);
  delete from menus.inherited_members as h where h.user_id in (p_review, p_partner);
  delete from menus.requests as r where r.user_id in (p_review, p_partner);
  -- Table du serveur OAuth de Supabase Auth, absente si le serveur OAuth n'a jamais été activé.
  if to_regclass('auth.oauth_consents') is not null then
    execute 'delete from auth.oauth_consents where user_id = any($1)' using array[p_review, p_partner];
  end if;

  insert into menus.calendars (id, owner_id, name) values (v_calendar, p_review, 'Menus du foyer');
  insert into menus.members (calendar_id, user_id, role) values (v_calendar, p_partner, 'editor');

  insert into menus.entries (calendar_id, date, position, servings, recipe)
  select
    v_calendar,
    current_date + d.day_offset,
    0,
    d.servings,
    jsonb_build_object(
      '@context', 'https://schema.org',
      '@type', 'Recipe',
      'name', d.name,
      'description', d.description,
      'recipeYield', jsonb_build_object('@type', 'QuantitativeValue', 'value', 1, 'unitText', 'portion'),
      'recipeIngredient', (
        select jsonb_agg(
          jsonb_build_object('@type', 'PropertyValue', 'name', i.value ->> 0, 'value', (i.value ->> 1)::numeric, 'unitCode', i.value ->> 2)
          order by i.ordinality
        )
        from jsonb_array_elements(d.ingredients) with ordinality as i (value, ordinality)
      ),
      'recipeInstructions', (
        select jsonb_agg(jsonb_build_object('@type', 'HowToStep', 'text', s.step) order by s.ordinality)
        from unnest(d.steps) with ordinality as s (step, ordinality)
      )
    )
  from (
    values
      (
        0, 4::numeric, 'Poulet rôti et pommes de terre au four',
        'Un plat du dimanche, simple et doré.',
        '[["Cuisse de poulet", 1, "C62"], ["Pommes de terre", 250, "GRM"], ["Gousse d''ail", 1, "C62"],
          ["Huile d''olive", 10, "MLT"], ["Thym", 1, "GRM"]]'::jsonb,
        array[
          'Préchauffer le four à 200 °C.',
          'Couper les pommes de terre en quartiers et les mélanger avec l''huile, l''ail écrasé et le thym.',
          'Disposer les cuisses de poulet sur les pommes de terre, saler et poivrer.',
          'Enfourner 45 minutes en arrosant le poulet à mi-cuisson.'
        ]
      ),
      (
        1, 2::numeric, 'Velouté de potiron',
        'Une soupe douce pour les soirs d''hiver.',
        '[["Potiron", 300, "GRM"], ["Pommes de terre", 100, "GRM"], ["Oignon", 0.25, "C62"],
          ["Bouillon de légumes", 250, "MLT"], ["Crème fraîche", 20, "MLT"]]'::jsonb,
        array[
          'Éplucher le potiron, les pommes de terre et l''oignon, puis les couper en morceaux.',
          'Faire revenir l''oignon quelques minutes dans une casserole.',
          'Ajouter les légumes et le bouillon, puis cuire 25 minutes à frémissement.',
          'Mixer, ajouter la crème fraîche, saler et poivrer.'
        ]
      ),
      (
        3, 4::numeric, 'Quiche lorraine',
        'La recette classique, servie avec une salade verte.',
        '[["Pâte brisée", 0.25, "C62"], ["Lardons", 50, "GRM"], ["Œufs", 0.75, "C62"],
          ["Crème fraîche", 50, "MLT"], ["Lait", 25, "MLT"], ["Gruyère râpé", 25, "GRM"]]'::jsonb,
        array[
          'Préchauffer le four à 180 °C et garnir un moule avec la pâte.',
          'Faire dorer les lardons à la poêle, sans matière grasse.',
          'Battre les œufs avec la crème et le lait, puis poivrer.',
          'Répartir les lardons et le gruyère sur la pâte, verser l''appareil et cuire 35 minutes.'
        ]
      ),
      (
        5, 3::numeric, 'Pâtes à la bolognaise',
        'Une sauce mijotée qui plaît à toute la famille.',
        '[["Pâtes", 100, "GRM"], ["Bœuf haché", 100, "GRM"], ["Coulis de tomate", 150, "MLT"],
          ["Oignon", 0.25, "C62"], ["Carotte", 0.25, "C62"], ["Parmesan", 15, "GRM"]]'::jsonb,
        array[
          'Hacher finement l''oignon et la carotte, puis les faire revenir dans une sauteuse.',
          'Ajouter le bœuf haché et le faire dorer en l''égrenant.',
          'Verser le coulis de tomate et laisser mijoter 20 minutes à feu doux.',
          'Cuire les pâtes, les égoutter et les servir avec la sauce et le parmesan.'
        ]
      )
  ) as d (day_offset, servings, name, description, ingredients, steps);
end;
$$;

revoke all on function accounts.seed_review_menus(uuid, uuid) from public, anon, authenticated, service_role;

-- Données de démonstration des listes : inchangées depuis 20261118200001_review_account.sql, puis les menus.
create or replace function accounts.seed_review_data()
returns void
language plpgsql
volatile
set search_path = ''
set lock_timeout = '5s'
as $$
declare
  v_review uuid;
  v_partner uuid;
  v_week uuid := gen_random_uuid();
  v_party uuid := gen_random_uuid();
begin
  select r.user_id, r.partner_id into v_review, v_partner from accounts.review_access as r where r.id;
  if v_review is null or v_partner is null then
    raise exception 'review accounts missing' using errcode = 'P0002';
  end if;

  delete from public.list_members as m where m.user_id in (v_review, v_partner);
  delete from public.lists as l where l.owner_id in (v_review, v_partner);
  delete from public.visits as v where v.user_id in (v_review, v_partner);

  insert into public.profiles as p (user_id, display_name) values (v_review, 'Alex'), (v_partner, 'Camille')
  on conflict (user_id) do update set display_name = excluded.display_name;

  insert into public.lists (id, owner_id, name, updated_by) values
    (v_week, v_review, 'Courses de la semaine', v_review),
    (v_party, v_partner, 'Apéro de samedi', v_partner);

  insert into public.list_items (id, list_id, label, quantity, product_id, checked_at, updated_by)
  select
    gen_random_uuid(), d.list_id, d.label, d.quantity,
    (
      select p.id from public.products as p
      where p.normalized_name = public.normalize_label(d.label) and p.published_at is not null
    ),
    case when d.checked then now() end,
    d.author
  from (
    values
      (v_week, 'Pommes', '1 kg', false, v_review),
      (v_week, 'Baguette', '2', false, v_review),
      (v_week, 'Lait', '6', false, v_partner),
      (v_week, 'Tomates', null, false, v_review),
      (v_week, 'Poulet', null, false, v_partner),
      (v_week, 'Pâtes', '500 g', false, v_review),
      (v_week, 'Café', null, false, v_review),
      (v_week, 'Papier toilette', null, false, v_partner),
      (v_party, 'Chips', '2', false, v_partner),
      (v_party, 'Olives', null, false, v_partner),
      (v_party, 'Jus d''orange', null, true, v_partner),
      (v_party, 'Fromage', null, false, v_review)
  ) as d (list_id, label, quantity, checked, author);

  insert into public.list_members (list_id, user_id, role, added_by) values
    (v_week, v_partner, 'editor', v_review),
    (v_party, v_review, 'editor', v_partner);

  perform accounts.seed_review_menus(v_review, v_partner);
end;
$$;

revoke all on function accounts.seed_review_data() from public, anon, authenticated, service_role;
