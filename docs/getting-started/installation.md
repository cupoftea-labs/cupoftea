---
title: Installation — CupOfTea Java DataFrame
description: Maven, Gradle, and JBang installation guide for CupOfTea core, format modules (CSV, Parquet, Arrow, SQL, JSON, Excel, Storage), and the cupoftea-all bundle.
---

# Installation Guide

CupOfTea is modular. Include the all-in-one `cupoftea-all` artifact for zero-friction onboarding, or pick only `cupoftea-core` plus the specific I/O format modules your application needs.

## Prerequisites

- **Java**: Java 17 LTS, Java 21 LTS, or later.
- **Build Tool**: Maven 3.8+ or Gradle 7+ (or [JBang](https://www.jbang.dev/) for instant scripting).
- **Latest Maven Central Release**: `0.36.0` ([check Maven Central](https://central.sonatype.com/namespace/io.github.cupoftea-labs)).

---

## 30-Second Quick Start (All Modules)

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
    dependencies {
        implementation("io.github.cupoftea-labs:cupoftea-all:0.36.0")
    }
    ```

=== "Gradle (Groovy DSL)"

    ```groovy
    dependencies {
        implementation 'io.github.cupoftea-labs:cupoftea-all:0.36.0'
    }
    ```

=== "JBang (No Project Setup)"

    ```bash
    jbang --deps io.github.cupoftea-labs:cupoftea-all:0.36.0 -c '
    import com.cupoftea.CupOfTea;
    import java.util.List;
    CupOfTea df = new CupOfTea();
    df.addColumn("item", List.of("Tea", "Coffee"));
    df.addColumn("price", List.of(4.5, 5.0));
    df.print();
    '
    ```

---

## Modular Installation (Zero-Bloat)

Start with `cupoftea-core` (zero heavy transitive dependencies) and add only the format modules you use. CupOfTea discovers format readers and writers automatically via `java.util.ServiceLoader`.

### Maven

```xml
<!-- Core Columnar DataFrame Engine -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-core</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Pick only the format & integration modules you need: -->

<!-- CSV Support (Native FastCsvReader + OpenCSV) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-csv</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Parquet Support (Apache Parquet / Hadoop) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-parquet</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Apache Arrow IPC / Feather Support -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-arrow</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- SQL / JDBC Support (Eager & Lazy Streaming) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-sql</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- JSON Support (Jackson) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-json</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Excel Support (.xlsx / .xls via Apache POI) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-excel</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Cloud Object Storage (S3, GCS, Azure Blob, HTTP Range Requests) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-storage</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- HTML Table Ingestion (Jsoup) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-html</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- YAML Support (SnakeYAML) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-yaml</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- XML Support (JDK StAX) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-xml</artifactId>
    <version>0.36.0</version>
</dependency>

<!-- Declarative Plotting (Vega-Lite v5 HTML) -->
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-plot</artifactId>
    <version>0.36.0</version>
</dependency>
```

### Gradle

=== "Kotlin DSL (`build.gradle.kts`)"

    ```kotlin
    dependencies {
        implementation("io.github.cupoftea-labs:cupoftea-core:0.36.0")
        implementation("io.github.cupoftea-labs:cupoftea-csv:0.36.0")
        implementation("io.github.cupoftea-labs:cupoftea-parquet:0.36.0")
        // Add cupoftea-sql, cupoftea-json, cupoftea-arrow, cupoftea-storage, etc. as needed
    }
    ```

=== "Groovy DSL (`build.gradle`)"

    ```groovy
    dependencies {
        implementation 'io.github.cupoftea-labs:cupoftea-core:0.36.0'
        implementation 'io.github.cupoftea-labs:cupoftea-csv:0.36.0'
        implementation 'io.github.cupoftea-labs:cupoftea-parquet:0.36.0'
        // Add cupoftea-sql, cupoftea-json, cupoftea-arrow, cupoftea-storage, etc. as needed
    }
    ```

---

## Optional JVM Flags

- **Apache Arrow (`cupoftea-arrow`) on Java 17+**: Add `--add-opens=java.base/java.nio=org.apache.arrow.memory.core,ALL-UNNAMED` to your JVM arguments when using Arrow off-heap buffers.
- **SIMD CSV Acceleration (`cupoftea-csv`)**: Optionally pass `--add-modules jdk.incubator.vector` to enable Vector API SIMD CSV scanning (CupOfTea automatically falls back to fast scalar/SWAR scanning when absent).
