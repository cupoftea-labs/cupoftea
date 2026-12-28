# Security Policy

The CupOfTea maintainers take the security of our library and its users seriously. This document describes which versions of CupOfTea receive security updates, how to report a vulnerability privately, and what to expect during our coordinated disclosure process.

## Supported Versions

During the `0.x` development series, security fixes are applied to the latest minor release line and published to Maven Central. Older releases do not receive backported security patches.

| Version | Supported | Notes |
| :--- | :--- | :--- |
| Latest `0.x` release | :white_check_mark: Yes | Active security updates and transitive dependency remediation |
| Older `0.x` releases | :x: No | Please upgrade to the latest release on Maven Central |

CupOfTea targets **Java 17 LTS or later**. Users are encouraged to run on a supported, up-to-date JDK release.

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues, pull requests, or discussions.**

### Primary Channel: GitHub Private Vulnerability Reporting

Submit all security reports privately using GitHub Private Vulnerability Reporting:

- **Report a vulnerability:** [https://github.com/cupoftea-labs/cupoftea/security/advisories/new](https://github.com/cupoftea-labs/cupoftea/security/advisories/new)

### What to Include

To help us triage and resolve the issue quickly, please include as much of the following as possible:

- **Affected module(s):** e.g., `cupoftea-core`, `cupoftea-csv`, `cupoftea-json`, `cupoftea-excel`, `cupoftea-parquet`, `cupoftea-arrow`, `cupoftea-xml`, `cupoftea-yaml`, `cupoftea-html`, `cupoftea-sql`, `cupoftea-storage`, `cupoftea-plot`, or `cupoftea-all`.
- **Versions:** CupOfTea version, JDK vendor/version, and OS/environment details.
- **Reproduction steps:** Minimal code snippet, sample input, or proof of concept demonstrating the issue.
- **Impact:** What an attacker could achieve (e.g., XXE, arbitrary deserialization, SQL injection, credential leakage, DoS/zip bomb) and any known workarounds or mitigations.

## Response and Coordinated Disclosure Timelines

We follow a coordinated vulnerability disclosure process with the following target timelines:

| Stage | Target Timeline |
| :--- | :--- |
| **Acknowledgment** | Within **48–72 hours** of receiving the report |
| **Initial Triage & Assessment** | Within **5 business days** (confirming reproducibility, affected modules, and severity) |
| **Progress Updates** | At least every **14 days** while a fix is under development |
| **Coordinated Disclosure Window** | **90 days** from the initial report |

- Once a fix is verified and released to Maven Central, we will publish a GitHub Security Advisory (GHSA) and request a CVE identifier when appropriate.
- If a fix requires more than 90 days due to upstream dependency coordination or complex remediation, we will communicate openly with the reporter to agree on an extension.
- Reporters are credited in the published advisory and release notes unless they prefer to remain anonymous.

## Scope

### In Scope

- All published Maven artifacts under `io.github.cupoftea-labs:cupoftea-*` (`cupoftea-core`, format parsers/writers, `cupoftea-storage`, `cupoftea-plot`, `cupoftea-all`).
- Input parsing and export security (XXE, unsafe YAML/Java deserialization, SQL injection, formula injection, resource exhaustion / zip bombs, HTML injection).
- Credential and secret redaction in error messages and logs.
- Build, release, and CI/CD supply-chain integrity.

### Out of Scope

- `cupoftea-benchmark` (internal JMH benchmark module, not published to Maven Central).
- Issues requiring already-privileged local code execution inside the same JVM.
- Theoretical vulnerabilities in transitive dependencies that are unreachable through CupOfTea APIs (note: we still monitor and remediate transitive CVEs continuously via Dependabot and Trivy SCA).

## Security Hardening & Artifact Verification

- **Runtime security & SCA policy:** See [docs/core/security-and-jpms.md](docs/core/security-and-jpms.md) for details on `SerializationSecurity`, `ErrorSanitizer`, parser hardening, and our automated Trivy SCA scanning policy.
- **Verifying releases:** CupOfTea releases are GPG-signed, reproducible, and accompanied by CycloneDX SBOMs and SLSA build provenance attestations. See [docs/community/releasing.md](docs/community/releasing.md) for verification instructions.
