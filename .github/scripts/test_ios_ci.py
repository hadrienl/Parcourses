#!/usr/bin/env python3
"""Tests des scripts de la CI iOS (#188) : preuve de contenu validé, relance faute de machine, suivi de nuit.

Aucun réseau : l'API est remplacée par FakeGitHub. Lancer depuis la racine : python3 .github/scripts/test_ios_ci.py
"""

import copy
import unittest
from datetime import datetime, timezone
from pathlib import Path
from unittest import mock

import ios_ci_api
import ios_ci_night
import ios_ci_proof
import ios_ci_rerun
import ios_ci_scope

REPO = "hadrienl/Parcourses"
WORKFLOW = Path(ios_ci_scope.WORKFLOW).read_text()
NOW = datetime(2026, 12, 22, 20, tzinfo=timezone.utc)
TOOLS = {
    "xcode-27/xcode": "Xcode 27.3 Build version 27D1", "xcode-27/simulateur": "27.2 24B8117",
    "macos-26/xcode": "Xcode 26.6 Build version 17G1", "macos-26/simulateur": "18.6 22G86",
}


class FakeGitHub:
    def __init__(self, answers: dict, files: dict | None = None):
        self.repository, self.answers, self.files, self.posts = REPO, answers, files or {}, []

    def get(self, path):
        for prefix, answer in self.answers.items():
            if path.startswith(prefix):
                return copy.deepcopy(answer)
        raise OSError(f"API muette : {path}")

    def pages(self, path, key=None, limit=10):
        data = self.get(path)
        return data[key] if key else data

    def text(self, path):
        return self.get(path)

    def post(self, path, body=None):
        self.posts.append((path, body))

    def artifact_json(self, artifact_id, name):
        return self.files[artifact_id, name]


def entry(path, sha="a" * 40):
    return f"100644 blob {sha}\t{path}".encode() + b"\0"


class Fingerprint(unittest.TestCase):
    BASE = [entry("ios/a.swift"), entry("android/b.kt"), entry("SYNC.md")]

    def same(self, *entries):
        return ios_ci_proof.fingerprint_of(b"".join(self.BASE)) == ios_ci_proof.fingerprint_of(b"".join(entries))

    def test_every_input_counts(self):
        for path in (
            "ios/project.yml", "ios/scripts/select-xcode.sh", "ios/ParcoursesUITests/A.swift", ".github/workflows/ios.yml",
            ".github/scripts/ios_ci_proof.py", "shared/test-vectors/sort/1.json", "shared/contract/tables.json",
            "design/icons/categories/a.svg", "supabase/migrations/1.sql", "dossier-inconnu/x",
        ):
            self.assertFalse(self.same(*self.BASE, entry(path)), path)

    def test_content_mode_and_name_count(self):
        self.assertFalse(self.same(entry("ios/a.swift", "b" * 40), *self.BASE[1:]))
        self.assertFalse(self.same(self.BASE[0].replace(b"100644", b"100755"), *self.BASE[1:]))
        self.assertFalse(self.same(entry("ios/b.swift"), *self.BASE[1:]))

    def test_ignored_files_do_not_count(self):
        self.assertTrue(self.same(self.BASE[0], entry("docs/x.md"), entry("android/b.kt", "c" * 40)))

    def test_a_similar_name_is_not_ignored(self):
        self.assertFalse(self.same(*self.BASE, entry("docs-ios/x")))
        self.assertFalse(self.same(*self.BASE, entry("ios/SYNC.md")))

    def test_ignored_files_trigger_nothing(self):
        for path in ("android/x", "docs/x", "site/x", "supabase/functions/x", "SYNC.md", "README.md", "CLAUDE.md"):
            self.assertFalse(any(ios_ci_scope.scope([path], None, None).values()), path)

    def test_empty_tree_is_refused(self):
        with self.assertRaises(ValueError):
            ios_ci_proof.fingerprint_of(b"")


def needs(packages="success", lint="success", app="success", changes="success", **asked):
    outputs = {"packages": "true", "lint": "true", "app": "true", "fingerprint": "f"} | asked
    return {
        "changes": {"result": changes, "outputs": outputs},
        "packages": {"result": packages, "outputs": {}}, "lint": {"result": lint, "outputs": {}},
        "app": {"result": app, "outputs": {}},
    }


