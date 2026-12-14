"""Decisions of the Android release (#285, #302): is there anything to publish, and which version?

``release.yml`` runs every Monday early morning (Sunday night) and by hand for an intermediate release. The bundle
goes to Google Play by hand (internal testing). This script keeps the decisions in plain Python so they are tested::

    python scripts/release.py decide [--version X.Y.Z] [--force]      # writes release/version/previous_tag outputs
    python scripts/release.py app-notes --since vX.Y.Z                # the user-facing bullets (CHANGELOG, else PR titles)
    python scripts/release.py changelog --since vX.Y.Z                # the release notes, grouped, from CHANGELOG.md
    python scripts/release.py play-summary --version X --code N --repo R --tag T [--previous-code M] < notes.md

Standard library only: it runs in CI without installing anything.
"""
from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from typing import Callable, List, Mapping, Optional, Sequence, Tuple

TAG_PREFIX = "v"
_TAG = re.compile(r"^v(\d+)\.(\d+)\.(\d+)$")
_VERSION = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")

# What goes into the app: modules and build configuration. Docs, tests, scripts and workflows do not.
APP_PATHS = ("app/", "core/", "gradle/")
APP_FILES = ("build.gradle.kts", "settings.gradle.kts", "gradle.properties")
_IGNORED_SUFFIXES = (".md",)
_IGNORED_PARTS = ("/src/test/", "/src/androidTest/")

PLAY_NOTES_LIMIT = 500  # characters Play Console accepts in the notes of a release, per language
PLAY_NOTES_FALLBACK = "• Mejoras internas y de estabilidad."
_FIELD, _RECORD = "\x1f", "\x1e"  # separators of ``git log`` fields and records (not found in commit messages)
_PLUMBING = re.compile(r"^(chore|ci|docs|build|test|refactor|style)(\([^)]*\))?!?:", re.I)
_PREFIX = re.compile(r"^[a-z]+(\([^)]*\))?!?:\s*", re.I)
_PR_REF = re.compile(r"\s*\(#\d+\)\s*$")
_AUTHOR_SUFFIX = re.compile(r"\s+by\s+@\S+\s+in\s+\S+\s*$")
_VERSION_CODE = re.compile(r"versionCode\s+(\d+)")
_ENTRY = re.compile(r"^[+]?- \[([^\]]+)\]\s+(.+?)\s*$")
CHANGELOG = "CHANGELOG.md"
_HEADINGS = (("Novedad", "Novedades"), ("Mejora", "Mejoras"), ("Corrección", "Correcciones"))
_OTHER_HEADING = "Otros cambios"

Version = Tuple[int, int, int]


def _tag_version(tag: str) -> Optional[Version]:
    match = _TAG.match(tag.strip())
    return (int(match.group(1)), int(match.group(2)), int(match.group(3))) if match else None


def last_release_tag(tags: Sequence[str]) -> Optional[str]:
    """The tag of the highest released version (numeric comparison: 0.10.0 is newer than 0.9.0)."""
    versions = {t.strip(): v for t in tags if (v := _tag_version(t)) is not None}
    return max(versions, key=versions.get) if versions else None


def next_version(last_tag: Optional[str], override: Optional[str] = None) -> str:
    """The version to publish: the last minor plus one, or a forced one that must be newer than the last."""
    last = _tag_version(last_tag) if last_tag else None
    if override is not None:
        match = _VERSION.fullmatch(override)
        if not match:
            raise ValueError(f"La versión {override!r} no tiene el formato X.Y.Z")
        wanted = (int(match.group(1)), int(match.group(2)), int(match.group(3)))
        if last is not None and wanted <= last:
            raise ValueError(f"La versión {override} no es posterior a la última publicada ({last_tag})")
        return override
    return "0.1.0" if last is None else f"{last[0]}.{last[1] + 1}.0"


def changed_app_files(files: Sequence[str]) -> List[str]:
    """The changed files that end up in the app, in their order (blank lines ignored)."""
    out = []
    for raw in files:
        path = raw.strip()
        if not path or path.endswith(_IGNORED_SUFFIXES) or any(part in path for part in _IGNORED_PARTS):
            continue
        if path.startswith(APP_PATHS) or path in APP_FILES:
            out.append(path)
    return out


