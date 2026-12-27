---
title: Columnar Java 17+ DataFrame Library
description: Modular, high-performance columnar DataFrame library for Java 17+ with pandas-like API, first-class NA semantics, Parquet/Arrow/CSV/SQL I/O, and zero-bloat SPI architecture.
hide:
  - navigation
---

<div class="cot-hero" markdown>
<div class="cot-hero__top">
  <img src="assets/logo.svg" alt="CupOfTea logo" class="cot-hero__logo" />
  <div>
    <h1 class="cot-hero__title">CupOfTea</h1>
    <p class="cot-hero__tagline">Lightweight, modular columnar DataFrame library for Java 17+ — pandas-inspired fluent API backed by contiguous primitive vectors.</p>
  </div>
</div>

<div class="cot-hero__actions">
  <a href="getting-started/installation/" class="cot-btn cot-btn--primary">Get Started &rarr;</a>
  <a href="https://github.com/cupoftea-labs/cupoftea" class="cot-btn cot-btn--secondary">GitHub Repository</a>
  <a href="getting-started/cookbook/" class="cot-btn cot-btn--secondary">Cookbook</a>
</div>

<div class="cot-badges">
  <a href="https://central.sonatype.com/namespace/io.github.cupoftea-labs" class="cot-pill cot-pill--accent">Maven Central v0.36.0</a>
  <span class="cot-pill">Java 17+</span>
  <span class="cot-pill">Apache-2.0</span>
  <span class="cot-pill">Pure JVM (No JNI)</span>
  <a href="https://github.com/cupoftea-labs/cupoftea/stargazers"><img src="https://img.shields.io/github/stars/cupoftea-labs/cupoftea?style=flat&color=4E5F46&labelColor=F2EFE6" alt="GitHub stars" /></a>
</div>
</div>

## Start in 30 Seconds

`CupOfTea` is the main DataFrame class (implementing `IDataFrame`). Switch tabs to copy the dependency or run a complete NA-safe CSV-to-Parquet aggregation pipeline:

