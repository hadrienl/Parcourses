#!/usr/bin/env python3
"""Jobs macOS de la CI iOS à lancer pour un changement (job « changes » de .github/workflows/ios.yml).

Les runners macOS sont rares : un job iOS ne part que si un fichier qu'il lit a changé. Chaque job a sa liste
d'entrées, tenue à jour avec ce qu'il lit réellement (voir ENTREES). Le fichier de workflow compte comme une entrée
d'un job seulement si la définition de ce job, ou ce qui s'applique à tous les jobs (env, defaults), a changé :
ses clés « needs » et « if », qui ne font que l'aiguiller, sont ignorées.

Usage :
  ios_ci_scope.py <base> <head>   écrit packages=…, lint=…, app=… (au format de $GITHUB_OUTPUT) ;
                                  base vide (push) ou introuvable : tout est lancé.
  ios_ci_scope.py --self-test     vérifie la règle sur des cas connus et l'aiguillage des jobs dans ios.yml.
"""

import re
import subprocess
import sys
from pathlib import Path

WORKFLOW = ".github/workflows/ios.yml"
JOBS = ("packages", "lint", "app")

# Vecteurs de test partagés lus par les tests des paquets Swift (Domain, SortEngine).
PACKAGE_VECTORS = ("sort", "categorize", "quantity", "effective-category", "photos")
# Vecteurs et contrat copiés dans le bundle de ParcoursesTests (ios/project.yml).
APP_VECTORS = ("sync", "sharing", "attestation")

# Fichiers d'ios/ que ni la compilation ni les tests de l'app ne lisent.
APP_IGNORED = (
    "ios/fastlane/",  # fiche et captures App Store : vérifiées par le job lint
    "ios/docs/",
    "ios/README.md",
    "ios/Gemfile",
    "ios/Gemfile.lock",
    "ios/.gitignore",
    "ios/scripts/check-store-metadata.rb",  # job lint
    "ios/scripts/integration-test.sh",  # lancé à la main contre une pile Supabase locale
)


def touches_packages(path: str) -> bool:
    """Job packages : tests des paquets, copies du dictionnaire et des icônes de rayon."""
    return (
        path.startswith("ios/Packages/")
        or path.startswith("shared/categories/")
        # Catalogue des photos standard (#182) : copié dans Domain, comparé par sync-categories.sh --check.
        or path == "shared/catalog/photos.fr.json"
        or path.startswith("design/icons/categories/")
        # Copie des icônes comparée à design/icons/categories par sync-category-icons.sh --check.
        or path.startswith("ios/Shared/DesignAssets.xcassets/Categories/")
        or any(path.startswith(f"shared/test-vectors/{v}/") for v in PACKAGE_VECTORS)
        or path
        in (
            "ios/scripts/select-xcode.sh",
            "ios/scripts/sync-categories.sh",
            "ios/scripts/sync-category-icons.sh",
        )
    )


def touches_lint(path: str) -> bool:
    """Job lint : swift-format sur tout ios/, fiche App Store. Il part aussi quand l'app change (voir touches_app)."""
    return (
        (path.startswith("ios/") and path.endswith(".swift"))
        or path.startswith("ios/fastlane/")
        or path
        in (
            "ios/.swift-format",
            "ios/scripts/select-xcode.sh",
            "ios/scripts/check-store-metadata.rb",
        )
    )


def touches_app(path: str) -> bool:
    """Job app : xcodegen, build, tests unitaires et UI. Lance aussi le job lint, qui vérifie l'hôte des invitations
    et compile le bundle iPhone Release (condition de ce job dans ios.yml).

    Absent à dessein : supabase/migrations/, que RemoteContractTests lit pour comparer les colonnes accordées aux
    DTO. Le compter lancerait les deux jobs macOS (plus d'une heure chacun) à chaque migration serveur ; un écart
    est alors vu à la PR iOS suivante, comme avant ce filtre.
    """
    if path.startswith("ios/"):
        return not any(path == p or (p.endswith("/") and path.startswith(p)) for p in APP_IGNORED)
    return (
        path == "shared/contract/tables.json"
        # Photos standard de 256 px (#182) : référence de dossier de la cible app.
        or path.startswith("shared/catalog/photos/256/")
        or any(path.startswith(f"shared/test-vectors/{v}/") for v in APP_VECTORS)
    )


