"""Tests sans base distante : données invalides, instantanés, reprises et retries."""

import errno
import http.client
import io
import json
import os
import re
import shutil
import subprocess
from pathlib import Path
import tempfile
import threading
import time
import unittest
from unittest.mock import patch
import urllib.error

import sync


class NormalizationTests(unittest.TestCase):
    def test_normalization_and_fallbacks(self):
        row = sync.normalize(
            "way",
            12,
            {
                "shop": "supermarket",
                "name": "  Épicerie\n été ",
                "brand": "Marque",
                "addr:housenumber": "2",
                "addr:street": " rue  Été ",
                "addr:postcode": "32000",
                "addr:city": "Auch",
            },
            43.6,
            0.5,
        )
        self.assertEqual(row["name"], "Épicerie été")
        self.assertEqual(row["address"], "2 rue Été, 32000 Auch")
        self.assertNotIn("id", row)
        self.assertNotIn("organic_aisle", row)
        self.assertEqual(
            sync.normalize("node", 1, {"shop": "supermarket"}, 0, 0)["name"],
            "Supermarché",
        )

    def test_filter_and_lifecycle(self):
        self.assertIsNone(sync.normalize("node", 1, {"shop": "convenience"}, 0, 0))
        for tag in ("abandoned:shop", "disused:shop", "demolished:shop", "closed"):
            self.assertIsNone(
                sync.normalize("node", 1, {"shop": "supermarket", tag: "yes"}, 0, 0)
            )

    def test_bad_coordinates_or_identity_rejected(self):
        for lat, lng in (
            (float("nan"), 0),
            (0, float("inf")),
            (91, 0),
            (0, -181),
            (None, 0),
            ("1", 0),
        ):
            with self.assertRaises(sync.SyncError):
                sync.normalize("node", 1, {"shop": "supermarket"}, lat, lng)
        for kind, number in (("x", 1), ("node", True), ("node", -1), ("node", 2**53)):
            with self.assertRaises(sync.SyncError):
                sync.normalize(kind, number, {"shop": "supermarket"}, 0, 0)

    def test_duplicate_identity_is_not_physical_merge(self):
        a = dict(osm_type="node", osm_id=1, name="A")
        b = dict(osm_type="way", osm_id=1, name="A")
        self.assertEqual(len(sync.unique([a, a, b])), 2)
        with self.assertRaises(sync.SyncError):
            sync.unique([a, {**a, "name": "B"}])


