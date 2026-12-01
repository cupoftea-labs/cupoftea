package com.cupoftea;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.table.Aggregation;

class SqlToParquetE2ETest {

    @TempDir
    Path tempDir;

    private Connection conn;

    @BeforeEach
    void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:e2e_sql_parquet;DB_CLOSE_DELAY=-1");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE monthly_items (\"id\" INT PRIMARY KEY, \"protocol_id\" VARCHAR(16), \"amount\" DOUBLE, \"extra\" VARCHAR(32))");
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO monthly_items VALUES (?, ?, ?, ?)")) {
            for (int i = 1; i <= 400; i++) {
                ps.setInt(1, i);
                ps.setString(2, "P" + (i % 4));
                ps.setDouble(3, 25.0);
                ps.setString(4, "ignored-" + i);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        if (conn != null && !conn.isClosed()) {
            try (Statement st = conn.createStatement()) {
                st.execute("DROP ALL OBJECTS");
            }
            conn.close();
        }
    }

    @Test
    @DisplayName("End-to-end: JDBC lazy scan -> Parquet sink -> groupBy agg -> broadcast leftJoin -> Parquet sink")
    void endToEndJdbcToParquetAndTwoPhaseEnrich() {
        File rawParquet = tempDir.resolve("raw_detail.parquet").toFile();
        File enrichedParquet = tempDir.resolve("enriched_detail.parquet").toFile();

        // Phase 1: Single SQL query -> stream batches -> Parquet sink (with projection)
        CupOfTea.scan()
                .batchSize(100)
                .sql(conn, "SELECT \"id\", \"protocol_id\", \"amount\", \"extra\" FROM monthly_items ORDER BY \"id\"")
                .select("id", "protocol_id", "amount")
                .write()
                .parquet(rawParquet);

        assertThat(rawParquet).exists();

        // Phase 2: Fused streaming aggregation over the spilled Parquet file -> compact totals frame
        CupOfTea totals = CupOfTea.scan()
                .batchSize(100)
                .parquet(rawParquet)
                .groupBy("protocol_id")
                .agg(Aggregation.SUM.of("amount"))
                .collect();

        assertThat(totals.size()).isEqualTo(4);

        // Phase 3: Stream detail Parquet + broadcast leftJoin totals -> sink enriched Parquet
        CupOfTea.scan()
                .batchSize(100)
                .parquet(rawParquet)
                .leftJoin(totals, "protocol_id")
                .write()
                .parquet(enrichedParquet);

        CupOfTea result = CupOfTea.read().parquet(enrichedParquet);
        assertThat(result.size()).isEqualTo(400);
        assertThat(result.getHeaders()).extracting(c -> c.columnName())
                .containsExactly("id", "protocol_id", "amount", "amountSum");
        // Each of the 4 protocols has 100 rows * 25.0 = 2500.0
        assertThat(((Number) result.getRow(0).get("amountSum")).doubleValue()).isEqualTo(2500.0);
    }
}
