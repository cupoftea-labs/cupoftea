# Parquet Module (`cupoftea-parquet`)

The `cupoftea-parquet` module integrates [Apache Parquet](https://parquet.apache.org/) columnar storage. This is ideal for large analytical datasets, data lake pipelines, and interoperability with tools like Apache Spark, DuckDB, or AWS Athena.

---

## 📦 Dependency

```xml
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-parquet</artifactId>
    <version>0.17.0</version>
</dependency>
```

---

## 📖 Reading Parquet Files

```java
CupOfTea df = CupOfTea.read().parquet("lake/events.parquet");
df.head(10).print();
```

---

## ✍️ Writing Parquet Files

```java
df.write().parquet("lake/processed_events.parquet");
```

---

## 🌊 Streaming Sink (Out-of-Core)

When processing datasets larger than heap (e.g., from `cupoftea-sql` or large Parquet/CSV files), use `CupOfTea.scan()` and stream directly to Parquet without calling `.collect()`:

```java
CupOfTea.scan()
    .batchSize(65_536)
    .sql(connection, "SELECT id, protocol_id, amount FROM monthly_view",
         SqlImporterConfiguration.builder().fetchSize(Integer.MIN_VALUE)) // MySQL row-by-row streaming
    .select("id", "protocol_id", "amount")
    .write()
    .parquet("lake/raw_detail.parquet"); // or .sinkParquet("lake/raw_detail.parquet")
```

Each batch is encoded and flushed as a Parquet row group immediately, keeping heap usage bounded to a single batch.

---

## 🔁 Two-Phase Pattern: Aggregate Then Join Back to Detail

To enrich every detail row with group totals (window-style `SUM(...) OVER (PARTITION BY protocol_id)`) without holding the full detail table in memory:

```java
// 1. Stream JDBC query -> raw detail Parquet (single SQL pass)
CupOfTea.scan()
    .batchSize(65_536)
    .sql(connection, "SELECT * FROM monthly_view",
         SqlImporterConfiguration.builder().fetchSize(Integer.MIN_VALUE))
    .write()
    .parquet("tmp/raw_detail.parquet");

// 2. Fused streaming groupBy over the spilled Parquet file -> compact totals frame
CupOfTea totals = CupOfTea.scan()
    .parquet("tmp/raw_detail.parquet")
    .groupBy("protocol_id")
    .agg(Aggregation.SUM.of("amount"))
    .collect();

// 3. Stream detail Parquet + broadcast leftJoin totals -> sink enriched Parquet
CupOfTea.scan()
    .batchSize(65_536)
    .parquet("tmp/raw_detail.parquet")
    .leftJoin(totals, "protocol_id")
    .write()
    .parquet("lake/enriched_detail.parquet");
```