class SnapshotTests(unittest.TestCase):
    def setUp(self):
        sync.SNAPSHOT_TEMP_ROOT.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.temp = tempfile.TemporaryDirectory(dir=sync.SNAPSHOT_TEMP_ROOT)
        self.root = Path(self.temp.name)
        self.addCleanup(self.temp.cleanup)
        timestamp = sync.now().isoformat()
        self.rows = [
            {
                **sync.normalize("node", i + 1, {"shop": "supermarket"}, 43, 1),
                "territory": "corse",
                "source_at": timestamp,
            }
            for i in range(501)
        ]
        source = dict(
            code="corse",
            count=501,
            rejected=0,
            source_at=timestamp,
            empty_verified=False,
            sha256=sync.digest(self.rows),
            rows=self.rows,
        )
        sync.save_json(self.root / "corse.json", source)
        sync.assemble(self.root, ["corse"])
        self.path = self.root / "snapshot.json"

    def test_batches_and_immutable_resume(self):
        manifest, batches = sync.read_snapshot(self.path)
        self.assertEqual([len(x) for x in batches], [500, 1])
        calls = []

        class Client:
            def rpc(self, name, args):
                calls.append((name, args))
                if name == "store_sync_begin":
                    return {"id": "run", "status": "running", "next_batch": 1}
                if name == "store_sync_batch":
                    return 2
                return {"status": "partial"}

        sync.apply(self.path, Client())
        self.assertEqual(calls[1][1]["p_batch"], 1)
        self.assertEqual(calls[1][1]["p_payload"], sync.canonical(batches[1]).decode())
        self.assertEqual(calls[0][1]["p_digest"], sync.digest(manifest))

    def test_completed_run_does_not_write_again(self):
        class Client:
            calls = 0

            def rpc(self, name, args):
                self.calls += 1
                return {"id": "run", "status": "succeeded", "next_batch": 2}

        client = Client()
        sync.apply(self.path, client)
        self.assertEqual(client.calls, 1)

    def test_tampering_is_rejected_before_credentials_or_network(self):
        data = json.loads(self.path.read_bytes())
        data["rows"][0]["name"] = "Changed"
        sync.save_json(self.path, data)
        with self.assertRaisesRegex(sync.SyncError, "checksum"):
            sync.apply(self.path)

    def test_stale_and_rejected_sources(self):
        data = json.loads((self.root / "corse.json").read_bytes())
        for changed in (
            {"source_at": "2000-01-01T00:00:00Z"},
            {"rejected": 1},
            {"count": 0},
        ):
            with self.assertRaises(sync.SyncError):
                sync.validate_source({**data, **changed})

    def test_prepare_resumes_failed_source_without_reextracting_valid_cache(self):
        cached = (self.root / "corse.json").read_bytes()
        selected = ["corse", "guadeloupe"]
        with patch.object(sync, "request", return_value=b'{"features":[]}'), patch.object(
            sync, "prepare_territory", side_effect=sync.SyncError("http_502_exhausted")
        ) as extract:
            with self.assertRaisesRegex(sync.SyncError, "preparation_partial"):
                sync.prepare(self.root, selection=selected)
            self.assertEqual([call.args[0] for call in extract.call_args_list], ["guadeloupe"])
        self.assertEqual((self.root / "corse.json").read_bytes(), cached)
        self.assertEqual(
            json.loads((self.root / "preparation.json").read_bytes())["errors"],
            {"guadeloupe": "http_502_exhausted"},
        )

        def recover(code, locations, date, output, ids):
            source = json.loads(cached)
            rows = [{**self.rows[0], "osm_id": 9000, "territory": code}]
            source.update(code=code, rows=rows, count=1, sha256=sync.digest(rows))
            sync.save_json(output / f"{code}.json", source)
            return ids

        with patch.object(sync, "request", return_value=b'{"features":[]}'), patch.object(
            sync, "prepare_territory", side_effect=recover
        ) as extract:
            sync.prepare(self.root, selection=selected)
            self.assertEqual([call.args[0] for call in extract.call_args_list], ["guadeloupe"])
        self.assertEqual((self.root / "corse.json").read_bytes(), cached)
        self.assertEqual(json.loads((self.root / "preparation.json").read_bytes())["errors"], {})
        manifest, batches = sync.read_snapshot(self.path)
        self.assertEqual([source["code"] for source in manifest["sources"]], selected)
        self.assertEqual(sum(map(len, batches)), 502)

    def test_partial_manifest_cannot_invent_missing_territory(self):
        sync.assemble(self.root, ["corse", "guadeloupe"])
        manifest, _ = sync.read_snapshot(self.path)
        self.assertEqual([s["code"] for s in manifest["sources"]], ["corse"])