=== "Quick Example"

    ```java hl_lines="15-24 29"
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

=== "Maven"

    ```xml hl_lines="2-4"
    <dependency>
        <groupId>io.github.cupoftea-labs</groupId>
        <artifactId>cupoftea-all</artifactId>
        <version>0.36.0</version>
    </dependency>
    ```

=== "Gradle (Kotlin)"

    ```kotlin hl_lines="1"
    implementation("io.github.cupoftea-labs:cupoftea-all:0.36.0")
    ```

=== "Gradle (Groovy)"

    ```groovy hl_lines="1"
    implementation 'io.github.cupoftea-labs:cupoftea-all:0.36.0'
    ```

=== "JBang (Zero Setup)"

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

!!! tip "Zero-boxing hot paths"
    For tight inner loops over millions of rows without row projection overhead, access primitive arrays directly via `df.getColumnVector("revenue")` or stream batches with `df.consumeColumnar(...)`. See [Columnar Engine](core/columnar-engine.md).

---

## Columnar Architecture

CupOfTea separates pluggable I/O adapters (`ServiceLoader` SPI) from a contiguous primitive columnar memory engine:

<div class="cot-diagram-card">
<svg viewBox="0 0 920 190" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="CupOfTea Columnar Architecture: Inputs to ColumnVector Engine to Fluent API to Outputs">
  <defs>
    <marker id="cot-arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
      <path d="M 0 1 L 10 5 L 0 9 z" fill="var(--cot-bar-accent)" />
    </marker>
  </defs>

  <!-- Layer 1: Inputs -->
  <rect x="8" y="24" width="196" height="142" rx="12" fill="var(--cot-surface-subtle)" stroke="var(--cot-border)" stroke-width="1.5"/>
  <text x="24" y="50" font-family="Outfit, Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-bar-accent)">01 · INGEST (SPI)</text>
  <text x="24" y="76" font-family="Inter, sans-serif" font-size="14" font-weight="600" fill="var(--cot-text-primary)">Pluggable Readers</text>
  <text x="24" y="102" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">CSV · Parquet · Arrow</text>
  <text x="24" y="122" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">SQL/JDBC · JSON · Excel</text>
  <text x="24" y="142" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">S3 · GCS · Azure · HTTP</text>

  <line x1="204" y1="95" x2="236" y2="95" stroke="var(--cot-bar-accent)" stroke-width="2" marker-end="url(#cot-arrow)"/>

  <!-- Layer 2: ColumnVector Engine -->
  <rect x="242" y="14" width="234" height="162" rx="12" fill="var(--cot-surface-subtle)" stroke="var(--cot-bar-primary)" stroke-width="2"/>
  <text x="258" y="40" font-family="Outfit, Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-bar-primary)">02 · COLUMNAR MEMORY</text>
  <text x="258" y="66" font-family="Inter, sans-serif" font-size="14.5" font-weight="700" fill="var(--cot-text-primary)">ColumnVector Engine</text>
  <rect x="258" y="80" width="202" height="24" rx="6" fill="var(--cot-surface)" stroke="var(--cot-border)" stroke-width="1"/>
  <text x="268" y="96" font-family="JetBrains Mono, monospace" font-size="11" fill="var(--cot-text-primary)">int[] · long[] · double[]</text>
  <rect x="258" y="110" width="202" height="24" rx="6" fill="var(--cot-surface)" stroke="var(--cot-border)" stroke-width="1"/>
  <text x="268" y="126" font-family="JetBrains Mono, monospace" font-size="11" fill="var(--cot-text-primary)">UTF-8 byte[] + int[] offsets</text>
  <rect x="258" y="140" width="202" height="24" rx="6" fill="var(--cot-surface)" stroke="var(--cot-border)" stroke-width="1"/>
  <text x="268" y="156" font-family="JetBrains Mono, monospace" font-size="11" fill="var(--cot-text-muted)">BitSet NA masks · zero-copy slice</text>

  <line x1="476" y1="95" x2="508" y2="95" stroke="var(--cot-bar-accent)" stroke-width="2" marker-end="url(#cot-arrow)"/>

  <!-- Layer 3: Fluent API -->
  <rect x="514" y="24" width="196" height="142" rx="12" fill="var(--cot-surface-subtle)" stroke="var(--cot-border)" stroke-width="1.5"/>
  <text x="530" y="50" font-family="Outfit, Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-bar-accent)">03 · COMPUTE API</text>
  <text x="530" y="76" font-family="Inter, sans-serif" font-size="14" font-weight="600" fill="var(--cot-text-primary)">Eager &amp; Lazy Streaming</text>
  <text x="530" y="102" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">filter · groupBy · join</text>
  <text x="530" y="122" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">rolling · window · pivot</text>
  <text x="530" y="142" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">asParallel() · scan()</text>

  <line x1="710" y1="95" x2="742" y2="95" stroke="var(--cot-bar-accent)" stroke-width="2" marker-end="url(#cot-arrow)"/>

  <!-- Layer 4: Outputs -->
  <rect x="748" y="24" width="164" height="142" rx="12" fill="var(--cot-surface-subtle)" stroke="var(--cot-border)" stroke-width="1.5"/>
  <text x="764" y="50" font-family="Outfit, Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-bar-accent)">04 · EGRESS</text>
  <text x="764" y="76" font-family="Inter, sans-serif" font-size="14" font-weight="600" fill="var(--cot-text-primary)">Sinks &amp; Export</text>
  <text x="764" y="102" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">Parquet (ZSTD)</text>
  <text x="764" y="122" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">Arrow · SQL · CSV</text>
  <text x="764" y="142" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">Records · Plots</text>
</svg>
</div>

---

## Core Capabilities

<div class="grid cards" markdown>

-   :material-memory:{ .lg .middle } **Columnar Primitive Engine**

    ---

    Contiguous primitive arrays (`int[]`, `double[]`, `long[]`, `float[]`, `boolean[]`), Arrow-style UTF-8 byte buffers for strings, and compact `BitSet` null bitmasks eliminate per-cell boxing and GC pressure.

    [:octicons-arrow-right-24: Columnar Engine](core/columnar-engine.md)

-   :material-table-column:{ .lg .middle } **First-Class Schema & Exact Decimals**

    ---

    Explicit typed schemas (`INT`, `LONG`, `DOUBLE`, `DECIMAL`, `DATE`, `DATETIME`, `INSTANT`, `STRING`) or automatic type inference on ingest, with exact `BigDecimal` currency aggregations.

    [:octicons-arrow-right-24: Schema & Types](core/schema-and-types.md)

-   :material-shield-check-outline:{ .lg .middle } **Predictable `NA` Semantics**

    ---

    First-class missing-value model (`NA.isNA`, `row.isNA`, `dropna`, `fillna`) that cleanly distinguishes missing data from empty strings (`""`) across every format reader and aggregator.

    [:octicons-arrow-right-24: Null & NA Policy](core/null-policy.md)

-   :material-source-branch:{ .lg .middle } **Unified Mutation Modes**

    ---

    Fast in-place builder execution (`MutationMode.IN_PLACE`) by default, paired with opt-in immutable `MutationMode.COPY_ON_WRITE` via `.asCopyOnWrite()` and explicit `.copy()`.

    [:octicons-arrow-right-24: Mutation Modes](core/mutation-modes.md)

-   :material-puzzle-outline:{ .lg .middle } **Zero-Bloat SPI Modularity**

    ---

    `cupoftea-core` ships with zero heavy transitive dependencies. Add only the format modules you need (`cupoftea-parquet`, `cupoftea-sql`, `cupoftea-storage`) or pull `cupoftea-all`.

    [:octicons-arrow-right-24: Modules & SPI](formats/overview.md)

-   :material-flash-outline:{ .lg .middle } **Parallel & Streaming Execution**

    ---

    Multi-core parallel `GroupBy` and filtering (`asParallel()`), plus lazy out-of-core streaming (`CupOfTea.scan()`) for multi-gigabyte CSV, Parquet, and JDBC pipelines.

    [:octicons-arrow-right-24: GroupBy & Streaming](core/groupby-aggregations.md)

</div>

---

## Performance Snapshot (Reproducible JMH & 1BRC)

Measured on **Apple Silicon (8-core, 24 GB RAM), OpenJDK 21, JMH 1.37** (lower is better):

<div class="cot-diagram-card">
<svg viewBox="0 0 860 278" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="Horizontal bar chart comparing CupOfTea against Tablesaw, Pandas, and Polars">
  <!-- Left Panel: 100k JMH vs Tablesaw -->
  <text x="12" y="24" font-family="Outfit, Inter, sans-serif" font-size="14" font-weight="700" fill="var(--cot-text-primary)">JMH Competitive Baseline (100,000 rows — ms)</text>

  <!-- Filter -->
  <text x="12" y="54" font-family="Inter, sans-serif" font-size="12" font-weight="600" fill="var(--cot-text-muted)">Filter: Tablesaw 0.43.1</text>
  <rect x="210" y="42" width="440" height="16" rx="4" fill="var(--cot-bar-muted)"/>
  <text x="660" y="54" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">8.52 ms</text>

  <text x="12" y="78" font-family="Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-text-primary)">Filter: CupOfTea (Parallel)</text>
  <rect x="210" y="66" width="26" height="16" rx="4" fill="var(--cot-bar-primary)"/>
  <text x="246" y="78" font-family="JetBrains Mono, monospace" font-size="11.5" font-weight="700" fill="var(--cot-bar-primary)">0.50 ms  (17.0x faster)</text>

  <!-- GroupBy -->
  <text x="12" y="110" font-family="Inter, sans-serif" font-size="12" font-weight="600" fill="var(--cot-text-muted)">GroupBy: Tablesaw 0.43.1</text>
  <rect x="210" y="98" width="520" height="16" rx="4" fill="var(--cot-bar-muted)"/>
  <text x="740" y="110" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">12.77 ms</text>

  <text x="12" y="134" font-family="Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-text-primary)">GroupBy: CupOfTea</text>
  <rect x="210" y="122" width="101" height="16" rx="4" fill="var(--cot-bar-primary)"/>
  <text x="321" y="134" font-family="JetBrains Mono, monospace" font-size="11.5" font-weight="700" fill="var(--cot-bar-primary)">2.48 ms  (5.2x faster)</text>

  <!-- Divider -->
  <line x1="12" y1="158" x2="848" y2="158" stroke="var(--cot-border)" stroke-width="1"/>

  <!-- Bottom Panel: 1BRC 100M rows -->
  <text x="12" y="182" font-family="Outfit, Inter, sans-serif" font-size="14" font-weight="700" fill="var(--cot-text-primary)">1BRC End-to-End Ingest + GroupBy (100,000,000 rows, 1.5 GB — seconds)</text>

  <text x="12" y="210" font-family="Inter, sans-serif" font-size="12" font-weight="600" fill="var(--cot-text-muted)">Pandas 2.2</text>
  <rect x="210" y="198" width="490" height="16" rx="4" fill="var(--cot-bar-muted)"/>
  <text x="710" y="210" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">22.40 s  (Tablesaw: 113.05 s / OOM)</text>

  <text x="12" y="234" font-family="Inter, sans-serif" font-size="12" font-weight="600" fill="var(--cot-text-muted)">Polars (Lazy scan_csv)</text>
  <rect x="210" y="222" width="58" height="16" rx="4" fill="var(--cot-bar-accent)"/>
  <text x="278" y="234" font-family="JetBrains Mono, monospace" font-size="11.5" fill="var(--cot-text-muted)">2.65 s</text>

  <text x="12" y="258" font-family="Inter, sans-serif" font-size="12" font-weight="700" fill="var(--cot-text-primary)">CupOfTea (Lazy Streaming)</text>
  <rect x="210" y="246" width="46" height="16" rx="4" fill="var(--cot-bar-primary)"/>
  <text x="266" y="258" font-family="JetBrains Mono, monospace" font-size="11.5" font-weight="700" fill="var(--cot-bar-primary)">2.11 s  (Pure Java, out-of-core 1B in 31.12 s)</text>
</svg>
<p class="cot-chart-caption">Reproduce locally: <code>mvn clean package -pl cupoftea-benchmark -am -DskipTests &amp;&amp; java --add-opens=java.base/java.nio=ALL-UNNAMED -jar cupoftea-benchmark/target/benchmarks.jar competitive</code> · <a href="community/benchmarks/">Full methodology &amp; scaling tables &rarr;</a></p>
</div>

---

## Explore the Documentation

<div class="grid cards" markdown>

-   :material-book-open-variant:{ .lg .middle } **Cookbook (Copy-Paste Recipes)**

    ---

    8 self-contained Java 17+ recipes with complete explicit imports: CSV→Parquet, parallel GroupBy, NA & `BigDecimal`, streaming JDBC, Joins/Windows, and Records.

    [:octicons-arrow-right-24: Open Cookbook](getting-started/cookbook.md)

-   :material-scale-balance:{ .lg .middle } **Comparisons & Migration**

    ---

    Honest architectural trade-offs and migration examples comparing CupOfTea vs. Tablesaw, DFLib, DuckDB JDBC, Apache Arrow, and Apache Spark.

    [:octicons-arrow-right-24: Compare Libraries](getting-started/comparisons.md)

-   :material-robot-outline:{ .lg .middle } **AI & LLM Integration (`llms.txt`)**

    ---

    Machine-readable [`llms.txt`](llms.txt) and [`llms-full.txt`](llms-full.txt) endpoints plus ready-to-use agent rules for Cursor, Claude Code, Antigravity, and Copilot.

    [:octicons-arrow-right-24: AI Integration Guide](getting-started/ai-and-llms.md)

-   :material-api:{ .lg .middle } **API Reference (Javadoc)**

    ---

    Complete multi-module aggregate Javadoc across `cupoftea-core` and all I/O format modules.

    [:octicons-arrow-right-24: Browse Javadoc](javadoc.md)

</div>
