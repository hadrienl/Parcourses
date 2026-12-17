#!/usr/bin/env python3
"""Import OSM national (#157). Préparation sans secret, application explicite via RPC."""
from __future__ import annotations

import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import http.client
import json
import math
import os
from pathlib import Path
import random
import re
import sys
import stat
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

import osmium

PROJECT = "wqqnehsbepwpsjfvdpuh"
USER_AGENT = "Parcourses/1.0 stores-sync (github.com/hadrienl/Parcourses/issues/157)"
OVERPASS = "https://overpass-api.de/api/interpreter"
REGIONS = (
    "alsace aquitaine auvergne basse-normandie bourgogne bretagne centre "
    "champagne-ardenne corse franche-comte haute-normandie ile-de-france "
    "languedoc-roussillon limousin lorraine midi-pyrenees nord-pas-de-calais "
    "pays-de-la-loire picardie poitou-charentes provence-alpes-cote-d-azur rhone-alpes"
).split()
# Identifiants de frontières OSM, vérifiés lors de la préparation (tags ISO).
PBF_OVERSEAS = {
    "guadeloupe": "GP",
    "guyane": "GF",
    "martinique": "MQ",
    "mayotte": "YT",
    "reunion": "RE",
    "new-caledonia": "NC",
    "polynesie-francaise": "PF",
    "wallis-et-futuna": "WF",
}
SMALL = {
    "saint-pierre-et-miquelon": "PM",
    "saint-martin": "MF",
    "saint-barthelemy": "BL",
    "taaf": "TF",
    "clipperton": "FR-CP",
}
TERRITORIES = REGIONS + list(PBF_OVERSEAS) + list(SMALL)
# Aucun commerce permanent connu ; un zéro doit néanmoins provenir d'une aire OSM valide.
EXPECTED_EMPTY = {"taaf", "clipperton"}


class SyncError(Exception):
    """Code stable : aucune réponse distante ou valeur de secret dans l'erreur."""


def canonical(value):
    return json.dumps(
        value,
        ensure_ascii=False,
        sort_keys=True,
        separators=(",", ":"),
        allow_nan=False,
    ).encode()


def digest(value):
    return hashlib.sha256(canonical(value)).hexdigest()


def now():
    return datetime.now(timezone.utc)


def fresh(timestamp):
    try:
        age = now() - datetime.fromisoformat(timestamp.replace("Z", "+00:00"))
        return -timedelta(hours=1) <= age <= timedelta(days=7)
    except (ValueError, TypeError):
        return False


def read_response(response, dest):
    if dest is None:
        return response.read()
    sha = hashlib.sha256()
    md5 = hashlib.md5(usedforsecurity=False)
    with Path(dest).open("wb") as out:
        while chunk := response.read(1024 * 1024):
            out.write(chunk)
            sha.update(chunk)
            md5.update(chunk)
    return sha.hexdigest(), md5.hexdigest()


def http_retry_delay(error, attempt, attempts=3):
    if error.code != 429 and not 500 <= error.code < 600:
        raise SyncError(f"http_{error.code}") from None
    if attempt == attempts - 1:
        raise SyncError(f"http_{error.code}_exhausted") from None
    retry = error.headers.get("Retry-After", "")
    if retry and not retry.isdigit():
        from email.utils import parsedate_to_datetime

        try:
            delay = max(0, (parsedate_to_datetime(retry) - now()).total_seconds())
        except (ValueError, TypeError):
            raise SyncError("invalid_retry_after") from None
    else:
        delay = float(retry) if retry else 5 * 2**attempt + random.random()
    # Ne jamais reprendre avant Retry-After ; abandonner si attente déraisonnable.
    if delay > 120:
        raise SyncError(f"http_{error.code}_exhausted") from None
    return delay


def request(
    url,
    *,
    data=None,
    headers=None,
    dest=None,
    timeout=180,
    sleeper=time.sleep,
    attempts=3,
):
    """Trois essais par défaut, seulement transport/429/5xx ; aucun corps d'erreur affiché."""
    for attempt in range(attempts):
        try:
            req = urllib.request.Request(
                url, data=data, headers={"User-Agent": USER_AGENT, **(headers or {})}
            )
            with urllib.request.urlopen(req, timeout=timeout) as response:
                return read_response(response, dest)
        except urllib.error.HTTPError as error:
            delay = http_retry_delay(error, attempt, attempts)
        except (OSError, http.client.IncompleteRead):
            if attempt == attempts - 1:
                raise SyncError("network_exhausted") from None
            delay = 5 * 2**attempt + random.random()
        sleeper(delay)
    raise SyncError("request_failed")