def records(event="pull_request", covered=("packages", "lint", "app")):
    out = []
    for name in sorted(ios_ci_proof.expected_records(list(covered), event, WORKFLOW)):
        runner = "macos-26" if name.startswith("app-18") else "xcode-27"
        keys = ["xcode", "simulateur"] if name.startswith("app") else ["xcode"]
        out.append({"job": name, "outils": {f"{runner}/{k}": TOOLS[f"{runner}/{k}"] for k in keys}})
    return out


class Verdict(unittest.TestCase):
    def verdict(self, n, event="pull_request", r=None):
        return ios_ci_proof.verdict(n, event, records(event) if r is None else r, WORKFLOW)[0]

    def test_expected_jobs(self):
        names = {"packages", "lint", "app-latest-parcours", "app-latest-recettes", "app-latest-audits", "app-18-parcours"}
        self.assertEqual({r["job"] for r in records()}, names)
        self.assertEqual({r["job"] for r in records("schedule")}, names | {"app-18-audits"})

    def test_green(self):
        self.assertEqual(self.verdict(needs()), ["packages", "lint", "app-pr"])
        for event in ("push", "schedule", "workflow_dispatch"):
            self.assertEqual(self.verdict(needs(), event), ["packages", "lint", "app-complet"])

    def test_anything_not_green_proves_nothing(self):
        for job in ("packages", "lint", "app", "changes"):
            for result in ("failure", "cancelled", "skipped", ""):
                self.assertEqual(self.verdict(needs(**{job: result})), [], (job, result))

    def test_a_job_not_asked_for_is_not_claimed(self):
        r = records(covered=("lint", "app"))
        self.assertEqual(self.verdict(needs(packages="skipped"), r=r), [])
        n = needs(packages="skipped")
        n["changes"]["outputs"]["packages"] = "false"
        self.assertEqual(self.verdict(n, r=r), ["lint", "app-pr"])

    def test_lint_is_required_when_the_app_changes(self):
        n = needs(lint="skipped")
        n["changes"]["outputs"]["lint"] = "false"
        self.assertEqual(self.verdict(n, r=records(covered=("packages", "app"))), [])

    def test_missing_doubled_or_mixed_tools(self):
        self.assertEqual(self.verdict(needs(), r=records()[1:]), [])
        self.assertEqual(self.verdict(needs(), r=records() + records()[:1]), [])
        mixed = records()
        mixed[-1]["outils"]["xcode-27/xcode"] = "Xcode 27.4"
        self.assertEqual(self.verdict(needs(), r=mixed), [])

    def test_an_incomplete_record_proves_nothing(self):
        for index in range(len(records())):
            for tools in ({}, {"xcode-27/simulateur": "x"}):
                r = records()
                r[index]["outils"] = tools
                self.assertEqual(self.verdict(needs(), r=r), [], (r[index]["job"], tools))

    def test_unknown_event(self):
        self.assertEqual(self.verdict(needs(), "pull_request_target", records()), [])


def run(**changes):
    return {
        "id": 7, "path": ".github/workflows/ios.yml", "event": "pull_request", "status": "completed",
        "conclusion": "success", "run_attempt": 1, "head_sha": "abc", "head_branch": "feat/x",
        "created_at": "2026-12-22T19:23:00Z", "html_url": "https://github.com/x/y/actions/runs/7",
        "repository": {"full_name": REPO}, "head_repository": {"full_name": REPO},
    } | changes


def artifact(artifact_id, name, created="2026-12-22T10:00:00Z", head=1, run_id=7, expired=False):
    return {
        "id": artifact_id, "name": name, "created_at": created, "expired": expired,
        "workflow_run": {"id": run_id, "repository_id": 1, "head_repository_id": head},
    }


