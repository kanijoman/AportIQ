import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import pre_pr  # noqa: E402
from pre_pr import Result  # noqa: E402


def payload(command):
    return json.dumps({"tool_name": "Bash", "tool_input": {"command": command}})


class ChangelogEntryTest(unittest.TestCase):
    """#338: a pull request that changes the app says so for the user in CHANGELOG.md."""

    def test_app_changes_without_a_changelog_line_are_flagged_as_a_warning(self):
        result = pre_pr.changelog_result(["app/src/main/java/A.kt", "docs/UI.md"])
        self.assertFalse(result.ok)
        self.assertFalse(result.blocking)

    def test_a_changelog_line_or_an_internal_only_change_is_fine(self):
        self.assertTrue(pre_pr.changelog_result(["core/domain/src/main/kotlin/A.kt", "CHANGELOG.md"]).ok)
        self.assertTrue(pre_pr.changelog_result(["docs/UI.md", "core/data/src/test/kotlin/ATest.kt", "scripts/x.py"]).ok)


class ChangelogLengthTest(unittest.TestCase):
    def test_an_overlong_entry_is_a_warning_and_short_ones_pass(self):
        long = pre_pr.changelog_length_result("- [Mejora] " + "x" * 120)
        self.assertFalse(long.ok)
        self.assertFalse(long.blocking)
        self.assertTrue(pre_pr.changelog_length_result("- [Mejora] corto").ok)


class HookTargetTest(unittest.TestCase):
    def test_pr_create_is_targeted(self):
        self.assertTrue(pre_pr.targets_pr_create(payload("gh pr create --base main --title x")))

    def test_pr_create_after_other_commands_is_targeted(self):
        self.assertTrue(pre_pr.targets_pr_create(payload("git push -u origin b && gh  pr create --fill")))

    def test_other_gh_commands_are_not_targeted(self):
        self.assertFalse(pre_pr.targets_pr_create(payload("gh pr list --state open")))

    def test_pr_create_inside_quotes_is_not_targeted(self):
        self.assertFalse(pre_pr.targets_pr_create(payload('git commit -m "docs: explica gh pr create"')))

    def test_unreadable_payload_is_not_targeted(self):
        self.assertFalse(pre_pr.targets_pr_create("not json"))
        self.assertFalse(pre_pr.targets_pr_create(json.dumps(["list"])))
        self.assertFalse(pre_pr.targets_pr_create(json.dumps({"tool_input": {"command": 3}})))


class OtherOpenPrsTest(unittest.TestCase):
    LISTING = json.dumps([{"number": 280, "headRefName": "docs/x"}, {"number": 281, "headRefName": "ci/y"}])

    def test_pull_requests_of_other_branches_are_listed(self):
        self.assertEqual(["#280 (docs/x)"], pre_pr.other_open_prs(self.LISTING, "ci/y"))

    def test_own_pull_request_is_not_a_blocker(self):
        self.assertEqual([], pre_pr.other_open_prs(json.dumps([{"number": 281, "headRefName": "ci/y"}]), "ci/y"))

    def test_empty_or_unreadable_listing_means_none(self):
        self.assertEqual([], pre_pr.other_open_prs("", "ci/y"))
        self.assertEqual([], pre_pr.other_open_prs("{bad", "ci/y"))


class VerdictTest(unittest.TestCase):
    def test_failed_blocking_check_fails_the_run(self):
        code, lines = pre_pr.verdict([Result("a", True, True, ""), Result("b", True, False, "por qué")])
        self.assertEqual(1, code)
        self.assertEqual(["ok   a", "FALLA  b: por qué"], lines)

    def test_failed_warning_does_not_fail_the_run(self):
        code, lines = pre_pr.verdict([Result("a", False, False, "aviso")])
        self.assertEqual(0, code)
        self.assertEqual(["aviso  a: aviso"], lines)

    def test_hook_turns_a_failure_into_a_stop(self):
        self.assertEqual(2, pre_pr.exit_code_for(1, hook=True))
        self.assertEqual(1, pre_pr.exit_code_for(1, hook=False))
        self.assertEqual(0, pre_pr.exit_code_for(0, hook=True))


class ChecksTest(unittest.TestCase):
    def test_gradle_checks_are_skipped_on_request(self):
        self.assertEqual(7, len(pre_pr.checks(Path("."), "origin/main", gradle=False)))
        self.assertEqual(9, len(pre_pr.checks(Path("."), "origin/main", gradle=True)))

    def test_wrapper_matches_the_platform(self):
        self.assertTrue(pre_pr.gradle_command(Path("repo"))[0].endswith(("gradlew", "gradlew.bat")))


if __name__ == "__main__":
    unittest.main()
