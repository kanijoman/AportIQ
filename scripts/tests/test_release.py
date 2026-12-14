import subprocess
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import release as rl  # noqa: E402


class VersionTest(unittest.TestCase):
    def test_the_last_tag_is_compared_numerically(self):
        self.assertEqual("v0.10.0", rl.last_release_tag(["v0.9.0", "v0.10.0", "v0.2.5", "nightly-1", "v1"]))
        self.assertIsNone(rl.last_release_tag(["nightly-1", "v1"]))

    def test_next_version_is_the_next_minor_or_the_first_one(self):
        self.assertEqual("0.1.0", rl.next_version(None))
        self.assertEqual("0.4.0", rl.next_version("v0.3.2"))

    def test_a_forced_version_must_be_newer_and_well_formed(self):
        self.assertEqual("0.3.1", rl.next_version("v0.3.0", override="0.3.1"))
        self.assertEqual("0.1.0", rl.next_version(None, override="0.1.0"))
        for bad in ("0.3.0", "0.2.9", "1.0", "v1.0.0"):
            with self.assertRaises(ValueError, msg=bad):
                rl.next_version("v0.3.0", override=bad)


class ChangedFilesTest(unittest.TestCase):
    def test_only_what_ends_up_in_the_app_counts(self):
        files = [
            "app/src/main/java/com/aportiq/app/A.kt", "core/domain/src/main/kotlin/B.kt", "gradle/libs.versions.toml",
            "build.gradle.kts", "docs/RISK.md", "README.md", "core/data/src/test/kotlin/CTest.kt",
            "app/src/androidTest/java/DTest.kt", "scripts/release.py", ".github/workflows/ci.yml", "",
        ]
        self.assertEqual(
            ["app/src/main/java/com/aportiq/app/A.kt", "core/domain/src/main/kotlin/B.kt",
             "gradle/libs.versions.toml", "build.gradle.kts"],
            rl.changed_app_files(files),
        )

    def test_docs_and_tests_inside_the_app_paths_do_not_count(self):
        self.assertEqual([], rl.changed_app_files(["core/data/README.md", "app/src/test/java/ATest.kt"]))


class DecideTest(unittest.TestCase):
    APP = ["app/src/main/java/A.kt"]

    def test_first_release_is_published_even_without_a_previous_tag(self):
        decision = rl.decide([], [])
        self.assertTrue(decision.release)
        self.assertEqual("0.1.0", decision.version)

    def test_changes_in_the_app_publish_the_next_minor(self):
        decision = rl.decide(["v0.2.0"], self.APP)
        self.assertEqual((True, "0.3.0", "v0.2.0"), (decision.release, decision.version, decision.previous_tag))

    def test_a_week_without_changes_publishes_nothing_unless_forced(self):
        quiet = rl.decide(["v0.2.0"], ["docs/RISK.md"])
        self.assertFalse(quiet.release)
        self.assertIsNone(quiet.version)
        forced = rl.decide(["v0.2.0"], ["docs/RISK.md"], force=True)
        self.assertEqual((True, "0.3.0"), (forced.release, forced.version))

    def test_a_forced_version_is_published_and_a_bad_one_fails_even_without_changes(self):
        self.assertEqual("1.0.0", rl.decide(["v0.2.0"], [], override="1.0.0").version)
        with self.assertRaises(ValueError):
            rl.decide(["v0.2.0"], [], override="0.2.0")


