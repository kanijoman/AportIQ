"""The red proof (CLAUDE.md, «TDD»): the tests a branch adds or changes must FAIL against the source of its base.

The script takes the unit tests that differ from ``--base`` in each Gradle module. It runs them in a throw-away worktree of the base, with the
test sources of the branch copied over. It then says whether at least one of them fails. A compilation error counts as a failure, because the
API under test does not exist in the base. If every new test already passes on the base, it proves nothing about the change. Instrumented
tests (``src/androidTest``) are left out because they need a device.

``python scripts/red_proof.py [--base origin/main] [--repo .] [--strict]`` is informative by default (exit 0). With ``--strict`` it exits 1
when there is no red proof; this includes a code change without tests, while a documentation-only change needs none. It writes a markdown
summary to ``$GITHUB_STEP_SUMMARY`` when that is set. ``--scope`` only prints ``docs_only=true|false`` (for ``$GITHUB_OUTPUT``: the CI skips
Gradle for a documentation-only pull request). Standard library only; tests in ``scripts/tests/test_red_proof.py``.
"""
from __future__ import annotations

import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

RED, GREEN = "red", "green"
DOCS = re.compile(r".+\.md|docs/.+")
_PACKAGE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
_FAILURE = re.compile(r"^(e: .+|.+ FAILED|No tests found.+)$")


@dataclass(frozen=True)
class Suite:
    key: str
    label: str
    task: str       # the Gradle unit-test task of the module
    tests: str      # regex of its test files (repository paths)
    helpers: str    # regex of the other test sources the tests may use, copied from the branch too


SUITES = (
    Suite("domain", ":core:domain", ":core:domain:test", r"core/domain/src/test/.+Test\.kt", r"core/domain/src/test/.+"),
    Suite("data", ":core:data", ":core:data:testDebugUnitTest", r"core/data/src/test/.+Test\.kt", r"core/data/src/test/.+"),
    Suite("app", ":app", ":app:testDebugUnitTest", r"app/src/test/.+Test\.kt", r"app/src/test/.+"),
)


def _git(repo: Path, *args: str) -> str:
    return subprocess.run(["git", *args], cwd=repo, check=True, capture_output=True, text=True, encoding="utf-8").stdout


def suite_of(path: str) -> Optional[str]:
    """The key of the suite ``path`` (a repository path) is a test file of, or None."""
    return next((s.key for s in SUITES if re.fullmatch(s.tests, path)), None)


def test_class(source: str, path: str) -> str:
    """The fully qualified class a Kotlin test file declares: its package plus the file name (the project convention)."""
    package = _PACKAGE.search(source)
    name = Path(path).stem
    return f"{package.group(1)}.{name}" if package else name


def changed_tests(repo: Path, base: str) -> Dict[str, List[str]]:
    """Test files added or modified since ``base`` and existing in the working tree, by suite key (a suite without any is left out)."""
    changed: Dict[str, List[str]] = {}
    for name in sorted(_git(repo, "diff", "--name-only", "--diff-filter=AM", f"{base}...HEAD").splitlines()):
        key = suite_of(name)
        if key and (repo / name).exists():
            changed.setdefault(key, []).append(name)
    return changed


def only_docs(names: Sequence[str]) -> bool:
    return bool(names) and all(DOCS.fullmatch(n) for n in names)


def gradle_command(work: Path, suite: Suite, classes: Sequence[str]) -> List[str]:
    wrapper = work / ("gradlew.bat" if os.name == "nt" else "gradlew")
    filters = [arg for cls in classes for arg in ("--tests", cls)]
    return [str(wrapper), "--console=plain", suite.task, *filters]


def failing_lines(output: str) -> List[str]:
    """The compiler errors and failed tests of a Gradle run, deduplicated in order."""
    seen: List[str] = []
    for line in (raw.strip() for raw in output.splitlines()):
        if _FAILURE.match(line) and line not in seen:
            seen.append(line)
    return seen


