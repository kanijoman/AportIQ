import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import red_proof  # noqa: E402
from red_proof import GREEN, RED  # noqa: E402


class SuiteOfTest(unittest.TestCase):
    def test_unit_tests_map_to_their_module(self):
        self.assertEqual("domain", red_proof.suite_of("core/domain/src/test/kotlin/com/aportiq/core/domain/LedgerTest.kt"))
        self.assertEqual("data", red_proof.suite_of("core/data/src/test/kotlin/com/aportiq/core/data/StoreTest.kt"))
        self.assertEqual("app", red_proof.suite_of("app/src/test/java/com/aportiq/app/ViewModelTest.kt"))

    def test_helpers_instrumented_tests_and_main_sources_are_not_tests(self):
        self.assertIsNone(red_proof.suite_of("core/domain/src/test/kotlin/com/aportiq/core/domain/Builders.kt"))
        self.assertIsNone(red_proof.suite_of("core/data/src/androidTest/kotlin/com/aportiq/core/data/MigrationTest.kt"))
        self.assertIsNone(red_proof.suite_of("core/domain/src/main/kotlin/com/aportiq/core/domain/LedgerTest.kt"))


class TestClassTest(unittest.TestCase):
    def test_package_and_file_name_give_the_class(self):
        source = "// header\npackage com.aportiq.core.domain\n\nclass LedgerTest\n"
        self.assertEqual("com.aportiq.core.domain.LedgerTest", red_proof.test_class(source, "x/LedgerTest.kt"))

    def test_file_without_package_gives_the_bare_name(self):
        self.assertEqual("LedgerTest", red_proof.test_class("class LedgerTest", "x/LedgerTest.kt"))


class GradleCommandTest(unittest.TestCase):
    def test_each_class_gets_its_own_filter_after_the_task(self):
        suite = red_proof.SUITES[1]
        cmd = red_proof.gradle_command(Path("work"), suite, ["a.ATest", "b.BTest"])
        self.assertEqual([":core:data:testDebugUnitTest", "--tests", "a.ATest", "--tests", "b.BTest"], cmd[-5:])


class FailingLinesTest(unittest.TestCase):
    def test_compiler_errors_and_failed_tests_are_kept_once(self):
        output = "\n".join([
            "e: file:///x/LedgerTest.kt:12:5 Unresolved reference 'reverse'.",
            "com.aportiq.LedgerTest > rejectsDuplicate FAILED",
            "com.aportiq.LedgerTest > rejectsDuplicate FAILED",
            "BUILD FAILED in 3s",
            "noise",
        ])
        self.assertEqual([
            "e: file:///x/LedgerTest.kt:12:5 Unresolved reference 'reverse'.",
            "com.aportiq.LedgerTest > rejectsDuplicate FAILED",
        ], red_proof.failing_lines(output))


class OnlyDocsTest(unittest.TestCase):
    def test_markdown_and_docs_only(self):
        self.assertTrue(red_proof.only_docs(["CLAUDE.md", "docs/RISK.md", "docs/evaluaciones/x.csv"]))

    def test_any_code_change_or_nothing_is_not_docs_only(self):
        self.assertFalse(red_proof.only_docs(["docs/RISK.md", "core/domain/src/main/kotlin/Ledger.kt"]))
        self.assertFalse(red_proof.only_docs([]))


class SummaryTest(unittest.TestCase):
    CHANGED = {"domain": ["a/LedgerTest.kt"], "data": ["b/StoreTest.kt", "b/DaoTest.kt"]}

    def test_one_red_suite_is_a_red_proof(self):
        ok, lines = red_proof.summary("origin/main", self.CHANGED, {"domain": (GREEN, []), "data": (RED, ["e: boom"])})
        self.assertTrue(ok)
        self.assertEqual("## Prueba de rojo: RED", lines[0])
        self.assertIn("- **:core:data** (2 ficheros): RED (fallan o no compilan)", lines)
        self.assertIn("  - `e: boom`", lines)

    def test_all_green_is_no_red_proof(self):
        ok, lines = red_proof.summary("origin/main", {"domain": ["a/LedgerTest.kt"]}, {"domain": (GREEN, [])})
        self.assertFalse(ok)
        self.assertEqual("## Prueba de rojo: SIN PRUEBA DE ROJO", lines[0])
        self.assertIn("- **:core:domain** (1 fichero): ya pasan: no demuestran el cambio", lines)


if __name__ == "__main__":
    unittest.main()