class RequestTests(unittest.TestCase):
    def test_no_retry_on_auth_and_no_remote_body_in_error(self):
        error = urllib.error.HTTPError(
            "https://example.test", 401, "secret", {}, io.BytesIO(b"secret")
        )
        with patch("urllib.request.urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(sync.SyncError, "^http_401$"):
                sync.request("https://example.test", sleeper=lambda _: None)
            self.assertEqual(call.call_count, 1)

    def test_bounded_retry_and_retry_after(self):
        delays = []
        error = urllib.error.HTTPError(
            "https://example.test", 429, "", {"Retry-After": "11"}, None
        )
        with patch("urllib.request.urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(sync.SyncError, "exhausted"):
                sync.request("https://example.test", sleeper=delays.append)
            self.assertEqual(call.call_count, 3)
            self.assertEqual(delays, [11, 11])

    def test_wrong_project_refuses_to_send_secret(self):
        with patch.dict(
            "os.environ",
            {"SUPABASE_URL": "https://other.example", "SUPABASE_SECRET_KEY": "secret"},
        ):
            with self.assertRaisesRegex(sync.SyncError, "target_or_secret"):
                sync.Client()


class GeometryTests(unittest.TestCase):
    def test_nodes_ways_and_non_polygon_relations(self):
        import osmium

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            # Une relation site n'est pas un multipolygone : ses membres doivent
            # tout de même produire un centre, sans dépendre d'Overpass.
            xml = root / "fixture.osm"
            xml.write_text(
                """<osm version="0.6">
              <node id="1" lat="43" lon="1"><tag k="shop" v="supermarket"/></node>
              <node id="2" lat="43" lon="1"/>
              <node id="3" lat="45" lon="3"/>
              <way id="10"><nd ref="2"/><nd ref="3"/><tag k="shop" v="supermarket"/></way>
              <relation id="20"><member type="way" ref="10" role=""/>
                <tag k="type" v="site"/><tag k="shop" v="supermarket"/></relation>
            </osm>"""
            )
            header = osmium.io.Header()
            header.set(
                "osmosis_replication_timestamp",
                sync.now().strftime("%Y-%m-%dT%H:%M:%SZ"),
            )
            pbf = root / "fixture.osm.pbf"
            with osmium.SimpleWriter(str(pbf), header=header) as writer:
                for obj in osmium.FileProcessor(str(xml)):
                    writer.add(obj)
            rows, _, rejected = sync.pbf_rows(pbf, root)
            self.assertEqual(rejected, 0)
            self.assertEqual([r["osm_type"] for r in rows], ["node", "relation", "way"])
            self.assertEqual(
                [(r["lat"], r["lng"]) for r in rows], [(43, 1), (44, 2), (44, 2)]
            )

    def test_nested_boundary_components_are_a_union(self):
        geometry = {
            "type": "MultiPolygon",
            "coordinates": [
                [[[0, 0], [4, 0], [4, 4], [0, 4], [0, 0]]],
                [[[1, 1], [2, 1], [2, 2], [1, 2], [1, 1]]],
            ],
        }
        from shapely.geometry import Point

        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "boundary-1.json").write_text(json.dumps(geometry))
            boundary, checksum = sync.load_boundary(1, root)
            self.assertTrue(boundary.is_valid)
            self.assertTrue(boundary.covers(Point(1.5, 1.5)))
            self.assertFalse(boundary.covers(Point(5, 5)))
            self.assertEqual(len(checksum), 64)


class PathTests(unittest.TestCase):
    def test_cli_paths_cannot_escape_snapshot_roots(self):
        outside = Path.home() / ".store-sync-denied" / "snapshot.json"
        with patch.object(sync, "request") as remote:
            with self.assertRaisesRegex(sync.SyncError, "outside_allowed_roots"):
                sync.prepare(outside)
            remote.assert_not_called()
        with self.assertRaisesRegex(sync.SyncError, "outside_allowed_roots"):
            sync.read_snapshot(outside)

    def test_publicly_writable_cache_is_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp).resolve()
            root.chmod(0o777)
            with patch.object(sync, "SNAPSHOT_TEMP_ROOT", root):
                path = root / "snapshot.json"
                with self.assertRaisesRegex(sync.SyncError, "cache_not_private"):
                    sync.snapshot_path(path)
            root.chmod(0o700)

    def test_symlink_cannot_escape_allowed_root(self):
        sync.SNAPSHOT_TEMP_ROOT.mkdir(parents=True, exist_ok=True, mode=0o700)
        with tempfile.TemporaryDirectory(dir=sync.SNAPSHOT_TEMP_ROOT) as temp:
            link = Path(temp) / "escape"
            link.symlink_to(Path.home(), target_is_directory=True)
            with self.assertRaisesRegex(sync.SyncError, "outside_allowed_roots"):
                sync.snapshot_path(link / "private.json")


if __name__ == "__main__":
    unittest.main()


GEOFABRIK_PBF = "https://download.geofabrik.de/europe/france/limousin-261214.osm.pbf"


