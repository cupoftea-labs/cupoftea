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
