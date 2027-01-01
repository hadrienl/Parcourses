#!/usr/bin/env python3
"""Jobs macOS de la CI iOS à lancer pour un changement (job « changes » de .github/workflows/ios.yml).

Les runners macOS sont rares : un job iOS ne part que si un fichier qu'il lit a changé. Chaque job a sa liste
d'entrées, tenue à jour avec ce qu'il lit réellement (voir ENTREES). Le fichier de workflow compte comme une entrée
d'un job seulement si la définition de ce job, ou ce qui s'applique à tous les jobs (env, defaults), a changé :
ses clés « needs » et « if », qui ne font que l'aiguiller, sont ignorées.

Usage :
  ios_ci_scope.py <base> <head>   écrit packages=…, lint=…, app=… (au format de $GITHUB_OUTPUT) ;
                                  base vide (push) ou introuvable : tout est lancé.
  ios_ci_scope.py --self-test     vérifie la règle sur des cas connus, l'aiguillage des jobs dans ios.yml et la
                                  répartition des tests entre les jobs app.
"""

import re
import subprocess
import sys
from pathlib import Path

WORKFLOW = ".github/workflows/ios.yml"
JOBS = ("packages", "lint", "app")

# Vecteurs de test partagés lus par les tests des paquets Swift (Domain, SortEngine).
PACKAGE_VECTORS = ("sort", "categorize", "quantity", "effective-category", "photos", "spoken-entry")
# Vecteurs et contrat copiés dans le bundle de ParcoursesTests (ios/project.yml).
APP_VECTORS = (
    "sync", "sharing", "attestation", "agent-connection", "recipe-progress", "recipe-times", "recipe-photo",
    "list-recipes", "moderation", "monthly-theme")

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
    (["shared/catalog/photos.fr.json", "shared/test-vectors/photos/001.json", "shared/test-vectors/spoken-entry/001.json"],
     {"packages": True, "lint": False, "app": False}),
    (["shared/catalog/photos/256/apple.webp"], {"packages": False, "lint": False, "app": True}),
    (["shared/catalog/photos/apple.webp"], {"packages": False, "lint": False, "app": False}),
    (["shared/test-vectors/sharing/1.json"], {"packages": False, "lint": False, "app": True}),
    (["shared/test-vectors/moderation/002-moderation-text.json"], {"packages": False, "lint": False, "app": True}),
    (["shared/test-vectors/agent-connection/001-claude-url.json"], {"packages": False, "lint": False, "app": True}),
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
    outputs = set(re.findall(r"(?m)^ {6}(\w+): \$\{\{ steps\.plan\.outputs\.(\w+) \}\}$", text))
    lines = text.splitlines()
    for j in JOBS:
        if (j, j) not in outputs:
            errors.append(f"sortie {j} absente du job changes")
        head = "\n".join(lines[lines.index(f"  {j}:"):][:6]) if f"  {j}:" in lines else ""
        if "needs: changes" not in head or f"if: needs.changes.outputs.{j} == 'true'" not in head:
            errors.append(f"le job {j} n'est pas aiguillé par needs.changes.outputs.{j}")
    return errors


