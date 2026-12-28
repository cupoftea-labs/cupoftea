#!/usr/bin/env python3
"""
CupOfTea - Release consolidator & SemVer classifier for the ## [Unreleased] workflow.

Responsibilities:
1. Analyze items accumulated under '## [Unreleased]' in CHANGELOG.md.
2. Classify the SemVer bump type (MAJOR, MINOR, PATCH) from Keep a Changelog
   categories and breaking-change indicators.
3. Consolidate and deduplicate subsections under '## [Unreleased]' into
   '## [X.Y.Z] - YYYY-MM-DD', leaving a clean '## [Unreleased]' header at the top.
4. Optionally update pom.xml and all reactor submodules via Maven versions:set
   when --version, --patch, --minor, or --major is provided.

Usage:
  python3 .github/scripts/prepare-release.py --analyze
  python3 .github/scripts/prepare-release.py --apply
  python3 .github/scripts/prepare-release.py --apply --version 0.37.0 --date 2026-12-25
"""

from __future__ import annotations

import argparse
from datetime import date, datetime, timezone
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from typing import Dict, List, Optional, Tuple


CANONICAL_CATEGORIES = ["Added", "Changed", "Deprecated", "Removed", "Fixed", "Security"]

CATEGORY_ALIASES = {
    "added": "Added",
    "adicionado": "Added",
    "changed": "Changed",
    "alterado": "Changed",
    "modificado": "Changed",
    "deprecated": "Deprecated",
    "depreciado": "Deprecated",
    "removed": "Removed",
    "removido": "Removed",
    "fixed": "Fixed",
    "corrigido": "Fixed",
    "security": "Security",
    "segurança": "Security",
    "seguranca": "Security",
}

BREAKING_PATTERN = re.compile(
    r"\b(breaking\s+change|incompat[íi]vel|quebra\s+de\s+compatibilidade)\b",
    re.IGNORECASE,
)


def parse_semver_tuple(version_str: str) -> Tuple[int, int, int]:
    clean = version_str.strip().lstrip("vV")
    clean = re.sub(r"-SNAPSHOT$", "", clean, flags=re.IGNORECASE)
    match = re.match(r"^(\d+)\.(\d+)\.(\d+)$", clean)
    if not match:
        raise ValueError(f"Version '{version_str}' does not follow MAJOR.MINOR.PATCH.")
    return int(match.group(1)), int(match.group(2)), int(match.group(3))


def get_pom_version(pom_path: Path) -> str:
    root = ET.fromstring(pom_path.read_text(encoding="utf-8"))
    ns = {"mvn": root.tag.split("}")[0].strip("{")} if "}" in root.tag else {}
    elem = root.find("mvn:version", ns) if ns else root.find("version")
    if elem is None or not elem.text or not elem.text.strip():
        raise ValueError(f"Could not extract <version> from {pom_path}")
    return re.sub(r"-SNAPSHOT$", "", elem.text.strip().lstrip("vV"), flags=re.IGNORECASE)


def get_git_pom_version(git_ref: str) -> Optional[str]:
    res = subprocess.run(
        ["git", "show", f"{git_ref}:pom.xml"],
        capture_output=True,
        text=True,
        check=False,
    )
    if res.returncode != 0:
        return None
    try:
        root = ET.fromstring(res.stdout)
        ns = {"mvn": root.tag.split("}")[0].strip("{")} if "}" in root.tag else {}
        elem = root.find("mvn:version", ns) if ns else root.find("version")
        if elem is None or not elem.text:
            return None
        return re.sub(r"-SNAPSHOT$", "", elem.text.strip().lstrip("vV"), flags=re.IGNORECASE)
    except Exception:
        return None


def extract_unreleased_block(content: str) -> Tuple[int, int, str]:
    match = re.search(r"^## \[Unreleased\][^\n]*\n", content, flags=re.MULTILINE)
    if not match:
        raise ValueError("Section '## [Unreleased]' not found in CHANGELOG.md.")

    start_idx = match.end()
    rest = content[start_idx:]
    next_match = re.search(r"^(?:---\s*\n\s*)?## \[v?\d+\.\d+\.\d+\]", rest, flags=re.MULTILINE)
    end_idx = start_idx + next_match.start() if next_match else len(content)
    return start_idx, end_idx, content[start_idx:end_idx]


def parse_unreleased_categories(body: str) -> Dict[str, List[str]]:
    grouped: Dict[str, List[str]] = {cat: [] for cat in CANONICAL_CATEGORIES}
    current_category: Optional[str] = None
    seen_items: Dict[str, set[str]] = {cat: set() for cat in CANONICAL_CATEGORIES}

    for raw_line in body.splitlines():
        line = raw_line.rstrip()
        header_match = re.match(r"^###\s+(.+)$", line.strip())
        if header_match:
            key = header_match.group(1).strip().lower()
            current_category = CATEGORY_ALIASES.get(key, "Changed")
            continue
        if line.strip() == "---":
            continue
        if current_category is None:
            if line.strip():
                current_category = "Changed"
            else:
                continue

        if not line.strip():
            if grouped[current_category] and grouped[current_category][-1] != "":
                grouped[current_category].append("")
            continue

        if line.lstrip().startswith("- "):
            norm = " ".join(line.split())
            if norm in seen_items[current_category]:
                continue
            seen_items[current_category].add(norm)
        grouped[current_category].append(line)

    for cat in CANONICAL_CATEGORIES:
        while grouped[cat] and not grouped[cat][-1].strip():
            grouped[cat].pop()

    return grouped


