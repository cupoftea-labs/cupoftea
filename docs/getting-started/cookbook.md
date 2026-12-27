---
title: Cookbook (Copy-Paste Recipes) — CupOfTea Java DataFrame
description: Self-contained, copy-pasteable Java 17+ recipes with complete explicit imports for CSV to Parquet, parallel GroupBy, NA handling, JDBC streaming, joins, windows, and Records.
---

# Cookbook (Atomic Copy-Paste Recipes)

Every recipe on this page is self-contained for **Java 17+**, uses **complete explicit imports** (no wildcard `.*`), and shows exact return types. Add `io.github.cupoftea-labs:cupoftea-all:0.36.0` (or the specific modules noted per recipe) to run any example.

---

## 1. CSV → NA-Safe Filter → Parquet (ZSTD + Arrow Schema)

**Modules:** `cupoftea-core`, `cupoftea-csv`, `cupoftea-parquet` (or `cupoftea-all`)

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.parquet.ParquetWriteConfiguration;
import com.cupoftea.table.Schema;

public class CsvToParquetRecipe {
    public static void main(String[] args) {
        Schema schema = Schema.of(
                "order_id", Schema.LONG,
                "region", Schema.STRING,
                "revenue", Schema.DOUBLE,
                "order_date", Schema.DATE
        );

        CupOfTea raw = CupOfTea.read()
                .schema(schema)
                .option("separator", ",")
                .csv("data/orders.csv");

        CupOfTea cleaned = raw
                .dropna("order_id", "revenue")
                .filter(row -> !row.isNA("region") && row.getDouble("revenue") > 0.0);

        ParquetWriteConfiguration parquetConfig = ParquetWriteConfiguration.builder()
                .compression(ParquetWriteConfiguration.Compression.ZSTD)
                .compressionLevel(3)
                .writerVersion(ParquetWriteConfiguration.WriterVersion.PARQUET_2_0)
                .emitArrowSchema(true)
                .build();

        cleaned.write().parquet("output/orders_clean.parquet", parquetConfig);
    }
}
```

---

## 2. Parallel GroupBy & Multi-Metric Aggregations

**Modules:** `cupoftea-core`, `cupoftea-csv` (or `cupoftea-all`)

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.table.Aggregations;
import com.cupoftea.utils.interfaces.Order;
import com.cupoftea.utils.interfaces.Orderer;

public class ParallelGroupByRecipe {
    public static void main(String[] args) {
        CupOfTea df = CupOfTea.read().csv("data/transactions.csv");

        CupOfTea summary = df.asParallel()
                .groupBy("region", "category")
                .aggregate(
                        Aggregations.count().as("tx_count"),
                        Aggregations.sum("amount").as("total_amount"),
                        Aggregations.mean("amount").as("avg_amount"),
                        Aggregations.min("amount").as("min_amount"),
                        Aggregations.max("amount").as("max_amount")
                )
                .orderBy(new Orderer("total_amount", Order.DESCENDING));

        summary.head(20).print();
    }
}
```

---

## 3. Missing Values (`NA`) & Exact Currency (`BigDecimal`)

**Modules:** `cupoftea-core`

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.table.Aggregations;
import com.cupoftea.table.NA;
import com.cupoftea.table.Row;
import com.cupoftea.table.Schema;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

public class MissingValuesAndDecimalRecipe {
    public static void main(String[] args) {
        Schema schema = Schema.of(
                "account", Schema.STRING,
                "balance", Schema.DECIMAL
        );
        CupOfTea df = new CupOfTea(schema);
        df.addColumn("account", List.of("A1", "", "A2"));
        df.addColumn("balance", Arrays.asList(
                new BigDecimal("100.25"),
                null,
                new BigDecimal("250.75")
        ));

        // Empty string "" is a valid value; null / NA.NA / Double.NaN are missing
        Row secondRow = df.iloc(1);
        boolean accountMissing = secondRow.isNA("account"); // false ("")
        boolean balanceMissing = secondRow.isNA("balance"); // true (null)
        boolean explicitNaCheck = NA.isNA(secondRow.get("balance")); // true

        // Impute missing numeric values or drop rows with missing values
        CupOfTea imputed = df.copy().fillna("balance", BigDecimal.ZERO);
        CupOfTea nonNullOnly = df.copy().dropna("balance");

        // Exact BigDecimal aggregation without IEEE-754 floating-point drift
        CupOfTea totals = nonNullOnly
                .groupBy("account")
                .aggregate(Aggregations.sum("balance").as("total_balance"));

        System.out.println("accountMissing=" + accountMissing
                + ", balanceMissing=" + balanceMissing
                + ", explicitNaCheck=" + explicitNaCheck);
        imputed.print();
        totals.print();
    }
}
```

---

## 4. JDBC / SQL → Streaming Parquet (Bounded Heap)

**Modules:** `cupoftea-core`, `cupoftea-sql`, `cupoftea-parquet` (or `cupoftea-all`) + your JDBC driver

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.lazy.LazyCupOfTea;
import com.cupoftea.parquet.ParquetWriteConfiguration;
import com.cupoftea.sql.SqlDialect;
import com.cupoftea.sql.SqlScanOptions;
import com.cupoftea.table.Schema;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public class JdbcToParquetStreamingRecipe {
    public static void main(String[] args) throws SQLException {
        String jdbcUrl = "jdbc:postgresql://localhost:5432/analytics";
        SqlScanOptions sqlOptions = SqlScanOptions.builder()
                .dialect(SqlDialect.POSTGRES)
                .build();

        ParquetWriteConfiguration parquetConfig = ParquetWriteConfiguration.builder()
                .compression(ParquetWriteConfiguration.Compression.ZSTD)
                .emitArrowSchema(true)
                .build();

        try (Connection conn = DriverManager.getConnection(jdbcUrl, "user", "password");
             PreparedStatement stmt = conn.prepareStatement("SELECT id, created_at, amount FROM invoices");
             ResultSet rs = stmt.executeQuery()) {

            LazyCupOfTea lazy = CupOfTea.scan()
                    .batchSize(50_000)
                    .option("sql", sqlOptions)
                    .resultSet(rs);

            // Schema is resolved from ResultSetMetaData before the first row is read
            Schema resolvedSchema = lazy.getSchema();
            System.out.println("Resolved schema: " + resolvedSchema);

            // Streams batch-by-batch directly into Parquet row groups
            lazy.write().parquet("output/invoices.parquet", parquetConfig);
        }
    }
}
```