UI_TESTS = Path("ios/ParcoursesUITests")
PROJECT = Path("ios/project.yml")
MODIFIERS = r"^\s*(?:(?:@\w+(?:\([^)]*\))?|nonisolated|override|final|public|open|internal)\s+)*"
TEST_TYPE = re.compile(MODIFIERS + r"(?:(?:private|fileprivate)\s+)?(class|extension) (\w+)\s*[:{]")
TEST_METHOD = re.compile(MODIFIERS + r"func (test\w*)\(\s*\)")
TEST_FILTER = re.compile(r"-(only|skip)-testing:(\S+)")
AUDITS = "ParcoursesUITests/ParcoursesAccessibilityUITests"
# Seule classe que le schéma Parcourses saute (skippedTests) : les captures App Store, jouées par leur propre schéma.
SKIPPED_BY_SCHEME = "AppStoreScreenshotTests"
# Seule expression admise dans la matrice, au texte près : elle n'est pas évaluée. Événement -> sa valeur.
EXCLUDED_IOS = "${{ github.event_name == 'pull_request' && '18' || 'aucun' }}"
EVENTS = {"pull_request": "18", "push": "aucun"}
# Filtre passé à xcodebuild : sur une PR, tests_pr remplace tests pour les jobs qui en ont un (iOS 18, #188).
SELECTED_TESTS = "${{ github.event_name == 'pull_request' && matrix.tests_pr || matrix.tests }}"
# Ce qu'une PR vérifie au moins sur iOS 18 : lancement, courses, connexion, menus, recettes, et les tests unitaires.
ESSENTIAL = (
    "ParcoursesTests/Nouvelle/a",
    "ParcoursesUITests/ParcoursesUITests/testListJourneySurvivesRelaunch",
    "ParcoursesUITests/ParcoursesUITests/testShoppingJourney",
    "ParcoursesUITests/AccountScreenUITests/testAnonymousPageShowsTheFormAndTheDeletion",
    "ParcoursesUITests/AccountScreenUITests/testSignOutFromAccount",
    "ParcoursesUITests/MenusUITests/testWeekNavigationAndCookedBadge",
    "ParcoursesUITests/MenusUITests/testRecipeBook",
    "ParcoursesUITests/AgentBrowserUITests/testTheAgentPageFinishesAfterApproval",
    "ParcoursesUITests/RecipeChecklistUITests/testStepBarFinishAndUpNext",
)


def scan_tests(sources: list) -> set:
    """Tests déclarés dans des sources Swift, classes et extensions : « cible/classe/méthode »."""
    tests = set()
    for source in sources:
        test_class = None
        for line in source.splitlines():
            if m := TEST_TYPE.match(line):
                test_class = m.group(2)
            elif (m := TEST_METHOD.match(line)) and test_class:
                tests.add(f"{UI_TESTS.name}/{test_class}/{m.group(1)}")
    return tests


def check_skipped(project: str) -> list:
    """Le schéma ne saute que les captures App Store : une autre classe sautée ne tournerait nulle part."""
    lines = [line for line in project.splitlines() if re.match(r"\s*(?:- )?skippedTests\b", line)]
    if [line.strip() for line in lines] != [f"skippedTests: [{SKIPPED_BY_SCHEME}]"]:
        return [f"{PROJECT} : skippedTests attendu une fois, avec {SKIPPED_BY_SCHEME} seule, obtenu {lines}"]
    return []


def ui_tests() -> set:
    """Tests UI que le schéma Parcourses lance."""
    tests = scan_tests([path.read_text() for path in sorted(UI_TESTS.rglob("*.swift"))])
    return {t for t in tests if not t.startswith(f"{UI_TESTS.name}/{SKIPPED_BY_SCHEME}/")}


def matrix_entries(text: str, key: str) -> list:
    """Entrées de la liste exclude ou include de la matrice du job app : [{clé: valeur}], valeurs repliées jointes."""
    app = "\n".join(blocks(text)["app"])
    found = re.search(rf"(?m)^ {{8}}{key}:\n((?: {{9,}}.*\n?)*)", app)
    entries = []
    for item in re.split(r"(?m)^ {10}- ", found.group(1))[1:] if found else []:
        fields = re.findall(r"(?m)^(?: {12})?(\w+): (.*(?:\n {14,}.*)*)", item)
        entries.append({k: " ".join(v.split()).strip('"') for k, v in fields})
    return entries