# Overpass renvoie des 502/504 quand il est saturé (7 décembre 2026 : trois petits territoires de suite, trois essais
# en 20 s, snapshot partiel et import hebdomadaire perdu). Six essais, attentes 5, 10, 20, 40 puis 80 s (~155 s).
OVERPASS_ATTEMPTS = 6


def overpass(query, sleeper=time.sleep):
    raw = request(
        OVERPASS,
        data=urllib.parse.urlencode({"data": query}).encode(),
        timeout=150,
        attempts=OVERPASS_ATTEMPTS,
        sleeper=sleeper,
    )
    try:
        data = json.loads(raw)
        if data.get("remark") or not isinstance(data.get("elements"), list):
            raise SyncError("overpass_incomplete")
        timestamp = data["osm3s"]["timestamp_osm_base"]
        if not fresh(timestamp):
            raise SyncError("overpass_stale")
        return data, raw, timestamp
    except (ValueError, KeyError, TypeError):
        raise SyncError("overpass_invalid") from None


def clean(text):
    return " ".join(text.split()) if isinstance(text, str) else ""


def normalize(kind, osm_id, tags, lat, lng):
    if tags.get("shop") != "supermarket":
        return None
    if any(
        tags.get(k) in ("yes", "supermarket")
        for k in (
            "disused",
            "abandoned",
            "demolished",
            "destroyed",
            "closed",
            "disused:shop",
            "abandoned:shop",
            "demolished:shop",
            "destroyed:shop",
        )
    ):
        return None
    if (
        kind not in ("node", "way", "relation")
        or type(osm_id) is not int
        or not 0 < osm_id <= 2**53 - 1
    ):
        raise SyncError("invalid_identity")
    if any(type(x) not in (int, float) or not math.isfinite(x) for x in (lat, lng)):
        raise SyncError("invalid_coordinates")
    if not -90 <= lat <= 90 or not -180 <= lng <= 180:
        raise SyncError("invalid_coordinates")
    chain = clean(tags.get("brand")) or clean(tags.get("operator")) or None
    street = " ".join(
        filter(
            None, (clean(tags.get("addr:housenumber")), clean(tags.get("addr:street")))
        )
    )
    city = " ".join(
        filter(None, (clean(tags.get("addr:postcode")), clean(tags.get("addr:city"))))
    )
    return {
        "osm_type": kind,
        "osm_id": osm_id,
        "name": clean(tags.get("name")) or chain or "Supermarché",
        "chain": chain,
        "address": ", ".join(filter(None, (street, city))) or None,
        "lat": lat,
        "lng": lng,
    }


def unique(rows):
    found = {}
    for row in rows:
        key = row["osm_type"], row["osm_id"]
        if key in found and found[key] != row:
            raise SyncError("conflicting_duplicate")
        found[key] = row
    return [found[key] for key in sorted(found)]


def load_boundary(relation, cache):
    from shapely.geometry import shape
    from shapely import make_valid
    from shapely.ops import unary_union

    path = (cache / f"boundary-{relation}.json").resolve()
    if not path.is_relative_to(cache.resolve()):
        raise SyncError("boundary_path_outside_cache")
    if not path.exists():
        raw = request(
            f"https://polygons.openstreetmap.fr/get_geojson.py?id={relation}&params=0"
        )
        path.write_bytes(raw)
    raw = path.read_bytes()
    try:
        geometry = shape(json.loads(raw))
        if not geometry.is_valid:
            # Les composants d'un MultiPolygon désignent une union, même s'ils
            # s'imbriquent (zones maritimes). Ne pas appliquer un XOR aux anneaux.
            parts = (
                list(geometry.geoms)
                if geometry.geom_type == "MultiPolygon"
                else [geometry]
            )
            geometry = unary_union([make_valid(part) for part in parts])
        if (
            geometry.geom_type not in ("Polygon", "MultiPolygon")
            or geometry.is_empty
            or not geometry.is_valid
        ):
            raise SyncError("invalid_boundary")
    except (ValueError, TypeError, KeyError):
        raise SyncError("invalid_boundary") from None
    return geometry, hashlib.sha256(raw).hexdigest()


