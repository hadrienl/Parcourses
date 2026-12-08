-- #173 : le compte de revue reçoit une invitation en attente de Camille, à sa liste « Pique-nique », pour filmer
-- « Signaler » et « Bloquer » depuis une invitation reçue. Une invitation de liste : l'app soumise (v1.0) n'a pas de
-- Menus. Les blocages entre les deux comptes et leurs calendriers sont effacés à chaque remise à zéro.
-- accounts.seed_review_data reprise de 20261118200001_review_account.sql.
--
-- Données de démonstration, remises à neuf : tout ce que les deux comptes possèdent ou partagent est effacé, puis
-- deux listes partagées dans les deux sens sont recréées, avec de nouveaux identifiants (les anciens sont enterrés).
-- - « Courses de la semaine », au compte de revue, Camille en éditrice ;
-- - « Apéro de samedi », à Camille, le compte de revue en éditeur, un article déjà coché ;
-- - « Pique-nique », à Camille, non partagée : son invitation attend le compte de revue (#173).
-- Les articles sont reliés aux produits publiés de même nom quand il y en a (catalogue de départ).
-- Les visites des deux comptes sont effacées ; leur trace éventuelle dans le graphe part au prochain recalcul (#29).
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
  v_review_email text;
  v_picnic uuid := gen_random_uuid();
begin
  select r.user_id, r.partner_id, r.email into v_review, v_partner, v_review_email
  from accounts.review_access as r where r.id;
  if v_review is null or v_partner is null then
    raise exception 'review accounts missing' using errcode = 'P0002';
  end if;

  delete from public.list_members as m where m.user_id in (v_review, v_partner);
  delete from public.lists as l where l.owner_id in (v_review, v_partner);
  delete from public.visits as v where v.user_id in (v_review, v_partner);
  -- #173 : blocages entre les deux comptes, calendriers et invitations de calendrier remis à neuf.
  -- Seulement entre eux : un vrai compte qui aurait bloqué Alex reste bloqué.
  delete from sharing.blocks as b
  where (b.blocker_id = v_review and b.blocked_id = v_partner) or (b.blocker_id = v_partner and b.blocked_id = v_review);
  delete from menus.members as m where m.user_id in (v_review, v_partner);
  delete from menus.calendars as c where c.owner_id in (v_review, v_partner);
  delete from menus.invitations as i where i.email = v_review_email;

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

  -- #173 : une invitation en attente de Camille, pour montrer « Signaler » et « Bloquer » (vidéo App Review, 1.2).
  -- Valable 30 jours : la revue peut tarder ; chaque remise à zéro la renouvelle.
  -- Le jeton n'est remis à personne : le relecteur la trouve dans l'app (my_invitations), sans lien.
  insert into public.lists (id, owner_id, name, updated_by) values (v_picnic, v_partner, 'Pique-nique', v_partner);
  insert into public.list_items (list_id, label, updated_by) values
    (v_picnic, 'Sandwichs', v_partner), (v_picnic, 'Fraises', v_partner), (v_picnic, 'Limonade', v_partner);
  insert into sharing.list_invitations (list_id, inviter_id, invitee_email, role, token_hash, expires_at)
  values (v_picnic, v_partner, v_review_email, 'editor', sharing.token_hash(sharing.new_token()),
          now() + interval '30 days');
end;
$$;

revoke all on function accounts.seed_review_data() from public, anon, authenticated, service_role;