RULES = {"packages": touches_packages, "lint": touches_lint, "app": touches_app}


TOP_KEY = re.compile(r"^(\S[^:]*):")
JOB_KEY = re.compile(r"^ {2}(\S[^:]*):")
GATE_KEY = re.compile(r"^ {4}(needs|if):")
# Seules révisions acceptées : un SHA complet (base de la PR) ou HEAD. Rien qui puisse passer pour une option de git.
REVISION = re.compile(r"[0-9a-f]{40}|HEAD")


def blocks(text: str) -> dict:
    """Découpe le workflow en blocs comparables : un par job (sans needs ni if) et un pour env + defaults."""
    out = {"*": [], **{j: [] for j in JOBS}}
    top = job = None
    for line in text.splitlines():
        if m := TOP_KEY.match(line):
            top, job = m.group(1), None
        elif top == "jobs" and (m := JOB_KEY.match(line)):
            job = m.group(1)
        if top in ("env", "defaults"):
            out["*"].append(line)
        elif top == "jobs" and job in JOBS and not GATE_KEY.match(line):
            out[job].append(line)
    return out


def scope(files: list, workflow_before: str | None, workflow_after: str | None) -> dict:
    result = {j: any(RULES[j](f) for f in files) for j in JOBS}
    if WORKFLOW in files:
        before = blocks(workflow_before or "")
        after = blocks(workflow_after or "")
        for j in JOBS:
            result[j] = result[j] or before["*"] != after["*"] or before[j] != after[j]
    return result


def git(*args: str) -> str:
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True).stdout


def show(rev: str) -> str | None:
    try:
        return git("show", f"{rev}:{WORKFLOW}")
    except subprocess.CalledProcessError:
        return None


def main(base: str, head: str) -> None:
    try:
        if not base or set(base) == {"0"}:
            raise ValueError("pas de base de PR")
        if not REVISION.fullmatch(base) or not REVISION.fullmatch(head):
            raise ValueError("révision attendue : SHA complet ou HEAD")
        files = git("diff", "--name-only", base, head, "--").split()
        result = scope(files, show(base), show(head))
    except (ValueError, subprocess.CalledProcessError) as error:
        print(f"Base inutilisable ({error}) : tous les jobs sont lancés.", file=sys.stderr)
        files, result = [], dict.fromkeys(JOBS, True)
    for f in files:
        print(f"  {f}", file=sys.stderr)
    for j in JOBS:
        print(f"{j}={'true' if result[j] else 'false'}")