def boundary_ids():
    # Une petite requête de métadonnées ; aucune extraction nationale de magasins Overpass.
    codes = "|".join(
        list(PBF_OVERSEAS.values()) + [v for v in SMALL.values() if v != "FR-CP"]
    )
    q = f'[out:json][timeout:90];(rel["boundary"="administrative"]["ISO3166-1"~"^({codes})$"];rel["ISO3166-2"="FR-CP"];);out tags;'
    data, _, _ = overpass(q)
    result = {}
    for code in list(PBF_OVERSEAS.values()) + list(SMALL.values()):
        matches = [
            e
            for e in data["elements"]
            if e.get("tags", {}).get("ISO3166-1") == code
            or e.get("tags", {}).get("ISO3166-2") == code
        ]
        if matches:
            level = min(
                int(e.get("tags", {}).get("admin_level", "99")) for e in matches
            )
            matches = [
                e
                for e in matches
                if int(e.get("tags", {}).get("admin_level", "99")) == level
            ]
        if len(matches) == 1:
            result[code] = matches[0]["id"]
    return result


class StoreHandler(osmium.SimpleHandler):
    def __init__(self):
        super().__init__()
        self.rows = []
        self.objects = {}
        self.relations = {}
        self.rejected = set()

    def add(self, kind, obj_id, tags, coords):
        try:
            row = normalize(kind, obj_id, tags, *coords)
            if row:
                self.rows.append(row)
        except SyncError:
            self.rejected.add((kind, obj_id))

    def node(self, obj):
        if obj.location.valid():
            self.objects[("n", obj.id)] = (
                obj.location.lon,
                obj.location.lat,
                obj.location.lon,
                obj.location.lat,
            )
        if obj.tags.get("shop") == "supermarket":
            self.add(
                "node",
                obj.id,
                dict(obj.tags),
                (
                    (obj.location.lat, obj.location.lon)
                    if obj.location.valid()
                    else (None, None)
                ),
            )

    def way(self, obj):
        try:
            xs, ys = zip(*[(n.lon, n.lat) for n in obj.nodes])
            bounds = min(xs), min(ys), max(xs), max(ys)
            self.objects[("w", obj.id)] = bounds
            if obj.tags.get("shop") == "supermarket":
                self.add(
                    "way",
                    obj.id,
                    dict(obj.tags),
                    ((bounds[1] + bounds[3]) / 2, (bounds[0] + bounds[2]) / 2),
                )
        except (ValueError, osmium.InvalidLocationError):
            if obj.tags.get("shop") == "supermarket":
                self.rejected.add(("way", obj.id))

    def relation(self, obj):
        self.relations[obj.id] = dict(obj.tags), [(m.type, m.ref) for m in obj.members]

    def bounds_for(self, key, stack=()):
        if key in self.objects:
            return self.objects[key]
        if (
            key[0] != "r"
            or key[1] not in self.relations
            or key in stack
            or len(stack) >= 8
        ):
            raise SyncError("relation_incomplete")
        boxes = [
            self.bounds_for(member, (*stack, key))
            for member in self.relations[key[1]][1]
        ]
        if not boxes:
            raise SyncError("relation_empty")
        bounds = (
            min(b[0] for b in boxes),
            min(b[1] for b in boxes),
            max(b[2] for b in boxes),
            max(b[3] for b in boxes),
        )
        self.objects[key] = bounds
        return bounds

    def extract_relations(self):
        # Centre de l'emprise comme `out center`, y compris les relations site.
        # Aucun membre manquant n'est silencieusement ignoré.
        for obj_id, (tags, _) in self.relations.items():
            if tags.get("shop") != "supermarket":
                continue
            try:
                minx, miny, maxx, maxy = self.bounds_for(("r", obj_id))
                self.add(
                    "relation", obj_id, tags, ((miny + maxy) / 2, (minx + maxx) / 2)
                )
            except SyncError:
                self.rejected.add(("relation", obj_id))


def pbf_rows(path, work):
    filtered = work / "shops.osm.pbf"
    # Les références nécessaires (ways/nodes) sont ajoutées par une deuxième passe streaming.
    with osmium.BackReferenceWriter(
        str(filtered), ref_src=str(path), overwrite=True, relation_depth=8
    ) as writer:
        for obj in osmium.FileProcessor(str(path)).with_filter(
            osmium.filter.TagFilter(("shop", "supermarket"))
        ):
            writer.add(obj)
    handler = StoreHandler()
    handler.apply_file(str(filtered), locations=True)
    handler.extract_relations()
    with osmium.io.Reader(str(path)) as reader:
        timestamp = reader.header().get("osmosis_replication_timestamp")
    if not timestamp or not fresh(timestamp):
        raise SyncError("pbf_stale_or_undated")
    return unique(handler.rows), timestamp, len(handler.rejected)


