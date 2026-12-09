"""Size report (CLAUDE.md, «Calidad»): the Kotlin files over the line thresholds, and how a branch moves them.

``python scripts/size_report.py [--base origin/main] [--repo .]`` lists every main source file of ``core/*`` and ``app`` above 300 lines
(warning) or 500 lines (stop: split it). For the files the branch touches, it shows the growth against ``--base``. It is informative only
(exit 0); detekt enforces the per-function limits. It writes a markdown summary to ``$GITHUB_STEP_SUMMARY`` when that is set. Standard
library only; tests in ``scripts/tests/test_size_report.py``.
"""
from __future__ import annotations

import argparse
import os
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Sequence

WARN_LINES = 300
STOP_LINES = 500


@dataclass(frozen=True)
class Entry:
    path: str
    lines: int
    base_lines: Optional[int]   # None: the file is new or untouched by the branch

    @property
    def level(self) -> str:
        return "PARAR" if self.lines > STOP_LINES else "aviso"

    @property
    def growth(self) -> str:
        if self.base_lines is None:
            return ""
        delta = self.lines - self.base_lines
        return f" ({'+' if delta >= 0 else ''}{delta} en esta rama)"


def count_lines(text: str) -> int:
    return len(text.splitlines())


def main_sources(repo: Path) -> List[str]:
    """Repository paths of the main Kotlin sources of ``app`` and ``core/*``."""
    roots = [repo / "app" / "src" / "main", *(m / "src" / "main" for m in sorted((repo / "core").glob("*")))]
    return sorted(f.relative_to(repo).as_posix() for r in roots if r.is_dir() for f in r.rglob("*.kt"))


def oversized(sizes: Dict[str, int], base_sizes: Dict[str, int], touched: Sequence[str]) -> List[Entry]:
    """Files above the warning threshold, largest first; growth only for the files the branch touched."""
    return sorted((Entry(p, n, base_sizes.get(p) if p in touched else None) for p, n in sizes.items() if n > WARN_LINES),
                  key=lambda e: (-e.lines, e.path))


def report(entries: Sequence[Entry]) -> List[str]:
    lines = ["## Tamaño de ficheros", "", f"Ficheros Kotlin de `main` por encima de {WARN_LINES} líneas (>{STOP_LINES}: dividir al tocarlos):", ""]
    lines += [f"- {e.level}  `{e.path}`: {e.lines}{e.growth}" for e in entries] or ["- ninguno"]
    grown = [e for e in entries if e.base_lines is not None and e.lines > e.base_lines and e.lines > STOP_LINES]
    if grown:
        lines += ["", "Esta rama hace crecer ficheros por encima de 500 líneas: refactor antes (CLAUDE.md, «Calidad»)."]
    return lines


def _git(repo: Path, *args: str) -> "subprocess.CompletedProcess[str]":
    return subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True, encoding="utf-8", errors="replace")


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--base", default="origin/main")
    parser.add_argument("--repo", default=".")
    args = parser.parse_args(argv)
    repo = Path(args.repo).resolve()

    sizes = {p: count_lines((repo / p).read_text(encoding="utf-8")) for p in main_sources(repo)}
    diff = _git(repo, "diff", "--name-only", f"{args.base}...HEAD")
    touched = diff.stdout.splitlines() if diff.returncode == 0 else []
    base_sizes = {}
    for path in (p for p in touched if p in sizes):
        shown = _git(repo, "show", f"{args.base}:{path}")
        if shown.returncode == 0:
            base_sizes[path] = count_lines(shown.stdout)
    text = "\n".join(report(oversized(sizes, base_sizes, touched)))
    print(text)
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf-8") as fh:
            fh.write(text + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