class Lookup(unittest.TestCase):
    def covered(self, the_run=None, proof=None, newer=None, **options):
        tools = {k: [v] for k, v in TOOLS.items()}
        files = {
            (1, "valide.json"): {"empreinte": "f", "jobs": ["lint", "app-pr"], "outils": tools} | (proof or {}),
            (2, "releve.json"): {"outils": tools}, (3, "releve.json"): {"outils": newer or {}},
        }
        found = [artifact(2, "ios-releve")] + ([artifact(3, "ios-releve", "2026-12-22T12:00:00Z")] if newer else [])
        github = FakeGitHub({
            "actions/artifacts?name=ios-valide-f&": {"artifacts": [artifact(1, "ios-valide-f", **options)]},
            "actions/artifacts?name=ios-releve&": {"artifacts": found}, "actions/runs/7": the_run or run(),
        }, files)
        return ios_ci_proof.covered_jobs(github, "f", NOW)

    def test_accepted(self):
        self.assertEqual(self.covered(), {"lint", "app-pr"})

    def test_run_must_be_green_finished_and_ours(self):
        for change in (
            {"conclusion": "failure"}, {"conclusion": "cancelled"}, {"conclusion": None, "status": "in_progress"},
            {"path": ".github/workflows/autre.yml"}, {"head_repository": {"full_name": "fork/Parcourses"}},
            {"head_repository": None}, {"event": "pull_request_target"},
        ):
            self.assertEqual(self.covered(run(**change)), set(), change)

    def test_fork_expired_or_old_artifact(self):
        self.assertEqual(self.covered(head=2), set())
        self.assertEqual(self.covered(expired=True), set())
        self.assertEqual(self.covered(created="2026-12-15T10:00:00Z"), set())

    def test_the_night_wants_a_recent_proof(self):
        github = FakeGitHub({"actions/artifacts": {"artifacts": [artifact(1, "ios-valide-f", "2026-12-20T10:00:00Z")]}})
        self.assertEqual(ios_ci_proof.covered_jobs(github, "f", NOW, ios_ci_proof.NIGHT_MAX_AGE_DAYS), set())

    def test_other_content(self):
        self.assertEqual(self.covered(proof={"empreinte": "g"}), set())
        self.assertEqual(self.covered(proof={"outils": {}}), set())

    def test_xcode_or_simulator_changed_since(self):
        for key in ("xcode-27/xcode", "macos-26/simulateur"):
            self.assertEqual(self.covered(newer={key: ["autre"]}), set(), key)
        self.assertEqual(self.covered(newer={"xcode-27/xcode": [TOOLS["xcode-27/xcode"], "autre"]}), set())
        self.assertEqual(self.covered(newer={"xcode-27/xcode": [TOOLS["xcode-27/xcode"]]}), {"lint", "app-pr"})


class Plan(unittest.TestCase):
    ALL = dict.fromkeys(ios_ci_scope.JOBS, True)

    def launched(self, event, covered, scope=None):
        return {j for j, v in ios_ci_proof.plan(event, scope or self.ALL, set(covered)).items() if v}

    def test_push_only_runs_what_nothing_covers(self):
        self.assertEqual(self.launched("push", []), {"packages", "lint", "app"})
        self.assertEqual(self.launched("push", ["lint", "app-pr"]), {"packages"})
        self.assertEqual(self.launched("push", ["packages", "lint", "app-pr"]), set())

    def test_night_needs_a_complete_proof(self):
        self.assertEqual(self.launched("schedule", ["packages", "lint", "app-pr"]), {"packages", "lint", "app"})
        self.assertEqual(self.launched("schedule", ["lint", "app-complet"]), {"packages", "lint", "app"})
        self.assertEqual(self.launched("schedule", ["packages", "lint", "app-complet"]), set())

    def test_what_a_pr_did_not_run_is_never_validated(self):
        covered, _ = ios_ci_proof.verdict(needs(), "pull_request", records(), WORKFLOW)
        self.assertNotIn("app-complet", covered)
        self.assertIn("app", self.launched("schedule", covered))

    def test_by_hand_always_runs(self):
        self.assertEqual(self.launched("workflow_dispatch", ["packages", "lint", "app-complet"]), set(self.ALL))

    def test_scope_is_kept(self):
        self.assertEqual(self.launched("pull_request", [], self.ALL | {"packages": False}), {"lint", "app"})

    def printed(self, event, env, **patches):
        with mock.patch.dict("os.environ", env, clear=True), mock.patch("builtins.print") as out, \
                mock.patch.object(ios_ci_proof, "fingerprint", **patches):
            ios_ci_proof.print_plan(event)
        return [c.args[0] for c in out.call_args_list if not c.kwargs]

    def test_any_error_runs_everything(self):
        everything = ["packages=true", "lint=true", "app=true"]
        env = {"GITHUB_REPOSITORY": REPO, "GH_TOKEN": "x"}
        self.assertEqual(self.printed("push", env, side_effect=OSError)[:3], everything)
        self.assertEqual(self.printed("push", {}, return_value="f")[:3], everything)
        with mock.patch.object(ios_ci_proof, "covered_jobs", side_effect=KeyError):
            self.assertEqual(self.printed("schedule", env, return_value="f")[:3], everything)

    def test_empty_scope_runs_the_job(self):
        env = {"SCOPE_PACKAGES": "false", "SCOPE_LINT": "", "GITHUB_REPOSITORY": REPO, "GH_TOKEN": "x"}
        with mock.patch.object(ios_ci_proof, "covered_jobs", return_value=set()):
            self.assertEqual(self.printed("push", env, return_value="f")[:3], ["packages=false", "lint=true", "app=true"])


