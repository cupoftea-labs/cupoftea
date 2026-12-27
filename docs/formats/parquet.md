---
title: Parquet Module (cupoftea-parquet) — CupOfTea Java DataFrame
description: Read and write Apache Parquet files in Java 17+ without Spark, with ZSTD compression, PARQUET_2_0, ARROW:schema footer metadata, and streaming columnar sinks.
---

# Parquet Module (`cupoftea-parquet`)

The `cupoftea-parquet` module integrates [Apache Parquet](https://parquet.apache.org/) columnar storage. This is ideal for large analytical datasets, data lake pipelines, and interoperability with tools like Apache Spark, DuckDB, PyArrow, Arrow2, or AWS Athena.

---

## 📦 Dependency

```xml
<dependency>
    <groupId>io.github.cupoftea-labs</groupId>
    <artifactId>cupoftea-parquet</artifactId>
    <version>0.36.0</version>
</dependency>
```

---

## 📖 Reading Parquet Files

```java
CupOfTea df = CupOfTea.read().parquet("lake/events.parquet");
df.head(10).print();
```

`ParquetImporter` decodes Parquet logical types back into native CupOfTea column types:
- `DATE` → `LocalDate`
- `TIMESTAMP` (`isAdjustedToUTC = false`) → `LocalDateTime`
- `TIMESTAMP` (`isAdjustedToUTC = true`) → `Instant`
- `DECIMAL` → `BigDecimal`

---

## ✍️ Writing Parquet Files

### Default Write (Backward-Compatible)

```java
df.write().parquet("lake/processed_events.parquet");
```

Default settings preserve backward compatibility:
- **Compression**: `SNAPPY`
- **Writer version**: `PARQUET_1_0`
- **Dictionary encoding**: `true`
- **Arrow schema footer (`ARROW:schema`)**: `false` (not emitted)
- **String Arrow type**: `utf8` (`stringAsLargeUtf8 = false`)

### Parquet Write Configuration

Use `ParquetWriteConfiguration` to configure compression (including `ZSTD` and compression level), Parquet 2.x writer version, page/row-group sizing, extra footer metadata, and embedded `ARROW:schema` metadata:

```java
ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
        .compression(ParquetWriteConfiguration.Compression.ZSTD)
        .compressionLevel(3)
        .writerVersion(ParquetWriteConfiguration.WriterVersion.PARQUET_2_0)
        .dictionaryEncoding(true)
        .pageSize(64 * 1024)
        .rowGroupSize(128L * 1024 * 1024)
        .emitArrowSchema(true)
        .stringAsLargeUtf8(true)
        .extraMetadata("pipeline.contract", "rcm-v1")
        .build();

df.write().option("configuration", conf).parquet("lake/processed_events.parquet");
// or:
df.write().parquet("lake/processed_events.parquet", conf);
```

### Streaming & Eager Parity

Streaming writes (`ParquetStreamingWriter` / `BatchSink`) and eager writes (`ParquetExporter`) share the same code path for logical type mapping, compression codec/level, writer version, page/row-group sizing, and `ARROW:schema` / extra footer metadata. On-disk layout is contract-identical between both paths (modulo row-group boundaries, where streaming writes one row group per batch):

```java
// Streaming via LazyDataFrameWriter
CupOfTea.scan()
        .batchSize(10_000)
        .resultSet(rs)
        .write()
        .parquet("lake/processed_events.parquet", conf);

// Or via sinkParquet / sinkTo
CupOfTea.scan()
        .parquet("lake/raw.parquet")
        .leftJoin(totals, "grp")
        .sinkParquet("lake/enriched.parquet", conf);
```

### Streaming write lifecycle

Streaming Parquet sinks follow a deterministic lifecycle:

1. **`open`**: `StreamingFormatWriter.open(WriteOptions)` initializes `ParquetColumnarBatchConsumer` (or `ParquetAppender` for multi-file `concat`). The target file is created lazily on the first non-empty batch (or on `finish()` when an explicit `Schema` is configured).
2. **`writeBatch*`**: Each non-empty `CupOfTea` batch is written as a Parquet row group. Subsequent batches must match the schema established by the first batch or configured `Schema`. If a `ProgressListener` is configured via `option("progress", listener)`, it is invoked after each batch (or every `progressIntervalBatches` batches) with `WriteProgress(rowsWritten, batchesWritten, bytesEstimate, filesWritten, finished=false)`.
3. **`finish`**: Writes the Parquet footer (including `ARROW:schema` and extra metadata), closes the underlying `ParquetFileWriter`, and emits a final `WriteProgress(..., finished=true)` notification.
4. **`close`**: Idempotent resource cleanup.

**Error paths & cleanup policy:**
- If `writeBatch`, `finish`, or `concat` fails (I/O error, codec failure, schema mismatch, or listener abort), resources are closed immediately **without** writing a Parquet footer, and the incomplete output file is **deleted by default** so no truncated or unreadable Parquet file is left on disk.
- Pass `.option("keepPartialOnFailure", true)` (or `WriteOptions.builder().keepPartialOnFailure(true)`) to retain the partial file for debugging; the file will still not be closed as a valid Parquet file.
- Calling `BatchSink.close()` after a failure is a safe, idempotent no-op.
- I/O failures surface as `StreamingWriteException` (an `IOException` subclass; wrapped in `ExportException` by `sinkTo` / `concat`) carrying `getRowsCommitted()`, `getBatchesCommitted()`, and `getPartIndex()` (for `concat`) so callers can decide between retry and poison-pill handling.

```java
WriteOptions options = WriteOptions.builder()
        .file(outFile)
        .option("configuration", conf)
        .option("progress", (ProgressListener) p ->
                metrics.gauge("parquet.rows", p.rowsWritten()))
        .option("progressIntervalBatches", 10) // optional, defaults to 1
        .build();

CupOfTea.scan()
        .batchSize(10_000)
        .parquet(inFile)
        .sinkTo(new ParquetStreamingWriter(), options);
```

---

## 🗺️ Type Mapping & Arrow Metadata

| CupOfTea `DataType` | Java Class | Parquet Physical & Logical Type | Arrow Type (when `emitArrowSchema(true)`) |
|---|---|---|---|
| `STRING` / `CATEGORICAL` | `String` / `Categorical` | `BINARY` (`STRING` / `UTF8`) | `utf8` (or `large_utf8` if `stringAsLargeUtf8(true)`) |
| `BOOLEAN` | `Boolean` / `boolean` | `BOOLEAN` | `bool` |
| `INT` | `Integer` / `int` | `INT32` | `int32` |
| `LONG` | `Long` / `long` | `INT64` | `int64` |
| `FLOAT` | `Float` / `float` | `FLOAT` | `float32` |
| `DOUBLE` | `Double` / `double` | `DOUBLE` | `float64` |
| `DATE` | `LocalDate` | `INT32` (`DATE`, days since epoch) | `date32` |
| `DATETIME` | `LocalDateTime` | `INT64` (`TIMESTAMP(MICROS, isAdjustedToUTC=false)`) | `timestamp[us]` (no TZ) |
| `INSTANT` | `Instant` | `INT64` (`TIMESTAMP(MICROS, isAdjustedToUTC=true)`) | `timestamp[us, tz=UTC]` |
| `DECIMAL` | `BigDecimal` | `FIXED_LEN_BYTE_ARRAY(16)` (`DECIMAL(precision, scale)`) | `decimal128(precision, scale)` |

> **Decimal precision & scale**: By default, `precision` is `38` and `scale` is inferred as the maximum scale across non-null values in the column (falling back to `10` if all values are null), or can be fixed via `.decimalPrecision(...)` and `.decimalScale(...)`.

---

## 🗄️ JDBC → Typed Parquet Notes

When extracting from JDBC with `cupoftea-sql`:

```java
CupOfTea df = CupOfTea.read().sql(connection, "SELECT * FROM claims");
df.write().parquet("claims.parquet", conf);
```

`SqlTypeMapping` maps JDBC `DATE`, `TIMESTAMP`, `TIMESTAMP_WITH_TIMEZONE`, `BIGINT`, `BIT`/`BOOLEAN`, `DECIMAL`, and unsigned `INTEGER` (promoted to `LONG`) into typed CupOfTea columns automatically.

**Dialect caveats:**
- **MySQL `TINYINT(1)`**: Connector/J reports `TINYINT(1)` as `Types.BIT` (`BOOLEAN`) by default (`tinyInt1isBit=true`). Pass `tinyInt1isBit=false` in the JDBC URL if numeric values are desired.
- **MySQL zero-dates (`0000-00-00`)**: Configure `zeroDateTimeBehavior=CONVERT_TO_NULL` in the JDBC URL so invalid zero-dates map to `null` instead of throwing `SQLException`.

---

## 🧩 Columnar Export Hooks (`ColumnarBatchConsumer`)

> **Prefer columnar sink; row `getRow` is for random access / small data.**

When integrating with custom Parquet writers, external sinks, or batch pipelines, avoid iterating `df.getRow(i)` and materializing per-row `SimpleGroup` / `Row` objects. Instead, consume unboxed `ColumnVector`s directly via `ColumnarBatchConsumer` (`@ApiStatus.Experimental`):

```java
ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
        .compression(ParquetWriteConfiguration.Compression.ZSTD)
        .writerVersion(ParquetWriteConfiguration.WriterVersion.PARQUET_2_0)
        .emitArrowSchema(true)
        .build();

try (ParquetColumnarBatchConsumer sink = ParquetColumnarBatchConsumer.open(new File("out.parquet"), conf)) {
    // From an existing CupOfTea batch:
    df.consumeColumnar(sink);

    // Or directly from Schema + List<ColumnVector> without row materialization:
    sink.accept(schema, vectors, rowCount);
    sink.finish();
}
```

Custom sinks managing their own `ParquetFileWriter` (e.g., custom `OutputFile` implementations) can also reuse the built-in vector-to-page-store encoder directly:

```java
ParquetExporter.writeRowGroup(schema, vectors, rowCount, parquetSchema, conf, fileWriter);
```

### Benchmark Note: Vector Path vs. Row-wise `SimpleGroup`

Measured on a wide synthetic frame (**99 columns** — 33 `DATE`, 33 `STRING`, 33 `DOUBLE` — × **20,000 rows** = 1.98M cells) in `ParquetColumnarExportTest`:

| Export Path | Elapsed Time | Speedup |
|---|---|---|
| Row-wise `df.getRow(i)` → `SimpleGroup` (`ExampleParquetWriter`) | ~4,592 ms | 1.0× |
| Columnar vector path (`ParquetColumnarBatchConsumer`) | ~198 ms | **~23.2×** |
