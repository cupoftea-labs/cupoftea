package com.cupoftea.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.lazy.LazyCupOfTea;
import com.cupoftea.lazy.PartitionReader;
import com.cupoftea.lazy.ScanContext;
import com.cupoftea.sql.configurations.SqlImporterConfiguration;
import com.cupoftea.table.Aggregation;

class SqlLazyScanTest {

    private Connection conn;
    private JdbcDataSource dataSource;

    @BeforeEach
    void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:lazysql;DB_CLOSE_DELAY=-1");
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:lazysql;DB_CLOSE_DELAY=-1");

        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE events (\"id\" INT PRIMARY KEY, \"grp\" VARCHAR(16), \"amount\" DOUBLE, \"note\" VARCHAR(64))");
        }
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO events VALUES (?, ?, ?, ?)")) {
            for (int i = 1; i <= 550; i++) {
                ps.setInt(1, i);
                ps.setString(2, "G" + (i % 5));
                ps.setDouble(3, i * 1.5);
                ps.setString(4, "row-" + i);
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
    @DisplayName("SqlLazySource streams bounded batches without retaining previous batches")
    void streamsBoundedBatches() throws Exception {
        LazyCupOfTea lazy = CupOfTea.scan()
                .batchSize(100)
                .sql(conn, "SELECT \"id\", \"grp\", \"amount\", \"note\" FROM events ORDER BY \"id\"");

        List<PartitionReader> partitions = lazy.getSource().getPartitions(
                new ScanContext(false, null, 100, 0));
        assertThat(partitions).hasSize(1);

        List<Integer> batchSizes = new ArrayList<>();
        try (PartitionReader reader = partitions.get(0)) {
            CupOfTea batch;
            while ((batch = reader.nextBatch()) != null) {
                batchSizes.add(batch.size());
            }
        }

        assertThat(batchSizes).containsExactly(100, 100, 100, 100, 100, 50);
    }

    @Test
    @DisplayName("Lazy SQL scan supports projection, filter, limit, count, and DataSource")
    void projectionFilterLimitCountAndDataSource() {
        LazyCupOfTea lazy = CupOfTea.scan()
                .batchSize(64)
                .sql(dataSource, "SELECT \"id\", \"grp\", \"amount\", \"note\" FROM events ORDER BY \"id\"",
                        SqlImporterConfiguration.builder().fetchSize(50))
                .select("id", "amount")
                .filter("id", v -> ((Number) v).intValue() <= 150)
                .limit(25);

        CupOfTea df = lazy.collect();
        assertThat(df.size()).isEqualTo(25);
        assertThat(df.getHeaders()).extracting(c -> c.columnName()).containsExactly("id", "amount");
        assertThat(((Number) df.getRow(0).get("id")).intValue()).isEqualTo(1);
        assertThat(((Number) df.getRow(24).get("id")).intValue()).isEqualTo(25);

        long count = CupOfTea.scan()
                .batchSize(128)
                .sql(dataSource, "SELECT \"id\", \"grp\" FROM events")
                .filter("grp", "G0"::equals)
                .count();
        assertThat(count).isEqualTo(110);
    }

    @Test
    @DisplayName("Fused streaming groupBy.agg over lazy SQL source produces accurate totals")
    void fusedGroupByAgg() {
        LazyCupOfTea plan = CupOfTea.scan()
                .batchSize(100)
                .sql(conn, "SELECT \"id\", \"grp\", \"amount\", \"note\" FROM events")
                .groupBy("grp")
                .agg(Aggregation.SUM.of("amount"), Aggregation.COUNT.of("id"));

        assertThat(plan.explain()).contains("StreamingDirectAggregator");

        CupOfTea totals = plan.collect().orderBy("grp");
        assertThat(totals.size()).isEqualTo(5);

        // G0 has ids 5, 10, ..., 550 -> 110 rows, sum of id = 5 * (110 * 111 / 2) = 30525, * 1.5 = 45787.5
        assertThat(totals.getRow(0).get("grp")).isEqualTo("G0");
        assertThat(((Number) totals.getRow(0).get("amountSum")).doubleValue()).isEqualTo(45787.5);
        assertThat(((Number) totals.getRow(0).get("idCount")).longValue()).isEqualTo(110L);
    }

    @Test
    @DisplayName("ResultSet scan streams batches and rejects re-scan after consumption")
    void resultSetScanAndSingleUseGuard() throws Exception {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT \"id\", \"grp\" FROM events ORDER BY \"id\"")) {

            LazyCupOfTea lazy = CupOfTea.scan().batchSize(200).resultSet(rs);
            CupOfTea df = lazy.collect();
            assertThat(df.size()).isEqualTo(550);

            assertThatThrownBy(lazy::collect)
                    .isInstanceOf(ImportException.class)
                    .hasMessageContaining("already been consumed");
        }
    }
}
