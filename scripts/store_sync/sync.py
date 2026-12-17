#!/usr/bin/env python3
"""Import OSM national (#157). Préparation sans secret, application explicite via RPC."""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import errno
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
import threading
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


# Erreurs qui rendent tout travail inutile (disque plein ou en lecture seule, mémoire) : elles restent fatales, y
# compris pendant un téléchargement (jamais prises pour une panne réseau).
FATAL_ERRNOS = {errno.ENOSPC, errno.EDQUOT, errno.EROFS}

# Échéance dure de toute la préparation (horloge monotone), posée par prepare() : requêtes, attentes, téléchargements et
# nouvelles tentatives s'y arrêtent avec « deadline_exceeded », pour que apply et le signalement aient le temps de passer.
_run_deadline = None


def set_run_deadline(at):
    global _run_deadline
    _run_deadline = at


def check_deadline(deadline=None, extra=0.0):
    """Lève deadline_exceeded si l'échéance (ou l'échéance globale) est passée, ou le sera après ``extra`` secondes."""
    deadline = deadline if deadline is not None else _run_deadline
    if deadline is not None and time.monotonic() + extra > deadline:
        raise SyncError("deadline_exceeded")


def read_response(response, dest, deadline=None):
    if dest is None:
        return response.read()
    sha = hashlib.sha256()
    md5 = hashlib.md5(usedforsecurity=False)
    with Path(dest).open("wb") as out:
        while chunk := response.read(1024 * 1024):
            check_deadline(deadline)
            out.write(chunk)
            sha.update(chunk)
            md5.update(chunk)
    return sha.hexdigest(), md5.hexdigest()


def http_retry_delay(error, attempt, attempts=3, max_delay=120):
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
    if delay > max_delay:
        raise SyncError(f"http_{error.code}_exhausted") from None
    return delay


# Geofabrik est un service gratuit : si l'un des téléchargements parallèles reçoit un Retry-After ou un 5xx, les autres
# patientent aussi (« pause » partagée) au lieu de continuer à le solliciter.
GEOFABRIK = "download.geofabrik.de"
_PAUSE_LOCK = threading.Lock()
_pause_until = 0.0


def hold_downloads(delay):
    global _pause_until
    with _PAUSE_LOCK:
        _pause_until = max(_pause_until, time.monotonic() + delay)


def reset_downloads_pause():
    global _pause_until
    with _PAUSE_LOCK:
        _pause_until = 0.0


def wait_downloads_pause(sleeper, deadline=None):
    # La pause peut être prolongée pendant l'attente (un autre fil reçoit un nouveau Retry-After) : on la relit après
    # chaque attente. Le nombre de tours est borné pour qu'un « sleeper » factice ne boucle pas.
    for _ in range(20):
        with _PAUSE_LOCK:
            wait = _pause_until - time.monotonic()
        if wait <= 0:
            return
        check_deadline(deadline, wait)
        sleeper(wait)


def request(
    url,
    *,
    data=None,
    headers=None,
    dest=None,
    timeout=180,
    sleeper=time.sleep,
    attempts=3,
    max_delay=120,
    deadline=None,
):
    """Trois essais par défaut, seulement transport/429/5xx ; aucun corps d'erreur affiché.

    Attente croissante (5, 10, 20, 40 s… avec gigue), Retry-After toujours respecté : jamais de reprise avant lui,
    abandon s'il demande plus de ``max_delay`` secondes. ``deadline`` (horloge monotone, sinon l'échéance de la
    préparation) borne les essais, les attentes et la lecture : au-delà, ``deadline_exceeded``. Un disque plein est
    fatal, jamais une panne réseau."""
    shared = urllib.parse.urlparse(url).hostname == GEOFABRIK
    for attempt in range(attempts):
        check_deadline(deadline)
        if shared:
            wait_downloads_pause(sleeper, deadline)
        try:
            req = urllib.request.Request(
                url, data=data, headers={"User-Agent": USER_AGENT, **(headers or {})}
            )
            with urllib.request.urlopen(req, timeout=timeout) as response:
                return read_response(response, dest, deadline)
        except urllib.error.HTTPError as error:
            delay = http_retry_delay(error, attempt, attempts, max_delay)
        except (OSError, http.client.IncompleteRead) as error:
            if isinstance(error, OSError) and error.errno in FATAL_ERRNOS:
                raise
            if attempt == attempts - 1:
                raise SyncError("network_exhausted") from None
            delay = 5 * 2**attempt + random.random()
        # Une attente qui dépasserait l'échéance est inutile : on s'arrête tout de suite.
        check_deadline(deadline, delay)
        if shared:
            hold_downloads(delay)
        sleeper(delay)
    raise SyncError("request_failed")


