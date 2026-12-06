"""Régressions multi-sessions PostgreSQL, uniquement sur la pile Docker locale de CI."""

import json
import os
import subprocess
import time
import threading
import unittest
import uuid

import sync

LOCAL_PSQL = [
    "docker",
    "exec",
    "-i",
    "supabase_db_parcourses",
    "psql",
    "-X",
    "-qAt",
    "-U",
    "postgres",
    "-v",
    "ON_ERROR_STOP=1",
]


def literal(value):
    return "'" + str(value).replace("'", "''") + "'"


def database(sql):
    result = subprocess.run(
        LOCAL_PSQL, input=sql, text=True, capture_output=True, timeout=15
    )
    if result.returncode:
        raise RuntimeError(result.stderr)
    return result.stdout.strip()


def begin_sql(manifest, owner):
    return (
        "select public.store_sync_begin("
        + ",".join(
            [
                literal(sync.digest(manifest)),
                literal(sync.canonical(manifest).decode()),
                literal(owner),
            ]
        )
        + ");"
    )


def batch_sql(run_id, owner, batch, rows):
    return (
        "select public.store_sync_batch("
        + ",".join(
            [
                literal(run_id),
                literal(owner),
                str(batch),
                literal(sync.canonical(rows).decode()),
            ]
        )
        + ");"
    )


def finish_sql(run_id, owner):
    return f"select public.store_sync_finish({literal(run_id)},{literal(owner)});"


@unittest.skipUnless(
    os.environ.get("STORE_SYNC_LOCAL_TESTS") == "1", "pile locale non demandée"
)
class DatabaseConcurrencyTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # Ne pas lancer ces fixtures sur une pile ayant déjà un journal d'exploitation.
        if database("select count(*) from store_sync.runs;") != "0":
            raise RuntimeError("Les tests de concurrence exigent un journal local vide")

    def setUp(self):
        self.marker = str(uuid.uuid4())
        self.fixture_name = "Sync review fixture " + self.marker
        self.base_id = 4_000_000_000_000 + uuid.uuid4().int % 1_000_000_000
        self.processes = []

    def tearDown(self):
        for process in self.processes:
            if process.poll() is None:
                process.kill()
            process.communicate(timeout=10)
        # Fixtures synthétiques de cette exécution seulement ; jamais un magasin existant.
        predicate = "manifest ->> 'test_session' = " + literal(self.marker)
        runs = "select id from store_sync.runs where " + predicate
        database(
            f"""begin;
            update store_sync.lease set run_id=null,owner=null,expires_at='-infinity'
              where run_id in ({runs});
            delete from store_sync.batches where run_id in ({runs});
            delete from store_sync.runs where {predicate};
            delete from public.stores where osm_id between {self.base_id} and {self.base_id+100}
              and name={literal(self.fixture_name)};
            commit;"""
        )

    def fixture(self, count, sizes):
        timestamp = sync.now().isoformat()
        rows = [
            dict(
                osm_type="node",
                osm_id=self.base_id + i,
                name=self.fixture_name,
                chain=None,
                address=None,
                lat=-80,
                lng=0,
                territory="corse",
                source_at=timestamp,
            )
            for i in range(count)
        ]
        chunks, offset = [], 0
        for size in sizes:
            chunks.append(rows[offset : offset + size])
            offset += size
        manifest = dict(
            version=1,
            test_session=self.marker,
            nonce=str(uuid.uuid4()),
            sources=[
                dict(
                    code="corse",
                    count=count,
                    rejected=0,
                    source_at=timestamp,
                    empty_verified=False,
                )
            ],
            batches=[dict(count=len(c), sha256=sync.digest(c)) for c in chunks],
        )
        return manifest, chunks

    def start(self, sql, app_name, hold=False):
        process = subprocess.Popen(
            LOCAL_PSQL,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        self.processes.append(process)
        prefix = (
            "set statement_timeout='10s';set lock_timeout='8s';"
            f"set application_name={literal(app_name)};"
        )
        process.stdin.write(prefix + sql + "\n")
        process.stdin.flush()
        if not hold:
            process.stdin.close()
            process.stdin = None
        return process

    def held_transaction(self, sql):
        process = self.start(
            "begin;" + sql + "select 'LEASE_HELD';", "store-sync-holder", hold=True
        )
        marker_seen = threading.Event()
        errors = []

        def read_marker():
            for line in process.stdout:
                if line.strip() == "LEASE_HELD":
                    marker_seen.set()
                    return
            errors.append(process.stderr.read())

        reader = threading.Thread(target=read_marker, daemon=True)
        reader.start()
        reader.join(timeout=12)
        if reader.is_alive():
            process.kill()
            reader.join(timeout=2)
            self.fail("Timeout externe avant le marqueur SQL local")
        if not marker_seen.is_set():
            raise RuntimeError("".join(errors))
        return process

    def wait_for_lock(self, app_name):
        sql = (
            "select exists(select 1 from pg_stat_activity where application_name="
            + literal(app_name)
            + " and wait_event_type='Lock');"
        )
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            if database(sql) == "t":
                return
            time.sleep(0.02)
        self.fail("La deuxième session n'a pas atteint le verrou attendu")

    def commit(self, process):
        process.stdin.write("commit;\n\\q\n")
        process.stdin.close()
        process.stdin = None
        _, error = process.communicate(timeout=10)
        self.assertEqual(process.returncode, 0, error)

    def test_finish_observes_last_batch_committed_while_waiting(self):
        manifest, chunks = self.fixture(2, [1, 1])
        owner = str(uuid.uuid4())
        run_id = json.loads(database(begin_sql(manifest, owner)))["id"]
        database(batch_sql(run_id, owner, 0, chunks[0]))
        holder = self.held_transaction(batch_sql(run_id, owner, 1, chunks[1]))
        pending = self.start(finish_sql(run_id, owner), "store-sync-waiting-finish")
        self.wait_for_lock("store-sync-waiting-finish")
        self.commit(holder)
        output, error = pending.communicate(timeout=10)
        self.assertEqual(pending.returncode, 0, error)
        self.assertEqual(json.loads(output)["status"], "partial")
        self.assertEqual(json.loads(output)["processed"], 2)

    def test_begin_uses_baseline_committed_while_waiting(self):
        large, chunks = self.fixture(20, [20])
        owner = str(uuid.uuid4())
        run_id = json.loads(database(begin_sql(large, owner)))["id"]
        holder = self.held_transaction(
            batch_sql(run_id, owner, 0, chunks[0]) + finish_sql(run_id, owner)
        )
        smaller, _ = self.fixture(10, [10])
        pending = self.start(
            begin_sql(smaller, str(uuid.uuid4())), "store-sync-waiting-begin"
        )
        self.wait_for_lock("store-sync-waiting-begin")
        self.commit(holder)
        _, error = pending.communicate(timeout=10)
        self.assertNotEqual(pending.returncode, 0)
        self.assertIn("source_volume_drop", error)


if __name__ == "__main__":
    unittest.main()
