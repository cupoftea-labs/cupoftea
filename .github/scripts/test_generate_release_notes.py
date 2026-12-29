#!/usr/bin/env python3
"""Unit tests for generate-release-notes.py author resolution and markdown formatting."""

import importlib.util
from pathlib import Path
import unittest
from unittest import mock


SCRIPT_PATH = Path(__file__).resolve().parent / "generate-release-notes.py"
SPEC = importlib.util.spec_from_file_location("generate_release_notes", SCRIPT_PATH)
MOD = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MOD)


class GenerateReleaseNotesAuthorTest(unittest.TestCase):
    def test_extract_noreply_login_standard_and_bot(self):
        self.assertEqual(
            MOD.extract_noreply_login("49699333+dependabot[bot]@users.noreply.github.com"),
            "dependabot[bot]",
        )
        self.assertEqual(
            MOD.extract_noreply_login("12345+alice-dev@users.noreply.github.com"),
            "alice-dev",
        )
        self.assertEqual(
            MOD.extract_noreply_login("alice-dev@users.noreply.github.com"),
            "alice-dev",
        )
        self.assertIsNone(MOD.extract_noreply_login("alice@example.com"))
        self.assertIsNone(MOD.extract_noreply_login(""))

    def test_format_author_uses_verified_github_login(self):
        commit = {
            "sha": "abc1234567890",
            "short_sha": "abc1234",
            "subject": "feat: sample",
            "author": "Alice Example",
            "author_email": "alice@example.com",
            "body": "",
        }
        self.assertEqual(
            MOD.format_author(commit, {"abc1234567890": "alice-dev"}),
            "@alice-dev",
        )

    def test_format_author_uses_noreply_email_without_api(self):
        commit = {
            "sha": "def1234567890",
            "short_sha": "def1234",
            "subject": "build(deps): bump",
            "author": "dependabot[bot]",
            "author_email": "49699333+dependabot[bot]@users.noreply.github.com",
            "body": "",
        }
        self.assertEqual(MOD.format_author(commit, {}), "@dependabot[bot]")

    def test_format_author_never_prepends_at_to_display_name(self):
        commit = {
            "sha": "1112223334445",
            "short_sha": "1112223",
            "subject": "fix: something",
            "author": "Alice Example",
            "author_email": "alice@example.com",
            "body": "",
        }
        formatted = MOD.format_author(commit, {})
        self.assertEqual(formatted, "Alice Example")
        self.assertFalse(formatted.startswith("@"))

    def test_format_author_rejects_invalid_login_with_spaces(self):
        commit = {
            "sha": "1112223334445",
            "short_sha": "1112223",
            "subject": "fix: something",
            "author": "Alice",
            "author_email": "alice@example.com",
            "body": "",
        }
        self.assertEqual(MOD.format_author(commit, {"1112223334445": "Alice Example"}), "Alice")

    def test_build_markdown_uses_resolved_logins_and_plain_fallback(self):
        commits = [
            {
                "sha": "aaaaaaa111111",
                "short_sha": "aaaaaaa",
                "subject": "feat: add feature",
                "author": "Alice Example",
                "author_email": "alice@example.com",
                "body": "",
            },
            {
                "sha": "bbbbbbb222222",
                "short_sha": "bbbbbbb",
                "subject": "fix: offline commit",
                "author": "Alice",
                "author_email": "unknown@example.com",
                "body": "",
            },
        ]
        categorized = MOD.categorize_commits(commits)
        md = MOD.build_markdown(
            "v0.37.0",
            "v0.36.0",
            "",
            categorized,
            repo_url="https://github.com/cupoftea-labs/cupoftea",
            github_logins={"aaaaaaa111111": "alice-dev"},
        )
        self.assertIn("- feat: add feature (`aaaaaaa`) by @alice-dev", md)
        self.assertIn("- fix: offline commit (`bbbbbbb`) by Alice\n", md)
        self.assertNotIn("@Alice", md)

    def test_fetch_github_logins_uses_compare_and_email_cache(self):
        commits = [
            {"sha": "sha1", "author": "Alice Example", "author_email": "alice@example.com"},
            {"sha": "sha2", "author": "Alice", "author_email": "alice@example.com"},
        ]
        compare_response = {
            "commits": [
                {
                    "sha": "sha1",
                    "author": {"login": "alice-dev"},
                    "commit": {"author": {"email": "alice@example.com"}},
                }
            ]
        }
        with mock.patch.object(MOD, "run_cmd", return_value="headsha"), mock.patch.object(
            MOD, "_gh_get_json", return_value=compare_response
        ) as mock_get:
            logins = MOD.fetch_github_logins(
                "cupoftea-labs/cupoftea", commits, prev_tag="v0.36.0", token="fake-token"
            )
        self.assertEqual(logins, {"sha1": "alice-dev", "sha2": "alice-dev"})
        self.assertEqual(mock_get.call_count, 1)


if __name__ == "__main__":
    unittest.main()