def job(name="lint", conclusion="cancelled", runner_id=0, steps=(), job_id=1):
    return {"id": job_id, "name": name, "conclusion": conclusion, "runner_id": runner_id, "steps": list(steps)}


NO_MACHINE = [{"message": ios_ci_rerun.NOT_ACQUIRED}]


class Rerun(unittest.TestCase):
    def refusal(self, jobs=None, annotations=None, latest=7, heads=("abc",), **changes):
        jobs = [job()] if jobs is None else jobs
        annotations = {j["id"]: NO_MACHINE for j in jobs} if annotations is None else annotations
        return ios_ci_rerun.refusal(run(**({"conclusion": "cancelled"} | changes)), jobs, annotations, latest, set(heads), REPO)

    def test_no_machine(self):
        self.assertIsNone(self.refusal())
        self.assertIsNone(self.refusal([job(), job("app", "success", 5, ["x"], 2), job("packages", "skipped", None, (), 3)]))

    def test_attempts_are_bounded(self):
        self.assertIsNone(self.refusal(run_attempt=2))
        self.assertIsNotNone(self.refusal(run_attempt=3))

    def test_a_real_failure_is_never_rerun(self):
        self.assertIsNotNone(self.refusal([job(), job("app", "failure", 5, ["x"], 2)]))
        self.assertIsNotNone(self.refusal([job("app", "failure")]))
        self.assertIsNotNone(self.refusal([job("app", "timed_out")]))

    def test_the_android_report_is_not_an_ios_job(self):
        report = job(ios_ci_rerun.FOREIGN_CHECK, "failure", None, (), 2)
        self.assertIsNone(self.refusal([job(), report], {1: NO_MACHINE}))
        self.assertIsNotNone(self.refusal([report], {}))
        for real in (report | {"runner_id": 5}, report | {"steps": ["x"]}, report | {"name": "autre"}):
            self.assertIsNotNone(self.refusal([job(), real], {1: NO_MACHINE}), real)

    def test_a_wanted_cancellation_is_never_rerun(self):
        for message in ("The run was canceled by @hadrienl.", "Canceling since a higher priority waiting request exists"):
            self.assertIsNotNone(self.refusal(annotations={1: [{"message": message}]}), message)
            self.assertIsNotNone(self.refusal(annotations={1: [{"message": message}, *NO_MACHINE]}), message)
        self.assertIsNotNone(self.refusal(annotations={}))
        self.assertIsNotNone(self.refusal([job(runner_id=12)]))
        self.assertIsNotNone(self.refusal([job(steps=["Set up job"])]))

    def test_outdated_or_foreign_runs(self):
        self.assertIsNotNone(self.refusal(latest=8))
        self.assertIsNotNone(self.refusal(heads=()))
        self.assertIsNotNone(self.refusal(heads=("autre",)))
        self.assertIsNone(self.refusal(heads=(), event="push"))
        self.assertIsNotNone(self.refusal(head_repository={"full_name": "fork/x"}))
        self.assertIsNotNone(self.refusal(head_repository=None))
        self.assertIsNotNone(self.refusal(path=".github/workflows/autre.yml"))
        self.assertIsNotNone(self.refusal(status="in_progress"))
        self.assertIsNotNone(self.refusal([]))

    def test_only_one_call_writes(self):
        github = FakeGitHub({
            "actions/runs/7/jobs": {"jobs": [job()]}, "actions/runs/7": run(conclusion="cancelled"),
            "check-runs/1/": NO_MACHINE, "actions/workflows/": {"workflow_runs": [{"id": 7}]},
            "pulls?": [{"head": {"sha": "abc"}}],
        })
        with mock.patch.object(ios_ci_api.GitHub, "from_env", return_value=github), mock.patch("builtins.print"):
            ios_ci_rerun.main(7)
        self.assertEqual(github.posts, [("actions/runs/7/rerun-failed-jobs", None)])