CASES = [
    # PR #192 (suggestions masquées, serveur) : un test d'app iOS et le contrat ont changé.
    (["supabase/migrations/x.sql", "ios/ParcoursesTests/RemoteContractTests.swift", "shared/contract/tables.json",
      "SYNC.md", "docs/data-model.md", "site/confidentialite/index.html"],
     {"packages": False, "lint": True, "app": True}),
    # PR #189 (MCP) : dictionnaire du paquet Domain et vecteur categorize/.
    (["ios/Packages/Domain/Sources/Domain/Dictionary/keywords.fr.json", "shared/categories/keywords.fr.json",
      "shared/test-vectors/categorize/110.json", "supabase/functions/menus-mcp/protocol.ts"],
     {"packages": True, "lint": False, "app": True}),
    # Serveur, site, documentation, référence et vecteurs que seul le serveur lit.
    (["supabase/migrations/x.sql", "supabase/functions/a/index.ts", "site/index.html", "docs/a.md", "SYNC.md",
      "shared/reference/learn.ts", "shared/generator/x.ts", "shared/test-vectors/learn/1.json",
      "shared/catalog/starter.json", "android/app/build.gradle.kts", "scripts/check-site.ts", "README.md"],
     {"packages": False, "lint": False, "app": False}),
    # Fiche App Store seule.
    (["ios/fastlane/metadata/fr-FR/description.txt"], {"packages": False, "lint": True, "app": False}),
    (["ios/project.yml"], {"packages": False, "lint": False, "app": True}),
    # Photos standard (#182) : catalogue et vecteurs pour Domain, fichiers de 256 px pour l'app, maîtres ignorés.
    (["shared/catalog/photos.fr.json", "shared/test-vectors/photos/001.json"],
     {"packages": True, "lint": False, "app": False}),
    (["shared/catalog/photos/256/apple.webp"], {"packages": False, "lint": False, "app": True}),
    (["shared/catalog/photos/apple.webp"], {"packages": False, "lint": False, "app": False}),
    (["shared/test-vectors/sharing/1.json"], {"packages": False, "lint": False, "app": True}),
    (["design/icons/categories/fruits.svg"], {"packages": True, "lint": False, "app": False}),
    # Catalogue d'icônes de l'app : vérifié par packages, compilé dans l'app.
    (["ios/Shared/DesignAssets.xcassets/Categories/fruits.imageset/fruits.svg"],
     {"packages": True, "lint": False, "app": True}),
]


def check_cases() -> list:
    errors = []
    for files, expected in CASES:
        got = scope(files, None, None)
        if got != expected:
            errors.append(f"{files[0]}… : attendu {expected}, obtenu {got}")
    return errors


def check_workflow_edits(text: str) -> list:
    """Un changement de needs/if ou du job changes ne lance rien ; une modification d'un job lance ce job seul."""
    errors = []
    if any(scope([WORKFLOW], text, text).values()):
        errors.append("workflow identique, jobs lancés")
    gated = re.sub(r"(?m)^( {4}if: .*)$", r"\1 && true", text)
    if any(scope([WORKFLOW], text, gated).values()):
        errors.append("seul l'aiguillage (if) change, jobs lancés")
    for j in JOBS:
        header = f"\n  {j}:\n"
        if header not in text:
            errors.append(f"job {j} introuvable dans {WORKFLOW}")
            continue
        edited = text.replace(header, f"{header}    timeout-minutes: 1\n", 1)
        if scope([WORKFLOW], text, edited) != {k: k == j for k in JOBS}:
            errors.append(f"une modification du job {j} ne lance pas lui seul")
    return errors


def check_gating(text: str) -> list:
    """Chaque job macOS dépend de changes et lit sa propre sortie, sinon il serait sauté en silence."""
    errors = []
    outputs = set(re.findall(r"(?m)^ {6}(\w+): \$\{\{ steps\.scope\.outputs\.(\w+) \}\}$", text))
    lines = text.splitlines()
    for j in JOBS:
        if (j, j) not in outputs:
            errors.append(f"sortie {j} absente du job changes")
        head = "\n".join(lines[lines.index(f"  {j}:"):][:6]) if f"  {j}:" in lines else ""
        if "needs: changes" not in head or f"if: needs.changes.outputs.{j} == 'true'" not in head:
            errors.append(f"le job {j} n'est pas aiguillé par needs.changes.outputs.{j}")
    return errors


def self_test() -> None:
    text = Path(WORKFLOW).read_text()
    errors = check_cases() + check_workflow_edits(text) + check_gating(text)
    for error in errors:
        print(f"ÉCHEC : {error}")
    if errors:
        sys.exit(1)
    print(f"{len(CASES)} cas et l'aiguillage de {WORKFLOW} : OK")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        self_test()
    elif len(sys.argv) == 3:
        main(sys.argv[1], sys.argv[2])
    else:
        sys.exit(__doc__)
