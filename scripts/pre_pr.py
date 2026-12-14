"""The checks before opening a pull request, in one command (CLAUDE.md, «Flujo git»).

``python scripts/pre_pr.py [--base origin/main] [--no-gradle]`` runs them and exits 1 if one that blocks fails; ``--hook`` is how the harness
calls it: it reads the JSON of the tool call on stdin, does nothing unless the command is ``gh pr create``, and stops it with exit code 2
(what the harness reads as a stop, with stderr shown to the agent).

Blocking: not on main, rebased on the base, no other open pull request (one PR at a time), detekt clean, docs consistent. Warnings (they
inform, never stop): a change to the app without a CHANGELOG.md line, uncommitted changes (the red proof compares COMMITS) and the red proof itself. Standard library only; tests in
``scripts/tests/test_pre_pr.py``.
"""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, List, Optional, Sequence, Tuple

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(Path(__file__).resolve().parent))
import release  # noqa: E402
_QUOTED = re.compile(r"""'[^']*'|"[^"]*\"""")
_PR_CREATE = re.compile(r"\bgh\s+pr\s+create\b")


@dataclass(frozen=True)
class Result:
    name: str
    blocking: bool
    ok: bool
    detail: str


def _run(repo: Path, *cmd: str) -> "subprocess.CompletedProcess[str]":
    return subprocess.run(cmd, cwd=repo, capture_output=True, text=True, encoding="utf-8", errors="replace")


def gradle_command(repo: Path) -> List[str]:
    """The wrapper of the repository for this platform."""
    return [str(repo / "gradlew.bat")] if os.name == "nt" else [str(repo / "gradlew")]


def is_rebased(repo: Path, base: str) -> bool:
    """Does the branch contain the tip of ``base`` (nothing came into the base after the branch was cut)?"""
    return _run(repo, "git", "merge-base", "--is-ancestor", base, "HEAD").returncode == 0


def targets_pr_create(payload: str) -> bool:
    """Is the tool call of the hook ``gh pr create``? Text inside quotes (a commit message that names it) does not count; a payload that cannot be read never says yes."""
    try:
        command = (json.loads(payload).get("tool_input") or {}).get("command")
    except (ValueError, AttributeError):
        return False
    return isinstance(command, str) and bool(_PR_CREATE.search(_QUOTED.sub("", command)))


def other_open_prs(listing: str, branch: str) -> List[str]:
    """``#N (head)`` for the open pull requests of ``gh pr list --json number,headRefName`` whose branch is not ``branch``."""
    try:
        prs = json.loads(listing or "[]")
    except ValueError:
        return []
    return [f"#{p['number']} ({p['headRefName']})" for p in prs if p.get("headRefName") != branch]


def verdict(results: Sequence[Result]) -> Tuple[int, List[str]]:
    lines = [f"{'ok ' if r.ok else ('FALLA' if r.blocking else 'aviso')}  {r.name}{(': ' + r.detail) if r.detail and not r.ok else ''}" for r in results]
    return (1 if any(r.blocking and not r.ok for r in results) else 0), lines


def exit_code_for(code: int, hook: bool) -> int:
    """The harness stops a tool call on exit code 2; 1 is only an error it shows and ignores."""
    return 2 if code and hook else code


def _current_branch(repo: Path) -> str:
    return _run(repo, "git", "branch", "--show-current").stdout.strip()


def _branch(repo: Path) -> Result:
    name = _current_branch(repo)
    return Result("rama de trabajo", True, name not in ("", "main", "master"), f"estás en «{name or 'HEAD suelto'}»: una rama por PR (CLAUDE.md, Flujo git)")


def _rebase(repo: Path, base: str) -> Result:
    remote, _, branch = base.partition("/")
    if branch:
        _run(repo, "git", "fetch", "-q", remote, branch)
    return Result(f"rebase sobre {base}", True, is_rebased(repo, base), f"la rama no contiene {base}: git fetch && git rebase {base}")