class Night(unittest.TestCase):
    LOG = "x Test Case '-[ParcoursesUITests.MenusUITests testRecipeBook]' failed (3 seconds).\n"
    BOT = {"login": "github-actions[bot]"}

    def posts(self, jobs, issues=(), comments=(), attempt=1, annotations=NO_MACHINE, event="schedule"):
        github = FakeGitHub({
            "actions/runs/7/attempts": {"jobs": jobs}, "actions/runs/7": run(event=event),
            "actions/jobs/": self.LOG, "check-runs/": list(annotations), "issues?": list(issues), "issues/": list(comments),
        })
        with mock.patch.object(ios_ci_api.GitHub, "from_env", return_value=github), mock.patch("builtins.print"):
            ios_ci_night.main(7, attempt)
        return github.posts

    def ticket(self, **changes):
        return {"number": 9, "user": self.BOT, "body": ios_ci_night.MARKER + "\n…"} | changes

    def test_green_or_running_is_silent(self):
        self.assertEqual(self.posts([job(conclusion="success"), job("main-report", None)]), [])

    def test_failure_opens_a_ticket_naming_the_tests(self):
        [(path, body)] = self.posts([job("app (iOS 18, audits)", "failure")])
        self.assertEqual(path, "issues")
        self.assertIn("MenusUITests/testRecipeBook", body["body"])
        self.assertTrue(body["body"].startswith(ios_ci_night.MARKER))

    def test_a_failure_after_a_merge_is_told_too(self):
        [(path, body)] = self.posts([job("app (iOS 18, audits)", "failure")], event="push")
        self.assertEqual(path, "issues")
        self.assertIn("Fusion sur main", body["body"])
        self.assertEqual(self.posts([job()], attempt=2, event="push"), [])

    def test_no_mention(self):
        [(_, body)] = self.posts([job("app @hadrienl", "failure")])
        self.assertNotIn("@", body["title"] + body["body"])

    def test_an_open_ticket_is_completed_once(self):
        failed = [job("app", "failure")]
        [(path, body)] = self.posts(failed, [self.ticket()])
        self.assertEqual(path, "issues/9/comments")
        self.assertEqual(self.posts(failed, [self.ticket()], [{"user": self.BOT, "body": body["body"]}]), [])
        # Le même texte écrit par quelqu'un d'autre ne fait pas taire le signalement.
        self.assertEqual(len(self.posts(failed, [self.ticket()], [{"user": None, "body": body["body"]}])), 1)
        copied = {"user": {"login": "inconnu"}, "body": body["body"]}
        self.assertEqual(len(self.posts(failed, [self.ticket()], [copied])), 1)
        self.assertEqual(self.posts(failed, [self.ticket(body=body["body"])]), [])

    def test_a_foreign_marker_is_ignored(self):
        for other in ({"user": {"login": "inconnu"}}, {"pull_request": {}}, {"body": "autre"}, {"body": None}):
            [(path, _)] = self.posts([job("app", "failure")], [self.ticket(**other)])
            self.assertEqual(path, "issues", other)

    def test_no_machine_is_told_after_a_rerun_only(self):
        self.assertEqual(self.posts([job()]), [])
        [(_, body)] = self.posts([job()], attempt=2)
        self.assertIn("aucune machine libre", body["body"])

    def test_a_job_stopped_by_its_timeout_is_a_failure(self):
        [(_, body)] = self.posts([job("packages", runner_id=5, steps=["x"])], annotations=[])
        self.assertIn("packages", body["body"])
        [(_, body)] = self.posts([job("changes", runner_id=5)], annotations=[{"message": "exceeded the maximum time"}])
        self.assertIn("changes", body["body"])

    def test_one_wanted_cancellation_explains_the_others(self):
        jobs = [job("lint", job_id=1), job("app", runner_id=5, job_id=2)]
        self.assertEqual(ios_ci_night.sort_jobs(jobs, {1: [{"message": "The run was canceled by @x."}], 2: []}), ([], []))

    def test_a_silent_api_does_not_hide_a_failure(self):
        github = FakeGitHub({
            "actions/runs/7/attempts": {"jobs": [job("app", "failure"), job("lint", job_id=2)]},
            "actions/runs/7": run(event="schedule"), "issues?": [self.ticket()],
        })
        with mock.patch.object(ios_ci_api.GitHub, "from_env", return_value=github), mock.patch("builtins.print"):
            ios_ci_night.main(7, 1)
        self.assertEqual([p for p, _ in github.posts], ["issues/9/comments"])

    def test_the_proof_job_is_not_a_test(self):
        self.assertEqual(self.posts([job("proof", "failure"), job("main-report", "failure")]), [])

    def test_wanted_cancellation_is_silent(self):
        self.assertEqual(self.posts([job()], attempt=2, annotations=[{"message": "The run was canceled by @x."}]), [])


