---
title: SQL & JDBC Integration (cupoftea-sql) — CupOfTea Java DataFrame
description: Eager and lazy streaming JDBC ResultSet ingestion and export with dialect-aware ResultSetMetaData to Schema mapping for MySQL, PostgreSQL, and H2.
---

# SQL / JDBC (`cupoftea-sql`)

`cupoftea-sql` provides eager (`CupOfTea.read().sql(...)`) and lazy streaming (`CupOfTea.scan().resultSet(rs)`) ingestion from JDBC `ResultSet`s, `Connection`s, and `DataSource`s with a documented, dialect-aware `ResultSetMetaData -> Schema` contract.

---

## Lazy Streaming & Stable Schema

`LazyCupOfTea.getSchema()` resolves and freezes the `Schema` directly from `ResultSetMetaData` before any rows are read or spilled—even on empty `ResultSet`s:

```java
SqlScanOptions opts = SqlScanOptions.builder()
    .dialect(SqlDialect.MYSQL)
    .mapTinyInt1ToBoolean(true)
    .build();

LazyCupOfTea lazy = CupOfTea.scan()
    .batchSize(65_536)
    .option("sql", opts) // or .resultSet(rs, opts)
    .resultSet(rs);

Schema schema = lazy.getSchema(); // stable before first batch write
CupOfTea df = lazy.collect();
```

### Explicit Schema Override

You can pass an explicit `Schema` via `CupOfTea.scan().schema(schema).resultSet(rs)` or `SqlScanOptions.builder().schema(schema)`.
`SqlTypeMapping.resolveSchema(...)` validates every column against `ResultSetMetaData` before scanning:

- Missing columns fail immediately with `ImportException`.
- Incompatible type overrides (for example `VARCHAR -> INT` or `DATE -> DOUBLE`) fail immediately with `ImportException`.
- Compatible coercions (for example `INT -> LONG`, `DECIMAL -> DOUBLE`, `DATE -> DATETIME`, `TINYINT -> BOOLEAN`) are applied during extraction.

---

## JDBC -> CupOfTea Type Mapping Matrix

| JDBC `java.sql.Types` / Type Name | `DataType` | Java Class | Notes |
| :--- | :--- | :--- | :--- |
| `BOOLEAN` | `BOOLEAN` | `Boolean` | Standard boolean |
| `BIT` (width `<= 1`) | `BOOLEAN` | `Boolean` | Single-bit boolean |
| `BIT(n)` (`1 < n <= 64`) | `LONG` | `Long` | Multi-bit bitfield |
| `TINYINT(1)` / `BOOL` | `BOOLEAN` or `INT` | `Boolean` / `Integer` | `BOOLEAN` when `mapTinyInt1ToBoolean` is enabled (default `true` for `SqlDialect.MYSQL`, `false` otherwise) |
| `TINYINT` (width `> 1`), `SMALLINT` | `INT` | `Integer` | Signed 8/16-bit integers |
| `INTEGER` (signed) | `INT` | `Integer` | Standard 32-bit integer |
| `INTEGER UNSIGNED` / `INT UNSIGNED` | `LONG` | `Long` | Widened when `mapUnsignedToWiderType` is `true` (default) |
| `BIGINT` (signed) | `LONG` | `Long` | Standard 64-bit integer |
| `BIGINT UNSIGNED` | `DECIMAL` | `BigDecimal` | Widened when `mapUnsignedToWiderType` is `true` (default) |
| `FLOAT`, `REAL` | `FLOAT` | `Float` | 32-bit floating point |
| `DOUBLE` | `DOUBLE` | `Double` | 64-bit floating point |
| `DECIMAL`, `NUMERIC` | `DECIMAL` | `BigDecimal` | Exact fixed-point decimal |
| `DATE` | `DATE` | `LocalDate` | Stored directly as `LocalDate` (no `toString()`) |
| `TIMESTAMP` | `DATETIME` | `LocalDateTime` | Stored directly as `LocalDateTime` (no `toString()`) |
| `TIMESTAMP_WITH_TIMEZONE` | `INSTANT` | `Instant` | Stored directly as `Instant` |
| `TIME`, `TIME_WITH_TIMEZONE` | `STRING` | `String` | Formatted time string |
| `CHAR`, `VARCHAR`, `LONGVARCHAR`, `NCHAR`, `NVARCHAR`, `LONGNVARCHAR`, `CLOB`, `NCLOB`, `SQLXML`, `ROWID` | `STRING` | `String` | Character / text types |
| `OTHER` (`uuid`, `json`, `jsonb`, `inet`, `cidr`, `citext`) | `STRING` | `String` | PostgreSQL / H2 textual extension types |
| `BINARY`, `VARBINARY`, `LONGVARBINARY`, `BLOB`, `ARRAY`, other | `OBJECT` | `Object` | Raw object / binary |

---

## Dialect Controversies & Edge Cases

### MySQL `TINYINT(1)` vs `TINYINT(n)`
- MySQL represents `BOOLEAN` / `BOOL` as `TINYINT(1)`.
- With `SqlDialect.MYSQL`, `mapTinyInt1ToBoolean` defaults to `true` (matching precision `1`, display size `1`, or type name `TINYINT(1)`/`BOOL`/`BOOLEAN`).
- Set `.mapTinyInt1ToBoolean(false)` if your schema uses `TINYINT(1)` for small integers `0..9`.

### MySQL Unsigned Integer Widths
- `INT UNSIGNED` (`0..4,294,967,295`) overflows signed 32-bit `Integer`, and `BIGINT UNSIGNED` (`0..2^64-1`) overflows signed 64-bit `Long`.
- With `mapUnsignedToWiderType(true)` (default), `SqlTypeMapping` checks `ResultSetMetaData.isSigned(col)` and `UNSIGNED` type names, widening `INT UNSIGNED -> LONG` and `BIGINT UNSIGNED -> DECIMAL`.

### MySQL Zero-Dates (`0000-00-00`)
- MySQL Connector/J throws a `SQLException` (`"Zero date value prohibited"`) on `0000-00-00` when `zeroDateTimeBehavior=EXCEPTION`.
- `SqlScanOptions.zeroDateBehavior` defaults to `ZeroDateBehavior.CONVERT_TO_NULL` (returning `null` instead of failing the extract), and can be switched to `ZeroDateBehavior.EXCEPTION` for strict validation.

### Nullability
- By default (`inferNullability(true)`), `Column.nullable()` is `false` only when `ResultSetMetaData.isNullable(i) == ResultSetMetaData.columnNoNulls`. Both `columnNullable` and `columnNullableUnknown` map to `nullable = true`.
