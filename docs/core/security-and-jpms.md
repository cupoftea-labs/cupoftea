# Runtime Security, Serialization & JPMS Evaluation

This document summarizes the runtime security hardening and Java Platform Module System (JPMS) encapsulation evaluation conducted for CupOfTea (Java 17+).

---

## 1. Java Serialization Audit

### Audit Findings

- **No internal deserialization surface**: CupOfTea does **not** use `ObjectInputStream`, `ObjectOutputStream`, or `Externalizable` anywhere in its production modules.
- **Value types implementing `Serializable`**: `Schema`, `Column`, `Index`, `NA`, `Categorical`, `Row`, `ColumnVector` (and its concrete vector subclasses), and `ColumnVectorSlice` implement `Serializable` for interoperability with JVM frameworks.
- **Hardened invariants**:
  - `NA` implements `readResolve()` to preserve the singleton invariant (`NA.INSTANCE`) across deserialization.
  - `Row` materializes lazily backed columnar values in `writeObject` and validates invariants / defensive unmodifiability in `readObject`.
  - `Schema`, `Categorical`, and `ColumnVector` validate non-null and non-negative invariants in `readObject` to reject crafted/corrupted streams.
- **Live view & accessor handles blocked**: `ILoc`, `Loc`, `ColumnRef`, `StringAccessor`, and `TemporalAccessor` hold references to live, non-serializable `DataFrame`/`CupOfTea` instances. Both `writeObject` (`NotSerializableException`) and `readObject` (`InvalidObjectException`) are explicitly blocked while retaining binary compatibility.

### Strict `ObjectInputFilter` for Consumers

If your application explicitly serializes CupOfTea value types over untrusted or persistent channels, always deserialize through `SerializationSecurity`:

```java
import com.cupoftea.utils.SerializationSecurity;

try (ObjectInputStream ois = SerializationSecurity.createObjectInputStream(inputStream)) {
    Schema schema = (Schema) ois.readObject();
}
```

`SerializationSecurity.createFilter()` enforces:

- Strict class allowlisting (only CupOfTea value types, standard JDK immutable/collection value types, and the `java.time.*` package prefix including `java.time.Ser`).
- Bounded object graph depth (`16`), reference count (`100_000`), and array length (`10_000_000`).
- Explicit rejection of live views (`ILoc`, `Loc`, `ColumnRef`, `StringAccessor`, `TemporalAccessor`) and arbitrary third-party gadget classes.
- Note: `ObjectColumnVector` instances containing custom user-defined element types outside the allowlist are rejected by default; compose a custom `ObjectInputFilter` via `SerializationSecurity.createObjectInputStream(in, customFilter)` if custom element types must be deserialized.

---

## 2. Error & Log Hygiene

CupOfTea does not emit credentials or raw untrusted payloads to `System.out`/`System.err` or logging frameworks. All storage, JDBC, and parser error paths use `com.cupoftea.utils.ErrorSanitizer`:

- **`ErrorSanitizer.sanitizeUri(URI)`**: Redacts URI userinfo (`user:secret@host` → `user:***@host`) and sensitive query parameters (`sig`, `signature`, `token`, `password`, `apikey`, `x-amz-signature`, `x-amz-security-token`, `x-amz-credential`, `sas`, etc.) in `cupoftea-storage`, `cupoftea-csv`, and `cupoftea-parquet`.
- **`ErrorSanitizer.sanitizeMessage(String)`**: Redacts embedded JDBC/URL credentials (including Oracle `thin:user/pass@`), quoted and unquoted key-value secrets, and `Bearer`/`Basic` tokens; strips CR/LF control characters (CWE-117 log injection prevention); and truncates excessively long untrusted parser error payloads.
- **`SqlTypeMapping.sanitizeSqlErrorMessage(String)`** delegates directly to `ErrorSanitizer.sanitizeMessage(String)`.

---

## 3. JPMS Encapsulation Evaluation (Java 17+)

