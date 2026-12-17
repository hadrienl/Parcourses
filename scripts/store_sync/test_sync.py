"""Tests sans base distante : données invalides, instantanés, reprises et retries."""

import io
import json
from pathlib import Path
import tempfile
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

    def test_overpass_survives_a_long_502_burst_but_stays_bounded(self):
        error = urllib.error.HTTPError("https://example.test", 502, "", {}, None)
        ok = io.BytesIO(
            json.dumps(
                {"osm3s": {"timestamp_osm_base": "2999-01-01T00:00:00Z"}, "elements": []}
            ).encode()
        )
        ok.__enter__ = lambda self: self
        ok.__exit__ = lambda self, *a: None
        delays = []
        with patch("urllib.request.urlopen", side_effect=[error] * 4 + [ok]) as call:
            with patch.object(sync, "fresh", return_value=True):
                data, _, _ = sync.overpass("q", sleeper=delays.append)
        self.assertEqual(data["elements"], [])
        self.assertEqual(call.call_count, 5)
        self.assertEqual(len(delays), 4)
        # Attentes croissantes, jamais plus de deux minutes.
        self.assertTrue(all(a < b <= 120 for a, b in zip(delays, delays[1:])), delays)
        with patch("urllib.request.urlopen", side_effect=error) as call:
            with self.assertRaisesRegex(sync.SyncError, "^http_502_exhausted$"):
                sync.overpass("q", sleeper=lambda _: None)
            self.assertEqual(call.call_count, sync.OVERPASS_ATTEMPTS)

    def test_pbf_checksum_mismatch_is_downloaded_again_then_refused(self):
        good = "a" * 32
        bad = "b" * 32
        calls = []

        def fake_request(url, dest=None, **_):
            calls.append(url)
            if url.endswith(".md5"):
                return (good + "  file").encode()
            return "hash", (bad if calls.count(url) == 1 else good)

        url = "https://download.geofabrik.de/europe/france/limousin-261214.osm.pbf"
        with tempfile.TemporaryDirectory() as work, patch.object(
            sync, "request", fake_request
        ), patch.object(sync, "pbf_rows", return_value=([], "t", 0)):
            result = sync.download_pbf(url, Path(work), sleeper=lambda _: None)
        self.assertEqual(result[3], "hash")
        self.assertEqual(calls.count(url), 2, "un seul retéléchargement attendu")

        # Toujours faux : refus après trois essais, sans rien accepter.
        def always_bad(url, dest=None, **_):
            if url.endswith(".md5"):
                return good.encode()
            return "hash", bad

        with tempfile.TemporaryDirectory() as work, patch.object(
            sync, "request", always_bad
        ):
            with self.assertRaisesRegex(sync.SyncError, "^pbf_checksum_mismatch$"):
                sync.download_pbf(url, Path(work), sleeper=lambda _: None)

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