class AppNotesTest(unittest.TestCase):
    """Pull requests are told apart by the files their merge commit touched."""

    def git(self, merges):
        def run(*args):
            if args[0] == "log":
                return "".join(f"{sha}\x1f{subject}\x1f{body}\x1e" for sha, subject, body, _ in reversed(merges))
            # Regression: the first release has no previous tag, so its history includes a root commit without a
            # parent; ``git diff <sha>^1 <sha>`` fails for it. Only a root-aware ``diff-tree`` is accepted.
            assert args[0] == "diff-tree" and "--root" in args, f"command not valid for a root commit: {args}"
            sha = args[-1]
            return "\n".join(next(files for s, _, _, files in merges if s == sha))
        return run

    def test_titles_of_the_pull_requests_that_touched_the_app_oldest_first(self):
        merges = [
            ("a1", "Merge pull request #10 from x/y", "feat(riesgo): gate paper (#10)", ["core/domain/src/main/kotlin/A.kt"]),
            ("b2", "Merge pull request #11 from x/y", "docs(roadmap): estado", ["docs/ROADMAP.md"]),
            ("c3", "Merge pull request #12 from x/y", "ci: caché de Gradle", ["app/build.gradle.kts"]),
            ("d4", "Merge pull request #13 from x/y", "fix(ui): importe sin signo", ["app/src/main/java/U.kt"]),
        ]
        self.assertEqual(
            ["feat(riesgo): gate paper (#10)", "fix(ui): importe sin signo"],
            rl.app_pull_requests(self.git(merges), "v0.1.0"),
        )

    def test_a_squashed_commit_says_its_title_in_the_subject_and_repeats_are_dropped(self):
        merges = [
            ("a1", "fix(datos): cierre EOD", "", ["core/data/src/main/kotlin/A.kt"]),
            ("b2", "fix(datos): cierre EOD", "", ["core/data/src/main/kotlin/B.kt"]),
        ]
        self.assertEqual(["fix(datos): cierre EOD"], rl.app_pull_requests(self.git(merges), None))


class PlayNotesTest(unittest.TestCase):
    def test_what_the_user_notices_without_prefix_pr_number_or_plumbing(self):
        notes = "## Cambios\n* feat(riesgo): Gate paper (#10) by @x in https://g/1\n* chore: deps\n* docs: x\n* fix(ui): importe (#11)\n"
        self.assertEqual("• Gate paper\n• Importe", rl.play_notes(notes))

    def test_only_plumbing_reads_as_internal_improvements(self):
        self.assertEqual(rl.PLAY_NOTES_FALLBACK, rl.play_notes("* ci: x\n* test: y\n"))

    def test_notes_are_cut_at_whole_bullets_and_the_rest_is_counted(self):
        notes = "\n".join(f"* feat(a): cambio número {n} con un texto bastante largo para ocupar sitio" for n in range(30))
        text = rl.play_notes(notes)
        self.assertLessEqual(len(text), rl.PLAY_NOTES_LIMIT)
        self.assertRegex(text.splitlines()[-1], r"^… y \d+ cambios más$")
        self.assertTrue(all(line.startswith("• ") for line in text.splitlines()[:-1]))


class PlaySummaryTest(unittest.TestCase):
    def test_version_code_is_read_from_the_body_of_a_release(self):
        self.assertEqual(262341030, rl.parse_version_code("Notas\n\nversionCode 262341030\n"))
        self.assertIsNone(rl.parse_version_code("sin código"))
        self.assertIsNone(rl.parse_version_code(""))

    def test_summary_tells_whether_play_will_take_the_version_code(self):
        args = ("0.3.0", 300, "o/r", "v0.3.0", "* feat(a): algo")
        self.assertIn("**Play lo rechazará**", rl.play_summary(*args, previous_code=300))
        self.assertIn("Play lo aceptará", rl.play_summary(*args, previous_code=299))
        self.assertIn("no consta", rl.play_summary(*args, previous_code=None))

    def test_summary_links_the_bundle_of_the_release_and_the_notes_to_paste(self):
        text = rl.play_summary("0.3.0", 300, "o/r", "v0.3.0", "* feat(a): algo", previous_code=1)
        self.assertIn("https://github.com/o/r/releases/download/v0.3.0/aportiq-0.3.0.aab", text)
        self.assertIn("• Algo", text)