class Api(unittest.TestCase):
    def test_the_token_does_not_follow_redirects(self):
        import http.server
        import threading

        github = ios_ci_api.GitHub(REPO, "secret")
        error = ios_ci_api.urllib.error.HTTPError("u", 302, "", {"Location": "https://stockage.example/x"}, None)
        opener = mock.Mock()
        opener.open.side_effect = error
        github.opener = opener
        with mock.patch.object(ios_ci_api.urllib.request, "urlopen") as urlopen:
            urlopen.return_value.__enter__.return_value.read.return_value = b"journal"
            self.assertEqual(github.text("actions/jobs/1/logs"), "journal")
        self.assertEqual(urlopen.call_args.args, ("https://stockage.example/x",))
        error.headers["Location"] = "http://stockage.example/x"
        with self.assertRaises(ios_ci_api.urllib.error.HTTPError):
            github.text("actions/jobs/1/logs")

        class Redirect(http.server.BaseHTTPRequestHandler):
            hits = []

            def do_GET(self):
                self.hits.append(self.path)
                self.send_response(302)
                self.send_header("Location", "/suite")
                self.end_headers()

            def log_message(self, *args):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Redirect)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        try:
            real = ios_ci_api.GitHub(REPO, "secret")
            with mock.patch.object(ios_ci_api, "ROOT", f"http://127.0.0.1:{server.server_port}/"):
                with self.assertRaises(ios_ci_api.urllib.error.HTTPError):
                    real.text("x")
            self.assertEqual(len(Redirect.hits), 1)
        finally:
            server.shutdown()
            server.server_close()

    def test_a_read_is_retried_once_unless_refused(self):
        def error(code):
            return ios_ci_api.urllib.error.HTTPError("u", code, "", {}, None)

        github = ios_ci_api.GitHub(REPO, "x")
        with mock.patch.object(ios_ci_api.time, "sleep"), mock.patch.object(github, "_open") as read:
            read.side_effect = [error(502), b"[1]"]
            self.assertEqual(github.get("issues"), [1])
            for answers, calls in (([error(502), error(502)], 2), ([error(404)], 1)):
                read.reset_mock()
                read.side_effect = answers
                with self.assertRaises(ios_ci_api.urllib.error.HTTPError):
                    github.get("issues")
                self.assertEqual(read.call_count, calls)

    def test_a_truncated_list_is_an_error(self):
        github = ios_ci_api.GitHub(REPO, "x")
        with mock.patch.object(github, "get", return_value=[0] * 100), self.assertRaises(ValueError):
            github.pages("issues", limit=2)


if __name__ == "__main__":
    unittest.main()