def small_rows(relation):
    q = (
        f"[out:json][timeout:90];rel({relation})->.b;.b map_to_area->.a;"
        '.b out tags;.a out ids;nwr["shop"="supermarket"](area.a);out center tags;'
    )
    data, raw, timestamp = overpass(q)
    if not any(e["type"] == "area" for e in data["elements"]):
        raise SyncError("overpass_missing_area")
    rows, rejected = [], 0
    for e in data["elements"]:
        if e.get("tags", {}).get("shop") != "supermarket":
            continue
        center = e.get("center", e)
        try:
            row = normalize(
                e["type"], e["id"], e["tags"], center.get("lat"), center.get("lon")
            )
            if row:
                rows.append(row)
        except SyncError:
            rejected += 1
    return unique(rows), timestamp, rejected, hashlib.sha256(raw).hexdigest()


def save_json(path, value):
    path = snapshot_path(path)
    # Fichier temporaire exclusif : ne jamais suivre un lien préexistant .tmp.
    with tempfile.NamedTemporaryFile(
        dir=path.parent, prefix="snapshot-", delete=False
    ) as out:
        out.write(canonical(value))
        temp_name = out.name
    Path(temp_name).replace(path)


def validate_source(source):
    if source["rejected"] or not fresh(source["source_at"]):
        raise SyncError("source_rejected_or_stale")
    if not source["count"] and not source["empty_verified"]:
        raise SyncError("unexpected_empty_source")
    if (
        source["sha256"] != digest(source["rows"])
        or len(source["rows"]) != source["count"]
    ):
        raise SyncError("source_checksum_mismatch")
    for row in source["rows"]:
        if (
            row.get("source_at") != source["source_at"]
            or row.get("territory") != source["code"]
        ):
            raise SyncError("source_identity_mismatch")


# Les arguments CLI ne peuvent désigner ni fichiers de secrets ni dossiers arbitraires.
SNAPSHOT_TEMP_ROOT = Path(tempfile.gettempdir()).resolve() / "parcourses-store-sync"


def require_private_cache():
    try:
        SNAPSHOT_TEMP_ROOT.mkdir(mode=0o700, exist_ok=True)
        metadata = SNAPSHOT_TEMP_ROOT.lstat()
    except OSError:
        raise SyncError("snapshot_cache_unavailable") from None
    if (
        not stat.S_ISDIR(metadata.st_mode)
        or metadata.st_uid != os.getuid()
        or metadata.st_mode & 0o077
    ):
        raise SyncError("snapshot_cache_not_private")


def snapshot_path(path):
    resolved = Path(path).resolve()
    roots = (Path.cwd().resolve() / "snapshot", SNAPSHOT_TEMP_ROOT)
    if not any(resolved.is_relative_to(root) for root in roots):
        raise SyncError("snapshot_path_outside_allowed_roots")
    if resolved.is_relative_to(SNAPSHOT_TEMP_ROOT):
        require_private_cache()
    return resolved


def cached_source(path, code):
    path = snapshot_path(path)
    if not path.exists():
        return False
    try:
        validate_source(json.loads(path.read_bytes()))
    except (SyncError, ValueError, KeyError):
        print(f"prepare {code}: snapshot invalide, nouvelle extraction", flush=True)
        return False
    print(f"prepare {code}: snapshot réutilisé", flush=True)
    return True


# Un téléchargement tronqué ou servi par un miroir en retard donne une somme MD5 différente (14 décembre 2026 :
# limousin et midi-pyrenees). On retélécharge, en relisant aussi la somme attendue ; la vérification reste stricte.
PBF_ATTEMPTS = 3


def download_pbf(url, work, sleeper=time.sleep):
    if urllib.parse.urlparse(url).hostname != "download.geofabrik.de":
        raise SyncError("untrusted_source")
    path = work / "source.osm.pbf"
    for attempt in range(PBF_ATTEMPTS):
        expected_md5 = request(url + ".md5").decode().split()[0]
        if not re.fullmatch(r"[0-9a-f]{32}", expected_md5):
            raise SyncError("invalid_source_checksum")
        source_hash, received_md5 = request(url, dest=path, timeout=300)
        if expected_md5 == received_md5:
            break
        if attempt == PBF_ATTEMPTS - 1:
            raise SyncError("pbf_checksum_mismatch")
        sleeper(30 * (attempt + 1))
    rows, timestamp, rejected = pbf_rows(path, work)
    return rows, timestamp, rejected, source_hash