# Overpass renvoie des 502/504 quand il est saturé (7 décembre 2026 : trois petits territoires de suite, trois essais
# en 20 s). Six essais, attentes 5, 10, 20, 40 puis 80 s.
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


_BOUNDARY_LOCK = threading.Lock()


def fetch_boundary(relation, cache):
    """Polygone mis en cache une seule fois, même si plusieurs extractions le demandent en même temps."""
    path = (cache / f"boundary-{relation}.json").resolve()
    if not path.is_relative_to(cache.resolve()):
        raise SyncError("boundary_path_outside_cache")
    with _BOUNDARY_LOCK:
        if not path.exists():
            raw = request(
                f"https://polygons.openstreetmap.fr/get_geojson.py?id={relation}&params=0"
            )
            path.write_bytes(raw)
    return path


def load_boundary(relation, cache):
    from shapely.geometry import shape
    from shapely import make_valid
    from shapely.ops import unary_union

    path = fetch_boundary(relation, cache)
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


# Relations OSM des frontières de l'outre-mer, relevées dans les instantanés réussis des 6 et 7 décembre 2026
# (champ boundary_relation de chaque territoire) : la préparation ne dépend plus d'une requête Overpass commune à
# 13 territoires. `prepare --verify-boundaries` (désactivé par défaut) les recoupe avec Overpass (code ISO, niveau
# administratif) et fait échouer la préparation en cas de divergence : on ne corrige jamais en silence.
BOUNDARY_RELATIONS = {
    "GP": 1401835,
    "GF": 1260551,
    "MQ": 1891495,
    "YT": 1259885,
    "RE": 1785276,
    "NC": 3407643,
    "PF": 3412620,
    "WF": 3412448,
    "PM": 3406826,
    "MF": 1891583,
    "BL": 537967,
    "TF": 2186658,
    "FR-CP": 2573009,
}
_IDS_LOCK = threading.Lock()
_ids_cache = None


def shared_boundary_ids():
    """Frontières résolues par Overpass une seule fois ; un échec est mémorisé (pas de nouvelle rafale de requêtes)."""
    global _ids_cache
    with _IDS_LOCK:
        if _ids_cache is None:
            try:
                _ids_cache = ("ok", boundary_ids())
            except SyncError as error:
                _ids_cache = ("error", str(error))
        state, value = _ids_cache
        if state == "error":
            raise SyncError(value)
        return value


def verify_boundaries():
    """Recoupe les relations en dur avec Overpass ; une divergence est signalée, jamais corrigée en silence."""
    found = shared_boundary_ids()
    changed = sorted(iso for iso, relation in BOUNDARY_RELATIONS.items() if found.get(iso) != relation)
    if changed:
        print(f"::warning title=Frontières OSM à revoir::{','.join(changed)}", flush=True)
        raise SyncError("boundary_relation_changed")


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


# Un téléchargement tronqué, ou un fichier publié entre la lecture de la somme et le téléchargement, donne une MD5
# différente (14 décembre 2026 : limousin et midi-pyrenees). Sur désaccord : on relit la somme publiée (si elle a
# changé et correspond au fichier reçu, celui-ci est bon), sinon on retélécharge le fichier ET sa somme, avec une
# attente croissante. La vérification reste stricte : jamais de fichier accepté sans somme concordante.
PBF_ATTEMPTS = 3
GEOFABRIK_ATTEMPTS = 5
GEOFABRIK_MAX_DELAY = 600


def geofabrik(url, **options):
    return request(
        url,
        attempts=GEOFABRIK_ATTEMPTS,
        max_delay=GEOFABRIK_MAX_DELAY,
        **options,
    )


