---
title: CupOfTea — Lightweight Columnar Java DataFrame Library
description: Modular, high-performance columnar DataFrame library for Java 17+ with pandas-like API, first-class NA semantics, Parquet/Arrow/CSV/SQL I/O, and zero-bloat SPI architecture.
---

# CupOfTea ☕

**CupOfTea** is a lightweight, modular, and high-performance columnar DataFrame library for **Java 17+**.

It brings a pandas-inspired fluent API (`CupOfTea` — the main DataFrame facade implementing `IDataFrame`) to the JVM with contiguous primitive columnar storage (`int[]`, `double[]`, `long[]`, UTF-8 byte buffers + `BitSet` null bitmasks), first-class `NA` semantics, and pluggable I/O for **CSV, Parquet, Apache Arrow, SQL/JDBC, JSON, Excel, YAML, XML, HTML, and Cloud Storage (S3/GCS/Azure/HTTP)**.

---

## 📦 Add CupOfTea in 30 Seconds

Include the all-in-one bundle `io.github.cupoftea-labs:cupoftea-all` (or pick only `cupoftea-core` + the format modules you need):

=== "Maven (`pom.xml`)"

    ```xml
    <dependency>
        <groupId>io.github.cupoftea-labs</groupId>
        <artifactId>cupoftea-all</artifactId>
        <version>0.36.0</version>
    </dependency>
    ```

=== "Gradle (Kotlin DSL)"

    ```kotlin
    implementation("io.github.cupoftea-labs:cupoftea-all:0.36.0")
    ```

=== "Gradle (Groovy DSL)"

    ```groovy
    implementation 'io.github.cupoftea-labs:cupoftea-all:0.36.0'
    ```

=== "Try with JBang (Zero Setup)"

    ```bash
    jbang --deps io.github.cupoftea-labs:cupoftea-all:0.36.0 -c '
    import com.cupoftea.CupOfTea;
    import java.util.List;
    CupOfTea df = new CupOfTea();
    df.addColumn("region", List.of("US", "EU", "US"));
    df.addColumn("revenue", List.of(1250.0, 980.0, 2100.0));
    df.print();
    '
    ```

---

## ☕ Quick Example

`CupOfTea` is the primary DataFrame class. Columns are stored in contiguous primitive `ColumnVector` arrays with `BitSet` null masks, and missing values are handled via first-class `NA` operations (`dropna`, `fillna`, `row.isNA(...)`):

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.table.Aggregations;
import com.cupoftea.table.Schema;