def extract_source(code, relation, url, output):
    from shapely.geometry import Point

    boundary, boundary_hash = load_boundary(relation, output)
    with tempfile.TemporaryDirectory(prefix="parcourses-osm-") as temp:
        if code in SMALL:
            rows, timestamp, rejected, source_hash = small_rows(relation)
        else:
            rows, timestamp, rejected, source_hash = download_pbf(url, Path(temp))
    inside = [r for r in rows if boundary.covers(Point(r["lng"], r["lat"]))]
    for row in inside:
        row.update(territory=code, source_at=timestamp)
    return {
        "code": code,
        "url": url,
        "source_at": timestamp,
        "sha256": digest(inside),
        "source_sha256": source_hash,
        "boundary_relation": relation,
        "boundary_sha256": boundary_hash,
        "count": len(inside),
        "outside": len(rows) - len(inside),
        "rejected": rejected,
        "empty_verified": code in EXPECTED_EMPTY,
        "rows": inside,
    }


def prepare_territory(code, locations, date, output, ids):
    if code in REGIONS:
        relation = 1403916  # France métropolitaine (inclut Corse).
    else:
        if ids is None:
            ids = boundary_ids()
        iso = (PBF_OVERSEAS | SMALL)[code]
        if iso not in ids:
            raise SyncError(f"boundary_missing_or_ambiguous_{iso}")
        relation = ids[iso]
    url = (
        OVERPASS
        if code in SMALL
        else locations[code].replace("-latest.osm.pbf", f"-{date}.osm.pbf")
    )
    source = extract_source(code, relation, url, output)
    # Sauver aussi les anomalies publiques pour investigation, sans les appliquer.
    save_json(output / f"{code}.json", source)
    validate_source(source)
    print(
        f"prepare {code}: {source['count']} magasins, {source['outside']} hors frontière",
        flush=True,
    )
    return ids


def prepare(output, selection=None, date=None):
    output = snapshot_path(output)
    selected = selection or TERRITORIES
    if not set(selected) <= set(TERRITORIES):
        raise SyncError("unknown_territory")
    date = date or (now() - timedelta(days=2)).strftime("%y%m%d")
    if not re.fullmatch(r"\d{6}", date):
        raise SyncError("invalid_snapshot_date")
    output.mkdir(parents=True, exist_ok=True)
    index = json.loads(request("https://download.geofabrik.de/index-v1.json"))
    locations = {
        f["properties"]["id"]: f["properties"]["urls"]["pbf"] for f in index["features"]
    }
    ids, errors = None, {}
    for code in selected:
        try:
            if cached_source(output / f"{code}.json", code):
                continue
            ids = prepare_territory(code, locations, date, output, ids)
        except (SyncError, ValueError, KeyError, RuntimeError) as error:
            errors[code] = (
                str(error) if isinstance(error, SyncError) else "extraction_invalid"
            )
            print(f"prepare {code}: {errors[code]}", flush=True)
    save_json(output / "preparation.json", {"errors": errors, "expected": TERRITORIES})
    assemble(output, selected)
    if errors:
        raise SyncError("preparation_partial")


def assemble(output, selected):
    sources, rows, seen = [], [], {}
    for code in selected:
        path = snapshot_path(output / f"{code}.json")
        if not path.exists():
            continue
        source = json.loads(path.read_bytes())
        try:
            validate_source(source)
        except SyncError:
            continue
        accepted = []
        for row in source["rows"]:
            key = row["osm_type"], row["osm_id"]
            if key in seen:
                # Le chevauchement régional est attendu ; les attributs doivent correspondre.
                core = {
                    k: v for k, v in row.items() if k not in ("territory", "source_at")
                }
                if core != seen[key]:
                    raise SyncError("cross_source_conflict")
                continue
            seen[key] = {
                k: v for k, v in row.items() if k not in ("territory", "source_at")
            }
            accepted.append(row)
        # Le compteur reflète les identités uniques attribuées à ce territoire dans le manifeste.
        summary = {k: v for k, v in source.items() if k != "rows"}
        summary.update(
            raw_count=source["count"], count=len(accepted), sha256=digest(accepted)
        )
        # Un chevauchement n'autorise pas un territoire réellement vide.
        summary["empty_verified"] = source["empty_verified"]
        sources.append(summary)
        rows.extend(accepted)
    chunks = [rows[i : i + 500] for i in range(0, len(rows), 500)]
    manifest = {
        "version": 1,
        "sources": sources,
        "batches": [{"count": len(c), "sha256": digest(c)} for c in chunks],
    }
    save_json(output / "snapshot.json", {"manifest": manifest, "rows": rows})
    print(
        f"snapshot: {len(sources)}/{len(TERRITORIES)} territoires, {len(rows)} magasins, {len(chunks)} lots",
        flush=True,
    )