def _copy_tests(repo: Path, work: Path, suite: Suite, tracked: Sequence[str]) -> None:
    """The test sources of the branch over the base: the new tests and what they use."""
    for name in tracked:
        if re.fullmatch(suite.helpers, name) and (repo / name).is_file():
            (work / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(repo / name, work / name)


def run_on_base(repo: Path, base: str, changed: Dict[str, List[str]]) -> Dict[str, Tuple[str, List[str]]]:
    """Run the changed tests of each suite on the source of ``base`` in a detached worktree: ``(RED|GREEN, details)`` by suite key."""
    tmp = Path(tempfile.mkdtemp(prefix="red-proof-")).resolve()
    work = tmp / "base"
    outcomes: Dict[str, Tuple[str, List[str]]] = {}
    try:
        _git(repo, "worktree", "add", "--detach", str(work), base)
        if (repo / "local.properties").is_file():                 # the SDK location is not in git
            shutil.copy2(repo / "local.properties", work / "local.properties")
        tracked = _git(repo, "ls-files").splitlines()
        for suite in (s for s in SUITES if s.key in changed):
            _copy_tests(repo, work, suite, tracked)
            classes = [test_class((repo / f).read_text(encoding="utf-8"), f) for f in changed[suite.key]]
            done = subprocess.run(gradle_command(work, suite, classes), cwd=work, capture_output=True, text=True,
                                  encoding="utf-8", errors="replace")
            outcomes[suite.key] = (RED, failing_lines(done.stdout + done.stderr)) if done.returncode else (GREEN, [])
    finally:
        subprocess.run(["git", "worktree", "remove", "--force", str(work)], cwd=repo, capture_output=True)
        shutil.rmtree(tmp, ignore_errors=True)
    return outcomes


def summary(base: str, changed: Dict[str, List[str]], outcomes: Dict[str, Tuple[str, List[str]]]) -> Tuple[bool, List[str]]:
    red = any(status == RED for status, _ in outcomes.values())
    lines = [f"## Prueba de rojo: {'RED' if red else 'SIN PRUEBA DE ROJO'}", "",
             f"Tests nuevos o modificados, ejecutados con el código de `{base}`:", ""]
    texts = {RED: "RED (fallan o no compilan)", GREEN: "ya pasan: no demuestran el cambio"}
    for suite in (s for s in SUITES if s.key in changed):
        status, details = outcomes[suite.key]
        n = len(changed[suite.key])
        lines.append(f"- **{suite.label}** ({n} fichero{'s' if n != 1 else ''}): {texts[status]}")
        lines += [f"  - `{d}`" for d in details[:10]]
    if not red:
        lines += ["", "Un test de bug debe fallar sin el arreglo (regla TDD de CLAUDE.md)."]
    return red, lines


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="The tests of a branch must fail on the source of its base.")
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("--repo", default=".")
    parser.add_argument("--strict", action="store_true", help="exit 1 when there is no red proof")
    parser.add_argument("--scope", action="store_true", help="only print docs_only=true|false (for $GITHUB_OUTPUT)")
    args = parser.parse_args(argv)
    repo = Path(args.repo).resolve()

    if args.scope:
        names = _git(repo, "diff", "--name-only", f"{args.base}...HEAD").splitlines()
        print(f"docs_only={'true' if only_docs(names) else 'false'}")
        return 0
    changed = changed_tests(repo, args.base)
    if changed:
        ok, lines = summary(args.base, changed, run_on_base(repo, args.base, changed))
    elif only_docs(_git(repo, "diff", "--name-only", f"{args.base}...HEAD").splitlines()):
        ok, lines = True, ["## Prueba de rojo: solo documentación", "",
                           f"Este cambio solo toca documentación respecto de `{args.base}`: no necesita prueba de rojo."]
    else:
        ok, lines = False, ["## Prueba de rojo", "", f"Este cambio no cambia tests respecto de `{args.base}`: no hay prueba de rojo "
                            "(si corrige un bug, falta su test de regresión)."]
    text = "\n".join(lines)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    print(text)
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf-8") as fh:
            fh.write(text + "\n")
    return 0 if ok or not args.strict else 1


if __name__ == "__main__":
    sys.exit(main())