def matrix_jobs(text: str, event: str) -> list:
    """Jobs app d'un événement, selon les règles de GitHub : exclude, puis include dans l'ordre. Une entrée include
    complète les combinaisons qui ont ses valeurs d'axes, ou en crée une s'il n'y en a pas. Vide si la matrice est
    illisible ou contient une autre expression que EXCLUDED_IOS."""
    app = "\n".join(blocks(text)["app"])
    axes = {k: re.search(rf"(?m)^ {{8}}{k}: \[(.*)\]$", app) for k in ("ios", "part")}
    if not all(axes.values()):
        return []
    versions, parts = ([v.strip(' "') for v in axes[k].group(1).split(",")] for k in ("ios", "part"))
    excludes, includes = matrix_entries(text, "exclude"), matrix_entries(text, "include")
    if any("${{" in v and (k, v) != ("ios", EXCLUDED_IOS) for e in excludes for k, v in e.items()):
        return []
    if any("${{" in v for e in includes for v in e.values()):
        return []
    excluded = [(EVENTS[event] if e.get("ios") == EXCLUDED_IOS else e.get("ios"), e.get("part")) for e in excludes]
    jobs = [{"ios": v, "part": p} for v in versions for p in parts if (v, p) not in excluded]
    for entry in includes:
        matching = [j for j in jobs if all(j.get(k) == entry[k] for k in ("ios", "part") if k in entry)]
        for job in matching:
            job.update(entry)
        if not matching:
            jobs.append(dict(entry))
    return jobs


def runs(job: dict, test: str, event: str) -> bool:
    """Le job lance-t-il ce test ? Comme xcodebuild : choisi (ou aucun -only-testing), et pas exclu."""
    selected = (event == "pull_request" and job.get("tests_pr")) or job.get("tests", "")
    filters = TEST_FILTER.findall(selected)
    matched = {kind for kind, name in filters if f"{test}/".startswith(f"{name}/")}
    return ("only" in matched or all(kind != "only" for kind, _ in filters)) and "skip" not in matched


def check_partition(text: str, tests: set) -> list:
    """Pour chaque iOS, chaque test tourne dans un job et un seul, y compris un test à venir (classe, audit ou test
    unitaire nouveaux). Sur une PR, iOS 18 est réduit : chaque test y tourne une fois au plus, et ceux d'ESSENTIAL une fois.

    Chaque filtre vise un test existant : xcodebuild ne signale pas un filtre sans effet, et une classe renommée
    laisserait un job sans test.
    """
    errors = []
    command = re.search(r"(?m)^ +xcodebuild test-without-building(?:.*\\\n)*.*$", "\n".join(blocks(text)["app"]))
    if not command or SELECTED_TESTS not in command.group():
        errors.append("le filtre de la matrice n'est pas passé à xcodebuild : chaque job lancerait toute la suite")
    classes = {t.rsplit("/", 1)[0] for t in tests}
    future = {f"{c}/testNouveau" for c in classes} | {"ParcoursesUITests/Nouvelle/testA", "ParcoursesTests/Nouvelle/a"}
    for event in EVENTS:
        jobs = matrix_jobs(text, event)
        if {j.get("ios") for j in jobs} != {"18", "latest"} or any("runner" not in j or "part" not in j for j in jobs):
            errors.append(f"{event} : matrice du job app illisible, expression inattendue, ou job sans runner")
            continue
        for ios in ("18", "latest"):
            for test in sorted(tests | future):
                parts = [j["part"] for j in jobs if j["ios"] == ios and runs(j, test, event)]
                reduced = (event, ios) == ("pull_request", "18") and test not in ESSENTIAL
                if len(parts) > 1 or (not parts and not reduced):
                    errors.append(f"{event}, iOS {ios} : {test} dans {len(parts)} job(s) {parts}, attendu 1")
    for test in ESSENTIAL:
        if test not in tests | future:
            errors.append(f"test essentiel introuvable : {test}")
    for _, name in TEST_FILTER.findall("\n".join(blocks(text)["app"])):
        if name != "ParcoursesTests" and not any(f"{t}/".startswith(f"{name}/") for t in tests):
            errors.append(f"filtre sans test correspondant : {name}")
    return errors