public class QuickExample {
    public static void main(String[] args) {
        // 1. Ingest CSV with an explicit schema (or omit .schema(...) for auto-inference)
        Schema schema = Schema.of(
                "region", Schema.STRING,
                "revenue", Schema.DOUBLE
        );
        CupOfTea sales = CupOfTea.read()
                .schema(schema)
                .csv("sales_data.csv");

        // 2. First-class NA handling + filtering + parallel columnar GroupBy
        CupOfTea summary = sales
                .dropna("revenue")
                .filter(row -> !row.isNA("region") && row.getDouble("revenue") > 1000.0)
                .asParallel()
                .groupBy("region")
                .aggregate(
                        Aggregations.sum("revenue").as("total_revenue"),
                        Aggregations.mean("revenue").as("avg_revenue"),
                        Aggregations.count().as("orders")
                );

        summary.head(10).print();

        // 3. Export directly to Apache Parquet (or JSON / CSV / SQL)
        summary.write().parquet("high_value_summary.parquet");
    }
}
```

!!! tip "Zero-boxing hot paths"
    For tight inner loops over millions of rows without row projection overhead, access primitive vectors directly via `df.getColumnVector("revenue")` or stream batches with `df.consumeColumnar(...)`. See [Columnar Engine](core/columnar-engine.md).

---

## 📊 Performance Snapshot (Reproducible JMH & 1BRC)

Measured on **Apple Silicon (8-core, 24 GB RAM), OpenJDK 21, JMH 1.37**:

| Workload | Tablesaw 0.43.1 | DFLib 1.3.0 | Polars (Lazy) | CupOfTea | Result |
| :--- | :---: | :---: | :---: | :---: | :--- |
| **Filter** (100k rows) | 8.52 ms | — | — | **0.50 ms** *(parallel)* | **17.0× faster** than Tablesaw |
| **Sum** (100k rows) | 0.48 ms | — | — | **0.05 ms** *(parallel)* | **9.6× faster** than Tablesaw |
| **GroupBy Agg** (100k rows) | 12.77 ms | — | — | **2.48 ms** | **5.2× faster** than Tablesaw |
| **1BRC Ingest + GroupBy** (100M rows, 1.5 GB) | 113.05 s (OOM) | OOM / DNF | 2.65 s | **2.11 s** *(streaming)* | **Beats Polars Lazy** in pure Java |

Reproduce locally from this repository:

```bash
mvn clean package -pl cupoftea-benchmark -am -DskipTests
java --add-opens=java.base/java.nio=ALL-UNNAMED -jar cupoftea-benchmark/target/benchmarks.jar competitive
```

See [Performance & Benchmarks](community/benchmarks.md) for full methodology, JDK versions, scaling curves (10k → 1B rows), and hardware specs.

---

## ⚡ Architecture at a Glance

```mermaid
flowchart LR
    A["Inputs: CSV / Parquet / Arrow / SQL / JSON / Excel / S3"] --> B["CupOfTea Core Engine"]
    B --> C["ColumnVector Layout: int[], double[], UTF-8 byte[] + BitSet"]
    B --> D["Fluent Eager & Lazy Streaming API"]
    D --> E["Outputs: Parquet / Arrow / SQL / CSV / JSON / Plots"]
```

- 🚀 **High-Performance Columnar Engine**: Contiguous primitives (`int[]`, `double[]`, `long[]`, `float[]`, `boolean[]`), Arrow-style UTF-8 byte buffers for strings, and `BitSet` null bitmasks.
- 📐 **First-Class Schema System**: Explicit data types (`INT`, `LONG`, `DOUBLE`, `FLOAT`, `BOOLEAN`, `STRING`, `DECIMAL`, `DATE`, `DATETIME`, `INSTANT`) or automatic type inference on ingest.
- 🎯 **Predictable Missing-Value Semantics**: First-class `NA` representation cleanly distinguishing missing data from empty strings (`""`).
- 🔒 **Unified Mutation Modes**: Fast in-place builder mode (`MutationMode.IN_PLACE`) by default, opt-in immutable copy-on-write (`MutationMode.COPY_ON_WRITE`), and explicit `.copy()`.
- 🧩 **Zero-Bloat SPI Modularity**: Pull only `cupoftea-core` + the format modules you need, or include `cupoftea-all` for everything.

---

## 🧭 Navigation Guide

- **[Installation](getting-started/installation.md)**: Maven, Gradle, and 30-second JBang setup for all 14 modules.
- **[Quickstart Tutorial](getting-started/quickstart.md)**: Hands-on walkthrough of core DataFrame operations.
- **[Cookbook (Copy-Paste Recipes)](getting-started/cookbook.md)**: Self-contained Java 17+ recipes with full imports (CSV→Parquet, GroupBy, NA, JDBC, Joins, Windows).
- **[Comparisons & Migration](getting-started/comparisons.md)**: Honest trade-offs vs. Tablesaw, DFLib, DuckDB JDBC, Apache Arrow, and Spark.
- **[AI & LLM Integration](getting-started/ai-and-llms.md)**: [`llms.txt`](llms.txt), [`llms-full.txt`](llms-full.txt), and ready-to-use agent rules.
- **[Columnar Engine](core/columnar-engine.md)**: Internal memory layout, `ColumnVector`, and zero-copy slicing.
- **[IO Formats & SPI](formats/overview.md)**: CSV, Parquet, Arrow, SQL/JDBC, JSON, Excel, YAML, XML, HTML, and Cloud Storage.
- **[API Reference (Javadoc)](javadoc.md)**: Aggregate Javadoc API documentation.
