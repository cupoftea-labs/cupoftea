#!/usr/bin/env python3
"""
CupOfTea - Automatic SemVer version bumper based on origin/develop (or any base ref).

Reads <version> from '<base_ref>:pom.xml', calculates the next SemVer version
(--patch, --minor, or --major), and updates the root pom.xml plus all reactor
submodules via `mvn -B versions:set -DgenerateBackupPoms=false`.

Usage:
  python3 .github/scripts/bump-version.py --patch
  python3 .github/scripts/bump-version.py --minor
  python3 .github/scripts/bump-version.py --major
  python3 .github/scripts/bump-version.py --patch --base origin/develop --verify
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET


def get_base_pom_xml(base_ref: str) -> str:
    branch = base_ref.split("/", 1)[-1] if "/" in base_ref else base_ref
    subprocess.run(
        ["git", "fetch", "origin", branch],
        check=False,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    candidates = [f"{base_ref}:pom.xml"]
    if not base_ref.startswith("origin/"):
        candidates.insert(0, f"origin/{base_ref}:pom.xml")

    for target in candidates:
        res = subprocess.run(
            ["git", "show", target],
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode == 0:
            return res.stdout

    raise RuntimeError(f"Could not read pom.xml from git ref '{base_ref}'.")


def parse_pom_version(xml_content: str) -> tuple[int, int, int]:
    root = ET.fromstring(xml_content)
    ns = {"mvn": root.tag.split("}")[0].strip("{")} if "}" in root.tag else {}
    elem = root.find("mvn:version", ns) if ns else root.find("version")
    if elem is None or not elem.text or not elem.text.strip():
        raise ValueError("Could not extract root <version> from pom.xml")
    raw = elem.text.strip().lstrip("vV")
    raw = re.sub(r"-SNAPSHOT$", "", raw, flags=re.IGNORECASE)
    match = re.match(r"^(\d+)\.(\d+)\.(\d+)$", raw)
    if not match:
        raise ValueError(f"Version '{elem.text.strip()}' does not follow MAJOR.MINOR.PATCH.")
    return int(match.group(1)), int(match.group(2)), int(match.group(3))


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Bump CupOfTea Maven reactor version (SemVer) based on base git ref."
    )
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--patch", action="store_true", help="Increment PATCH (x.y.Z)")
    group.add_argument("--minor", action="store_true", help="Increment MINOR (x.Y.0)")
    group.add_argument("--major", action="store_true", help="Increment MAJOR (X.0.0)")
    parser.add_argument("--base", default="origin/develop", help="Base git ref (default: origin/develop)")
    parser.add_argument(
        "--verify",
        action="store_true",
        help="Run .github/scripts/check-semver.py after updating versions",
    )
    args = parser.parse_args()

    base_xml = get_base_pom_xml(args.base)
    b_maj, b_min, b_pat = parse_pom_version(base_xml)
    base_version = f"{b_maj}.{b_min}.{b_pat}"

    if args.major:
        new_version = f"{b_maj + 1}.0.0"
    elif args.minor:
        new_version = f"{b_maj}.{b_min + 1}.0"
    else:
        new_version = f"{b_maj}.{b_min}.{b_pat + 1}"

    print(f"Bumping Maven reactor version: {base_version} -> {new_version} (base: {args.base})")
    mvn_res = subprocess.run(
        [
            "mvn",
            "-B",
            "versions:set",
            f"-DnewVersion={new_version}",
            "-DgenerateBackupPoms=false",
        ],
        check=False,
    )
    if mvn_res.returncode != 0:
        print("❌ Failed to update Maven versions.", file=sys.stderr)
        return mvn_res.returncode

    print(f"✅ Updated root pom.xml and reactor submodules to {new_version}")

    if args.verify:
        base_branch = args.base.split("/", 1)[-1] if "/" in args.base else args.base
        verify_res = subprocess.run(
            [
                sys.executable,
                ".github/scripts/check-semver.py",
                "--base-ref",
                base_branch,
            ],
            check=False,
        )
        return verify_res.returncode

    return 0


if __name__ == "__main__":
    sys.exit(main())