def published_md5(url):
    fields = geofabrik(url + ".md5").decode(errors="replace").split()
    expected = fields[0] if fields else ""
    if not re.fullmatch(r"[0-9a-f]{32}", expected):
        raise SyncError("invalid_source_checksum")
    return expected


def download_pbf(url, work, sleeper=time.sleep, deadline=None):
    if urllib.parse.urlparse(url).hostname != GEOFABRIK:
        raise SyncError("untrusted_source")
    path = work / "source.osm.pbf"
    for attempt in range(PBF_ATTEMPTS):
        check_deadline(deadline)
        expected_md5 = published_md5(url)
        source_hash, received_md5 = geofabrik(url, dest=path, timeout=300, deadline=deadline)
        if received_md5 != expected_md5:
            # Publié entre-temps ? La somme actuelle vaut pour le fichier reçu si elle lui correspond.
            expected_md5 = published_md5(url)
        if received_md5 == expected_md5:
            break
        if attempt == PBF_ATTEMPTS - 1:
            raise SyncError("pbf_checksum_mismatch")
        check_deadline(deadline, 30 * 2**attempt)
        sleeper(30 * 2**attempt)
    check_deadline(deadline)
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
            ids = BOUNDARY_RELATIONS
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


# Téléchargements Geofabrik en parallèle : deux à la fois, pas plus (service gratuit). Les petits territoires passent
# par Overpass, un autre service : ils restent traités un par un, après les extraits Geofabrik.
DOWNLOAD_WORKERS = 2
# Plafonds de territoires manquants : au plus trois extraits Geofabrik (--max-missing 3). Les cinq petits territoires
# Overpass peuvent tous manquer (Overpass en panne ne doit pas bloquer les 30 autres). Sans l'option (0), un seul
# territoire manquant refuse l'import. Au-delà du plafond, on n'importe rien (voir report_missing).
MAX_MISSING_TERRITORIES = 3


def exceeds_missing_limit(codes, max_missing):
    codes = list(codes)
    if not max_missing:
        return bool(codes)
    return len([code for code in codes if code not in SMALL]) > max_missing


def report_missing(codes, errors=None):
    """Signal clair, sans secret : annotations GitHub, sortie d'étape pour l'étape finale qui fait échouer la run."""
    codes = sorted(codes)
    for code in codes:
        reason = (errors or {}).get(code, "absent du snapshot")
        print(f"::warning title=Territoire non mis à jour::{code} : {reason}", flush=True)
    print(f"store-sync: territoires_non_mis_a_jour {','.join(codes)}", file=sys.stderr)
    target = os.environ.get("GITHUB_OUTPUT")
    if target:
        with open(target, "a", encoding="utf-8") as out:
            out.write(f"missing={','.join(codes)}\n")


# Budget de temps de la préparation : au-delà, les territoires non commencés sont marqués manquants. Échéance dure :
# un territoire commencé est lui aussi interrompu (deadline_exceeded). Le job dure au plus 240 min : il reste 40 min
# pour apply, l'archivage et le signalement.
PREPARE_BUDGET_MINUTES = 150
PREPARE_HARD_DEADLINE_MINUTES = 200
def territory_failure(error):
    """Code stable d'un échec propre à un territoire ; relève ce qui doit arrêter toute la préparation."""
    if isinstance(error, SyncError):
        return str(error)
    if isinstance(error, MemoryError) or (
        isinstance(error, OSError) and error.errno in FATAL_ERRNOS
    ):
        raise error
    if isinstance(error, http.client.HTTPException):
        return "network_error"
    if isinstance(error, OSError):
        return "io_error"
    try:
        from shapely.errors import ShapelyError

        if isinstance(error, ShapelyError):
            return "geometry_error"
    except ImportError:
        pass
    if isinstance(error, (ValueError, KeyError, IndexError, TypeError, RuntimeError)):
        return "extraction_invalid"
    return "unexpected_error"


def prepare(*args, **options):
    try:
        return _prepare(*args, **options)
    finally:
        set_run_deadline(None)  # l'échéance ne vaut que pour la préparation (apply parle à Supabase)


