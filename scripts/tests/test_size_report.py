import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import size_report as sr  # noqa: E402


class OversizedTest(unittest.TestCase):
    SIZES = {"a/Big.kt": 900, "a/Mid.kt": 350, "a/Small.kt": 120, "a/Edge.kt": sr.WARN_LINES}

    def test_only_files_above_the_warning_threshold_largest_first(self):
        entries = sr.oversized(self.SIZES, {}, [])
        self.assertEqual(["a/Big.kt", "a/Mid.kt"], [e.path for e in entries])
        self.assertEqual(["PARAR", "aviso"], [e.level for e in entries])

    def test_growth_is_shown_only_for_touched_files(self):
        entries = sr.oversized(self.SIZES, {"a/Big.kt": 880, "a/Mid.kt": 360}, ["a/Big.kt"])
        self.assertEqual(" (+20 en esta rama)", entries[0].growth)
        self.assertEqual("", entries[1].growth)


class ReportTest(unittest.TestCase):
    def test_growth_of_a_file_over_the_stop_threshold_is_flagged(self):
        lines = sr.report([sr.Entry("a/Big.kt", 900, 880)])
        self.assertIn("- PARAR  `a/Big.kt`: 900 (+20 en esta rama)", lines)
        self.assertTrue(lines[-1].startswith("Esta rama hace crecer"))

    def test_shrinking_is_not_flagged_and_no_files_reads_none(self):
        self.assertFalse(sr.report([sr.Entry("a/Big.kt", 860, 880)])[-1].startswith("Esta rama"))
        self.assertEqual("- ninguno", sr.report([])[-1])


class MainSourcesTest(unittest.TestCase):
    def test_main_kotlin_sources_of_app_and_core_modules_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for relative in ("app/src/main/java/A.kt", "core/domain/src/main/kotlin/B.kt",
                             "core/data/src/test/kotlin/CTest.kt", "core/data/src/main/kotlin/D.java"):
                (root / relative).parent.mkdir(parents=True, exist_ok=True)
                (root / relative).write_text("x", encoding="utf-8")
            self.assertEqual(["app/src/main/java/A.kt", "core/domain/src/main/kotlin/B.kt"], sr.main_sources(root))

    def test_count_lines_ignores_the_final_newline(self):
        self.assertEqual(2, sr.count_lines("a\nb\n"))
        self.assertEqual(0, sr.count_lines(""))


if __name__ == "__main__":
    unittest.main()