def classify_bump(grouped: Dict[str, List[str]]) -> str:
    all_text = "\n".join("\n".join(lines) for lines in grouped.values())
    if BREAKING_PATTERN.search(all_text):
        return "MAJOR"
    if any(line.strip() for line in grouped["Added"]):
        return "MINOR"
    return "PATCH"


def format_release_section(version: str, release_date: str, grouped: Dict[str, List[str]]) -> str:
    parts = [f"## [{version}] - {release_date}"]
    for cat in CANONICAL_CATEGORIES:
        lines = grouped[cat]
        if any(line.strip() for line in lines):
            parts.append("")
            parts.append(f"### {cat}")
            parts.append("")
            parts.extend(lines)
    return "\n".join(parts).rstrip() + "\n"


def bump_version_str(base_version: str, bump_type: str) -> str:
    maj, min_, pat = parse_semver_tuple(base_version)
    if bump_type == "MAJOR":
        return f"{maj + 1}.0.0"
    if bump_type == "MINOR":
        return f"{maj}.{min_ + 1}.0"
    return f"{maj}.{min_}.{pat + 1}"


def update_output_timestamp(pom_path: Path, release_date: str) -> Optional[str]:
    pom_text = pom_path.read_text(encoding="utf-8")
    pattern = re.compile(r"(<project\.build\.outputTimestamp>)([^<]+)(</project\.build\.outputTimestamp>)")
    if not pattern.search(pom_text):
        return None
    if release_date == date.today().isoformat():
        timestamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    else:
        timestamp = f"{release_date}T00:00:00Z"
    updated = pattern.sub(rf"\g<1>{timestamp}\g<3>", pom_text, count=1)
    pom_path.write_text(updated, encoding="utf-8")
    return timestamp


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Analyze or consolidate CHANGELOG.md ## [Unreleased] for a CupOfTea release."
    )
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--analyze", action="store_true", help="Analyze without modifying files")
    mode.add_argument("--apply", action="store_true", help="Consolidate CHANGELOG.md for release")

    bump = parser.add_mutually_exclusive_group()
    bump.add_argument("--version", help="Explicit release version (e.g. 0.37.0)")
    bump.add_argument("--patch", action="store_true", help="Force PATCH bump from base")
    bump.add_argument("--minor", action="store_true", help="Force MINOR bump from base")
    bump.add_argument("--major", action="store_true", help="Force MAJOR bump from base")

    parser.add_argument("--date", default=date.today().isoformat(), help="Release date (YYYY-MM-DD)")
    parser.add_argument("--changelog", default="CHANGELOG.md", help="Path to CHANGELOG.md")
    parser.add_argument("--pom", default="pom.xml", help="Path to root pom.xml")
    parser.add_argument("--base-ref", default="origin/master", help="Base ref for comparison")
    args = parser.parse_args()

    changelog_path = Path(args.changelog)
    pom_path = Path(args.pom)

    content = changelog_path.read_text(encoding="utf-8")
    start_idx, end_idx, unreleased_body = extract_unreleased_block(content)
    grouped = parse_unreleased_categories(unreleased_body)
    has_entries = any(any(line.strip() for line in lines) for lines in grouped.values())

    current_version = get_pom_version(pom_path)
    base_version = get_git_pom_version(args.base_ref) or current_version
    suggested_bump = classify_bump(grouped)

    if args.version:
        target_version = args.version.strip().lstrip("vV")
    elif args.major:
        target_version = bump_version_str(base_version, "MAJOR")
    elif args.minor:
        target_version = bump_version_str(base_version, "MINOR")
    elif args.patch:
        target_version = bump_version_str(base_version, "PATCH")
    elif parse_semver_tuple(current_version) > parse_semver_tuple(base_version):
        target_version = current_version
    else:
        target_version = bump_version_str(base_version, suggested_bump)

    print(f"Base version ({args.base_ref}): {base_version}")
    print(f"Current pom.xml version: {current_version}")
    print(f"Suggested SemVer bump from [Unreleased]: {suggested_bump}")
    print(f"Target release version: {target_version}")
    print(f"Has [Unreleased] entries: {has_entries}")

    if args.analyze:
        return 0

    if not has_entries:
        print("❌ Cannot apply release: '## [Unreleased]' has no entries.", file=sys.stderr)
        return 1

    release_block = format_release_section(target_version, args.date, grouped)
    new_content = content[:start_idx] + "\n" + release_block + "\n" + content[end_idx:].lstrip("\n")
    changelog_path.write_text(new_content, encoding="utf-8")
    print(f"✅ Consolidated CHANGELOG.md into '## [{target_version}] - {args.date}'")

    if target_version != current_version:
        mvn_res = subprocess.run(
            [
                "mvn",
                "-B",
                "versions:set",
                f"-DnewVersion={target_version}",
                "-DgenerateBackupPoms=false",
            ],
            check=False,
        )
        if mvn_res.returncode != 0:
            print("❌ Failed to update pom.xml versions via Maven.", file=sys.stderr)
            return mvn_res.returncode
        print(f"✅ Updated pom.xml and reactor submodules to {target_version}")

    new_timestamp = update_output_timestamp(pom_path, args.date)
    if new_timestamp:
        print(f"✅ Updated <project.build.outputTimestamp> in {pom_path} to {new_timestamp}")

    return 0


if __name__ == "__main__":
    sys.exit(main())
