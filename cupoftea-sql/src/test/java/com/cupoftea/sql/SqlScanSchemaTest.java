package com.cupoftea.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.lazy.LazyCupOfTea;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataType;
import com.cupoftea.table.Schema;

/**
 * Tests for dialect-aware JDBC ResultSetMetaData -> CupOfTea Schema mapping,
 * lazy scanning via {@code CupOfTea.scan().resultSet(...)}, explicit schema overrides,
 * and MySQL 8 / H2 dialect semantics.
 */
public class SqlScanSchemaTest {

    private Connection h2Conn;

    @BeforeEach
    void setUp() throws Exception {
        h2Conn = DriverManager.getConnection("jdbc:h2:mem:scan_schema_test;MODE=MySQL;DB_CLOSE_DELAY=-1");
    }

    @AfterEach
    void tearDown() throws Exception {
        if (h2Conn != null && !h2Conn.isClosed()) {
            try (Statement st = h2Conn.createStatement()) {
                st.execute("DROP ALL OBJECTS");
            }
            h2Conn.close();
        }
    }

    @Test
    @DisplayName("Should resolve stable Schema before collect and preserve temporal types without toString()")
    void testLazyScanSchemaStabilityAndRoundTrip() throws Exception {
        try (Statement st = h2Conn.createStatement()) {
            st.execute("""
                CREATE TABLE events (
                    id BIGINT NOT NULL,
                    event_date DATE NOT NULL,
                    created_at TIMESTAMP,
                    score DOUBLE,
                    label VARCHAR(100),
                    active BOOLEAN NOT NULL
                )
                """);
            st.execute("""
                INSERT INTO events VALUES
                (1001, DATE '2026-03-15', TIMESTAMP '2026-03-15 09:30:00', 98.5, 'alpha', TRUE),
                (1002, DATE '2026-03-16', TIMESTAMP '2026-03-16 14:45:10', 72.25, 'beta', FALSE),
                (1003, DATE '2026-03-17', NULL, NULL, NULL, TRUE)
                """);
        }

        SqlScanOptions opts = SqlScanOptions.builder()
                .dialect(SqlDialect.H2)
                .build();

        try (Statement st = h2Conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, event_date, created_at, score, label, active FROM events ORDER BY id")) {

            LazyCupOfTea lazy = CupOfTea.scan()
                    .batchSize(2)
                    .option("sql", opts)
                    .resultSet(rs);

            Schema preScanSchema = lazy.getSchema();
            assertThat(preScanSchema.size()).isEqualTo(6);
            assertSchemaColumn(preScanSchema, 0, "ID", DataType.LONG, false);
            assertSchemaColumn(preScanSchema, 1, "EVENT_DATE", DataType.DATE, false);
            assertSchemaColumn(preScanSchema, 2, "CREATED_AT", DataType.DATETIME, true);
            assertSchemaColumn(preScanSchema, 3, "SCORE", DataType.DOUBLE, true);
            assertSchemaColumn(preScanSchema, 4, "LABEL", DataType.STRING, true);
            assertSchemaColumn(preScanSchema, 5, "ACTIVE", DataType.BOOLEAN, false);

            CupOfTea df = lazy.collect();
            assertThat(df.size()).isEqualTo(3);
            assertThat(df.getSchema().getColumns()).containsExactlyElementsOf(preScanSchema.getColumns());

            // Verify no silent toString() on temporal columns
            assertThat(df.getDataFrame().getColumnVector("EVENT_DATE").getType()).isEqualTo(LocalDate.class);
            assertThat(df.getDataFrame().getColumnVector("CREATED_AT").getType()).isEqualTo(LocalDateTime.class);
            assertThat(df.getRow(0).get("EVENT_DATE")).isInstanceOf(LocalDate.class)
                    .isEqualTo(LocalDate.of(2026, 3, 15));
            assertThat(df.getRow(0).get("CREATED_AT")).isInstanceOf(LocalDateTime.class)
                    .isEqualTo(LocalDateTime.of(2026, 3, 15, 9, 30, 0));
            assertThat(df.getRow(0).get("ID")).isEqualTo(1001L);
            assertThat(df.getRow(0).get("SCORE")).isEqualTo(98.5);
            assertThat(df.getRow(0).get("LABEL")).isEqualTo("alpha");
            assertThat(df.getRow(0).get("ACTIVE")).isEqualTo(true);

            // Row 2 nulls
            assertThat(df.getRow(2).get("CREATED_AT")).isNull();
            assertThat(df.getRow(2).get("SCORE")).isNull();
            assertThat(df.getRow(2).get("LABEL")).isNull();
        }
    }

