#!/usr/bin/env python3
"""Relance les jobs iOS annulés parce qu'aucune machine n'était libre (#188), et rien d'autre.

Lancé par .github/workflows/ios-rerun.yml depuis la branche par défaut : aucun code de PR n'y est exécuté, et seul
l'identifiant de l'exécution terminée vient de l'événement ; le reste est relu dans l'API.

Usage : ios_ci_rerun.py <identifiant de l'exécution>
"""

import sys
from urllib.parse import quote

from ios_ci_api import GitHub

WORKFLOW = ".github/workflows/ios.yml"
NOT_ACQUIRED = "The job was not acquired by Runner of type hosted even after multiple attempts"
# Tentatives en tout, la première comprise : deux relances au plus.
MAX_ATTEMPTS = 3
# Contrôle créé par android.yml sur le même commit, que GitHub range parmi les jobs de l'exécution iOS (run 49823573328).
FOREIGN_CHECK = "JUnit Test Report"


def never_started(job: dict, annotations: list) -> bool:
    """Annulé par GitHub sans avoir obtenu de machine. Une annulation voulue n'a pas cette annotation."""
    return (
        job["conclusion"] == "cancelled"
        and not job.get("runner_id")
        and not job.get("steps")
        and any(NOT_ACQUIRED in (a.get("message") or "") for a in annotations)
        and not any("cancel" in (a.get("message") or "").lower() for a in annotations)
    )


def foreign(job: dict) -> bool:
    return job["name"] == FOREIGN_CHECK and job.get("runner_id") is None and not job.get("steps")


def not_green(jobs: list) -> list:
    return [j for j in jobs if j["conclusion"] not in ("success", "skipped") and not foreign(j)]


def refusal(run: dict, jobs: list, annotations: dict, latest_id: int, open_heads: set, repository: str) -> str | None:
    """Raison de ne pas relancer, ou None."""
    if run["path"].split("@")[0] != WORKFLOW:
        return "autre workflow"
    if (run.get("head_repository") or {}).get("full_name") != repository:
        return "exécution d'un fork"
    if run["status"] != "completed":
        return "exécution en cours"
    if run["run_attempt"] >= MAX_ATTEMPTS:
        return f"{MAX_ATTEMPTS} tentatives déjà faites"
    failed = not_green(jobs)
    if not failed:
        return "aucun job à relancer"
    for job in failed:
        if not never_started(job, annotations.get(job["id"], [])):
            return f"« {job['name']} » n'a pas été annulé faute de machine ({job['conclusion']})"
    if latest_id != run["id"]:
        return "exécution plus récente sur la même branche"
    if run["event"] == "pull_request" and run["head_sha"] not in open_heads:
        return "PR fermée, ou commit dépassé"
    return None


def main(run_id: int) -> None:
    github = GitHub.from_env()
    run = github.get(f"actions/runs/{run_id}")
    jobs = github.pages(f"actions/runs/{run_id}/jobs?filter=latest", "jobs")
    annotations = {j["id"]: github.get(f"check-runs/{int(j['id'])}/annotations") for j in not_green(jobs)}
    branch = quote(run["head_branch"] or "", safe="")
    heads = set()
    if run["event"] == "pull_request":
        owner = quote(github.repository.split("/")[0])
        heads = {p["head"]["sha"] for p in github.get(f"pulls?state=open&head={owner}:{branch}")}
    # Lu en dernier : relancer après un nouveau push annulerait l'exécution de celui-ci.
    same = github.get(f"actions/workflows/ios.yml/runs?branch={branch}&event={quote(run['event'])}&per_page=20")
    latest = max((r["id"] for r in same["workflow_runs"]), default=0)
    reason = refusal(run, jobs, annotations, latest, heads, github.repository)
    if reason:
        print(f"Pas de relance : {reason}.")
        return
    github.post(f"actions/runs/{run_id}/rerun-failed-jobs")
    names = ", ".join(j["name"] for j in not_green(jobs))
    print(f"Relance {run['run_attempt']} sur {MAX_ATTEMPTS - 1}, faute de machine : {names}.")


if __name__ == "__main__":
    if len(sys.argv) != 2 or not sys.argv[1].isdecimal():
        sys.exit(__doc__)
    main(int(sys.argv[1]))
