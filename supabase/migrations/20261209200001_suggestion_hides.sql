-- Suggestions personnelles masquées (#191, lot 1 : serveur).
-- « Supprimer » une suggestion masque une forme normalisée pour le compte, sur tous ses appareils, sans toucher aux
-- articles ni aux listes. Ressaisir le mot le fait revenir : l'app écrit alors hidden = false. Pas de suppression
-- physique, donc pas de pierre tombale : « réafficher » est une écriture comme une autre.
-- La forme normalisée est celle de l'app (index des suggestions), gardée telle quelle : le serveur ne la recalcule
-- pas, il ne fait que la ranger. Elle n'alimente ni le catalogue, ni le graphe, ni la modération.
-- Les apps passent par les deux RPC ; la table n'est lisible que ligne à ligne par son propriétaire et n'est jamais
-- modifiable directement.

create table if not exists public.suggestion_hides (
  user_id          uuid not null references auth.users (id) on delete cascade,
  normalized_name  text not null check (char_length(normalized_name) between 1 and 200),
  hidden           boolean not null,
  changed_at       timestamptz not null,               -- heure de l'appareil : la plus récente l'emporte
  updated_at       timestamptz not null default now(), -- heure du serveur : curseur de hidden_suggestions
  primary key (user_id, normalized_name)
);
create index if not exists suggestion_hides_user_updated_idx on public.suggestion_hides (user_id, updated_at);

alter table public.suggestion_hides enable row level security;
revoke all on public.suggestion_hides from public, anon, authenticated;
grant select on public.suggestion_hides to authenticated;

drop policy if exists suggestion_hides_select_own on public.suggestion_hides;
create policy suggestion_hides_select_own on public.suggestion_hides
for select to authenticated
using (user_id = (select auth.uid()));

-- Enregistre un lot de masquages et de réaffichages.
-- p_items : [{ "normalized_name": text, "hidden": boolean, "changed_at": timestamptz }], au plus 100 entrées.
-- Par forme, le changed_at le plus récent l'emporte (à égalité, la ligne enregistrée reste : un renvoi ne change
-- rien). Un changed_at dans le futur est ramené à l'heure du serveur. Dans un même lot, une forme répétée garde son
-- entrée la plus récente.
-- Plafond : au plus 1 000 formes masquées (hidden = true) par compte. Au-delà, les nouveaux masquages du lot sont
-- ignorés (les plus anciens passent d'abord), sans erreur : l'app relit l'état renvoyé. Un réaffichage passe
-- toujours. Un réaffichage d'une forme inconnue du serveur n'est pas enregistré (rien à réafficher).
-- Renvoie l'état enregistré de chaque forme du lot qui a une ligne, que l'entrée l'ait emporté ou non.
-- Erreurs : 42501 (pas de session), 22023 (lot mal formé : pas un tableau, plus de 100 entrées, forme vide ou de
-- plus de 200 caractères, hidden non booléen, changed_at absent ou illisible).
-- SECURITY DEFINER : la table n'est pas modifiable par les clients ; le plafond se vérifie sous verrou.
create or replace function public.set_suggestion_hidden(p_items jsonb)
returns table (normalized_name text, hidden boolean, changed_at timestamptz, updated_at timestamptz)
language plpgsql
volatile
security definer
set search_path = ''
as $$
#variable_conflict use_column
declare
  c_max_items constant integer := 100;
  -- Plafond par compte : à changer par une migration qui recrée cette fonction ; documenté dans docs/data-model.md.
  c_max_hidden constant integer := 1000;
  v_me uuid := (select auth.uid());
  v_room integer;
begin
  if v_me is null then
    raise exception 'authentication required' using errcode = '42501';
  end if;
  if p_items is null or jsonb_typeof(p_items) <> 'array' then
    raise exception 'p_items must be a JSON array' using errcode = '22023';
  end if;
  if jsonb_array_length(p_items) > c_max_items then
    raise exception 'at most % items', c_max_items using errcode = '22023';
  end if;
  if exists (
    select 1 from jsonb_array_elements(p_items) as e (value)
    where jsonb_typeof(e.value) <> 'object'
       or jsonb_typeof(e.value -> 'normalized_name') is distinct from 'string'
       or char_length(e.value ->> 'normalized_name') not between 1 and 200
       or jsonb_typeof(e.value -> 'hidden') is distinct from 'boolean'
       or jsonb_typeof(e.value -> 'changed_at') is distinct from 'string'
  ) then
    raise exception 'invalid item' using errcode = '22023';
  end if;

  -- Un seul lot à la fois par compte : le plafond se compte sans course.
  perform pg_advisory_xact_lock(hashtextextended('suggestion_hides:' || v_me::text, 0));

  select c_max_hidden - count(*)::integer into v_room
  from public.suggestion_hides as s where s.user_id = v_me and s.hidden;

  -- Entrées décodées, une par forme (la plus récente). Les masquages qui ajoutent une forme masquée (ligne absente,
  -- ou réaffichée et plus ancienne) prennent les places libres, les plus anciens d'abord ; les autres passent.
  -- Un réaffichage d'une forme sans ligne n'est pas écrit. Une date illisible (22007, 22008) est ramenée à 22023.
  begin
    insert into public.suggestion_hides as s (user_id, normalized_name, hidden, changed_at, updated_at)
    select v_me, r.name, r.hidden, r.changed_at, now()
    from (
      select i.name, i.hidden, i.changed_at, cur.hidden as current_hidden,
             case when i.hidden and (cur.hidden is null or (not cur.hidden and cur.changed_at < i.changed_at))
                  then row_number() over (
                    partition by i.hidden and (cur.hidden is null or (not cur.hidden and cur.changed_at < i.changed_at))
                    order by i.changed_at, i.name)
             end as new_hide_rank
      from (
        select distinct on (n.name) n.name, n.hidden, n.changed_at
        from (
          select e.value ->> 'normalized_name' as name,
                 (e.value ->> 'hidden')::boolean as hidden,
                 least((e.value ->> 'changed_at')::timestamptz, now()) as changed_at
          from jsonb_array_elements(p_items) as e (value)
        ) as n
        order by n.name, n.changed_at desc, n.hidden
      ) as i
      left join public.suggestion_hides as cur on cur.user_id = v_me and cur.normalized_name = i.name
    ) as r
    where (r.hidden or r.current_hidden is not null)
      and (r.new_hide_rank is null or r.new_hide_rank <= v_room)
    on conflict on constraint suggestion_hides_pkey do update
    set hidden = excluded.hidden, changed_at = excluded.changed_at, updated_at = excluded.updated_at
    where s.changed_at < excluded.changed_at;
  exception
    when invalid_datetime_format or datetime_field_overflow then
      raise exception 'invalid changed_at' using errcode = '22023';
  end;

  return query
  select s.normalized_name, s.hidden, s.changed_at, s.updated_at
  from public.suggestion_hides as s
  where s.user_id = v_me
    and s.normalized_name in (select e.value ->> 'normalized_name' from jsonb_array_elements(p_items) as e (value))
  order by s.normalized_name;
end;
$$;

-- Lecture par différence : formes du compte écrites par le serveur depuis p_since (updated_at >= p_since), masquées
-- ou réaffichées. Sans curseur (p_since nul), seules les formes masquées : un appareil neuf n'a rien à réafficher.
-- updated_at est l'heure de début de la transaction d'écriture : l'app relit avec une marge (curseur moins 1 h,
-- comme le catalogue incrémental, #47) pour ne pas manquer une écriture validée après une lecture.
-- Erreur : 42501 (pas de session).
create or replace function public.hidden_suggestions(p_since timestamptz default null)
returns table (normalized_name text, hidden boolean, changed_at timestamptz, updated_at timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
#variable_conflict use_column
declare
  v_me uuid := (select auth.uid());
begin
  if v_me is null then
    raise exception 'authentication required' using errcode = '42501';
  end if;
  return query
  select s.normalized_name, s.hidden, s.changed_at, s.updated_at
  from public.suggestion_hides as s
  where s.user_id = v_me
    and (case when p_since is null then s.hidden else s.updated_at >= p_since end)
  order by s.updated_at, s.normalized_name;
end;
$$;

revoke all on function public.set_suggestion_hidden(jsonb) from public, anon, authenticated;
revoke all on function public.hidden_suggestions(timestamptz) from public, anon, authenticated;
grant execute on function public.set_suggestion_hidden(jsonb) to authenticated;
grant execute on function public.hidden_suggestions(timestamptz) to authenticated;