@dataclass(frozen=True)
class Decision:
    release: bool
    version: Optional[str]
    previous_tag: Optional[str]
    reason: str
    files: List[str]


def decide(tags: Sequence[str], changed_files: Sequence[str], override: Optional[str] = None,
           force: bool = False) -> Decision:
    last = last_release_tag(tags)
    files = changed_app_files(changed_files)
    version = next_version(last, override)  # raises for a bad forced version, even if nothing would be published
    if override is not None:
        return Decision(True, version, last, f"versión {version} forzada", files)
    if last is None:
        return Decision(True, version, None, "primera versión de la app", files)
    if files:
        return Decision(True, version, last, f"{len(files)} archivos de la app han cambiado desde {last}", files)
    if force:
        return Decision(True, version, last, f"publicación forzada sin cambios en la app desde {last}", files)
    return Decision(False, None, last, f"sin cambios en la app desde {last}", files)


def app_pull_requests(run_git: Callable[..., str], since: Optional[str], until: str = "HEAD") -> List[str]:
    """Titles, oldest first, of the pull requests merged in ``since..until`` that touched the app. A merge commit
    carries the title of its pull request in the body, a squashed one in its subject; plumbing is left out."""
    out = run_git("log", "--first-parent", f"--format=%H{_FIELD}%s{_FIELD}%b{_RECORD}",
                  f"{since}..{until}" if since else until)
    titles: List[str] = []
    for record in reversed([r for r in out.split(_RECORD) if r.strip()]):
        commit, subject, body = (record.strip("\n").split(_FIELD, 2) + ["", ""])[:3]
        # ``--root`` also covers the first commit of the history, which has no parent to compare with.
        files = changed_app_files(run_git(
            "diff-tree", "--no-commit-id", "--name-only", "-r", "-m", "--first-parent", "--root", commit.strip()
        ).splitlines())
        if not files:
            continue
        merged = subject.startswith("Merge pull request")
        title = next((line.strip() for line in body.splitlines() if line.strip()), "") if merged else subject.strip()
        if title and title not in titles and not _PLUMBING.match(title):
            titles.append(title)
    return titles


def _changelog_at(run_git: Callable[..., str], ref: str) -> List[Tuple[str, str, str]]:
    """``(section, category, text)`` of every entry of CHANGELOG.md at ``ref``; ``section`` is the ``## `` heading."""
    entries: List[Tuple[str, str, str]] = []
    section = ""
    for line in run_git("show", f"{ref}:{CHANGELOG}").splitlines():
        if line.startswith("## "):
            section = line[3:].strip()
            continue
        found = _ENTRY.match(line.strip())
        if found:
            entries.append((section, found.group(1).strip(), found.group(2).strip()))
    return entries


def _section_version(section: str) -> Optional[Version]:
    found = _VERSION.match(section)
    return (int(found.group(1)), int(found.group(2)), int(found.group(3))) if found else None


def changelog_entries(run_git: Callable[..., str], since: Optional[str], until: str = "HEAD") -> List[Tuple[str, str]]:
    """``(category, text)`` of what is new in CHANGELOG.md since the tag ``since`` (everything for the first release).
    Each pull request that changes what the user sees adds one line, so the notes are written when the change is.
    New means: in «Sin publicar» or in a version section newer than ``since``, and not already there at ``since``."""
    entries = _changelog_at(run_git, until)
    if not since:
        return [(c, t) for _, c, t in entries]
    last = _tag_version(since)
    try:
        before = {(c, t) for _, c, t in _changelog_at(run_git, since)}
    except subprocess.CalledProcessError:  # the file did not exist yet at that tag
        before = set()
    fresh = []
    for section, category, text in entries:
        version = _section_version(section)
        if (version is None or (last is not None and version > last)) and (category, text) not in before:
            fresh.append((category, text))
    return fresh


MAX_ENTRY_LENGTH = 90  # characters of one CHANGELOG entry: about five fit in the Play limit


def long_entries(changelog: str, size: int = MAX_ENTRY_LENGTH) -> List[str]:
    """Texts of the CHANGELOG entries longer than ``size``, which would leave the Play notes cut short."""
    found = (_ENTRY.match(line.strip()) for line in changelog.splitlines())
    return [m.group(2).strip() for m in found if m and len(m.group(2).strip()) > size]


