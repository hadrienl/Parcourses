#!/usr/bin/env python3
"""Preuve qu'un contenu a déjà passé la CI iOS (#188) : évite de rejouer sur main ce qu'une PR vient de valider.

`record` (job « preuve », en fin d'exécution) écrit la preuve si tout est vert. `plan` (job « changes ») cherche une
preuve pour le contenu à tester et retire les jobs déjà validés. Une preuve ne vaut que si :
- l'empreinte est la même : tous les fichiers suivis par git, sauf ceux d'IGNORED, que la CI iOS ne lit pas ;
- l'exécution qui l'a déposée est celle de ce workflow, dans ce dépôt (pas un fork), terminée et entièrement verte ;
- ses versions de Xcode et du simulateur sont celles relevées en dernier par la CI iOS ;
- elle a moins de MAX_AGE_DAYS jours (NIGHT_MAX_AGE_DAYS pour le passage de nuit).
Au moindre doute, ou si l'API ne répond pas, tout est lancé.

Usage :
  ios_ci_proof.py plan <event>            variables SCOPE_PACKAGES, SCOPE_LINT, SCOPE_APP ; écrit packages=…, lint=…,
                                          app=… et fingerprint=… (format de $GITHUB_OUTPUT)
  ios_ci_proof.py record <event> <dossier des relevés> <dossier de sortie>
                                          variable NEEDS (toJSON(needs)) ; écrit releve.json, et valide.json si tout
                                          est vert, puis valid=… et fingerprint=…
"""

import hashlib
import json
import os
import subprocess
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import ios_ci_scope
from ios_ci_api import GitHub

JOBS = ios_ci_scope.JOBS
EVENTS = ("pull_request", "push", "schedule", "workflow_dispatch")
MAX_AGE_DAYS = 7
# La nuit rejoue plus tôt un contenu inchangé : un changement d'image macOS ne se voit qu'en lançant un job. La preuve
# est écrite en fin de passage, donc après l'heure prévue : 2 jours donnent un passage toutes les 3 nuits.
NIGHT_MAX_AGE_DAYS = 2
# Ce que la CI iOS ne lit pas. Liste d'exclusion à dessein : un nouveau dossier compte tant qu'on ne l'a pas écarté.
# supabase/migrations n'y est pas : RemoteContractTests le lit.
IGNORED = ("android/", "docs/", "site/", "supabase/functions/", "SYNC.md", "README.md", "CLAUDE.md")
RECORD, PROOF = "releve.json", "valide.json"
RECORD_ARTIFACT = "ios-releve"


def proof_name(fingerprint: str) -> str:
    return f"ios-valide-{fingerprint}"


def fingerprint_of(tree: bytes) -> str:
    """Empreinte d'une sortie de `git ls-tree -r -z` : mode, type, objet et chemin de chaque fichier retenu."""
    digest, kept = hashlib.sha256(), 0
    for entry in tree.split(b"\0"):
        if not entry:
            continue
        path = entry.split(b"\t", 1)[1].decode("utf-8", "surrogateescape")
        if any(path == i or (i.endswith("/") and path.startswith(i)) for i in IGNORED):
            continue
        digest.update(entry + b"\0")
        kept += 1
    if not kept:
        raise ValueError("arbre git vide")
    return digest.hexdigest()


def fingerprint(revision: str = "HEAD") -> str:
    return fingerprint_of(
        subprocess.run(["git", "ls-tree", "-r", "-z", "--full-tree", revision], check=True, capture_output=True).stdout)


# --- Fin d'exécution : écrire la preuve


def merge_records(records: list) -> dict:
    """Relevés des jobs -> {outil: [versions vues]}."""
    tools = {}
    for record in records:
        for key, value in record["outils"].items():
            tools.setdefault(key, set()).add(value)
    return {k: sorted(v) for k, v in sorted(tools.items())}


def expected_records(covered: list, event: str, workflow: str) -> set:
    """Jobs macOS qui doivent avoir laissé un relevé de leurs outils."""
    names = {j for j in covered if j in ("packages", "lint")}
    if "app" in covered:
        jobs = ios_ci_scope.matrix_jobs(workflow, "pull_request" if event == "pull_request" else "push")
        if not jobs:
            raise ValueError("matrice du job app illisible")
        names |= {f"app-{j['ios']}-{j['part']}" for j in jobs}
    return names


def verdict(needs: dict, event: str, records: list, workflow: str) -> tuple:
    """(jobs validés, None), ou ([], raison) si l'exécution ne prouve rien."""
    if event not in EVENTS:
        return [], f"événement {event} inattendu"
    if needs["changes"]["result"] != "success":
        return [], "job changes non vert"
    asked = needs["changes"]["outputs"]
    covered = []
    for job in JOBS:
        result = needs[job]["result"]
        wanted = asked.get(job) == "true" or (job == "lint" and asked.get("app") == "true")
        if result == "success":
            covered.append(job)
        elif result != "skipped" or wanted:
            return [], f"job {job} : {result}"
    if not covered:
        return [], "aucun job lancé"
    seen = [r["job"] for r in records]
    expected = expected_records(covered, event, workflow)
    if set(seen) != expected or len(seen) != len(expected):
        return [], f"relevés attendus {sorted(expected)}, obtenus {sorted(seen)}"
    for r in records:
        keys = {k.split("/")[1] for k in r["outils"]}
        if keys != ({"xcode", "simulateur"} if r["job"].startswith("app") else {"xcode"}):
            return [], f"relevé incomplet : {r['job']}"
    several = {k: v for k, v in merge_records(records).items() if len(v) != 1 or not v[0].strip()}
    if several:
        return [], f"versions d'outils différentes d'un job à l'autre : {several}"
    if event != "pull_request":
        return [("app-complet" if j == "app" else j) for j in covered], None
    return [("app-pr" if j == "app" else j) for j in covered], None