def _single_pr(repo: Path) -> Result:
    done = _run(repo, "gh", "pr", "list", "--state", "open", "--json", "number,headRefName")
    if done.returncode != 0:
        return Result("ningún otro PR abierto", False, False, "no se pudo consultar `gh pr list`")
    others = other_open_prs(done.stdout, _current_branch(repo))
    return Result("ningún otro PR abierto", True, not others, f"abierto(s): {', '.join(others)}; espera a que se integre (un PR a la vez)")


def _command_check(repo: Path, name: str, blocking: bool, *cmd: str) -> Result:
    done = _run(repo, *cmd)
    tail = (done.stdout + done.stderr).strip().splitlines()
    return Result(name, blocking, done.returncode == 0, tail[-1] if tail else "")


def changelog_result(changed_files: Sequence[str]) -> Result:
    """A change that reaches the app (not docs or tests) should add a line to CHANGELOG.md for the release notes (#338)."""
    needs = bool(release.changed_app_files(changed_files)) and release.CHANGELOG not in changed_files
    return Result("línea en CHANGELOG.md", False, not needs,
                  "el PR toca la app sin entrada en CHANGELOG.md: añade una línea para el usuario (o ignora el aviso si no se nota)")


def changelog_length_result(text: str) -> Result:
    """Each CHANGELOG entry is short enough for the release notes to fit Play Console's 500 characters (#338)."""
    long = release.long_entries(text)
    return Result("entradas cortas en CHANGELOG.md", False, not long,
                  f"{len(long)} entrada(s) pasan de {release.MAX_ENTRY_LENGTH} caracteres: acórtalas")


def _changelog(repo: Path, base: str) -> Result:
    files = _run(repo, "git", "diff", "--name-only", f"{base}...HEAD").stdout.splitlines()
    return changelog_result(files)


def _clean_tree(repo: Path) -> Result:
    dirty = _run(repo, "git", "status", "--porcelain").stdout.strip()
    return Result("todo commiteado", False, not dirty, "hay cambios sin commit: la prueba de rojo compara commits, no el árbol de trabajo")


def _red_proof(repo: Path, base: str) -> Result:
    out = _run(repo, sys.executable, "scripts/red_proof.py", "--base", base).stdout
    return Result("prueba de rojo", False, "Prueba de rojo: RED" in out or "solo documentación" in out,
                  "los tests nuevos no fallan con el código de la base, o no hay tests nuevos (python scripts/red_proof.py)")


def checks(repo: Path, base: str, gradle: bool) -> List[Callable[[], Result]]:
    selected: List[Callable[[], Result]] = [
        lambda: _branch(repo),
        lambda: _rebase(repo, base),
        lambda: _single_pr(repo),
        lambda: _command_check(repo, "docs coherentes", True, sys.executable, "scripts/docs_consistency.py"),
        lambda: _clean_tree(repo),
        lambda: _changelog(repo, base),
        lambda: changelog_length_result((repo / release.CHANGELOG).read_text(encoding="utf-8")),
    ]
    if gradle:
        selected.insert(3, lambda: _command_check(repo, "detekt", True, *gradle_command(repo), "-q", "detekt"))
        selected.append(lambda: _red_proof(repo, base))
    return selected


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("--no-gradle", action="store_true", help="skip detekt and the red proof (both run Gradle)")
    parser.add_argument("--hook", action="store_true", help="called by the harness: reads the tool call on stdin and acts only on gh pr create")
    args = parser.parse_args(argv)
    if args.hook and not targets_pr_create(sys.stdin.read()):
        return 0
    code, lines = verdict([check() for check in checks(ROOT, args.base, not args.no_gradle)])
    print("\n".join(lines), file=sys.stderr if args.hook and code else sys.stdout)
    return exit_code_for(code, args.hook)


if __name__ == "__main__":
    sys.exit(main())