def check_partition_rule(text: str, tests: set) -> list:
    """La vérification elle-même voit un test oublié, joué deux fois, une classe ou un audit renommés, un job en trop,
    une autre expression, un filtre non transmis, une classe sautée, et lit toutes les formes de déclaration."""
    menus, done = "ParcoursesUITests/MenusUITests", f"{AUDITS}/testAuditRecipeDone"
    broken = {
        "classe oubliée": (text.replace(f"-only-testing:{menus}\n", "\n"), tests),
        "classe jouée deux fois": (text.replace(f"-skip-testing:{menus}\n", "\n"), tests),
        "audit oublié": (text.replace(f"-only-testing:{done}\n", "\n"), tests),
        "audit joué deux fois": (text.replace(f"-skip-testing:{done}\n", "\n"), tests),
        "iOS 18 essentiel sans connexion": (
            text.replace("-only-testing:ParcoursesUITests/AccountScreenUITests\n", "\n"), tests),
        "classe renommée": (text, {t.replace("/MenusUITests/", "/Autre/") for t in tests}),
        "audit renommé": (text, tests - {done}),
        "job créé sur les PR": (
            text.replace("          - part: audits\n", '          - ios: "18"\n            part: audits\n'), tests),
        "exclusion constante": (text.replace(EXCLUDED_IOS, "${{ '18' }}"), tests),
        "exclusion sur un autre événement": (
            text.replace("== 'pull_request' && '18'", "!= 'workflow_dispatch' && '18'"), tests),
        "filtre non transmis": (text.replace(SELECTED_TESTS, ""), tests),
        "filtre en commentaire": (text.replace(f" \\\n            {SELECTED_TESTS}", f"\n          # {SELECTED_TESTS}"), tests),
    }
    errors = [f"répartition : {name} non vu" for name, (t, c) in broken.items() if not check_partition(t, c)]
    errors += [f"répartition : cas « {name} » sans effet" for name, case in broken.items() if case == (text, tests)]
    for skipped in ("[]", "[AppStoreScreenshotTests, MenusUITests]", "\n  - MenusUITests"):
        if not check_skipped(f"  skippedTests: {skipped}"):
            errors.append(f"skippedTests {skipped!r} non vu")
    return errors + check_scan()


def check_scan() -> list:
    """Formes de déclaration lues ; ni les fonctions privées ni celles à paramètres ne sont des tests XCTest."""
    source = """
nonisolated final class A: ParcoursesUITestCase {
  func testPlain() {}
  @MainActor func testActor() throws {}
  nonisolated func testNonisolated() {}
  override func testOverride() {}
  @MainActor override final func testBoth() async {}
  private func testPrivate() {}
  func testHelper(_ app: Int) {}
  // func testCommented() {}
}
extension A {
  func testExtension() {}
}
@MainActor extension B: Sendable {
  func testOther() {}
}
"""
    expected = {f"A/test{name}" for name in ("Plain", "Actor", "Nonisolated", "Override", "Both", "Extension")}
    expected.add("B/testOther")
    got = {t.removeprefix(f"{UI_TESTS.name}/") for t in scan_tests([source])}
    return [] if got == expected else [f"lecture des tests Swift : écart {sorted(got ^ expected)}"]


def self_test() -> None:
    text = Path(WORKFLOW).read_text()
    tests = ui_tests()
    errors = check_cases() + check_workflow_edits(text) + check_gating(text)
    errors += check_skipped(PROJECT.read_text()) + check_partition(text, tests) + check_partition_rule(text, tests)
    for error in errors:
        print(f"ÉCHEC : {error}")
    if errors:
        sys.exit(1)
    print(f"{len(CASES)} cas, l'aiguillage et la répartition de {len(tests)} tests UI ({WORKFLOW}) : OK")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        self_test()
    elif len(sys.argv) == 3:
        main(sys.argv[1], sys.argv[2])
    else:
        sys.exit(__doc__)