def record(event: str, source: Path, target: Path) -> None:
    needs = json.loads(os.environ["NEEDS"])
    records = [json.loads(p.read_text()) for p in sorted(source.rglob("*.json"))]
    current = fingerprint()
    covered, reason = verdict(needs, event, records, Path(ios_ci_scope.WORKFLOW).read_text())
    if covered and needs["changes"]["outputs"].get("fingerprint") != current:
        covered, reason = [], "empreinte différente de celle du job changes"
    target.mkdir(parents=True, exist_ok=True)
    tools = merge_records(records)
    if tools:
        (target / RECORD).write_text(json.dumps({"outils": tools}))
    if covered:
        proof = {"empreinte": current, "jobs": covered, "outils": tools}
        (target / PROOF).write_text(json.dumps(proof))
    print(f"Contenu validé : {', '.join(covered)}" if covered else f"Pas de preuve : {reason}", file=sys.stderr)
    print(f"recorded={'true' if tools else 'false'}")
    print(f"valid={'true' if covered else 'false'}")
    print(f"fingerprint={current}")


# --- Début d'exécution : chercher une preuve


def trusted_run(run: dict, repository: str) -> bool:
    return (
        run["path"].split("@")[0] == ios_ci_scope.WORKFLOW
        and (run.get("head_repository") or {}).get("full_name") == repository
        and run["repository"]["full_name"] == repository
        and run["event"] in EVENTS
        and run["status"] == "completed"
        and run["conclusion"] == "success"
    )


def own_artifacts(github, name: str) -> list:
    """Artefacts de ce nom déposés depuis ce dépôt (pas un fork), non expirés, du plus récent au plus ancien."""
    found = github.get(f"actions/artifacts?name={name}&per_page=30")["artifacts"]
    own = [
        a for a in found
        if a["name"] == name and not a["expired"] and a.get("workflow_run")
        and a["workflow_run"]["repository_id"] == a["workflow_run"]["head_repository_id"]
    ]
    return sorted(own, key=lambda a: a["created_at"], reverse=True)


def current_tools(github, keys: set) -> dict:
    """Dernière version relevée de chaque outil, toutes exécutions iOS du dépôt confondues, vertes ou non."""
    tools = {}
    for artifact in own_artifacts(github, RECORD_ARTIFACT)[:10]:
        for key, values in github.artifact_json(artifact["id"], RECORD)["outils"].items():
            tools.setdefault(key, values)
        if keys <= set(tools):
            break
    return tools


def covered_jobs(github, wanted: str, now: datetime, max_age_days: int = MAX_AGE_DAYS) -> set:
    covered = set()
    for artifact in own_artifacts(github, proof_name(wanted)):
        run_id = int(artifact["workflow_run"]["id"])
        created = datetime.fromisoformat(artifact["created_at"].replace("Z", "+00:00"))
        if now - created > timedelta(days=max_age_days):
            continue
        if not trusted_run(github.get(f"actions/runs/{run_id}"), github.repository):
            print(f"Preuve de l'exécution {run_id} écartée : pas entièrement verte ou pas de confiance", file=sys.stderr)
            continue
        proof = github.artifact_json(artifact["id"], PROOF)
        latest = current_tools(github, set(proof["outils"]))
        if proof["empreinte"] != wanted or not proof["outils"]:
            continue
        if any(len(v) != 1 or latest.get(k) != v for k, v in proof["outils"].items()):
            print(f"Preuve de l'exécution {run_id} écartée : outils {proof['outils']}, derniers {latest}", file=sys.stderr)
            continue
        print(f"Contenu déjà validé par l'exécution {run_id} : {', '.join(proof['jobs'])}", file=sys.stderr)
        covered |= set(proof["jobs"])
    return covered


def plan(event: str, scope: dict, covered: set) -> dict:
    """Jobs à lancer. PR et main : ceux que rien ne valide. Nuit : tout, sauf si le contenu est validé en entier.
    À la main : toujours ce qui est demandé."""
    if event == "schedule":
        complete = {"packages", "lint", "app-complet"} <= covered
        return {j: scope[j] and not complete for j in JOBS}
    if event not in ("pull_request", "push"):
        return dict(scope)
    done = {j: j in covered for j in ("packages", "lint")} | {"app": bool({"app-pr", "app-complet"} & covered)}
    return {j: scope[j] and not done[j] for j in JOBS}


def print_plan(event: str) -> None:
    # Toute valeur autre que « false » lance le job.
    scope = {j: os.environ.get(f"SCOPE_{j.upper()}") != "false" for j in JOBS}
    result, current = dict(scope), ""
    try:
        current = fingerprint()
        if event in ("pull_request", "push", "schedule") and any(scope.values()):
            max_age = NIGHT_MAX_AGE_DAYS if event == "schedule" else MAX_AGE_DAYS
            result = plan(event, scope, covered_jobs(GitHub.from_env(), current, datetime.now(timezone.utc), max_age))
    except Exception as error:  # au moindre doute, tout ce qui était prévu est lancé
        print(f"::warning::Preuve illisible ({type(error).__name__}) : rien n'est sauté.", file=sys.stderr)
        result = dict(scope)
    for j in JOBS:
        print(f"{j}={'true' if result[j] else 'false'}")
    print(f"fingerprint={current}")


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "plan":
        print_plan(sys.argv[2])
    elif len(sys.argv) == 5 and sys.argv[1] == "record":
        record(sys.argv[2], Path(sys.argv[3]), Path(sys.argv[4]))
    else:
        sys.exit(__doc__)
