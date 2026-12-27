---
title: Comparisons & Migration — CupOfTea vs. Tablesaw, DFLib, DuckDB & Apache Arrow
description: Honest architectural and performance comparison of CupOfTea against Tablesaw, DFLib, DuckDB JDBC, Apache Arrow, and Apache Spark for Java 17+ data engineering.
---

# Comparisons & Migration

Choosing a tabular data engine on the JVM depends on your workload: in-process microservices, streaming ETL without Spark, SQL analytics, or zero-copy IPC. This page lays out honest trade-offs between **CupOfTea** and the main Java/JVM alternatives.

---

## Quick Decision Matrix

| Library | Best For | Memory Model | Native Parquet / Arrow | Pure Java (No JNI) | Streaming / Out-of-Core |
| :--- | :--- | :--- | :---: | :---: | :---: |
| **CupOfTea** | Modular in-process ETL, pandas-like Java API, Parquet/CSV/SQL pipelines without Spark | Primitive columnar arrays + UTF-8 byte buffers + `BitSet` nulls | ✅ (`cupoftea-parquet`, `cupoftea-arrow`) | ✅ (Pure JVM) | ✅ (`CupOfTea.scan()`, streaming sinks) |
| **Tablesaw** | Exploratory analysis & interactive notebooks on small/medium datasets | Columnar (`fastutil` / RoaringBitmap) | Community / external | ✅ | ❌ (In-memory) |
| **DFLib** | Lightweight, immutable functional ETL pipelines in pure Java | Immutable columnar series | Optional (`dflib-parquet`) | ✅ | ❌ (In-memory) |
| **DuckDB JDBC** | Heavy ad-hoc SQL analytics, complex multi-way joins, OLAP queries on Parquet/CSV | Native C++ vectorized engine (off-heap) | ✅ (Built-in C++) | ❌ (Native binary via JNI) | ✅ (Out-of-core spill) |
| **Apache Arrow Java** | Low-level zero-copy IPC, Flight RPC, cross-language memory sharing | Off-heap `BufferAllocator` (`ValueVector`) | Via Arrow Dataset / Parquet | Mostly (JNI for Dataset/C Data) | Manual batch management |
| **Apache Spark** | Multi-node distributed cluster processing (terabytes+) | Distributed JVM + Tungsten off-heap | ✅ | Cluster runtime | ✅ (Distributed) |

---

## Detailed Trade-Offs

### CupOfTea vs. Tablesaw

**Choose CupOfTea when:**
- You need higher throughput on filtering, aggregations, and large CSV/Parquet ingestion (up to **17× faster** on parallel filter and **5.2× faster** on GroupBy at 100k rows; handles 100M+ row 1BRC streaming where Tablesaw hits OOM — see [Benchmarks](../community/benchmarks.md)).
- You want strict, zero-bloat modularity (`cupoftea-core` has no heavy transitive dependencies; add `cupoftea-parquet`, `cupoftea-sql`, or `cupoftea-storage` independently via SPI).
- You need first-class `BigDecimal` (`Schema.DECIMAL`), Java Records/DTO mapping, and streaming JDBC → Parquet sinks.

**Choose Tablesaw when:**
- You already have a codebase heavily invested in Tablesaw's `Table` / `DoubleColumn` / `Selection` API and its built-in Plotly Java wrappers on small-to-medium datasets.

#### Quick Migration: Tablesaw → CupOfTea

=== "Tablesaw"

    ```java
    Table t = Table.read().csv("sales.csv");
    Table filtered = t.where(t.doubleColumn("revenue").isGreaterThan(1000.0));
    Table summary = filtered.summarize("revenue", sum, mean).by("region");
    ```

=== "CupOfTea"

    ```java
    import com.cupoftea.CupOfTea;
    import com.cupoftea.table.Aggregations;

    CupOfTea df = CupOfTea.read().csv("sales.csv");
    CupOfTea summary = df
            .dropna("revenue")
            .filter(row -> row.getDouble("revenue") > 1000.0)
            .asParallel()
            .groupBy("region")
            .aggregate(
                    Aggregations.sum("revenue").as("sum_revenue"),
                    Aggregations.mean("revenue").as("mean_revenue")
            );
    ```

---

### CupOfTea vs. DFLib

**Choose CupOfTea when:**
- You need high-throughput streaming CSV/Parquet/JDBC pipelines (out-of-core `CupOfTea.scan()` and `BatchSink`), parallel multi-core `GroupBy`, or cloud object storage (`s3://`, `gs://`, `abfss://`, HTTP range requests).
- You want flexible mutation modes: fast `MutationMode.IN_PLACE` by default for builder pipelines, plus opt-in `MutationMode.COPY_ON_WRITE` when immutability is required.

**Choose DFLib when:**
- You prefer a strictly immutable, expression-tree-first functional API (`Exp.$int(...)`) and deep integration with Bootique / Cayenne ecosystems on in-memory datasets.

---

### CupOfTea vs. DuckDB (JDBC)

**Choose CupOfTea when:**
- You must stay **100% pure JVM** with no native JNI binaries (e.g., restricted containers, Alpine/musl images, GraalVM/strict security environments, or multi-arch deployments).
- You prefer a strongly-typed Java fluent API (`Row`, `Schema`, `ColumnVector`, Java Records/DTOs, custom Java lambdas) rather than embedding SQL strings.
- You need fine-grained programmatic Parquet writing (`ParquetWriteConfiguration`, `ARROW:schema` footer metadata, `ParquetColumnarBatchConsumer`, streaming `ParquetAppender` concat).

**Choose DuckDB JDBC when:**
- Your team prefers writing full ANSI SQL (CTEs, complex multi-table analytical queries, recursive queries) and shipping a native C++ JNI library is acceptable in your deployment environment.
- You are running heavy multi-way OLAP joins over multi-gigabyte local Parquet files where a C++ vectorized SQL optimizer shines.

---

### CupOfTea vs. Apache Arrow Java

**Choose CupOfTea when:**
- You want a high-level DataFrame API (`filter`, `groupBy`, `join`, `rolling`, `window`, `pivot`, `melt`) without manually managing `RootAllocator`, `VectorSchemaRoot`, reference counts, and off-heap memory leaks.
- Note: CupOfTea **complements** Arrow — `cupoftea-arrow` reads/writes Arrow IPC & Feather files directly, and `cupoftea-parquet` can embed `ARROW:schema` metadata in Parquet footers for seamless PyArrow / DuckDB / Polars interop.

**Choose Apache Arrow Java directly when:**
- You are building a low-level database engine, Arrow Flight RPC server, or zero-copy C Data Interface bridge where manual off-heap memory lifecycle management is required.

---

### CupOfTea vs. Apache Spark (Single-Node ETL)

**Choose CupOfTea when:**
- Your data fits on a single machine (megabytes to tens of gigabytes via streaming `CupOfTea.scan()`), and you want sub-second JVM startup, a lightweight library dependency instead of a Spark cluster/driver, and direct embedding inside Spring Boot, Quarkus, Micronaut, or AWS Lambda services.

**Choose Apache Spark when:**
- Your workload genuinely requires horizontal scaling across a multi-node cluster (hundreds of gigabytes to petabytes) with distributed shuffle and fault tolerance.