class ChangelogTest(unittest.TestCase):
    """#338: the notes a user reads are the CHANGELOG lines that are new since the previous release."""

    FILE = "\n".join([
        "# Novedades", "texto suelto que no es una entrada",
        "## 0.2.0", "- [Novedad] Copia de seguridad cifrada de tus datos.",
        "## 0.3.0", "- [Corrección] El informe ya no muestra un importe sin signo.",
        "## Sin publicar",
        "- [Mejora] Las pantallas se leen mejor con TalkBack.",
        "- [Novedad] Aviso de actualización dentro de la app.",
    ])

    def git(self, files):
        """``files`` maps a ref to the text of CHANGELOG.md there; a missing ref fails like git does."""
        def run(*args):
            self.last = args
            ref = args[1].split(":")[0]
            if ref not in files:
                raise subprocess.CalledProcessError(128, args)
            return files[ref]
        return run

    def test_only_sections_newer_than_the_tag_and_unreleased_ones_count_in_file_order(self):
        entries = rl.changelog_entries(self.git({"HEAD": self.FILE}), "v0.2.0")
        self.assertEqual(
            [("Corrección", "El informe ya no muestra un importe sin signo."),
             ("Mejora", "Las pantallas se leen mejor con TalkBack."),
             ("Novedad", "Aviso de actualización dentro de la app.")],
            entries,
        )

    def test_an_unreleased_line_already_at_the_tag_is_not_repeated_if_the_heading_was_never_renamed(self):
        at_tag = "## Sin publicar\n- [Mejora] Las pantallas se leen mejor con TalkBack.\n"
        entries = rl.changelog_entries(self.git({"HEAD": self.FILE, "v0.3.0": at_tag}), "v0.3.0")
        self.assertEqual([("Novedad", "Aviso de actualización dentro de la app.")], entries)

    def test_the_first_release_reads_the_whole_file(self):
        text = "# Novedades\n\n- [Novedad] Primera versión.\n- [Mejora] Texto largo.\n"
        entries = rl.changelog_entries(self.git({"HEAD": text}), None)
        self.assertEqual([("Novedad", "Primera versión."), ("Mejora", "Texto largo.")], entries)

    def test_the_notes_group_by_category_in_a_fixed_order_and_skip_empty_ones(self):
        entries = [("Novedad", "Copia de seguridad cifrada de tus datos."),
                   ("Corrección", "El informe ya no muestra un importe sin signo."),
                   ("Mejora", "Las pantallas se leen mejor con TalkBack."),
                   ("Novedad", "Aviso de actualización dentro de la app.")]
        self.assertEqual(
            "## Novedades\n- Copia de seguridad cifrada de tus datos.\n- Aviso de actualización dentro de la app.\n\n"
            "## Mejoras\n- Las pantallas se leen mejor con TalkBack.\n\n"
            "## Correcciones\n- El informe ya no muestra un importe sin signo.\n",
            rl.render_release_notes(entries),
        )
        self.assertEqual("## Mejoras\n- Solo esto.\n", rl.render_release_notes([("Mejora", "Solo esto.")]))

    def test_an_unknown_category_is_not_dropped_silently(self):
        entries = [("Seguridad", "Cifrado.")]
        self.assertEqual("## Otros cambios\n- Cifrado.\n", rl.render_release_notes(entries))

    def test_release_body_puts_user_notes_first_and_folds_the_technical_list(self):
        body = rl.release_body("## Novedades\n- A.\n", "## What's Changed\n* feat: a (#1)\n")
        self.assertTrue(body.startswith("## Novedades\n- A.\n"))
        self.assertIn("<details><summary>Cambios técnicos</summary>", body)
        self.assertIn("* feat: a (#1)", body)
        self.assertEqual("## Novedades\n- A.\n", rl.release_body("## Novedades\n- A.\n", ""))

    def test_without_entries_there_is_nothing_to_render(self):
        self.assertEqual("", rl.render_release_notes([]))