### Current Blocker: Split Packages Across Modules

An automated package audit across all 14 Maven modules identified **7 split packages** shared between `cupoftea-core` and format/plot modules:

| Split Package | Modules Sharing Package |
| --- | --- |
| `com.cupoftea.importers` | `cupoftea-core`, `cupoftea-arrow`, `cupoftea-csv`, `cupoftea-excel`, `cupoftea-html`, `cupoftea-json`, `cupoftea-parquet`, `cupoftea-sql`, `cupoftea-xml`, `cupoftea-yaml` |
| `com.cupoftea.importers.interfaces` | `cupoftea-core`, `cupoftea-arrow`, `cupoftea-csv`, `cupoftea-excel`, `cupoftea-html`, `cupoftea-json`, `cupoftea-parquet`, `cupoftea-sql`, `cupoftea-xml`, `cupoftea-yaml` |
| `com.cupoftea.importers.configurations` | `cupoftea-csv`, `cupoftea-excel`, `cupoftea-json`, `cupoftea-xml` |
| `com.cupoftea.exporters` | `cupoftea-core`, `cupoftea-arrow`, `cupoftea-csv`, `cupoftea-excel`, `cupoftea-json`, `cupoftea-parquet`, `cupoftea-sql`, `cupoftea-xml`, `cupoftea-yaml` |
| `com.cupoftea.exporters.interfaces` | `cupoftea-core`, `cupoftea-arrow`, `cupoftea-excel`, `cupoftea-json`, `cupoftea-parquet`, `cupoftea-sql`, `cupoftea-xml`, `cupoftea-yaml` |
| `com.cupoftea.exporters.configurations` | `cupoftea-csv`, `cupoftea-excel`, `cupoftea-json`, `cupoftea-xml` |
| `com.cupoftea.plot` | `cupoftea-core`, `cupoftea-plot` |

Because the Java Platform Module System **strictly prohibits split packages** between named modules on the module path, adding explicit `module-info.java` descriptors to all modules today would either fail module resolution at JVM startup or require relocating public importer/exporter classes into module-scoped packages (a SemVer **MAJOR** breaking change).

### Third-Party Dependency Readiness

Several transitive dependencies in format modules are also not yet fully modularized:

- **Apache Parquet & Hadoop** (`cupoftea-parquet`): `hadoop-common` and `hadoop-mapreduce-client-core` contain split packages and rely on automatic modules / unnamed-module reflection.
- **Apache Arrow** (`cupoftea-arrow`): requires `--add-opens=java.base/java.nio=ALL-UNNAMED` for off-heap `DirectByteBuffer` access.
- **Apache POI** (`cupoftea-excel`): ships `Automatic-Module-Name` descriptors, though optional XMLBeans stacks remain classpath-oriented.
- **Jackson / Jsoup / SnakeYAML** (`cupoftea-json`, `cupoftea-html`, `cupoftea-yaml`): provide clean JPMS metadata.

### Decision & `1.0.0` Migration Roadmap

1. **Immediate (0.x non-breaking)**:
   - Declare stable `Automatic-Module-Name` manifest entries on modules that have no split packages with each other:
     - `cupoftea-core` → `com.cupoftea.core`
     - `cupoftea-storage` → `com.cupoftea.storage`
   - Defer explicit `module-info.java` descriptors for format modules until `1.0.0` to avoid breaking public API imports during the `0.x` series.
2. **Target `1.0.0` (SemVer MAJOR)**:
   - Eliminate all 7 split packages by moving format-specific importers, exporters, and configurations under module-owned root packages (e.g., `com.cupoftea.csv.*`, `com.cupoftea.json.*`, `com.cupoftea.sql.*`, `com.cupoftea.plot.vega.*`).
   - Add `module-info.java` to every module with explicit `exports` for public APIs only, encapsulating internal packages (such as `com.cupoftea.csv.fast`, `com.cupoftea.xml.lazy`, and internal helpers).
   - Declare JPMS `uses` / `provides` directives mirroring existing `META-INF/services` SPIs (`FormatReader`, `FormatWriter`, `StreamingFormatWriter`, `FormatScanner`, `FormatConcatenator`, `StorageFileSystem`, `PlotProvider`).

