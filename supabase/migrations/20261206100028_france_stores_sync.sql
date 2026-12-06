-- Sync OSM nationale (#157). Journal privé, aucun effacement de magasin.
create schema if not exists store_sync;
revoke all on schema store_sync from public, anon, authenticated;
grant usage on schema store_sync to service_role;

create table if not exists store_sync.runs (
  id uuid primary key default gen_random_uuid(),
  digest text not null unique check (digest ~ '^[0-9a-f]{64}$'),
  manifest jsonb not null,
  status text not null default 'running' check (status in ('running', 'succeeded', 'partial')),
  next_batch integer not null default 0,
  processed integer not null default 0,
  inserted integer not null default 0,
  absent_candidates integer,
  started_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  finished_at timestamptz
);
create table if not exists store_sync.lease (
  singleton boolean primary key default true check (singleton),
  run_id uuid references store_sync.runs (id),
  owner uuid,
  expires_at timestamptz not null default '-infinity'
);
insert into store_sync.lease (singleton) values (true) on conflict do nothing;
create table if not exists store_sync.batches (
  run_id uuid not null references store_sync.runs (id),
  batch_no integer not null,
  payload jsonb not null,
  primary key (run_id, batch_no)
);
alter table store_sync.runs enable row level security;
alter table store_sync.lease enable row level security;
alter table store_sync.batches enable row level security;
revoke all on all tables in schema store_sync from public, anon, authenticated;
grant select, insert, update on all tables in schema store_sync to service_role;

-- Registre partagé par les contrôles de début et de fin.
create or replace function store_sync.expected_codes()
returns text[] language sql immutable set search_path = '' as $$
  select array[
    'alsace', 'aquitaine', 'auvergne', 'basse-normandie', 'bourgogne', 'bretagne', 'centre',
    'champagne-ardenne', 'clipperton', 'corse', 'franche-comte', 'guadeloupe', 'guyane',
    'haute-normandie', 'ile-de-france', 'languedoc-roussillon', 'limousin', 'lorraine', 'martinique',
    'mayotte', 'midi-pyrenees', 'new-caledonia', 'nord-pas-de-calais', 'pays-de-la-loire', 'picardie',
    'poitou-charentes', 'polynesie-francaise', 'provence-alpes-cote-d-azur', 'reunion', 'rhone-alpes',
    'saint-barthelemy', 'saint-martin', 'saint-pierre-et-miquelon', 'taaf', 'wallis-et-futuna'
  ]::text[];
$$;
revoke all on function store_sync.expected_codes() from public, anon, authenticated;
grant execute on function store_sync.expected_codes() to service_role;

-- Empreinte du texte reçu : pas de recanonicalisation JSONB des flottants.
create or replace function store_sync.payload_digest(p_payload text)
returns text language sql immutable strict set search_path = '' as $$
  select pg_catalog.encode(pg_catalog.sha256(pg_catalog.convert_to(p_payload, 'UTF8')), 'hex');
$$;
revoke all on function store_sync.payload_digest(text) from public, anon, authenticated;
grant execute on function store_sync.payload_digest(text) to service_role;

-- Identité commune au client Python et à Postgres : entier JSON sûr, jamais une string.
create or replace function store_sync.valid_osm_id(p_id jsonb)
returns boolean language sql immutable strict set search_path = '' as $$
  select case when jsonb_typeof(p_id) = 'number' and p_id #>> '{}' ~ '^[1-9][0-9]*$'
    then (p_id #>> '{}')::numeric <= 9007199254740991 else false end;
$$;
revoke all on function store_sync.valid_osm_id(jsonb) from public, anon, authenticated;
grant execute on function store_sync.valid_osm_id(jsonb) to service_role;

-- Invoker : pas de contournement RLS ni de SECURITY DEFINER exposé.
create or replace function public.store_sync_begin(p_digest text, p_manifest text, p_owner uuid)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  v_run store_sync.runs;
  v_manifest jsonb;
  v_source jsonb;
  v_previous integer;
  v_lease store_sync.lease;
begin
  if store_sync.payload_digest(p_manifest) is distinct from p_digest then
    raise exception 'manifest_digest_mismatch' using errcode = '22023';
  end if;
  v_manifest := p_manifest::jsonb;
  if p_owner is null or p_digest is null or p_digest !~ '^[0-9a-f]{64}$'
     or v_manifest ->> 'version' is distinct from '1'
     or jsonb_typeof(v_manifest -> 'sources') is distinct from 'array'
     or jsonb_typeof(v_manifest -> 'batches') is distinct from 'array'
     or jsonb_array_length(v_manifest -> 'sources') = 0
     or jsonb_array_length(v_manifest -> 'batches') = 0 then
    raise exception 'invalid_manifest' using errcode = '22023';
  end if;
  if (select count(distinct value ->> 'code') from jsonb_array_elements(v_manifest -> 'sources'))
     <> jsonb_array_length(v_manifest -> 'sources') then
    raise exception 'duplicate_territory' using errcode = '22023';
  end if;
  if exists (
    select 1 from jsonb_array_elements(v_manifest -> 'batches') as b
    where b ->> 'count' is null or not ((b ->> 'count')::integer between 1 and 500)
       or b ->> 'sha256' is null or b ->> 'sha256' !~ '^[0-9a-f]{64}$'
  ) or (select sum((b ->> 'count')::integer) from jsonb_array_elements(v_manifest -> 'batches') as b)
    is distinct from (select sum((x ->> 'count')::integer) from jsonb_array_elements(v_manifest -> 'sources') as x) then
    raise exception 'manifest_count_mismatch' using errcode = '22023';
  end if;
  -- La baseline et le bail doivent appartenir au même ordre de sérialisation.
  select * into v_lease from store_sync.lease where singleton for update;
  if v_lease.expires_at > now() and (
    v_lease.owner is distinct from p_owner or v_lease.run_id is distinct from
      (select id from store_sync.runs where digest = p_digest)
  ) then
    raise exception 'sync_busy' using errcode = '55P03';
  end if;
  -- Même un lancement manuel ne peut ignorer les garde-fous de fraîcheur/volume.
  for v_source in select value from jsonb_array_elements(v_manifest -> 'sources') loop
    if v_source ->> 'code' is null or not (v_source ->> 'code' = any(store_sync.expected_codes()))
       or v_source ->> 'source_at' is null or v_source ->> 'count' is null
       or v_source ->> 'rejected' is null or (v_source ->> 'rejected')::integer <> 0
       or (v_source ->> 'source_at')::timestamptz < now() - interval '7 days'
       or (v_source ->> 'source_at')::timestamptz > now() + interval '1 hour'
       or (v_source ->> 'count')::integer < 0
       or ((v_source ->> 'count')::integer = 0 and (
         not coalesce((v_source ->> 'empty_verified')::boolean, false)
         or v_source ->> 'code' not in ('taaf', 'clipperton'))) then
      raise exception 'unsafe_source' using errcode = '22023';
    end if;
    select (s ->> 'count')::integer into v_previous
    from store_sync.runs as r cross join lateral jsonb_array_elements(r.manifest -> 'sources') as s
    where r.status in ('succeeded', 'partial') and s ->> 'code' = v_source ->> 'code'
    order by r.finished_at desc limit 1;
    if v_previous > 0 and (v_source ->> 'count')::integer < v_previous * 0.8 then
      raise exception 'source_volume_drop' using errcode = '22023';
    end if;
  end loop;
  insert into store_sync.runs (digest, manifest) values (p_digest, v_manifest)
  on conflict (digest) do nothing;
  select * into v_run from store_sync.runs where digest = p_digest;
  if v_run.manifest <> v_manifest then
    raise exception 'manifest_changed' using errcode = '22023';
  end if;
  if v_run.status = 'running' then
    update store_sync.lease set run_id = v_run.id, owner = p_owner,
      expires_at = now() + interval '15 minutes' where singleton;
  end if;
  return jsonb_build_object('id', v_run.id, 'next_batch', v_run.next_batch, 'status', v_run.status);
end;
$$;

create or replace function public.store_sync_batch(p_run uuid, p_owner uuid, p_batch integer, p_payload text)
returns integer language plpgsql security invoker set search_path = '' as $$
declare
  v_run store_sync.runs;
  v_rows jsonb;
  v_count integer;
  v_inserted integer;
  v_expected jsonb;
begin
  perform 1 from store_sync.lease where singleton and run_id = p_run and owner = p_owner
    and expires_at > now() for update;
  if not found then raise exception 'lease_lost' using errcode = '55P03'; end if;
  select * into strict v_run from store_sync.runs where id = p_run for update;
  v_expected := v_run.manifest -> 'batches' -> p_batch;
  if p_batch is null or p_batch < 0 or v_expected is null then
    raise exception 'batch_out_of_order' using errcode = '22023';
  end if;
  if store_sync.payload_digest(p_payload) is distinct from v_expected ->> 'sha256' then
    raise exception 'batch_digest_mismatch' using errcode = '22023';
  end if;
  v_rows := p_payload::jsonb;
  if p_batch < v_run.next_batch then
    if exists (select 1 from store_sync.batches where run_id = p_run and batch_no = p_batch and payload = v_rows) then
      return v_run.next_batch;
    end if;
    raise exception 'batch_changed' using errcode = '22023';
  end if;
  if v_run.status <> 'running' or p_batch <> v_run.next_batch or v_expected is null
     or jsonb_typeof(v_rows) is distinct from 'array' then
    raise exception 'batch_out_of_order' using errcode = '22023';
  end if;
  v_count := jsonb_array_length(v_rows);
  if v_count < 1 or v_count > 500 or v_count <> (v_expected ->> 'count')::integer then
    raise exception 'invalid_batch_size' using errcode = '22023';
  end if;
  if exists (
    select 1 from jsonb_array_elements(v_rows) as x
    where (x ->> 'osm_type') not in ('node', 'way', 'relation')
       or not coalesce(store_sync.valid_osm_id(x -> 'osm_id'), false)
       or x ->> 'osm_type' is null or nullif(btrim(x ->> 'name'), '') is null
       or not coalesce((x ->> 'lat')::double precision between -90 and 90, false)
       or not coalesce((x ->> 'lng')::double precision between -180 and 180, false)
       or not exists (
         select 1 from jsonb_array_elements(v_run.manifest -> 'sources') as s
         where s ->> 'code' = x ->> 'territory' and s ->> 'source_at' = x ->> 'source_at'
       )
  ) then raise exception 'invalid_store' using errcode = '22023'; end if;
  if (select count(distinct (x ->> 'osm_type', x ->> 'osm_id')) from jsonb_array_elements(v_rows) as x) <> v_count
     or exists (
       select 1 from store_sync.batches as b cross join lateral jsonb_array_elements(b.payload) as old_row
       join jsonb_array_elements(v_rows) as new_row
         on old_row ->> 'osm_type' = new_row ->> 'osm_type' and old_row ->> 'osm_id' = new_row ->> 'osm_id'
       where b.run_id = p_run
     ) then
    raise exception 'duplicate_store_identity' using errcode = '22023';
  end if;
  -- Budget par territoire : un lot ne peut consommer le compteur d'une autre source.
  if exists (
    with counts as (
      select x ->> 'territory' as code, count(*) as n
      from (
        select value as x from jsonb_array_elements(v_rows)
        union all
        select x from store_sync.batches as b cross join lateral jsonb_array_elements(b.payload) as x
        where b.run_id = p_run
      ) as combined group by x ->> 'territory'
    )
    select 1 from counts as c join jsonb_array_elements(v_run.manifest -> 'sources') as source
      on source ->> 'code' = c.code where c.n > (source ->> 'count')::integer
  ) then raise exception 'source_count_mismatch' using errcode = '22023'; end if;
  select count(*) into v_inserted from jsonb_array_elements(v_rows) as x
  where not exists (select 1 from public.stores as s
    where s.osm_type = x ->> 'osm_type' and s.osm_id = (x ->> 'osm_id')::bigint);
  insert into public.stores (osm_type, osm_id, name, chain, address, location, osm_seen_at)
  select x ->> 'osm_type', (x ->> 'osm_id')::bigint, x ->> 'name', x ->> 'chain', x ->> 'address',
    extensions.st_setsrid(extensions.st_makepoint((x ->> 'lng')::double precision, (x ->> 'lat')::double precision), 4326)::extensions.geography,
    (x ->> 'source_at')::timestamptz
  from jsonb_array_elements(v_rows) as x
  on conflict (osm_type, osm_id) do update set
    name = excluded.name, chain = excluded.chain, address = excluded.address,
    location = excluded.location, osm_seen_at = excluded.osm_seen_at
  -- Une ancienne reprise ne doit pas écraser un instantané plus récent.
  where public.stores.osm_seen_at is null or public.stores.osm_seen_at <= excluded.osm_seen_at;
  insert into store_sync.batches (run_id, batch_no, payload) values (p_run, p_batch, v_rows);
  update store_sync.runs set next_batch = next_batch + 1, processed = processed + v_count,
    inserted = inserted + v_inserted, updated_at = now() where id = p_run;
  update store_sync.lease set expires_at = now() + interval '15 minutes' where singleton;
  return p_batch + 1;
end;
$$;

create or replace function public.store_sync_finish(p_run uuid, p_owner uuid)
returns jsonb language plpgsql security invoker set search_path = '' as $$
declare
  v_run store_sync.runs;
  v_national boolean;
  v_absent integer;
begin
  perform 1 from store_sync.lease where singleton for update;
  select * into strict v_run from store_sync.runs where id = p_run for update;
  if v_run.status <> 'running' then return to_jsonb(v_run) - 'manifest'; end if;
  perform 1 from store_sync.lease where singleton and run_id = p_run and owner = p_owner
    and expires_at > now();
  if not found then raise exception 'lease_lost' using errcode = '55P03'; end if;
  if v_run.next_batch <> jsonb_array_length(v_run.manifest -> 'batches')
     or v_run.processed <> (select sum((s ->> 'count')::integer) from jsonb_array_elements(v_run.manifest -> 'sources') as s) then
    raise exception 'incomplete_run' using errcode = '22023';
  end if;
  if exists (
    select 1 from jsonb_array_elements(v_run.manifest -> 'sources') as source
    where (source ->> 'count')::integer <> (
      select count(*) from store_sync.batches as b cross join lateral jsonb_array_elements(b.payload) as x
      where b.run_id = p_run and x ->> 'territory' = source ->> 'code'
    )
  ) then raise exception 'source_count_mismatch' using errcode = '22023'; end if;
  -- Liste contrôlée côté serveur : un manifeste partiel ne donne jamais un succès national.
  select array_agg(s ->> 'code' order by s ->> 'code') = store_sync.expected_codes() into v_national from jsonb_array_elements(v_run.manifest -> 'sources') as s;
  if v_national then
    with seen as materialized (
      select x ->> 'osm_type' as osm_type, (x ->> 'osm_id')::bigint as osm_id
      from store_sync.batches as b cross join lateral jsonb_array_elements(b.payload) as x
      where b.run_id = p_run
    )
    select count(*) into v_absent from public.stores as s where s.osm_id is not null and not exists (
      select 1 from seen where seen.osm_type = s.osm_type and seen.osm_id = s.osm_id
    );
  end if;
  update store_sync.runs set status = case when v_national then 'succeeded' else 'partial' end,
    finished_at = now(), updated_at = now(), absent_candidates = v_absent where id = p_run
  returning * into v_run;
  update store_sync.lease set expires_at = '-infinity' where singleton;
  return to_jsonb(v_run) - 'manifest';
end;
$$;

create or replace function public.store_sync_health()
returns jsonb language sql stable security invoker set search_path = '' as $$
  select jsonb_build_object('last_success', max(finished_at),
    'healthy', coalesce(max(finished_at) > now() - interval '9 days', false))
  from store_sync.runs where status = 'succeeded';
$$;
revoke all on function public.store_sync_begin(text, text, uuid) from public, anon, authenticated;
revoke all on function public.store_sync_batch(uuid, uuid, integer, text) from public, anon, authenticated;
revoke all on function public.store_sync_finish(uuid, uuid) from public, anon, authenticated;
revoke all on function public.store_sync_health() from public, anon, authenticated;
grant execute on function public.store_sync_begin(text, text, uuid) to service_role;
grant execute on function public.store_sync_batch(uuid, uuid, integer, text) to service_role;
grant execute on function public.store_sync_finish(uuid, uuid) to service_role;
grant execute on function public.store_sync_health() to service_role;

-- L'absence de source fraîche n'est pas une preuve de fermeture.
create or replace function public.nearby_stores(
  lat double precision,
  lng double precision,
  radius_m integer default 3000,
  max_results integer default 10
)
returns table (id uuid, name text, chain text, address text, distance_m double precision, organic_aisle boolean)
language plpgsql
stable
security invoker
set search_path = ''
as $$
declare
  p extensions.geography;
begin
  if not coalesce(lat between -90 and 90, false) then
    raise exception 'lat must be between -90 and 90' using errcode = '22023';
  end if;
  if not coalesce(lng between -180 and 180, false) then
    raise exception 'lng must be between -180 and 180' using errcode = '22023';
  end if;
  if not coalesce(radius_m > 0 and radius_m <= 20000, false) then
    raise exception 'radius_m must be in ]0, 20000]' using errcode = '22023';
  end if;
  if not coalesce(max_results > 0, false) then
    raise exception 'max_results must be positive' using errcode = '22023';
  end if;

  p := extensions.st_setsrid(extensions.st_makepoint(lng, lat), 4326)::extensions.geography;

  return query
    select s.id, s.name, s.chain, s.address, extensions.st_distance(s.location, p) as distance_m, s.organic_aisle
    from public.stores as s
    where extensions.st_dwithin(s.location, p, radius_m)
    order by s.location operator(extensions.<->) p
    limit least(max_results, 20);
end;
$$;

revoke execute on function public.nearby_stores(double precision, double precision, integer, integer) from public, anon;
grant execute on function public.nearby_stores(double precision, double precision, integer, integer) to authenticated, service_role;

create or replace function public.search_stores(
  q text,
  max_results integer default 20
)
returns table (id uuid, name text, chain text, address text, organic_aisle boolean)
language plpgsql
stable
security invoker
set search_path = ''
as $$
declare
  needle text := public.normalize_label(q);
begin
  if not coalesce(max_results > 0, false) then
    raise exception 'max_results must be positive' using errcode = '22023';
  end if;
  if coalesce(length(needle), 0) < 2 then
    return;
  end if;

  return query
    select s.id, s.name, s.chain, s.address, s.organic_aisle
    from public.stores as s
    where (
        strpos(public.normalize_label(s.name), needle) > 0
        or strpos(public.normalize_label(s.address), needle) > 0
      )
    order by s.name, s.id
    limit least(max_results, 20);
end;
$$;

revoke execute on function public.search_stores(text, integer) from public, anon;
grant execute on function public.search_stores(text, integer) to authenticated, service_role;