def _render_groups(groups: Sequence[Tuple[str, Sequence[str]]]) -> str:
    return "\n".join(f"## {heading}\n" + "".join(f"- {t}\n" for t in texts) for heading, texts in groups if texts)


def render_release_notes(entries: Sequence[Tuple[str, str]], limit: Optional[int] = PLAY_NOTES_LIMIT) -> str:
    """The entries grouped by category (new things, improvements, fixes), each group only when it has lines. Within
    ``limit`` characters (what Play Console takes; ``None`` for no limit) it keeps whole bullets in that order of
    importance and counts the rest in a last line."""
    known = {category for category, _ in _HEADINGS}
    groups = [(heading, [t for c, t in entries if c == category]) for category, heading in _HEADINGS]
    groups.append((_OTHER_HEADING, [t for c, t in entries if c not in known]))
    full = _render_groups(groups)
    if limit is None or len(full) <= limit:
        return full
    reserve = len("\n… y 999 cambios más\n")
    kept: List[Tuple[str, List[str]]] = []
    total = sum(len(texts) for _, texts in groups)
    count = 0
    for heading, texts in groups:
        picked: List[str] = []
        kept.append((heading, picked))
        for text in texts:
            picked.append(text)
            if len(_render_groups(kept)) + reserve > limit:
                picked.pop()
                break
            count += 1
        else:
            continue
        break
    rest = total - count
    return _render_groups(kept) + f"\n… y {rest} cambios más\n"


def release_body(user_notes: str, generated: str, full_notes: str = "") -> str:
    """What the GitHub release says: the notes for the user first (within the Play limit), then folded the full notes
    when they were cut and the pull request list."""
    parts = [user_notes]
    if full_notes and full_notes != user_notes:
        parts.append(f"\n<details><summary>Todos los cambios</summary>\n\n{full_notes.strip()}\n\n</details>\n")
    if generated.strip():
        parts.append(f"\n<details><summary>Cambios técnicos</summary>\n\n{generated.strip()}\n\n</details>\n")
    return "".join(parts)


def play_notes(notes: str, limit: int = PLAY_NOTES_LIMIT) -> str:
    """The notes as Play Console takes them: what the user notices (no CI, docs or tests), without the commit prefix
    or the PR number, within ``limit`` characters and without cutting a bullet (the rest is counted in a last line)."""
    items: List[str] = []
    for line in notes.splitlines():
        if not line.lstrip().startswith(("• ", "* ", "- ")):  # headings and changelog links are not changes
            continue
        text = _AUTHOR_SUFFIX.sub("", line.strip()[2:]).strip()
        if not text or _PLUMBING.match(text):
            continue
        text = _PR_REF.sub("", _PREFIX.sub("", text)).strip()
        if text:
            items.append(f"• {text[0].upper()}{text[1:]}")
    if not items:
        return PLAY_NOTES_FALLBACK
    kept: List[str] = []
    for item in items:
        if len("\n".join([*kept, item])) <= limit - 24:  # room for the line that counts the rest
            kept.append(item)
    if not kept:
        kept = [items[0][: limit - 1].rstrip() + "…"]
    rest = len(items) - len(kept)
    return "\n".join([*kept, f"… y {rest} cambios más"]) if rest else "\n".join(kept)


def parse_version_code(body: str) -> Optional[int]:
    """The ``versionCode`` a release says in its body (``versionCode 262341030``), or ``None``."""
    found = _VERSION_CODE.search(body or "")
    return int(found.group(1)) if found else None


def play_summary(version: str, version_code: int, repo: str, tag: str, notes: str,
                 previous_code: Optional[int]) -> str:
    """What the manual upload to Play Console needs, as markdown for the run summary: the bundle link, its
    ``versionCode`` (Play only takes one higher than the last uploaded) and the notes ready to paste."""
    url = f"https://github.com/{repo}/releases/download/{tag}/aportiq-{version}.aab"
    if previous_code is None:
        check = f"El de la release anterior no consta: comprueba en Play Console que {version_code} es mayor que el último subido."
    elif version_code > previous_code:
        check = f"Es mayor que el de la release anterior ({previous_code}): Play lo aceptará si esa fue la última que se subió."
    else:
        check = f"**Play lo rechazará**: no es mayor que el de la release anterior ({previous_code}). Hay que subir un `versionCode` más alto."
    text = play_notes(notes)
    return "\n".join([
        f"## Subida manual a Play Console (pruebas internas): versión {version}", "",
        f"- **Bundle**: [aportiq-{version}.aab]({url})",
        f"- **versionCode**: {version_code}. {check}", "",
        f"**Notas de la versión** (pegar en Play Console, {len(text)} de {PLAY_NOTES_LIMIT} caracteres):", "",
        "```text", text, "```", ""])