---

## 4. Automated SCA Vulnerability Scanning (Trivy)

### Scanner Selection

CupOfTea uses **Aqua Security Trivy** (`aquasecurity/trivy-action`, SHA-pinned in `.github/workflows/sca.yml`) scanning the aggregate **CycloneDX 1.6 SBOM** (`target/bom.json`) generated by `cyclonedx-maven-plugin` across all production modules (excluding `cupoftea-benchmark`):

- **Exact Maven resolution**: Scanning the Maven-resolved CycloneDX SBOM covers both direct and transitive dependencies (Jackson, Apache POI, Hadoop/Parquet, SnakeYAML, Jsoup, Apache Arrow, Netty, Guava, etc.) with exact `<dependencyManagement>` versions and exclusions, avoiding false positives from uninterpolated POM properties or fuzzy CPE matching.
- **Zero external secrets**: Unlike OWASP `dependency-check-maven` (which requires an `NVD_API_KEY` secret to avoid severe NVD API rate limits and multi-minute feed downloads), Trivy pulls a pre-built vulnerability database aggregating NVD, GitHub Advisory Database (GHSA), and OSV in seconds.
- **GitHub Security integration**: Results are uploaded in SARIF format (`category: trivy-sca-sbom`) via `github/codeql-action/upload-sarif` to the repository's **Security → Code scanning** tab on every push/PR targeting `develop` or `master`, on a weekly Monday schedule, and on manual `workflow_dispatch`.
- **Transitive Dependabot visibility**: On pushes to `develop`/`master`, weekly schedules, and manual runs, a dedicated `dependency-submission` job runs `advanced-security/maven-dependency-submission-action` (`-pl !cupoftea-benchmark`) to submit the fully resolved Maven dependency tree to the GitHub Dependency Graph so Dependabot alerts cover transitive dependencies as well as direct POM declarations.

### Severity Threshold Policy

The SCA workflow runs a two-pass policy on `target/bom.json`:

1. **Full Visibility (SARIF Upload — Non-Blocking)**: Scans all severities (`UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL`), including vulnerabilities without an upstream fix (`ignore-unfixed: false`), and uploads `trivy-results.sarif` to GitHub Code Scanning so maintainers maintain full visibility across the entire dependency graph.
2. **Actionable Gate (Table Output — Blocking)**: Fails CI (`exit-code: 1`) on any **`MEDIUM`, `HIGH`, or `CRITICAL`** vulnerability that has an **available upstream fix** (`ignore-unfixed: true`) and is not explicitly suppressed in `.trivyignore.yaml`.

### False-Positive Suppression Process

If Trivy reports a `MEDIUM`, `HIGH`, or `CRITICAL` CVE that is confirmed to be a false positive or strictly unreachable in CupOfTea (for example, a server-side daemon vulnerability in a transitive Hadoop module unused by local Parquet I/O):

1. Open a pull request adding an entry to `.trivyignore.yaml` at the repository root.
2. Every suppression entry **must** include:
   - `id`: exact CVE or GHSA identifier.
   - `expired_at`: ISO-8601 expiration date (**maximum 90 days** from creation) so suppressions are periodically re-evaluated as upstream fixes ship.
   - `statement`: concise technical rationale explaining why the vulnerability is not exploitable or why an upgrade is blocked, linking to a tracking GitHub issue when remediation is pending.
3. Suppressions require maintainer review and must be removed once the affected dependency is upgraded or excluded.

### Running Locally

```bash
mvn -B cyclonedx:makeAggregateBom --file pom.xml
trivy sbom --severity MEDIUM,HIGH,CRITICAL --ignore-unfixed --ignorefile .trivyignore.yaml target/bom.json
```
