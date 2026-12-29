---
title: Release Guide & Procedures — CupOfTea Java DataFrame
description: Maintainer guide for CupOfTea Maven Central releases, GPG signing, SBOM/SLSA verification, and consuming artifacts.
---

# Release & Publishing Guide

This document outlines the release process and publication workflow for **CupOfTea**.

---

## Architecture Overview

CupOfTea uses GitHub Actions to automate artifact compilation, signing, release note extraction, and publication:

1. **Maven Central Portal (Stable releases)**: Triggered automatically upon pushing tags matching `v*.*.*` or pushing a release commit to `master`/`main` via `.github/workflows/release.yml`.
2. **GitHub Releases**: Bundles individual module JARs, Source JARs, Javadoc JARs, aggregate CycloneDX SBOM (`.cdx.json`), SLSA build provenance attestations (`actions/attest-build-provenance`), and auto-generated release notes comparing current and previous Git tags.

---

## Automated Release Pipeline

### Maven Central Release
- **Workflow**: `.github/workflows/release.yml`
- **Triggers**:
  - Push of tag `vX.Y.Z` (e.g., `git push origin v0.12.0`).
  - Push to `master` / `main`.
  - Manual execution via `workflow_dispatch`.
- **Requirements**:
  - Artifacts signed via GPG (`maven-gpg-plugin`).
  - Source and Javadoc JARs generated and attached.
  - CycloneDX 1.6 SBOM (`bom.json`) generated via `cyclonedx-maven-plugin` and attached to the GitHub Release as `cupoftea-<version>-sbom.cdx.json`.
  - SLSA build provenance attestations generated via `actions/attest-build-provenance` for all published `.jar` and CycloneDX SBOM artifacts.
  - Published to Maven Central Portal using `central-publishing-maven-plugin`.

---

## Release Checklist for Maintainers

1. **Semantic Versioning check**:
   - Ensure the version increment follows [Semantic Versioning 2.0.0](versioning.md) (Major, Minor, or Patch).
   - Update `pom.xml` version across parent and submodules if cutting a new release.

2. **Changelog verification**:
   - Verify `CHANGELOG.md` has an entry for the new version under `## [X.Y.Z] - YYYY-MM-DD`.

3. **GPG & Sonatype Secrets configured**:
   - In GitHub Repository Secrets:
     - `GPG_SIGNING_KEY`: ASCII-armored private GPG key.
     - `GPG_PASSPHRASE`: Passphrase for the GPG private key.
     - `CENTRAL_USERNAME`: Sonatype Central Portal User Token username.
     - `CENTRAL_PASSWORD`: Sonatype Central Portal User Token password.

4. **Triggering the Release**:
   - Create and push a tag:
     ```bash
     git tag -a v0.12.0 -m "Release v0.12.0"
     git push origin v0.12.0
     ```
   - Alternatively, trigger via GitHub Actions UI -> **Release & Publish to Maven Central** -> Run workflow.

---

### Verifying Release Integrity (GPG Signatures, SBOM & SLSA Provenance)

Every CupOfTea release is published as a **GitHub Immutable Release** with detached GPG signatures (`.asc`) for every JAR and CycloneDX 1.6 SBOM (`cupoftea-<version>-sbom.cdx.json`), alongside SLSA build provenance attestations signed via GitHub OIDC. Consumers can verify any downloaded JAR or SBOM with both GPG and the GitHub CLI:

```bash
# Verify detached GPG signature (.asc)
gpg --verify cupoftea-core-0.39.0.jar.asc cupoftea-core-0.39.0.jar
gpg --verify cupoftea-0.39.0-sbom.cdx.json.asc cupoftea-0.39.0-sbom.cdx.json

# Verify SLSA build provenance attestation
gh attestation verify cupoftea-core-0.39.0.jar --repo cupoftea-labs/cupoftea
gh attestation verify cupoftea-0.39.0-sbom.cdx.json --repo cupoftea-labs/cupoftea
```

---

### Recommended Branch & Tag Protection Rulesets

To protect release integrity end-to-end, configure GitHub Repository Rulesets for:

- **`master` (release branch)**: Require pull requests before merging, require passing status checks (`Build & Test`, `Enforce Semantic Versioning`, `SpotBugs + FindSecBugs`, `CodeQL`), block force pushes and branch deletion, and require signed commits.
- **`v*.*.*` tags**: Restrict creation/deletion to the release workflow / repository administrators and block force-updates to published tags.

---

## Consuming Artifacts

### From Maven Central (Stable)

```xml
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-all</artifactId>
    <version>0.36.0</version>
</dependency>
```