def _git(*args: str) -> str:
    return subprocess.run(["git", *args], capture_output=True, text=True, check=True, encoding="utf-8").stdout


def _write_outputs(values: Mapping[str, str], env: Mapping[str, str]) -> None:
    lines = [f"{key}={value}" for key, value in values.items()]
    path = env.get("GITHUB_OUTPUT")
    if path:
        with open(path, "a", encoding="utf-8") as fh:
            fh.write("\n".join(lines) + "\n")
    else:
        print("\n".join(lines))


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="Decisions of the Android release")
    sub = parser.add_subparsers(dest="command", required=True)
    decide_parser = sub.add_parser("decide", help="is there anything to publish and which version")
    decide_parser.add_argument("--version", default=None, help="force this version (X.Y.Z, newer than the last one)")
    decide_parser.add_argument("--force", action="store_true", help="publish even without changes in the app")
    notes_parser = sub.add_parser("app-notes", help="titles of the pull requests that touched the app since a tag")
    notes_parser.add_argument("--since", default=None, help="the tag of the previous release (empty: all history)")
    notes_parser.add_argument("--until", default="HEAD")
    log_parser = sub.add_parser("changelog", help="release notes grouped by category, from CHANGELOG.md since a tag")
    log_parser.add_argument("--since", default=None, help="the tag of the previous release (empty: the whole file)")
    log_parser.add_argument("--until", default="HEAD")
    log_parser.add_argument("--generated", default=None, help="file with the technical list to fold below the notes")
    play_parser = sub.add_parser("play-summary", help="link, versionCode and notes for the manual upload (notes on stdin)")
    play_parser.add_argument("--version", required=True)
    play_parser.add_argument("--code", type=int, required=True, help="the versionCode of the bundle")
    play_parser.add_argument("--repo", required=True)
    play_parser.add_argument("--tag", required=True)
    play_parser.add_argument("--previous-code", type=int, default=None, help="the versionCode of the previous release")
    return parser


def main(argv: Optional[Sequence[str]] = None, run_git: Callable[..., str] = _git,
         env: Mapping[str, str] = os.environ, emit: Optional[Callable[[Mapping[str, str]], None]] = None) -> int:
    args = _parser().parse_args(argv)
    if args.command == "changelog":
        entries = changelog_entries(run_git, args.since or None, args.until)
        notes = render_release_notes(entries)
        generated = open(args.generated, encoding="utf-8").read() if args.generated else ""
        full = render_release_notes(entries, limit=None)
        print(release_body(notes, generated, full) if notes else generated, end="")
        return 0
    if args.command == "app-notes":
        entries = changelog_entries(run_git, args.since or None, args.until)
        # Without CHANGELOG lines (a release made of dependency bumps, say) the PR titles keep it from being empty.
        for text in [t for _, t in entries] or app_pull_requests(run_git, args.since or None, args.until):
            print(f"* {text}")
        return 0
    if args.command == "play-summary":
        print(play_summary(args.version, args.code, args.repo, args.tag, sys.stdin.read(), args.previous_code))
        return 0
    try:
        tags = run_git("tag", "--list", f"{TAG_PREFIX}*").splitlines()
        last = last_release_tag(tags)
        changed = run_git("diff", "--name-only", last, "HEAD").splitlines() if last else []
        decision = decide(tags, changed, override=args.version or None, force=args.force)
    except ValueError as exc:
        print(f"Error: {exc}", file=sys.stderr)
        return 2
    print(f"Versión {decision.version}: {decision.reason}" if decision.release else f"Sin publicación: {decision.reason}")
    outputs = {"release": str(decision.release).lower(), "version": decision.version or "",
               "previous_tag": decision.previous_tag or "", "reason": decision.reason}
    (emit or (lambda values: _write_outputs(values, env)))(outputs)
    return 0


if __name__ == "__main__":
    sys.exit(main())