    @Test
    @DisplayName("Empty ResultSet should produce same schema from getSchema() and collect()")
    void testEmptyResultSetPreservesSchema() throws Exception {
        try (Statement st = h2Conn.createStatement()) {
            st.execute("CREATE TABLE empty_tbl (id BIGINT NOT NULL, dt DATE, ts TIMESTAMP, flag BOOLEAN, name VARCHAR(50))");
        }

        try (Statement st = h2Conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, dt, ts, flag, name FROM empty_tbl")) {

            LazyCupOfTea lazy = CupOfTea.scan().resultSet(rs);
            Schema expected = lazy.getSchema();
            CupOfTea df = lazy.collect();

            assertThat(df.size()).isEqualTo(0);
            assertThat(df.getSchema().getColumns()).containsExactlyElementsOf(expected.getColumns());
            assertThat(df.getDataFrame().getColumnVector("DT").getType()).isEqualTo(LocalDate.class);
            assertThat(df.getDataFrame().getColumnVector("TS").getType()).isEqualTo(LocalDateTime.class);
        }
    }

    @Test
    @DisplayName("MySQL dialect fixture: TINYINT(1) -> BOOLEAN, unsigned widths, DATE/TIMESTAMP/BIGINT/DOUBLE/VARCHAR")
    void testMySqlDialectFixtureMappingAndRoundTrip() throws Exception {
        List<FixtureCol> cols = List.of(
                new FixtureCol("id", Types.BIGINT, "BIGINT", 19, 0, 20, true, false),
                new FixtureCol("event_date", Types.DATE, "DATE", 10, 0, 10, true, false),
                new FixtureCol("updated_at", Types.TIMESTAMP, "TIMESTAMP", 19, 0, 19, true, true),
                new FixtureCol("amount", Types.DOUBLE, "DOUBLE", 22, 0, 22, true, true),
                new FixtureCol("name", Types.VARCHAR, "VARCHAR", 255, 0, 255, true, true),
                new FixtureCol("is_active", Types.TINYINT, "TINYINT(1)", 1, 0, 1, true, false),
                new FixtureCol("retry_count", Types.TINYINT, "TINYINT", 3, 0, 4, true, false),
                new FixtureCol("unsigned_int", Types.INTEGER, "INT UNSIGNED", 10, 0, 10, false, false),
                new FixtureCol("unsigned_big", Types.BIGINT, "BIGINT UNSIGNED", 20, 0, 20, false, false)
        );

        Object[][] rows = new Object[][] {
                {
                        42L,
                        Date.valueOf(LocalDate.of(2026, 5, 1)),
                        Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 12, 0, 0)),
                        123.45d,
                        "mysql-row",
                        1,
                        3,
                        4_000_000_000L,
                        new BigDecimal("18446744073709551615")
                }
        };

        ResultSet mysqlRs = mockResultSet(cols, rows);
        SqlScanOptions mysqlOpts = SqlScanOptions.builder()
                .dialect(SqlDialect.MYSQL)
                .mapTinyInt1ToBoolean(true)
                .build();

        LazyCupOfTea lazy = CupOfTea.scan()
                .batchSize(65_536)
                .resultSet(mysqlRs, mysqlOpts);

        Schema schema = lazy.getSchema();
        assertSchemaColumn(schema, 0, "id", DataType.LONG, false);
        assertSchemaColumn(schema, 1, "event_date", DataType.DATE, false);
        assertSchemaColumn(schema, 2, "updated_at", DataType.DATETIME, true);
        assertSchemaColumn(schema, 3, "amount", DataType.DOUBLE, true);
        assertSchemaColumn(schema, 4, "name", DataType.STRING, true);
        assertSchemaColumn(schema, 5, "is_active", DataType.BOOLEAN, false);
        assertSchemaColumn(schema, 6, "retry_count", DataType.INT, false);
        assertSchemaColumn(schema, 7, "unsigned_int", DataType.LONG, false);
        assertSchemaColumn(schema, 8, "unsigned_big", DataType.DECIMAL, false);

        CupOfTea df = lazy.collect();
        assertThat(df.size()).isEqualTo(1);
        assertThat(df.getRow(0).get("id")).isEqualTo(42L);
        assertThat(df.getRow(0).get("event_date")).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(df.getRow(0).get("updated_at")).isEqualTo(LocalDateTime.of(2026, 5, 1, 12, 0, 0));
        assertThat(df.getRow(0).get("amount")).isEqualTo(123.45d);
        assertThat(df.getRow(0).get("name")).isEqualTo("mysql-row");
        assertThat(df.getRow(0).get("is_active")).isEqualTo(true);
        assertThat(df.getRow(0).get("retry_count")).isEqualTo(3);
        assertThat(df.getRow(0).get("unsigned_int")).isEqualTo(4_000_000_000L);
        assertThat((BigDecimal) df.getRow(0).get("unsigned_big"))
                .isEqualByComparingTo(new BigDecimal("18446744073709551615"));

        // Verify mapTinyInt1ToBoolean(false) keeps TINYINT(1) as INT
        ResultSet mysqlRs2 = mockResultSet(cols, rows);
        SqlScanOptions noBoolOpts = SqlScanOptions.builder()
                .dialect(SqlDialect.MYSQL)
                .mapTinyInt1ToBoolean(false)
                .build();
        Schema schemaNoBool = CupOfTea.scan().option("sql", noBoolOpts).resultSet(mysqlRs2).getSchema();
        assertSchemaColumn(schemaNoBool, 5, "is_active", DataType.INT, false);
    }

    @Test
    @DisplayName("MySQL zero-date handling: CONVERT_TO_NULL vs EXCEPTION")
    void testMySqlZeroDateHandling() throws Exception {
        List<FixtureCol> cols = List.of(
                new FixtureCol("id", Types.BIGINT, "BIGINT", 19, 0, 20, true, false),
                new FixtureCol("zero_dt", Types.DATE, "DATE", 10, 0, 10, true, true)
        );
        SQLException zeroDateEx = new SQLException("Zero date value prohibited", "S1009");
        Object[][] rows = new Object[][] { { 1L, zeroDateEx } };

        ResultSet rsConvert = mockResultSet(cols, rows);
        SqlScanOptions convertOpts = SqlScanOptions.builder()
                .dialect(SqlDialect.MYSQL)
                .zeroDateBehavior(SqlScanOptions.ZeroDateBehavior.CONVERT_TO_NULL)
                .build();
        CupOfTea df = CupOfTea.scan().resultSet(rsConvert, convertOpts).collect();
        assertThat(df.size()).isEqualTo(1);
        assertThat(df.getRow(0).get("zero_dt")).isNull();

        ResultSet rsFail = mockResultSet(cols, rows);
        SqlScanOptions failOpts = SqlScanOptions.builder()
                .dialect(SqlDialect.MYSQL)
                .zeroDateBehavior(SqlScanOptions.ZeroDateBehavior.EXCEPTION)
                .build();
        LazyCupOfTea lazyFail = CupOfTea.scan().resultSet(rsFail, failOpts);
        assertThatThrownBy(lazyFail::collect)
                .isInstanceOf(ImportException.class)
                .hasMessageContaining("Zero date");
    }

    @Test
    @DisplayName("Explicit Schema override should coerce compatible types and fail clearly on incompatible columns")
    void testExplicitSchemaOverrideValidation() throws Exception {
        try (Statement st = h2Conn.createStatement()) {
            st.execute("CREATE TABLE override_tbl (id INT, label VARCHAR(50), dt DATE)");
            st.execute("INSERT INTO override_tbl VALUES (7, 'hello', DATE '2026-04-01')");
        }

        // Compatible override: INT -> LONG, DATE -> DATETIME
        Schema compatible = Schema.of("id", Schema.LONG, "label", Schema.STRING, "dt", Schema.DATETIME);
        try (Statement st = h2Conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, label, dt FROM override_tbl")) {
            LazyCupOfTea lazy = CupOfTea.scan().schema(compatible).resultSet(rs);
            assertThat(lazy.getSchema().getColumns()).containsExactlyElementsOf(compatible.getColumns());
            CupOfTea df = lazy.collect();
            assertThat(df.getRow(0).get("id")).isEqualTo(7L);
            assertThat(df.getRow(0).get("label")).isEqualTo("hello");
            assertThat(df.getRow(0).get("dt")).isEqualTo(LocalDateTime.of(2026, 4, 1, 0, 0));
        }

        // Incompatible type: VARCHAR -> INT
        Schema incompatibleType = Schema.of("id", Schema.INT, "label", Schema.INT, "dt", Schema.DATE);
        try (Statement st = h2Conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, label, dt FROM override_tbl")) {
            assertThatThrownBy(() -> CupOfTea.scan().schema(incompatibleType).resultSet(rs).getSchema())
                    .isInstanceOf(ImportException.class)
                    .hasMessageContaining("label")
                    .hasMessageContaining("cannot be coerced");
        }

        // Missing column
        Schema missingCol = Schema.of("id", Schema.INT, "does_not_exist", Schema.STRING);
        try (Statement st = h2Conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, label, dt FROM override_tbl")) {
            assertThatThrownBy(() -> CupOfTea.scan().schema(missingCol).resultSet(rs).getSchema())
                    .isInstanceOf(ImportException.class)
                    .hasMessageContaining("does_not_exist")
                    .hasMessageContaining("not found");
        }
    }

    @Test
    @DisplayName("Should support Postgres OTHER types (uuid, jsonb) and TIMESTAMP_WITH_TIMEZONE -> Instant")
    void testPostgresAndTimezoneTypes() throws SQLException {
        List<FixtureCol> cols = List.of(
                new FixtureCol("uid", Types.OTHER, "uuid", 36, 0, 36, true, false),
                new FixtureCol("payload", Types.OTHER, "jsonb", 0, 0, 0, true, true),
                new FixtureCol("ts_utc", Types.TIMESTAMP_WITH_TIMEZONE, "timestamptz", 29, 6, 29, true, false)
        );
        Instant now = Instant.parse("2026-06-01T10:15:30Z");
        Object[][] rows = new Object[][] {
                { "550e8400-e29b-41d4-a716-446655440000", "{\"ok\":true}", Timestamp.from(now) }
        };

        ResultSet rs = mockResultSet(cols, rows);
        SqlScanOptions pgOpts = SqlScanOptions.builder().dialect(SqlDialect.POSTGRES).build();
        LazyCupOfTea lazy = CupOfTea.scan().resultSet(rs, pgOpts);

        Schema schema = lazy.getSchema();
        assertSchemaColumn(schema, 0, "uid", DataType.STRING, false);
        assertSchemaColumn(schema, 1, "payload", DataType.STRING, true);
        assertSchemaColumn(schema, 2, "ts_utc", DataType.INSTANT, false);

        CupOfTea df = lazy.collect();
        assertThat(df.getRow(0).get("uid")).isEqualTo("550e8400-e29b-41d4-a716-446655440000");
        assertThat(df.getRow(0).get("payload")).isEqualTo("{\"ok\":true}");
        assertThat(df.getRow(0).get("ts_utc")).isEqualTo(now);
    }

    private static void assertSchemaColumn(Schema schema, int index, String name, DataType type, boolean nullable) {
        Column col = schema.getColumns().get(index);
        assertThat(col.columnName()).isEqualTo(name);
        assertThat(DataType.fromJavaType(col.columnType())).isEqualTo(type);
        assertThat(col.nullable()).isEqualTo(nullable);
    }

    private record FixtureCol(
            String name,
            int sqlType,
            String typeName,
            int precision,
            int scale,
            int displaySize,
            boolean signed,
            boolean nullable) {
    }

    private static ResultSet mockResultSet(List<FixtureCol> cols, Object[][] rows) {
        ResultSetMetaData metaData = (ResultSetMetaData) Proxy.newProxyInstance(
                ResultSetMetaData.class.getClassLoader(),
                new Class<?>[] { ResultSetMetaData.class },
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getColumnCount".equals(m)) return cols.size();
                    int idx = (args != null && args.length > 0 && args[0] instanceof Integer i) ? i - 1 : -1;
                    FixtureCol c = idx >= 0 ? cols.get(idx) : null;
                    return switch (m) {
                        case "getColumnLabel", "getColumnName" -> c.name();
                        case "getColumnType" -> c.sqlType();
                        case "getColumnTypeName" -> c.typeName();
                        case "getPrecision" -> c.precision();
                        case "getScale" -> c.scale();
                        case "getColumnDisplaySize" -> c.displaySize();
                        case "isSigned" -> c.signed();
                        case "isNullable" -> c.nullable() ? ResultSetMetaData.columnNullable : ResultSetMetaData.columnNoNulls;
                        default -> null;
                    };
                });

        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[] { ResultSet.class },
                new InvocationHandler() {
                    private int cursor = -1;
                    private boolean lastWasNull = false;

                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        String m = method.getName();
                        if ("getMetaData".equals(m)) return metaData;
                        if ("next".equals(m)) {
                            cursor++;
                            return cursor < rows.length;
                        }
                        if ("wasNull".equals(m)) return lastWasNull;
                        if ("close".equals(m)) return null;
                        if ("isClosed".equals(m)) return false;

                        if (args != null && args.length == 1 && args[0] instanceof Integer colIdx) {
                            Object val = rows[cursor][colIdx - 1];
                            if (val instanceof SQLException sqlEx) {
                                throw sqlEx;
                            }
                            lastWasNull = (val == null);
                            if (val == null) {
                                return switch (m) {
                                    case "getInt" -> 0;
                                    case "getLong" -> 0L;
                                    case "getDouble" -> 0.0d;
                                    case "getFloat" -> 0.0f;
                                    case "getBoolean" -> false;
                                    default -> null;
                                };
                            }
                            return switch (m) {
                                case "getInt" -> ((Number) val).intValue();
                                case "getLong" -> ((Number) val).longValue();
                                case "getDouble" -> ((Number) val).doubleValue();
                                case "getFloat" -> ((Number) val).floatValue();
                                case "getBoolean" -> val instanceof Boolean b ? b : ((Number) val).intValue() != 0;
                                case "getString" -> val.toString();
                                case "getBigDecimal" -> val instanceof BigDecimal bd ? bd : new BigDecimal(val.toString());
                                case "getDate" -> val instanceof Date d ? d : Date.valueOf(val.toString());
                                case "getTimestamp" -> val instanceof Timestamp ts ? ts : Timestamp.valueOf(val.toString());
                                default -> val;
                            };
                        }
                        return null;
                    }
                });
    }
}