def _prepare(
    output,
    selection=None,
    date=None,
    max_missing=0,
    budget_minutes=PREPARE_BUDGET_MINUTES,
    verify=False,
    clock=time.monotonic,
    hard_minutes=PREPARE_HARD_DEADLINE_MINUTES,
):
    """Prépare le snapshot. Un territoire en échec garde ses données précédentes en base (l'import ne ferme ni
    n'efface rien) : jusqu'à ``max_missing`` échecs on importe les autres et on le signale ; au-delà, rien."""
    global _ids_cache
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
    _ids_cache = None
    reset_downloads_pause()
    started = clock()
    set_run_deadline(time.monotonic() + hard_minutes * 60)
    if verify:
        verify_boundaries()
    if any(code in REGIONS for code in selected):
        # Polygone de la France métropolitaine, mis en cache avant les fils ; un échec est repris par chaque territoire.
        try:
            fetch_boundary(1403916, output)
        except SyncError:
            pass

    def extract(code):
        try:
            if cached_source(output / f"{code}.json", code):
                return None
            if clock() - started > budget_minutes * 60:
                print(f"prepare {code}: time_budget_exceeded", flush=True)
                return "time_budget_exceeded"
            prepare_territory(code, locations, date, output, None)
            return None
        except Exception as error:
            # Un échec imprévu reste celui du territoire (code stable, jamais le message) ; disque plein : fatal.
            reason = territory_failure(error)
            suffix = "" if isinstance(error, SyncError) else f" ({type(error).__name__})"
            print(f"prepare {code}: {reason}{suffix}", flush=True)
            return reason

    results = {}
    downloads = [code for code in selected if code not in SMALL]
    with ThreadPoolExecutor(max_workers=DOWNLOAD_WORKERS) as pool:
        for code, reason in zip(downloads, pool.map(extract, downloads)):
            results[code] = reason
    for code in selected:
        if code in SMALL:
            results[code] = extract(code)
    errors = {code: results[code] for code in selected if results.get(code)}
    save_json(output / "preparation.json", {"errors": errors, "expected": TERRITORIES})
    assemble(output, selected)
    # Toujours signalé, même si l'import est refusé : l'étape finale du workflow doit savoir ce qui manque.
    if errors:
        report_missing(errors, errors)
    if exceeds_missing_limit(errors, max_missing):
        raise SyncError(
            "preparation_partial" if not max_missing else "preparation_too_many_missing"
        )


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


def missing_territories(manifest):
    return sorted(set(TERRITORIES) - {s["code"] for s in manifest["sources"]})


def apply(path, client=None, max_missing=None):
    manifest, chunks = read_snapshot(path)
    # Avant tout appel : trop de territoires absents ne s'importe pas (None : seul le serveur contrôle).
    if max_missing is not None and exceeds_missing_limit(
        missing_territories(manifest), max_missing
    ):
        raise SyncError("too_many_missing_territories")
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
    prep.add_argument("--max-missing", type=int, default=0, choices=range(0, 6))
    prep.add_argument("--budget-minutes", type=int, default=PREPARE_BUDGET_MINUTES)
    prep.add_argument(
        "--hard-deadline-minutes", type=int, default=PREPARE_HARD_DEADLINE_MINUTES
    )
    prep.add_argument(
        "--verify-boundaries",
        action="store_true",
        help="Recoupe les relations de frontières en dur avec Overpass (échoue en cas de divergence)",
    )
    app = sub.add_parser("apply", help="Application explicite du snapshot validé")
    app.add_argument("snapshot", type=Path)
    app.add_argument("--max-missing", type=int, default=0, choices=range(0, 6))
    sub.add_parser("health", help="Échoue si aucun succès national depuis neuf jours")
    args = parser.parse_args()
    try:
        if args.command == "prepare":
            prepare(
                args.output,
                args.territory,
                args.date,
                args.max_missing,
                args.budget_minutes,
                args.verify_boundaries,
                hard_minutes=args.hard_deadline_minutes,
            )
        elif args.command == "apply":
            result = apply(args.snapshot, max_missing=args.max_missing)
            missing = missing_territories(read_snapshot(args.snapshot)[0])
            if result["status"] == "partial" and missing:
                # Import partiel voulu : les territoires absents gardent leurs données, la run est signalée.
                report_missing(missing)
            elif result["status"] != "succeeded":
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
