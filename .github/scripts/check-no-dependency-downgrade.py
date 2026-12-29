#!/usr/bin/env python3
"""Verify that no Maven dependency property or GitHub Action version was downgraded.

Compares HEAD (or working tree) against a git base ref (default: origin/develop)
and fails with exit code 1 if any tracked version decreases.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Dict, List, Optional, Tuple


def run_git(args: List[str], repo_root: Path) -> Tuple[int, str, str]:
    proc = subprocess.run(
        ["git", *args],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        check=False,
    )
    return proc.returncode, proc.stdout, proc.stderr


def read_file_at_ref(repo_root: Path, ref: Optional[str], rel_path: str) -> Optional[str]:
    if ref is None:
        full_path = repo_root / rel_path
        return full_path.read_text(encoding="utf-8") if full_path.is_file() else None
    code, out, _ = run_git(["show", f"{ref}:{rel_path}"], repo_root)
    return out if code == 0 else None


def list_workflow_files(repo_root: Path, ref: Optional[str]) -> List[str]:
    if ref is None:
        wf_dir = repo_root / ".github" / "workflows"
        if not wf_dir.is_dir():
            return []
        return sorted(
            str(p.relative_to(repo_root))
            for p in wf_dir.iterdir()
            if p.is_file() and p.suffix in (".yml", ".yaml")
        )
    code, out, _ = run_git(["ls-tree", "-r", "--name-only", ref, ".github/workflows"], repo_root)
    if code != 0:
        return []
    return sorted(
        line.strip()
        for line in out.splitlines()
        if line.strip().endswith((".yml", ".yaml"))
    )


def parse_version_key(raw: str) -> Tuple[Tuple[int, ...], int, str]:
    cleaned = raw.strip().lstrip("vV")
    pre_match = re.match(r"^([0-9]+(?:[._-][0-9]+)*)(?:[-.]([A-Za-z][A-Za-z0-9._-]*))?$", cleaned)
    if pre_match:
        num_str = pre_match.group(1)
        qualifier = (pre_match.group(2) or "").lower()
    else:
        nums = re.findall(r"\d+", cleaned)
        num_str = ".".join(nums) if nums else "0"
        qualifier = cleaned.lower()

    numeric_parts = tuple(int(p) for p in re.split(r"[._-]+", num_str) if p.isdigit()) or (0,)
    if not qualifier:
        stability = 4
    elif "rc" in qualifier:
        stability = 3
    elif "beta" in qualifier:
        stability = 2
    elif "alpha" in qualifier or "dev" in qualifier or "snapshot" in qualifier or "m" in qualifier:
        stability = 1
    else:
        stability = 4

    return (numeric_parts, stability, qualifier)


def compare_versions(base_ver: str, new_ver: str) -> int:
    b_nums, b_stab, b_qual = parse_version_key(base_ver)
    n_nums, n_stab, n_qual = parse_version_key(new_ver)
    max_len = max(len(b_nums), len(n_nums))
    b_key = (b_nums + (0,) * (max_len - len(b_nums)), b_stab, b_qual)
    n_key = (n_nums + (0,) * (max_len - len(n_nums)), n_stab, n_qual)
    if n_key < b_key:
        return -1
    if n_key > b_key:
        return 1
    return 0


def extract_maven_versions(xml_content: str) -> Dict[str, str]:
    versions: Dict[str, str] = {}
    root = ET.fromstring(xml_content)
    ns_uri = root.tag.split("}")[0].strip("{") if "}" in root.tag else ""
    ns = {"mvn": ns_uri} if ns_uri else {}

    def strip_ns(tag: str) -> str:
        return tag.split("}", 1)[1] if "}" in tag else tag

    props = root.find("mvn:properties", ns) if ns else root.find("properties")
    if props is not None:
        for child in props:
            key = strip_ns(child.tag)
            val = (child.text or "").strip()
            if not val or "${" in val:
                continue
            if key.endswith(".version") or key.startswith("maven.compiler."):
                versions[f"property:{key}"] = val

    return versions


def extract_action_versions(yaml_content: str) -> Dict[str, str]:
    versions: Dict[str, str] = {}
    uses_re = re.compile(r"uses:\s*([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)?)@([^\s#]+)")
    for match in uses_re.finditer(yaml_content):
        action, ref = match.group(1), match.group(2).strip()
        if re.match(r"^v?\d+(?:\.\d+)*$", ref):
            versions[f"action:{action}"] = ref
    return versions


def main() -> int:
    parser = argparse.ArgumentParser(description="Fail if Maven or GitHub Action versions decreased.")
    parser.add_argument("--base", default="origin/develop", help="Base git ref (default: origin/develop)")
    parser.add_argument("--head", default=None, help="Head git ref (default: working tree)")
    args = parser.parse_args()

    repo_root = Path.cwd()
    base_pom = read_file_at_ref(repo_root, args.base, "pom.xml")
    head_pom = read_file_at_ref(repo_root, args.head, "pom.xml")
    if base_pom is None or head_pom is None:
        print(f"⚠️  Could not load pom.xml for base='{args.base}' or head='{args.head or 'WORKTREE'}'.")
        return 0

    downgrades: List[str] = []

    base_maven = extract_maven_versions(base_pom)
    head_maven = extract_maven_versions(head_pom)
    for key, base_ver in sorted(base_maven.items()):
        new_ver = head_maven.get(key)
        if new_ver is None:
            continue
        if compare_versions(base_ver, new_ver) < 0:
            downgrades.append(f"{key}: {base_ver} -> {new_ver}")

    wf_files = sorted(
        set(list_workflow_files(repo_root, args.base)) | set(list_workflow_files(repo_root, args.head))
    )
    for wf in wf_files:
        b_wf = read_file_at_ref(repo_root, args.base, wf)
        h_wf = read_file_at_ref(repo_root, args.head, wf)
        if not b_wf or not h_wf:
            continue
        b_acts = extract_action_versions(b_wf)
        h_acts = extract_action_versions(h_wf)
        for key, base_ver in sorted(b_acts.items()):
            new_ver = h_acts.get(key)
            if new_ver is None:
                continue
            if compare_versions(base_ver, new_ver) < 0:
                downgrades.append(f"{wf} ({key}): {base_ver} -> {new_ver}")

    if downgrades:
        print("❌ Dependency / Action downgrade(s) detected:")
        for item in downgrades:
            print(f"  - {item}")
        return 1

    print(f"✅ No Maven dependency or GitHub Action downgrades detected (vs {args.base}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