---

## 5. Relational Joins + Rolling & Partitioned Window Functions

**Modules:** `cupoftea-core`

```java
import com.cupoftea.CupOfTea;
import java.util.List;

public class JoinsAndWindowsRecipe {
    public static void main(String[] args) {
        CupOfTea orders = new CupOfTea();
        orders.addColumn("customer_id", List.of(1, 1, 2, 2));
        orders.addColumn("day", List.of(1, 2, 1, 2));
        orders.addColumn("amount", List.of(100.0, 150.0, 80.0, 220.0));

        CupOfTea customers = new CupOfTea();
        customers.addColumn("customer_id", List.of(1, 2));
        customers.addColumn("tier", List.of("GOLD", "SILVER"));

        // Left join on key column
        CupOfTea enriched = orders.leftJoin(customers, "customer_id");

        // 2-period rolling mean over amount
        CupOfTea withRolling = enriched.copy()
                .rolling(2)
                .mean("amount", "rolling_avg_amount");

        // SQL-like partitioned window rank
        CupOfTea ranked = withRolling.copy()
                .window()
                .partitionBy("customer_id")
                .orderBy("amount")
                .rank("amount_rank");

        ranked.print();
    }
}
```

---

## 6. Safe Branching (`COPY_ON_WRITE` vs `IN_PLACE` + `.copy()`)

**Modules:** `cupoftea-core`

```java
import com.cupoftea.CupOfTea;
import java.util.List;

public class MutationModeRecipe {
    public static void main(String[] args) {
        CupOfTea base = new CupOfTea();
        base.addColumn("id", List.of(1, 2, 3));
        base.addColumn("score", List.of(50.0, 80.0, 95.0));

        // Option A: Explicit deep copy in default IN_PLACE mode
        CupOfTea branchA = base.copy().drop("score");

        // Option B: Immutable copy-on-write mode (every transform returns a new CupOfTea)
        CupOfTea immutableBase = base.copy().asCopyOnWrite();
        CupOfTea branchB = immutableBase.select("id");
        CupOfTea branchC = immutableBase.filter(row -> !row.isNA("score") && row.getDouble("score") >= 80.0);

        branchA.print();
        branchB.print();
        branchC.print();
    }
}
```

---

## 7. Java Records ↔ DataFrame

**Modules:** `cupoftea-core`

```java
import com.cupoftea.CupOfTea;
import java.util.List;

public class JavaRecordsRecipe {
    public record Trade(String symbol, int quantity, double price) {}

    public static void main(String[] args) {
        List<Trade> trades = List.of(
                new Trade("AAPL", 10, 210.50),
                new Trade("GOOG", 5, 182.00)
        );

        // Ingest Java Records into a columnar DataFrame
        CupOfTea df = CupOfTea.read().records(trades);

        // Filter and export back to strongly-typed Java Records
        List<Trade> largeTrades = df
                .filter(row -> !row.isNA("quantity") && row.getInt("quantity") >= 10)
                .write()
                .records(Trade.class);

        largeTrades.forEach(System.out::println);
    }
}
```

---

## 8. Zero-Boxing Columnar Vector Access & Custom Sinks

**Modules:** `cupoftea-core`, `cupoftea-parquet`

```java
import com.cupoftea.CupOfTea;
import com.cupoftea.parquet.ParquetColumnarBatchConsumer;
import com.cupoftea.parquet.ParquetWriteConfiguration;
import com.cupoftea.table.vector.ColumnVector;
import java.io.File;
import java.io.IOException;
import java.util.List;

public class ZeroBoxingColumnarRecipe {
    public static void main(String[] args) throws IOException {
        CupOfTea df = new CupOfTea();
        df.addColumn("price", List.of(10.5, 20.0, 30.5));

        // Direct primitive array access without boxing Double objects
        ColumnVector priceVec = df.getColumnVector("price");
        double total = 0.0;
        for (int i = 0; i < priceVec.size(); i++) {
            if (!priceVec.isNull(i)) {
                total += priceVec.getDouble(i);
            }
        }
        System.out.println("Total: " + total);

        // Stream columnar vectors directly into Parquet without row materialization
        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(ParquetWriteConfiguration.Compression.ZSTD)
                .build();

        try (ParquetColumnarBatchConsumer sink = ParquetColumnarBatchConsumer.open(
                new File("output/direct.parquet"), conf)) {
            df.consumeColumnar(sink);
            sink.finish();
        }
    }
}
```
