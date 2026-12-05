package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.hadoop.metadata.ParquetMetadata;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.parquet.ParquetWriteConfiguration.Compression;
import com.cupoftea.parquet.ParquetWriteConfiguration.WriterVersion;

class JdbcToParquetIntegrationTest {

    @Test
    @DisplayName("Should export H2 JDBC ResultSet to typed ZSTD Parquet with ARROW:schema")
    void testH2ResultSetToTypedParquet() throws Exception {
        File out = File.createTempFile("h2_to_parquet", ".parquet");
        out.delete();
        out.deleteOnExit();

        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:pq_integ;DB_CLOSE_DELAY=-1");
             Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE rcm_claims (
                    claim_id BIGINT NOT NULL,
                    patient_name VARCHAR(100),
                    is_paid BOOLEAN NOT NULL,
                    service_date DATE,
                    created_at TIMESTAMP,
                    billed_amount DECIMAL(12, 2)
                )
            """);

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO rcm_claims VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setLong(1, 9000000001L);
                ps.setString(2, "Alice");
                ps.setBoolean(3, true);
                ps.setObject(4, LocalDate.of(2026, 5, 1));
                ps.setObject(5, LocalDateTime.of(2026, 5, 1, 8, 15, 30));
                ps.setBigDecimal(6, new BigDecimal("450.75"));
                ps.executeUpdate();

                ps.setLong(1, 9000000002L);
                ps.setString(2, null);
                ps.setBoolean(3, false);
                ps.setObject(4, null);
                ps.setObject(5, null);
                ps.setBigDecimal(6, new BigDecimal("0.00"));
                ps.executeUpdate();
            }

            CupOfTea df = CupOfTea.read()
                    .sql(conn, "SELECT * FROM rcm_claims ORDER BY claim_id");

            ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                    .compression(Compression.ZSTD)
                    .compressionLevel(3)
                    .writerVersion(WriterVersion.PARQUET_2_0)
                    .emitArrowSchema(true)
                    .stringAsLargeUtf8(true)
                    .build();

            df.write().parquet(out, conf);
        }

        try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(out))) {
            ParquetMetadata meta = reader.getFooter();
            MessageType schema = meta.getFileMetaData().getSchema();

            assertThat(schema.getType("SERVICE_DATE").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.dateType());
            assertThat(schema.getType("CREATED_AT").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.MICROS));
            assertThat(schema.getType("BILLED_AMOUNT").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.decimalType(2, 38));

            assertThat(meta.getBlocks().get(0).getColumns().get(0).getCodec())
                    .isEqualTo(CompressionCodecName.ZSTD);
            assertThat(meta.getFileMetaData().getKeyValueMetaData())
                    .containsKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
        }

        CupOfTea roundTrip = CupOfTea.read().parquet(out);
        assertThat(roundTrip.size()).isEqualTo(2);
        assertThat(roundTrip.getRow(0).get("CLAIM_ID")).isEqualTo(9000000001L);
        assertThat(roundTrip.getRow(0).get("SERVICE_DATE")).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(roundTrip.getRow(0).get("CREATED_AT")).isEqualTo(LocalDateTime.of(2026, 5, 1, 8, 15, 30));
        assertThat((BigDecimal) roundTrip.getRow(0).get("BILLED_AMOUNT")).isEqualByComparingTo("450.75");
    }

    @Test
    @DisplayName("Should stream H2 JDBC ResultSet via scan().sql(...).write().parquet(out, conf) with ZSTD and ARROW:schema")
    void testH2LazyStreamToTypedParquet() throws Exception {
        File out = File.createTempFile("h2_stream_to_parquet", ".parquet");
        out.delete();
        out.deleteOnExit();

        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(Compression.ZSTD)
                .compressionLevel(3)
                .writerVersion(WriterVersion.PARQUET_2_0)
                .emitArrowSchema(true)
                .stringAsLargeUtf8(true)
                .decimalScale(2)
                .build();

        try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:pq_stream_integ;DB_CLOSE_DELAY=-1");
             Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE rcm_stream_claims (
                    claim_id BIGINT NOT NULL,
                    service_date DATE,
                    created_at TIMESTAMP,
                    billed_amount DECIMAL(12, 2)
                )
            """);

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO rcm_stream_claims VALUES (?, ?, ?, ?)")) {
                for (int i = 1; i <= 5; i++) {
                    ps.setLong(1, 9000000000L + i);
                    ps.setObject(2, LocalDate.of(2026, 6, i));
                    ps.setObject(3, LocalDateTime.of(2026, 6, i, 9, 0, 0));
                    ps.setBigDecimal(4, new BigDecimal(i + "00.50"));
                    ps.executeUpdate();
                }
            }

            CupOfTea.scan()
                    .batchSize(2)
                    .sql(conn, "SELECT * FROM rcm_stream_claims ORDER BY claim_id")
                    .write()
                    .parquet(out, conf);
        }

        try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(out))) {
            ParquetMetadata meta = reader.getFooter();
            MessageType schema = meta.getFileMetaData().getSchema();

            assertThat(schema.getType("SERVICE_DATE").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.dateType());
            assertThat(schema.getType("CREATED_AT").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.MICROS));
            assertThat(schema.getType("BILLED_AMOUNT").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.decimalType(2, 38));
            assertThat(meta.getBlocks()).hasSize(3);
            assertThat(meta.getBlocks().get(0).getColumns().get(0).getCodec())
                    .isEqualTo(CompressionCodecName.ZSTD);
            assertThat(meta.getFileMetaData().getKeyValueMetaData())
                    .containsKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
        }

        CupOfTea roundTrip = CupOfTea.read().parquet(out);
        assertThat(roundTrip.size()).isEqualTo(5);
        assertThat(roundTrip.getRow(0).get("CLAIM_ID")).isEqualTo(9000000001L);
        assertThat(roundTrip.getRow(0).get("SERVICE_DATE")).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat((BigDecimal) roundTrip.getRow(0).get("BILLED_AMOUNT")).isEqualByComparingTo("100.50");
    }
}
