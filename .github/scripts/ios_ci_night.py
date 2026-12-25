#!/usr/bin/env python3
"""Suivi de la CI iOS sur main et la nuit (#188) : un échec ouvre un ticket, ou complète celui déjà ouvert.

Les PR ne testent qu'une partie d'iOS 18 : un échec du reste doit se voir sans qu'on le cherche. Une nuit restée sans machine
malgré une relance est signalée aussi, puisque rien n'a alors été testé. Un job arrêté en route (GitHub annule ce qui
dépasse son délai) compte comme un échec, sauf si l'exécution porte la trace d'une annulation voulue.

Usage : ios_ci_night.py <identifiant de l'exécution> <tentative>
"""

import re
import sys

from ios_ci_api import GitHub
from ios_ci_rerun import never_started

MARKER = "<!-- ci-ios-nuit -->"
AUTHOR = "github-actions[bot]"
TITLE = "CI iOS : échec sur main"
FAILURES = ("failure", "timed_out", "startup_failure")
FAILED_TEST = re.compile(r"Test Case '-\[\w+\.(\w+) (\w+)\]' failed")
MAX_TESTS = 30
WANTED = re.compile(r"canceled by|canceling since", re.IGNORECASE)


def is_test_job(name: str) -> bool:
    """Les jobs qui testent. « proof » ne teste rien : son échec ne dit rien de l'app."""
    return name in ("changes", "packages", "lint") or name.startswith("app")


def sort_jobs(jobs: list, annotations: dict) -> tuple:
    """(jobs en échec, jobs restés sans machine). `annotations` : id -> liste, ou None si illisible."""
    wanted = any(WANTED.search(a.get("message") or "") for found in annotations.values() for a in found or [])
    failed, idle = [], []
    for job in jobs:
        if not is_test_job(job["name"]):
            continue
        if job["conclusion"] in FAILURES:
            failed.append(job)
        elif job["conclusion"] == "cancelled":
            if never_started(job, annotations.get(job["id"]) or []):
                idle.append(job)
            elif not wanted:
                failed.append(job)
    return failed, idle


def attempted(what: str, read, default):
    """Lecture facultative : une API qui répond mal ne doit jamais taire un échec déjà trouvé."""
    try:
        return read()
    except Exception as error:
        print(f"{what} illisible ({type(error).__name__})")
        return default


def failed_tests(log: str) -> list:
    return sorted({f"{c}/{t}" for c, t in FAILED_TEST.findall(log)})


def report(run: dict, attempt: int, failed: dict, idle: list) -> str | None:
    """Texte du signalement, ou None s'il n'y a rien à dire. `failed` : job -> tests en échec."""
    # Sur main, un job sans machine n'est pas signalé : aucune preuve n'est déposée, et la nuit rejoue tout.
    if not failed and not (idle and attempt > 1 and run["event"] == "schedule"):
        return None
    lines = [
        MARKER, marker(run["id"], attempt),
        f"{'Passage de nuit' if run['event'] == 'schedule' else 'Fusion sur main'} du {run['created_at'][:10]}, commit {run['head_sha']}, tentative {attempt} :",
        f"[exécution {run['id']}]({run['html_url']}).", "",
    ]
    for job, tests in failed.items():
        lines.append(f"- **{job}** : échec ou arrêt en cours de route")
        lines += [f"  - `{t}`" for t in tests[:MAX_TESTS]]
        if len(tests) > MAX_TESTS:
            lines.append(f"  - et {len(tests) - MAX_TESTS} autres")
    lines += [f"- **{job}** : non lancé, aucune machine libre" for job in idle]
    # Aucune mention possible, quel que soit le nom d'un job ou d'un test.
    return "\n".join(lines).replace("@", "")


def marker(run_id: int, attempt: int) -> str:
    return f"<!-- exécution {run_id}, tentative {attempt} -->"


def open_ticket(issues: list) -> dict | None:
    """Le ticket ouvert par ce script. L'auteur compte : n'importe qui peut écrire le marqueur dans un ticket public."""
    own = [
        i for i in issues
        if "pull_request" not in i and (i.get("user") or {}).get("login") == AUTHOR and (i.get("body") or "").startswith(MARKER)
    ]
    return min(own, key=lambda i: i["number"], default=None)


def main(run_id: int, attempt: int) -> None:
    github = GitHub.from_env()
    run = github.get(f"actions/runs/{run_id}")
    jobs = github.pages(f"actions/runs/{run_id}/attempts/{attempt}/jobs", "jobs")
    annotations = {
        j["id"]: attempted("Annotation", lambda i=int(j["id"]): github.get(f"check-runs/{i}/annotations"), None)
        for j in jobs if j["conclusion"] == "cancelled"
    }
    broken, idle = sort_jobs(jobs, annotations)
    failed = {
        j["name"]: attempted("Journal", lambda i=int(j["id"]): failed_tests(github.text(f"actions/jobs/{i}/logs")), [])
        for j in broken
    }
    text = report(run, attempt, failed, [j["name"] for j in idle])
    if not text:
        print("Rien à signaler.")
        return
    ticket = open_ticket(github.pages("issues?state=open&creator=github-actions%5Bbot%5D"))
    if ticket is None:
        github.post("issues", {"title": TITLE, "body": text})
        print("Ticket ouvert.")
        return
    comments = attempted("Commentaires", lambda: github.pages(f"issues/{ticket['number']}/comments"), [])
    # Seuls nos propres messages comptent : sinon un inconnu ferait taire le signalement en recopiant le marqueur.
    own = [c for c in [ticket, *comments] if (c.get("user") or {}).get("login") == AUTHOR]
    if any(marker(run_id, attempt) in (c.get("body") or "") for c in own):
        print(f"Déjà signalé dans #{ticket['number']}.")
        return
    github.post(f"issues/{ticket['number']}/comments", {"body": text})
    print(f"Ticket #{ticket['number']} complété.")


if __name__ == "__main__":
    if len(sys.argv) != 3 or not all(a.isdecimal() for a in sys.argv[1:]):
        sys.exit(__doc__)
    main(int(sys.argv[1]), int(sys.argv[2]))
