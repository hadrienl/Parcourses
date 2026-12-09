-- Compte de revue : réunit les deux versions de accounts.seed_review_data écrites en parallèle.
-- 20261208100000_review_account_menus.sql (#174) y ajoutait les menus de démonstration (accounts.seed_review_menus) ;
-- 20261208100003_moderation_review_account.sql (#173) l'a réécrite depuis 20261118200001_review_account.sql, avec
-- l'invitation « Pique-nique » et l'effacement des blocages, mais sans l'appel aux menus.
-- La version de #173 devient accounts.seed_review_lists ; seed_review_data appelle les listes, puis les menus :
-- le relecteur retrouve « Menus du foyer » et l'invitation en attente. seed_review_menus efface elle-même les
-- calendriers des deux comptes : l'effacement fait par seed_review_lists (#173) reste, sans effet de bord.
-- Rejouable : une seed_review_lists laissée par un passage précédent est remplacée par la version que 003 vient
-- de redéfinir sous le nom seed_review_data.

drop function if exists accounts.seed_review_lists();
alter function accounts.seed_review_data() rename to seed_review_lists;
revoke all on function accounts.seed_review_lists() from public, anon, authenticated, service_role;

create function accounts.seed_review_data()
returns void
language plpgsql
volatile
set search_path = ''
set lock_timeout = '5s'
as $$
declare
  v_review uuid;
  v_partner uuid;
begin
  perform accounts.seed_review_lists();
  select r.user_id, r.partner_id into v_review, v_partner from accounts.review_access as r where r.id;
  -- #174 : calendrier « Menus du foyer » et ses quatre plats, partagé avec Camille.
  perform accounts.seed_review_menus(v_review, v_partner);
end;
$$;

revoke all on function accounts.seed_review_data() from public, anon, authenticated, service_role;
