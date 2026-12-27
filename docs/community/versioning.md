---
title: Semantic Versioning & Releases — CupOfTea Java DataFrame
description: CupOfTea Semantic Versioning 2.0.0 policy, Keep a Changelog workflow, automated SemVer bump scripts, and PR merge gates.
---

# Semantic Versioning & Release Best Practices

CupOfTea adheres to [Semantic Versioning 2.0.0](https://semver.org/) and follows [Keep a Changelog](https://keepachangelog.com/).

- **Latest Maven Central Release:** `v0.36.0` (December 2026) — [GitHub Releases](https://github.com/cupoftea-labs/cupoftea/releases) · [Maven Central](https://central.sonatype.com/namespace/io.github.cupoftea-labs)
- **Active Development Branch:** `develop` (SNAPSHOTs published automatically to GitHub Packages)
- **Release Branch:** `master` (triggers Maven Central publication and GitHub Release)

---

## 1. Version Format: `MAJOR.MINOR.PATCH`

| Component | Trigger | Example |
| :--- | :--- | :--- |
| **`MAJOR`** | Incompatible API changes, removals, breaking behavior | `1.0.0` &rarr; `2.0.0` |
| **`MINOR`** | Backwards-compatible new features, aggregations, formats | `0.36.0` &rarr; `0.37.0` |
| **`PATCH`** | Backwards-compatible bug fixes, docs, and performance tuning | `0.36.0` &rarr; `0.36.1` |

---

## 2. Commit Best Practices (Conventional Commits)

Use structured prefix messages:

- `feat(scope): ...` &rarr; New feature (**MINOR**)
- `fix(scope): ...` &rarr; Bug fix (**PATCH**)
- `perf(scope): ...` &rarr; Performance optimization (**PATCH**)
- `feat(scope)!: ...` or `BREAKING CHANGE: ...` &rarr; Breaking change (**MAJOR**)
- `docs(scope): ...` &rarr; Documentation only
- `refactor(scope): ...` &rarr; Code refactoring without behavior change
- `test(scope): ...` &rarr; Adding or modifying unit/integration tests
- `chore(scope): ...` &rarr; Build configuration, dependencies, or tooling

---

## 3. Development & Release Workflow

1. **Feature / Fix PRs targeting `develop`**:
   - Record user-facing changes under `## [Unreleased]` in `CHANGELOG.md`.
   - Bump the version across the parent `pom.xml` and all **14 reactor submodules** using the helper script:
     ```bash
     python3 .github/scripts/bump-version.py --patch   # or --minor / --major
     ```
2. **Release Consolidation (`develop` &rarr; `master`)**:
   - Consolidate `## [Unreleased]` into a dated release section (`## [X.Y.Z] - YYYY-MM-DD`) via:
     ```bash
     python3 .github/scripts/prepare-release.py
     ```
   - Open and merge the release PR into `master`.
3. **Automated Publishing (`.github/workflows/release.yml`)**:
   - Verifies the version in `pom.xml` and creates tag `vX.Y.Z`.
   - Collects release notes via `.github/scripts/generate-release-notes.py`.
   - Signs and publishes all artifacts to Maven Central Portal and creates the GitHub Release.

---

## 4. Pull Request Requirements (Merge Gate)

GitHub Actions runs `.github/workflows/semver-check.yml` on every Pull Request targeting `develop`, `master`, or `main`.

A PR **will be blocked from merging** if:
1. **Version is not updated**: The version in `pom.xml` matches the base branch.
2. **Version is not strictly greater**: The new version is lower than or equal to the base branch version (`new_version <= base_version`).
3. **Submodule version mismatch**: Any of the 14 reactor submodules (`cupoftea-core`, `cupoftea-csv`, `cupoftea-parquet`, etc.) differs from the root `pom.xml`.
4. **Missing Changelog**: Neither `## [Unreleased]` (on `develop` PRs) nor the target version section (on `master` release PRs) is updated in `CHANGELOG.md`.