class NotesLimitTest(unittest.TestCase):
    """#338: the notes of a release fit what Play Console takes (500 characters), without cutting a bullet."""

    def entries(self, count, size=60):
        return [("Mejora", f"Cambio {i} " + "x" * size) for i in range(count)]

    def test_notes_within_the_limit_are_untouched(self):
        notes = rl.render_release_notes([("Novedad", "A."), ("Corrección", "B.")])
        self.assertEqual("## Novedades\n- A.\n\n## Correcciones\n- B.\n", notes)
        self.assertLessEqual(len(notes), rl.PLAY_NOTES_LIMIT)

    def test_notes_over_the_limit_keep_whole_bullets_and_count_the_rest(self):
        entries = self.entries(12)
        notes = rl.render_release_notes(entries)
        self.assertLessEqual(len(notes), rl.PLAY_NOTES_LIMIT)
        kept = notes.count("\n- ")
        self.assertTrue(0 < kept < 12)
        self.assertTrue(notes.rstrip().endswith(f"… y {12 - kept} cambios más"))
        self.assertTrue(all(line.endswith("x" * 60) for line in notes.splitlines() if line.startswith("- ")))

    def test_the_most_important_categories_are_kept_first(self):
        entries = [("Corrección", "c" * 200), ("Mejora", "m" * 200), ("Novedad", "n" * 200)]
        notes = rl.render_release_notes(entries)
        self.assertIn("n" * 200, notes)
        self.assertNotIn("c" * 200, notes)

    def test_the_full_text_stays_in_the_folded_section(self):
        entries = self.entries(12)
        body = rl.release_body(rl.render_release_notes(entries), "## What's Changed\n* x\n",
                               rl.render_release_notes(entries, limit=None))
        self.assertIn("<details><summary>Todos los cambios</summary>", body)
        visible, folded = body.split("<details>", 1)
        self.assertEqual(12, folded.count("Cambio "))  # every entry is in the folded section
        self.assertLess(visible.count("Cambio "), 12)
        self.assertLessEqual(len(visible.strip()), rl.PLAY_NOTES_LIMIT)

    def test_an_entry_longer_than_the_agreed_size_is_reported(self):
        text = "## Sin publicar\n- [Mejora] corto\n- [Mejora] " + "y" * 100 + "\n"
        self.assertEqual(["y" * 100], rl.long_entries(text))

    def test_the_changelog_of_the_repository_keeps_every_entry_short(self):
        text = (Path(__file__).resolve().parents[2] / "CHANGELOG.md").read_text(encoding="utf-8")
        self.assertEqual([], rl.long_entries(text))


class MainTest(unittest.TestCase):
    def run_main(self, argv, tags, diff):
        def git(*args):
            return "\n".join(tags) if args[0] == "tag" else "\n".join(diff)
        out = {}
        code = rl.main(argv, run_git=git, env={"GITHUB_OUTPUT": ""}, emit=out.update)
        return code, out

    def test_decide_emits_the_outputs_the_workflow_reads(self):
        code, out = self.run_main(["decide"], ["v0.2.0"], ["app/src/main/java/A.kt"])
        self.assertEqual(0, code)
        self.assertEqual(
            {"release": "true", "version": "0.3.0", "previous_tag": "v0.2.0"},
            {k: out[k] for k in ("release", "version", "previous_tag")},
        )

    def test_app_notes_prefer_the_changelog_and_changelog_prints_the_grouped_body(self):
        import contextlib
        import io

        def git(*args):
            return "## Sin publicar\n- [Novedad] Copia cifrada.\n" if args[1] == "HEAD:CHANGELOG.md" else ""
        for argv, expected in ((["app-notes", "--since", "v0.2.0"], "* Copia cifrada.\n"),
                               (["changelog", "--since", "v0.2.0"], "## Novedades\n- Copia cifrada.\n")):
            buffer = io.StringIO()
            with contextlib.redirect_stdout(buffer):
                self.assertEqual(0, rl.main(argv, run_git=git, env={}))
            self.assertEqual(expected, buffer.getvalue())

    def test_decide_with_nothing_new_says_so_and_a_bad_version_exits_with_an_error(self):
        _, out = self.run_main(["decide"], ["v0.2.0"], ["docs/A.md"])
        self.assertEqual(("false", ""), (out["release"], out["version"]))
        code, _ = self.run_main(["decide", "--version", "0.1.0"], ["v0.2.0"], [])
        self.assertEqual(2, code)


if __name__ == "__main__":
    unittest.main()
