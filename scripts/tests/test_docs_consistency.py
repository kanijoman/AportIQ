import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import docs_consistency as dc  # noqa: E402

CLAUDE = "# X\n| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | a |\n## Definición de hecho\n"
ARCHITECTURE = "# Arquitectura\nFicheros: `PortfolioDatabase.kt`, `Ledger.kt`.\n"
DATABASE = (
    "package com.aportiq.core.data\n\n@Database(\n    entities = [A::class],\n    version = 4,\n    exportSchema = true\n)\n"
    "abstract class PortfolioDatabase : RoomDatabase()\n"
)


class DocsConsistencyTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self.write("CLAUDE.md", CLAUDE)
        self.write("README.md", "# README\n")
        self.write("docs/ARCHITECTURE.md", ARCHITECTURE)
        self.write(".github/PULL_REQUEST_TEMPLATE.md", "- [ ] Docs revisados\n")
        self.write("core/domain/src/main/kotlin/com/aportiq/core/domain/Ledger.kt", "package com.aportiq.core.domain\n")
        self.write("core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt", DATABASE)
        self.write("core/data/schemas/com.aportiq.core.data.PortfolioDatabase/4.json", "{}")

    def tearDown(self):
        self._tmp.cleanup()

    def write(self, relative, text):
        path = self.root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def test_consistent_tree_has_no_errors(self):
        self.assertEqual([], dc.check(self.root))

    def test_doc_outside_the_map_is_reported(self):
        self.write("docs/RISK.md", "# Riesgo\n")
        self.assertIn("docs/RISK.md no está en el mapa de CLAUDE.md", dc.check(self.root))

    def test_mapped_doc_that_does_not_exist_is_reported(self):
        self.write("CLAUDE.md", CLAUDE + "| [RISK.md](docs/RISK.md) | b |\n")
        self.assertIn("CLAUDE.md enlaza docs/RISK.md, que no existe", dc.check(self.root))

    def test_claude_md_over_the_line_budget_is_reported(self):
        self.write("CLAUDE.md", CLAUDE + "x\n" * dc.CLAUDE_MAX_LINES)
        self.assertTrue(any(e.startswith("CLAUDE.md tiene") for e in dc.check(self.root)))

    def test_claude_md_without_definition_of_done_is_reported(self):
        self.write("CLAUDE.md", CLAUDE.replace("Definición de hecho", "Otra cosa"))
        self.assertIn("CLAUDE.md perdió la sección «Definición de hecho»", dc.check(self.root))

    def test_pr_template_without_docs_check_is_reported(self):
        self.write(".github/PULL_REQUEST_TEMPLATE.md", "- [ ] Tests\n")
        self.assertIn("la plantilla de PR debe pedir «Docs revisados»", dc.check(self.root))

    def test_broken_relative_link_is_reported_and_external_link_is_not(self):
        self.write("docs/ARCHITECTURE.md", ARCHITECTURE + "[x](NOPE.md) [y](https://example.com)\n")
        self.assertEqual(["docs/ARCHITECTURE.md: enlace roto NOPE.md"], dc.check(self.root))

    def test_missing_backticked_path_is_reported(self):
        self.write("docs/ARCHITECTURE.md", ARCHITECTURE + "Ver `scripts/missing.py`.\n")
        self.assertEqual(["docs/ARCHITECTURE.md: ruta inexistente scripts/missing.py"], dc.check(self.root))

    def test_retired_issue_id_is_reported(self):
        self.write("README.md", "# README\nVer IP-15.\n")
        self.assertEqual(["README.md: usa IP-15; referencia los issues como #N"], dc.check(self.root))

    def test_source_file_missing_from_architecture_is_reported(self):
        self.write("app/src/main/java/com/aportiq/app/PortfolioScreen.kt", "package com.aportiq.app\n")
        self.assertEqual(["docs/ARCHITECTURE.md no menciona PortfolioScreen.kt"], dc.check(self.root))

    def test_database_without_schema_of_its_current_version_is_reported(self):
        self.write("core/data/src/main/kotlin/com/aportiq/core/data/PortfolioDatabase.kt", DATABASE.replace("version = 4", "version = 5"))
        self.assertEqual(["falta el esquema Room exportado de PortfolioDatabase v5 en core/data/schemas"], dc.check(self.root))


if __name__ == "__main__":
    unittest.main()
