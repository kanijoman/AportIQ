"""Documentation invariants (CLAUDE.md, «Definición de hecho»): the docs say what IS, and this checks the parts a script can.

``python scripts/docs_consistency.py`` prints one line per failed rule and exits 1 if any fails. Rules:

- every doc of the CLAUDE.md map exists, and every core doc is in the map;
- relative markdown links resolve, and backticked repository paths in the core docs exist (history in ``docs/evaluaciones`` is exempt);
- CLAUDE.md stays small (it loads in every session) and keeps its «Definición de hecho»;
- the PR template asks for «Docs revisados»;
- core docs use ``#N`` issue references, never the retired ``IP-N`` ids;
- every Kotlin source file of ``core/*`` and ``app`` is named in docs/ARCHITECTURE.md;
- every Room ``@Database`` has the exported schema of its current version committed.

Standard library only; tests in ``scripts/tests/test_docs_consistency.py``.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path
from typing import Iterable, List

ROOT = Path(__file__).resolve().parents[1]
CLAUDE_MAX_LINES = 170
CLAUDE_MAX_BYTES = 19_000
_LINK = re.compile(r"\]\(([^)#\s]+)")
_PATH = re.compile(r"`((?:core|app|docs|scripts|config|\.github|tools|gradle)/[^`*<>{}\s]+\.(?:kt|kts|md|yml|yaml|py|json|toml|xml|csv|properties))`")
_RETIRED_ID = re.compile(r"\bIP-\d+")
_DATABASE = re.compile(r"@Database\((?:.|\n)*?version\s*=\s*(\d+)(?:.|\n)*?\)\s*abstract class (\w+)")
_PACKAGE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)


def core_docs(root: Path) -> List[Path]:
    """The documents that describe the current state (history in docs/evaluaciones is excluded)."""
    return [root / "CLAUDE.md", root / "README.md", *sorted((root / "docs").glob("*.md"))]


def mapped_docs(claude_text: str) -> List[str]:
    """``docs/X.md`` names linked from the CLAUDE.md documentation map."""
    return sorted(set(re.findall(r"\]\((docs/[A-Z_]+\.md)\)", claude_text)))


def broken_links(doc: Path) -> List[str]:
    text = doc.read_text(encoding="utf-8")
    return [link for link in _LINK.findall(text)
            if not link.startswith(("http://", "https://", "mailto:")) and not (doc.parent / link).exists()]


def missing_paths(root: Path, doc: Path) -> List[str]:
    return [p for p in _PATH.findall(doc.read_text(encoding="utf-8")) if not (root / p).exists()]


def source_files(root: Path) -> List[Path]:
    dirs = [root / "app" / "src" / "main", *(m / "src" / "main" for m in sorted((root / "core").glob("*")))]
    return sorted(f for d in dirs if d.is_dir() for f in d.rglob("*.kt"))


def undocumented_sources(root: Path, architecture: str) -> List[str]:
    return [f.stem for f in source_files(root) if f.stem not in architecture]


def missing_schemas(root: Path) -> List[str]:
    """``<Database> vN`` for every Room database whose current schema JSON is not in ``core/data/schemas``."""
    missing = []
    for source in source_files(root):
        text = source.read_text(encoding="utf-8")
        package = _PACKAGE.search(text)
        for version, name in _DATABASE.findall(text):
            qualified = f"{package.group(1)}.{name}" if package else name
            if not (root / "core" / "data" / "schemas" / qualified / f"{version}.json").is_file():
                missing.append(f"{name} v{version}")
    return missing


def check(root: Path = ROOT) -> List[str]:
    """Every rule violation, as a human-readable line (empty when the docs are consistent)."""
    errors: List[str] = []
    claude = root / "CLAUDE.md"
    claude_text = claude.read_text(encoding="utf-8")
    mapped = mapped_docs(claude_text)
    errors += [f"CLAUDE.md enlaza {d}, que no existe" for d in mapped if not (root / d).is_file()]
    on_disk = sorted(f"docs/{p.name}" for p in (root / "docs").glob("*.md"))
    errors += [f"{d} no está en el mapa de CLAUDE.md" for d in on_disk if d not in mapped]
    lines, size = claude_text.count("\n"), len(claude_text.encode("utf-8"))
    if lines > CLAUDE_MAX_LINES or size > CLAUDE_MAX_BYTES:
        errors.append(f"CLAUDE.md tiene {lines} líneas / {size} bytes (máx. {CLAUDE_MAX_LINES} / {CLAUDE_MAX_BYTES})")
    if "Definición de hecho" not in claude_text:
        errors.append("CLAUDE.md perdió la sección «Definición de hecho»")
    template = root / ".github" / "PULL_REQUEST_TEMPLATE.md"
    if not template.is_file() or "Docs revisados" not in template.read_text(encoding="utf-8"):
        errors.append("la plantilla de PR debe pedir «Docs revisados»")
    for doc in core_docs(root) + sorted((root / "docs" / "evaluaciones").glob("*.md")):
        errors += [f"{doc.relative_to(root).as_posix()}: enlace roto {link}" for link in broken_links(doc)]
    for doc in core_docs(root):
        name = doc.relative_to(root).as_posix()
        errors += [f"{name}: ruta inexistente {p}" for p in missing_paths(root, doc)]
        errors += [f"{name}: usa {i}; referencia los issues como #N" for i in sorted(set(_RETIRED_ID.findall(doc.read_text(encoding="utf-8"))))]
    architecture = (root / "docs" / "ARCHITECTURE.md").read_text(encoding="utf-8")
    errors += [f"docs/ARCHITECTURE.md no menciona {s}.kt" for s in undocumented_sources(root, architecture)]
    errors += [f"falta el esquema Room exportado de {s} en core/data/schemas" for s in missing_schemas(root)]
    return errors


def main(argv: Iterable[str] = ()) -> int:
    errors = check(ROOT)
    for line in errors:
        print(f"FALLA  {line}")
    if not errors:
        print("ok  documentación coherente")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
