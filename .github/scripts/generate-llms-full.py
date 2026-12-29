#!/usr/bin/env python3
"""
Deterministically generates docs/llms-full.txt by concatenating CupOfTea's
core documentation, cookbook, comparisons, and primary I/O format guides.

Usage:
    python3 .github/scripts/generate-llms-full.py          # regenerate docs/llms-full.txt
    python3 .github/scripts/generate-llms-full.py --check  # exit 1 if out of sync
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DOCS_DIR = REPO_ROOT / "docs"
OUTPUT_FILE = DOCS_DIR / "llms-full.txt"

FRONTMATTER_RE = re.compile(r"\A---\s*\n.*?\n---\s*\n+", re.DOTALL)

INCLUDED_DOCS: list[tuple[str, str]] = [
    ("Home & Overview", "index.md"),
    ("Installation", "getting-started/installation.md"),
    ("Quickstart Tutorial", "getting-started/quickstart.md"),
    ("Atomic Cookbook (Copy-Paste Recipes)", "getting-started/cookbook.md"),
    ("Comparisons & Migration", "getting-started/comparisons.md"),
    ("Columnar Engine", "core/columnar-engine.md"),
    ("Schema & Types", "core/schema-and-types.md"),
    ("Mutation Modes", "core/mutation-modes.md"),
    ("Row & DataFrame API", "core/dataframe-api.md"),
    ("Indexing (loc & iloc)", "core/indexing.md"),
    ("Filtering & Sorting", "core/filtering-sorting.md"),
    ("GroupBy & Aggregations", "core/groupby-aggregations.md"),
    ("Null & Missing Value Policy", "core/null-policy.md"),
    ("Security, Serialization & JPMS", "core/security-and-jpms.md"),
    ("IO Formats Overview & SPI", "formats/overview.md"),
    ("CSV Format", "formats/csv.md"),
    ("Parquet Format", "formats/parquet.md"),
    ("SQL / JDBC Format", "formats/sql.md"),
    ("JSON Format", "formats/json.md"),
    ("Cloud Object Storage", "formats/storage.md"),
]


def strip_frontmatter(text: str) -> str:
    return FRONTMATTER_RE.sub("", text, count=1).strip()


def build_content() -> str:
    parts: list[str] = [
        "# CupOfTea — Complete Documentation Context (llms-full.txt)",
        "",
        "> Auto-generated from CupOfTea documentation sources for large-context LLMs and coding agents.",
        "> Index: https://cupoftea-labs.github.io/cupoftea/llms.txt",
        "> Repository: https://github.com/cupoftea-labs/cupoftea",
        "",
    ]

    for title, rel_path in INCLUDED_DOCS:
        src = DOCS_DIR / rel_path
        if not src.is_file():
            raise FileNotFoundError(f"Missing documentation source: {src}")
        body = strip_frontmatter(src.read_text(encoding="utf-8"))
        parts.append("=" * 80)
        parts.append(f"SOURCE: docs/{rel_path} ({title})")
        parts.append("=" * 80)
        parts.append("")
        parts.append(body)
        parts.append("")

    return "\n".join(parts).rstrip() + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate or verify docs/llms-full.txt")
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify docs/llms-full.txt is up to date without modifying it.",
    )
    args = parser.parse_args()

    expected = build_content()

    if args.check:
        if not OUTPUT_FILE.is_file():
            print(f"ERROR: {OUTPUT_FILE} does not exist. Run generate-llms-full.py.", file=sys.stderr)
            return 1
        actual = OUTPUT_FILE.read_text(encoding="utf-8")
        if actual != expected:
            print(
                "ERROR: docs/llms-full.txt is out of date. "
                "Run `python3 .github/scripts/generate-llms-full.py` and commit the result.",
                file=sys.stderr,
            )
            return 1
        print(f"OK: {OUTPUT_FILE.relative_to(REPO_ROOT)} is up to date ({len(expected):,} bytes).")
        return 0

    OUTPUT_FILE.write_text(expected, encoding="utf-8")
    print(f"Generated {OUTPUT_FILE.relative_to(REPO_ROOT)} ({len(expected):,} bytes).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