class RobustRetryTests(unittest.TestCase):
    def setUp(self):
        sync.reset_downloads_pause()
        self.addCleanup(sync.reset_downloads_pause)

    def test_502_backoff_grows_and_overpass_gets_six_attempts(self):
        error = urllib.error.HTTPError("https://example.test", 502, "", {}, None)
        delays = []
        with patch("urllib.request.urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(sync.SyncError, "^http_502_exhausted$"):
                sync.request(
                    "https://example.test", sleeper=delays.append, attempts=5
                )
        self.assertEqual(call.call_count, 5)
        self.assertEqual(len(delays), 4)
        self.assertTrue(all(a < b for a, b in zip(delays, delays[1:])), delays)
        with patch("urllib.request.urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(sync.SyncError, "exhausted"):
                sync.overpass("q", sleeper=lambda _: None)
        self.assertEqual(call.call_count, sync.OVERPASS_ATTEMPTS)
        self.assertEqual(sync.OVERPASS_ATTEMPTS, 6)

    def test_retry_after_is_never_undercut_and_too_long_is_abandoned(self):
        error = urllib.error.HTTPError(
            "https://example.test", 429, "", {"Retry-After": "90"}, None
        )
        delays = []
        with patch("urllib.request.urlopen", side_effect=error):
            with self.assertRaises(sync.SyncError):
                sync.request("https://example.test", sleeper=delays.append, attempts=3)
        self.assertEqual(delays, [90, 90], "jamais de reprise avant Retry-After")
        long = urllib.error.HTTPError(
            "https://example.test", 429, "", {"Retry-After": "900"}, None
        )
        with patch("urllib.request.urlopen", side_effect=long) as call:
            with self.assertRaisesRegex(sync.SyncError, "^http_429_exhausted$"):
                sync.request("https://example.test", sleeper=lambda _: None)
            self.assertEqual(call.call_count, 1)

    def test_geofabrik_allows_a_longer_retry_after_and_pauses_other_downloads(self):
        error = urllib.error.HTTPError(
            "https://download.geofabrik.de/x", 429, "", {"Retry-After": "300"}, None
        )
        ok = io.BytesIO(b"fin")
        ok.__enter__ = lambda self: self
        ok.__exit__ = lambda self, *a: None
        delays = []
        with patch("urllib.request.urlopen", side_effect=[error, ok]):
            self.assertEqual(
                sync.request(
                    "https://download.geofabrik.de/x",
                    sleeper=delays.append,
                    max_delay=sync.GEOFABRIK_MAX_DELAY,
                ),
                b"fin",
            )
        self.assertEqual(delays[0], 300)
        # Un autre téléchargement lancé pendant la pause attend lui aussi avant sa première requête.
        pauses = []
        with patch("urllib.request.urlopen", return_value=io.BytesIO(b"x")) as call:
            call.return_value.__enter__ = lambda self: self
            call.return_value.__exit__ = lambda self, *a: None
            sync.request("https://download.geofabrik.de/y", sleeper=pauses.append)
        self.assertTrue(pauses and 0 < pauses[0] <= 300, pauses)

    def test_checksum_published_in_between_is_reread_without_downloading_again(self):
        old, new = "a" * 32, "b" * 32
        md5_values = iter([old, new])
        pbf_calls = []

        def fake(url, **options):
            if url.endswith(".md5"):
                return next(md5_values).encode()
            pbf_calls.append(url)
            return "hash", new

        with tempfile.TemporaryDirectory() as work, patch.object(
            sync, "request", fake
        ), patch.object(sync, "pbf_rows", return_value=([], "t", 0)):
            sync.download_pbf(GEOFABRIK_PBF, Path(work), sleeper=lambda _: None)
        self.assertEqual(len(pbf_calls), 1)

    def test_checksum_mismatch_downloads_file_and_md5_again_with_growing_wait(self):
        good, bad = "a" * 32, "c" * 32
        urls, waits = [], []
        received = iter([bad, bad, good])

        def fake(url, **options):
            urls.append(url.rsplit("/", 1)[1])
            if url.endswith(".md5"):
                return good.encode()
            return "hash", next(received)

        with tempfile.TemporaryDirectory() as work, patch.object(
            sync, "request", fake
        ), patch.object(sync, "pbf_rows", return_value=([], "t", 0)):
            sync.download_pbf(GEOFABRIK_PBF, Path(work), sleeper=waits.append)
        # Chaque essai relit la somme publiée, puis le fichier ; la somme est relue aussi après un désaccord.
        self.assertEqual(urls.count("limousin-261214.osm.pbf"), 3)
        self.assertGreaterEqual(urls.count("limousin-261214.osm.pbf.md5"), 3)
        self.assertEqual(len(waits), 2)
        self.assertLess(waits[0], waits[1])
        # Toujours faux : refus, aucune donnée acceptée.
        with tempfile.TemporaryDirectory() as work, patch.object(
            sync, "request", lambda url, **o: good.encode() if url.endswith(".md5") else ("h", bad)
        ), patch.object(sync, "pbf_rows") as parse:
            with self.assertRaisesRegex(sync.SyncError, "^pbf_checksum_mismatch$"):
                sync.download_pbf(GEOFABRIK_PBF, Path(work), sleeper=lambda _: None)
            parse.assert_not_called()


class PartialImportTests(unittest.TestCase):
    def setUp(self):
        sync.SNAPSHOT_TEMP_ROOT.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.temp = tempfile.TemporaryDirectory(dir=sync.SNAPSHOT_TEMP_ROOT)
        self.root = Path(self.temp.name)
        self.addCleanup(self.temp.cleanup)
        sync.reset_downloads_pause()
        self.timestamp = sync.now().isoformat()

    def source(self, code, osm_id):
        rows = [
            {
                **sync.normalize("node", osm_id, {"shop": "supermarket"}, 43, 1),
                "territory": code,
                "source_at": self.timestamp,
            }
        ]
        return dict(
            code=code,
            count=1,
            rejected=0,
            source_at=self.timestamp,
            empty_verified=False,
            sha256=sync.digest(rows),
            rows=rows,
        )

    def fake_territory(self, failing):
        def run(code, locations, date, output, ids):
            if code in failing:
                raise sync.SyncError("http_502_exhausted")
            sync.save_json(output / f"{code}.json", self.source(code, TERRITORY_IDS[code]))
            return ids

        return run

    def prepare(self, failing, max_missing):
        with patch.object(sync, "request", return_value=b'{"features":[]}'), patch.object(
            sync, "prepare_territory", side_effect=self.fake_territory(failing)
        ):
            sync.prepare(self.root, max_missing=max_missing)

    def test_missing_territory_is_reported_others_are_imported_and_nothing_else_is_sent(self):
        out = self.root / "github-output"
        with patch.dict(os.environ, {"GITHUB_OUTPUT": str(out)}):
            self.prepare({"limousin"}, sync.MAX_MISSING_TERRITORIES)
        self.assertEqual(out.read_text(), "missing=limousin\n")
        preparation = json.loads((self.root / "preparation.json").read_bytes())
        self.assertEqual(preparation["errors"], {"limousin": "http_502_exhausted"})
        manifest, batches = sync.read_snapshot(self.root / "snapshot.json")
        codes = [s["code"] for s in manifest["sources"]]
        self.assertNotIn("limousin", codes)
        self.assertEqual(len(codes), len(sync.TERRITORIES) - 1)
        self.assertEqual(sum(map(len, batches)), len(sync.TERRITORIES) - 1)
        # Aucune ligne, aucun code du territoire manquant n'est envoyé : ses magasins restent tels quels en base.
        calls = []

        class Client:
            def rpc(self, name, args):
                calls.append((name, args))
                if name == "store_sync_begin":
                    return {"id": "run", "status": "running", "next_batch": 0}
                if name == "store_sync_batch":
                    return args["p_batch"] + 1
                return {"status": "partial"}

        result = sync.apply(
            self.root / "snapshot.json", Client(), max_missing=sync.MAX_MISSING_TERRITORIES
        )
        self.assertEqual(result["status"], "partial")
        sent = json.dumps(calls)
        self.assertNotIn("limousin", sent)
        self.assertEqual({c[0] for c in calls}, {"store_sync_begin", "store_sync_batch", "store_sync_finish"})
        # Pas de RPC qui supprimerait, fermerait ou masquerait quoi que ce soit.
        self.assertFalse([c for c in calls if "delete" in c[0] or "close" in c[0] or "hide" in c[0]])

    def test_too_many_missing_territories_import_nothing(self):
        failing = set(sync.TERRITORIES[:4])
        with self.assertRaisesRegex(sync.SyncError, "^preparation_too_many_missing$"):
            self.prepare(failing, sync.MAX_MISSING_TERRITORIES)

        class Client:
            def rpc(self, *a):
                raise AssertionError("aucun appel attendu")

        with self.assertRaisesRegex(sync.SyncError, "^too_many_missing_territories$"):
            sync.apply(
                self.root / "snapshot.json",
                Client(),
                max_missing=sync.MAX_MISSING_TERRITORIES,
            )

    def test_default_stays_strict_without_the_option(self):
        with self.assertRaisesRegex(sync.SyncError, "^preparation_partial$"):
            self.prepare({"limousin"}, 0)

    def test_cli_partial_import_exits_ok_and_flags_missing_complete_one_is_silent(self):
        self.prepare({"limousin"}, sync.MAX_MISSING_TERRITORIES)
        out = self.root / "out"

        class Client:
            status = "partial"

            def rpc(self, name, args=None):
                if name == "store_sync_begin":
                    return {"id": "run", "status": "running", "next_batch": 0}
                if name == "store_sync_batch":
                    return args["p_batch"] + 1
                return {"status": self.status}

        argv = ["sync.py", "apply", str(self.root / "snapshot.json"), "--max-missing", "3"]
        with patch.object(sync, "Client", Client), patch.dict(
            os.environ, {"GITHUB_OUTPUT": str(out)}
        ), patch("sys.argv", argv):
            self.assertEqual(sync.main(), 0)
        self.assertEqual(out.read_text(), "missing=limousin\n")
        # Sans l'option, le même snapshot partiel est refusé avant tout appel.
        with patch.object(sync, "Client", Client), patch("sys.argv", argv[:3]):
            self.assertEqual(sync.main(), 1)

    def test_downloads_run_two_at_a_time_and_overpass_territories_afterwards(self):
        lock = threading.Lock()
        state = {"now": 0, "max": 0, "small_while_busy": False, "small_seen": False}

        def run(code, locations, date, output, ids):
            small = code in sync.SMALL
            with lock:
                state["now"] += 1
                state["max"] = max(state["max"], state["now"])
                if small:
                    state["small_seen"] = True
                    state["small_while_busy"] |= state["now"] > 1
                elif state["small_seen"]:
                    state["small_while_busy"] = True
            time.sleep(0.01)
            sync.save_json(output / f"{code}.json", self.source(code, TERRITORY_IDS[code]))
            with lock:
                state["now"] -= 1
            return ids

        with patch.object(sync, "request", return_value=b'{"features":[]}'), patch.object(
            sync, "prepare_territory", side_effect=run
        ):
            sync.prepare(self.root)
        self.assertEqual(state["max"], 2)
        self.assertEqual(sync.DOWNLOAD_WORKERS, 2)
        self.assertFalse(state["small_while_busy"], "Overpass sollicité en parallèle ou avant la fin")

    def test_daily_health_threshold_is_unchanged_and_partial_imports_do_not_count(self):
        sql = Path(__file__).resolve().parents[2].joinpath(
            "supabase/migrations/20261206100028_france_stores_sync.sql"
        ).read_text()
        health = sql[sql.index("function public.store_sync_health") :]
        self.assertIn("interval '9 days'", health)
        self.assertIn("where status = 'succeeded'", health)
        self.assertNotIn("partial", health.split("$$;")[0])


TERRITORY_IDS = {code: 1000 + i for i, code in enumerate(sync.TERRITORIES)}


class FollowUpTests(unittest.TestCase):
    """Isolation des erreurs imprévues, frontières, budget de temps, pause partagée, messages du workflow."""

    def setUp(self):
        sync.SNAPSHOT_TEMP_ROOT.mkdir(parents=True, exist_ok=True, mode=0o700)
        self.temp = tempfile.TemporaryDirectory(dir=sync.SNAPSHOT_TEMP_ROOT)
        self.root = Path(self.temp.name)
        self.addCleanup(self.temp.cleanup)
        sync.reset_downloads_pause()
        self.addCleanup(sync.reset_downloads_pause)
        self.timestamp = sync.now().isoformat()
        self.output = self.root / "github-output"

    def source(self, code):
        rows = [
            {
                **sync.normalize("node", TERRITORY_IDS[code], {"shop": "supermarket"}, 43, 1),
                "territory": code,
                "source_at": self.timestamp,
            }
        ]
        return dict(
            code=code, count=1, rejected=0, source_at=self.timestamp,
            empty_verified=False, sha256=sync.digest(rows), rows=rows,
        )

    def prepare(self, failures=None, selection=None, max_missing=5, **options):
        failures = failures or {}

        def run(code, locations, date, output, ids):
            if code in failures:
                raise failures[code]
            sync.save_json(output / f"{code}.json", self.source(code))
            return ids

        with patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)}), patch.object(
            sync, "request", return_value=b'{"features":[]}'
        ), patch.object(sync, "prepare_territory", side_effect=run):
            sync.prepare(self.root, selection=selection, max_missing=max_missing, **options)

    # 1. Une erreur imprévue sur un territoire ne fait pas échouer toute la préparation.
    def test_unexpected_error_on_one_territory_is_isolated_with_a_stable_code(self):
        from shapely.errors import GEOSException

        failures = {
            "limousin": IndexError("secret-md5-vide"),
            "picardie": http.client.BadStatusLine("secret-ligne"),
            "lorraine": GEOSException("secret-geometrie"),
            "centre": OSError(errno.EIO, "secret-chemin /home/runner/x"),
            "alsace": ZeroDivisionError("secret"),
        }
        self.prepare(failures)
        errors = json.loads((self.root / "preparation.json").read_bytes())["errors"]
        self.assertEqual(
            errors,
            {
                "limousin": "extraction_invalid",
                "picardie": "network_error",
                "lorraine": "geometry_error",
                "centre": "io_error",
                "alsace": "unexpected_error",
            },
        )
        self.assertNotIn("secret", json.dumps(errors))
        manifest, _ = sync.read_snapshot(self.root / "snapshot.json")
        self.assertEqual(len(manifest["sources"]), len(sync.TERRITORIES) - 5)
        self.assertEqual(self.output.read_text(), "missing=alsace,centre,limousin,lorraine,picardie\n")

    def test_the_limit_still_applies_to_unexpected_errors(self):
        with self.assertRaisesRegex(sync.SyncError, "^preparation_too_many_missing$"):
            self.prepare({c: IndexError("x") for c in sync.REGIONS[:4]}, max_missing=3)

    def test_full_disk_stays_fatal(self):
        with self.assertRaises(OSError) as raised:
            self.prepare({"limousin": OSError(errno.ENOSPC, "No space left on device")})
        self.assertEqual(raised.exception.errno, errno.ENOSPC)

    def test_empty_published_checksum_is_a_stable_error_not_an_index_error(self):
        with patch.object(sync, "request", return_value=b""), tempfile.TemporaryDirectory() as work:
            with self.assertRaisesRegex(sync.SyncError, "^invalid_source_checksum$"):
                sync.download_pbf(GEOFABRIK_PBF, Path(work), sleeper=lambda _: None)

    # 2. Frontières : plus de requête Overpass commune, et un échec est mémorisé.
    def test_boundaries_are_built_in_and_prepare_makes_no_overpass_request(self):
        isos = set((sync.PBF_OVERSEAS | sync.SMALL).values())
        self.assertEqual(set(sync.BOUNDARY_RELATIONS), isos)
        seen = {}

        def extract(code, relation, url, output):
            seen[code] = relation
            return {**self.source(code), "outside": 0}

        with patch.object(sync, "overpass", side_effect=AssertionError("Overpass sollicité")), patch.object(
            sync, "extract_source", side_effect=extract
        ):
            for code in list(sync.PBF_OVERSEAS) + list(sync.SMALL):
                sync.prepare_territory(code, {c: f"https://download.geofabrik.de/{c}-latest.osm.pbf" for c in sync.PBF_OVERSEAS}, "261214", self.root, None)
        self.assertEqual(seen["guadeloupe"], 1401835)
        self.assertEqual(seen["clipperton"], 2573009)
        self.assertEqual(len(set(seen.values())), 13)

    def test_failed_boundary_lookup_is_remembered(self):
        sync._ids_cache = None
        self.addCleanup(setattr, sync, "_ids_cache", None)
        with patch.object(sync, "overpass", side_effect=sync.SyncError("http_502_exhausted")) as call:
            for _ in range(13):
                with self.assertRaisesRegex(sync.SyncError, "^http_502_exhausted$"):
                    sync.shared_boundary_ids()
        self.assertEqual(call.call_count, 1)

    def test_verify_boundaries_flags_a_changed_relation_and_is_off_by_default(self):
        sync._ids_cache = None
        self.addCleanup(setattr, sync, "_ids_cache", None)
        same = dict(sync.BOUNDARY_RELATIONS)
        with patch.object(sync, "boundary_ids", return_value=same):
            sync.verify_boundaries()
        sync._ids_cache = None
        with patch.object(sync, "boundary_ids", return_value={**same, "GP": 1}):
            with self.assertRaisesRegex(sync.SyncError, "^boundary_relation_changed$"):
                sync.verify_boundaries()
        sync._ids_cache = None
        with patch.object(sync, "boundary_ids", side_effect=AssertionError("non demandé")):
            self.prepare(selection=["corse"])

    # 3. Budget de temps global.
    def test_time_budget_marks_remaining_territories_missing_and_still_reports(self):
        now = [0.0]

        def run(code, locations, date, output, ids):
            now[0] += 60 * 60  # une heure par territoire
            sync.save_json(output / f"{code}.json", self.source(code))
            return ids

        with patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)}), patch.object(
            sync, "request", return_value=b'{"features":[]}'
        ), patch.object(sync, "prepare_territory", side_effect=run):
            sync.prepare(
                self.root, selection=list(sync.SMALL), max_missing=5,
                budget_minutes=150, clock=lambda: now[0],
            )
        errors = json.loads((self.root / "preparation.json").read_bytes())["errors"]
        self.assertEqual(list(errors.values()), ["time_budget_exceeded"] * 2)
        self.assertEqual(len(errors), 2, "trois territoires faits dans le budget, deux marqués manquants")
        self.assertEqual(self.output.read_text(), "missing=" + ",".join(sorted(errors)) + "\n")
        # Au-delà de la limite : refus, mais le signalement a quand même été écrit.
        self.output.unlink()
        now[0] = 0.0
        shutil.rmtree(self.root)
        self.root.mkdir(mode=0o700)
        with patch.dict(os.environ, {"GITHUB_OUTPUT": str(self.output)}), patch.object(
            sync, "request", return_value=b'{"features":[]}'
        ), patch.object(sync, "prepare_territory", side_effect=run):
            with self.assertRaisesRegex(sync.SyncError, "^preparation_too_many_missing$"):
                sync.prepare(
                    self.root, selection=list(sync.SMALL), max_missing=1,
                    budget_minutes=150, clock=lambda: now[0],
                )
        self.assertTrue(self.output.read_text().startswith("missing="))

    def test_budget_is_well_under_the_job_timeout(self):
        timeout = int(re.search(r"timeout-minutes: (\d+)", WORKFLOW.read_text()).group(1))
        self.assertLessEqual(sync.PREPARE_BUDGET_MINUTES + 60, timeout)
        self.assertGreater(sync.PREPARE_BUDGET_MINUTES, 0)

    # 5. La pause partagée est relue après l'attente.
    def test_shared_pause_is_rechecked_after_waiting(self):
        clock = [1000.0]
        waits = []

        def sleeper(delay):
            waits.append(delay)
            clock[0] += delay
            if len(waits) == 1:
                sync.hold_downloads(7)  # un autre fil reçoit un nouveau Retry-After pendant l'attente

        with patch.object(sync.time, "monotonic", lambda: clock[0]):
            sync.hold_downloads(10)
            sync.wait_downloads_pause(sleeper)
        self.assertEqual(waits, [10, 7])

    # 5. Messages de l'étape de signalement du workflow.
    def run_report_step(self, mode, apply_outcome):
        text = WORKFLOW.read_text()
        start = text.index("      - name: Signaler les territoires non mis à jour")
        step = text[start : text.index("      - name:", start + 10)]
        script = step.split("        run: |\n", 1)[1]
        script = "\n".join(line[10:] for line in script.splitlines())
        summary = self.root / "summary"
        summary.unlink(missing_ok=True)
        env = {
            **os.environ, "MODE": mode, "APPLY_OUTCOME": apply_outcome,
            "MISSING_PREPARE": "limousin,taaf", "MISSING_APPLY": "",
            "GITHUB_STEP_SUMMARY": str(summary),
        }
        done = subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True)
        return done.returncode, done.stdout, summary.read_text()

    def test_report_step_only_says_partial_import_when_apply_succeeded(self):
        code, out, summary = self.run_report_step("apply", "success")
        self.assertEqual(code, 1)
        self.assertIn("::error title=Import partiel::", out)
        self.assertIn("limousin,taaf", summary)
        for mode, outcome in (("apply", "failure"), ("apply", "skipped")):
            code, out, summary = self.run_report_step(mode, outcome)
            self.assertEqual(code, 1)
            self.assertIn("::error title=Aucun import::", out)
            self.assertNotIn("Import partiel", out + summary)
        code, out, summary = self.run_report_step("dry-run", "skipped")
        self.assertEqual(code, 1)
        self.assertIn("::error title=Dry-run, aucun import::", out)
        self.assertNotIn("Import partiel", out + summary)


WORKFLOW = Path(__file__).resolve().parents[2] / ".github/workflows/stores-sync.yml"
