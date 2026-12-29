#!/usr/bin/env python3
"""Unit tests for .github/scripts/prepare-release.py documentation version sync."""

from __future__ import annotations

import importlib.util
from pathlib import Path
import tempfile
import unittest


def load_prepare_release():
    script_path = Path(__file__).resolve().parent / "prepare-release.py"
    spec = importlib.util.spec_from_file_location("prepare_release", script_path)
    module = importlib.util.module_from_spec(spec)
    assert spec and spec.loader
    spec.loader.exec_module(module)
    return module


prepare_release = load_prepare_release()


class PrepareReleaseDocsSyncTest(unittest.TestCase):
    def test_updates_maven_xml_only_for_cupoftea_artifacts(self):
        sample = """\
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-all</artifactId>
    <version>0.36.0</version>
</dependency>
<dependency>
    <groupId>org.apache.parquet</groupId>
    <artifactId>parquet-hadoop</artifactId>
    <version>1.15.2</version>
</dependency>
"""
        updated = prepare_release.update_doc_version_text(sample, "0.40.0")
        self.assertIn("<version>0.40.0</version>", updated)
        self.assertIn("<version>1.15.2</version>", updated)

    def test_updates_gradle_jbang_pill_callouts_and_attestation_examples(self):
        sample = """\
<a class="cot-pill">Maven Central v0.36.0</a>
- **Latest Maven Central Release**: `0.36.0`
- **Latest Maven Central Release:** `v0.36.0` (December 2026)
- Maven Central Group ID: `io.github.cupoftea-labs` (latest stable release: `0.36.0`)
implementation("io.github.cupoftea-labs:cupoftea-all:0.36.0")
implementation 'io.github.cupoftea-labs:cupoftea-storage:0.36.0'
jbang --deps io.github.cupoftea-labs:cupoftea-all:0.36.0 -c 'echo'
gh attestation verify cupoftea-core-0.36.0.jar --repo cupoftea-labs/cupoftea
gh attestation verify cupoftea-0.36.0-sbom.cdx.json --repo cupoftea-labs/cupoftea
| **`MINOR`** | New features | `0.36.0` &rarr; `0.37.0` |
"""
        updated = prepare_release.update_doc_version_text(sample, "0.40.0", "2027-01-15")
        self.assertIn("Maven Central v0.40.0", updated)
        self.assertIn("**Latest Maven Central Release**: `0.40.0`", updated)
        self.assertIn("**Latest Maven Central Release:** `v0.40.0` (January 2027)", updated)
        self.assertIn("(latest stable release: `0.40.0`)", updated)
        self.assertIn('implementation("io.github.cupoftea-labs:cupoftea-all:0.40.0")', updated)
        self.assertIn("implementation 'io.github.cupoftea-labs:cupoftea-storage:0.40.0'", updated)
        self.assertIn("jbang --deps io.github.cupoftea-labs:cupoftea-all:0.40.0", updated)
        self.assertIn("cupoftea-core-0.40.0.jar", updated)
        self.assertIn("cupoftea-0.40.0-sbom.cdx.json", updated)
        # SemVer table example must remain untouched
        self.assertIn("`0.36.0` &rarr; `0.37.0`", updated)

    def test_sync_docs_versions_excludes_changelog_and_llms_full(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs" / "community").mkdir(parents=True)
            (root / "README.md").write_text("implementation 'io.github.cupoftea-labs:cupoftea-core:0.36.0'\n", encoding="utf-8")
            (root / "docs" / "community" / "changelog.md").write_text("## [0.36.0] - 2026-12-03\n", encoding="utf-8")
            (root / "docs" / "llms-full.txt").write_text("Maven Central v0.36.0\n", encoding="utf-8")
            (root / "docs" / "llms.txt").write_text("latest stable release: `0.36.0`\n", encoding="utf-8")

            modified = prepare_release.sync_docs_versions(root, "0.40.0", "2027-01-15")
            self.assertEqual(modified, [Path("README.md"), Path("docs/llms.txt")])
            self.assertIn("0.40.0", (root / "README.md").read_text(encoding="utf-8"))
            self.assertIn("0.40.0", (root / "docs" / "llms.txt").read_text(encoding="utf-8"))
            self.assertEqual(
                (root / "docs" / "community" / "changelog.md").read_text(encoding="utf-8"),
                "## [0.36.0] - 2026-12-03\n",
            )
            self.assertEqual(
                (root / "docs" / "llms-full.txt").read_text(encoding="utf-8"),
                "Maven Central v0.36.0\n",
            )


if __name__ == "__main__":
    unittest.main()
