#!/usr/bin/env python3
"""Suivi du passage iOS de nuit (#188) : un échec ouvre un ticket, ou complète celui qui est déjà ouvert.

iOS 18 n'est testé en entier que la nuit : un échec doit se voir sans qu'on le cherche. Une nuit restée sans machine
malgré une relance est signalée aussi, puisque rien n'a alors été testé. Une annulation voulue ne l'est pas.

Usage : ios_ci_night.py <identifiant de l'exécution> <tentative>
"""

import re
import sys

from ios_ci_api import GitHub
from ios_ci_rerun import never_started

MARKER = "<!-- ci-ios-nuit -->"
AUTHOR = "github-actions[bot]"
TITLE = "CI iOS de nuit : échec sur main"
FAILURES = ("failure", "timed_out", "startup_failure")
FAILED_TEST = re.compile(r"Test Case '-\[\w+\.(\w+) (\w+)\]' failed")
MAX_TESTS = 30


def failed_tests(log: str) -> list:
    return sorted({f"{c}/{t}" for c, t in FAILED_TEST.findall(log)})


def report(run: dict, attempt: int, failed: dict, idle: list) -> str | None:
    """Texte du signalement, ou None s'il n'y a rien à dire. `failed` : job -> tests en échec."""
    if not failed and not (idle and attempt > 1):
        return None
    lines = [
        MARKER, marker(run["id"], attempt),
        f"Passage de nuit du {run['created_at'][:10]}, commit {run['head_sha']}, tentative {attempt} :",
        f"[exécution {run['id']}]({run['html_url']}).", "",
    ]
    for job, tests in failed.items():
        lines.append(f"- **{job}** : échec")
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
        if "pull_request" not in i and i["user"]["login"] == AUTHOR and (i.get("body") or "").startswith(MARKER)
    ]
    return min(own, key=lambda i: i["number"], default=None)


def main(run_id: int, attempt: int) -> None:
    github = GitHub.from_env()
    run = github.get(f"actions/runs/{run_id}")
    jobs = github.pages(f"actions/runs/{run_id}/attempts/{attempt}/jobs", "jobs")
    failed, idle = {}, []
    for job in jobs:
        if job["conclusion"] in FAILURES:
            try:
                failed[job["name"]] = failed_tests(github.text(f"actions/jobs/{int(job['id'])}/logs"))
            except Exception as error:  # sans journal, l'échec est signalé quand même
                print(f"Journal de {job['name']} illisible ({type(error).__name__})")
                failed[job["name"]] = []
        elif job["conclusion"] == "cancelled" and never_started(
            job, github.get(f"check-runs/{int(job['id'])}/annotations")):
            idle.append(job["name"])
    text = report(run, attempt, failed, idle)
    if not text:
        print("Rien à signaler.")
        return
    ticket = open_ticket(github.pages("issues?state=open&creator=github-actions%5Bbot%5D"))
    if ticket is None:
        github.post("issues", {"title": TITLE, "body": text})
        print("Ticket ouvert.")
        return
    comments = github.pages(f"issues/{ticket['number']}/comments")
    if any(marker(run_id, attempt) in (c.get("body") or "") for c in [ticket, *comments]):
        print(f"Déjà signalé dans #{ticket['number']}.")
        return
    github.post(f"issues/{ticket['number']}/comments", {"body": text})
    print(f"Ticket #{ticket['number']} complété.")


if __name__ == "__main__":
    if len(sys.argv) != 3 or not all(a.isdecimal() for a in sys.argv[1:]):
        sys.exit(__doc__)
    main(int(sys.argv[1]), int(sys.argv[2]))