def read_snapshot(path):
    path = snapshot_path(path)
    if path.name != "snapshot.json":
        raise SyncError("invalid_snapshot_filename")
    data = json.loads(path.read_bytes())
    rows, manifest = data["rows"], data["manifest"]
    chunks = [rows[i : i + 500] for i in range(0, len(rows), 500)]
    if manifest.get("version") != 1 or manifest["batches"] != [
        {"count": len(c), "sha256": digest(c)} for c in chunks
    ]:
        raise SyncError("snapshot_checksum_mismatch")
    codes = [s["code"] for s in manifest["sources"]]
    if len(codes) != len(set(codes)) or not set(codes) <= set(TERRITORIES):
        raise SyncError("snapshot_territories_invalid")
    for source in manifest["sources"]:
        source_rows = [r for r in rows if r["territory"] == source["code"]]
        validate_source({**source, "rows": source_rows})
    if len(rows) != len(unique(rows)) or sum(
        s["count"] for s in manifest["sources"]
    ) != len(rows):
        raise SyncError("snapshot_rows_invalid")
    return manifest, chunks


class Client:
    def __init__(self):
        self.url = os.environ.get("SUPABASE_URL", "").rstrip("/")
        self.key = os.environ.get("SUPABASE_SECRET_KEY", "")
        # Refus des URL arbitraires pour éviter d'envoyer le secret au mauvais hôte.
        if self.url != f"https://{PROJECT}.supabase.co" or not self.key:
            raise SyncError("target_or_secret_invalid")

    def rpc(self, name, args=None):
        try:
            return json.loads(
                request(
                    self.url + "/rest/v1/rpc/" + name,
                    data=canonical(args or {}),
                    headers={"apikey": self.key, "Content-Type": "application/json"},
                )
            )
        except (ValueError, TypeError):
            raise SyncError("rpc_invalid_response") from None


def apply(path, client=None):
    manifest, chunks = read_snapshot(path)
    client = client or Client()
    owner = str(uuid.uuid4())
    run = client.rpc(
        "store_sync_begin",
        {
            "p_digest": digest(manifest),
            "p_manifest": canonical(manifest).decode(),
            "p_owner": owner,
        },
    )
    if run["status"] != "running":
        print(f"snapshot déjà terminé : {run['status']}")
        return run
    for batch_no in range(run["next_batch"], len(chunks)):
        next_batch = client.rpc(
            "store_sync_batch",
            {
                "p_run": run["id"],
                "p_owner": owner,
                "p_batch": batch_no,
                "p_payload": canonical(chunks[batch_no]).decode(),
            },
        )
        if next_batch != batch_no + 1:
            raise SyncError("checkpoint_invalid")
        print(f"apply: lot {next_batch}/{len(chunks)} confirmé", flush=True)
    result = client.rpc("store_sync_finish", {"p_run": run["id"], "p_owner": owner})
    print(json.dumps(result, sort_keys=True))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    prep = sub.add_parser(
        "prepare", help="Dry-run : télécharger et valider sans écrire en base"
    )
    prep.add_argument("--output", type=Path, required=True)
    prep.add_argument("--territory", action="append", choices=TERRITORIES)
    prep.add_argument("--date", help="YYMMDD, deux jours avant aujourd'hui par défaut")
    app = sub.add_parser("apply", help="Application explicite du snapshot validé")
    app.add_argument("snapshot", type=Path)
    sub.add_parser("health", help="Échoue si aucun succès national depuis neuf jours")
    args = parser.parse_args()
    try:
        if args.command == "prepare":
            prepare(args.output, args.territory, args.date)
        elif args.command == "apply":
            result = apply(args.snapshot)
            if result["status"] != "succeeded":
                raise SyncError("national_import_incomplete")
        else:
            result = Client().rpc("store_sync_health")
            print(json.dumps(result, sort_keys=True))
            if not result["healthy"]:
                raise SyncError("national_sync_overdue")
    except SyncError as error:
        print(f"store-sync: {error}", file=sys.stderr)
        return 1
    except Exception:
        # Ne jamais imprimer de traceback contenant les arguments de requête ou la clé.
        print("store-sync: unexpected_error", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
