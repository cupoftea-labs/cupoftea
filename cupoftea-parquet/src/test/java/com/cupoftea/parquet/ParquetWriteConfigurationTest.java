package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.BlockMetaData;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.hadoop.metadata.ParquetMetadata;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.cupoftea.CupOfTea;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.parquet.ParquetWriteConfiguration.Compression;
import com.cupoftea.parquet.ParquetWriteConfiguration.WriterVersion;
import com.cupoftea.table.Schema;

class ParquetWriteConfigurationTest {

    @Test
    @DisplayName("Should map CupOfTea logical types to native Parquet logical types")
    void testSchemaLogicalTypeMapping() {
        Schema schema = Schema.of(
                "id", Schema.INT,
                "big_id", Schema.LONG,
                "flag", Schema.BOOLEAN,
                "score", Schema.DOUBLE,
                "ratio", Schema.FLOAT,
                "name", Schema.STRING,
                "birth_date", Schema.DATE,
                "created_at", Schema.DATETIME,
                "synced_at", Schema.INSTANT,
                "amount", Schema.DECIMAL
        );

        MessageType parquetSchema = ParquetExporter.buildParquetSchema(
                schema.getColumns(), null, Map.of("amount", new int[]{38, 2}));

        assertThat(parquetSchema.getType("id").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.INT32);
        assertThat(parquetSchema.getType("big_id").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.INT64);
        assertThat(parquetSchema.getType("flag").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.BOOLEAN);
        assertThat(parquetSchema.getType("score").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.DOUBLE);
        assertThat(parquetSchema.getType("ratio").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.FLOAT);
        assertThat(parquetSchema.getType("name").asPrimitiveType().getLogicalTypeAnnotation())
                .isEqualTo(LogicalTypeAnnotation.stringType());

        assertThat(parquetSchema.getType("birth_date").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.INT32);
        assertThat(parquetSchema.getType("birth_date").asPrimitiveType().getLogicalTypeAnnotation())
                .isEqualTo(LogicalTypeAnnotation.dateType());

        assertThat(parquetSchema.getType("created_at").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.INT64);
        assertThat(parquetSchema.getType("created_at").asPrimitiveType().getLogicalTypeAnnotation())
                .isEqualTo(LogicalTypeAnnotation.timestampType(false, LogicalTypeAnnotation.TimeUnit.MICROS));

        assertThat(parquetSchema.getType("synced_at").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.INT64);
        assertThat(parquetSchema.getType("synced_at").asPrimitiveType().getLogicalTypeAnnotation())
                .isEqualTo(LogicalTypeAnnotation.timestampType(true, LogicalTypeAnnotation.TimeUnit.MICROS));

        assertThat(parquetSchema.getType("amount").asPrimitiveType().getPrimitiveTypeName())
                .isEqualTo(PrimitiveTypeName.FIXED_LEN_BYTE_ARRAY);
        assertThat(parquetSchema.getType("amount").asPrimitiveType().getLogicalTypeAnnotation())
                .isEqualTo(LogicalTypeAnnotation.decimalType(2, 38));
    }

    @Test
    @DisplayName("Should write and round-trip temporal, decimal, ZSTD compression, and ARROW:schema metadata")
    void testWriteTemporalDecimalZstdAndArrowSchema() throws Exception {
        CupOfTea df = new CupOfTea(Schema.of(
                "id", Schema.LONG,
                "name", Schema.STRING,
                "active", Schema.BOOLEAN,
                "service_date", Schema.DATE,
                "updated_at", Schema.DATETIME,
                "ingested_at", Schema.INSTANT,
                "charge", Schema.DECIMAL
        ));

        Map<String, Object> r1 = new HashMap<>();
        r1.put("id", 101L);
        r1.put("name", "claim-a");
        r1.put("active", true);
        r1.put("service_date", LocalDate.of(2026, 3, 15));
        r1.put("updated_at", LocalDateTime.of(2026, 3, 15, 14, 30, 45, 123_000_000));
        r1.put("ingested_at", Instant.parse("2026-03-15T14:30:45.123456Z"));
        r1.put("charge", new BigDecimal("1234.56"));
        df.addRow(r1);

        Map<String, Object> r2 = new HashMap<>();
        r2.put("id", 102L);
        r2.put("name", null);
        r2.put("active", false);
        r2.put("service_date", null);
        r2.put("updated_at", null);
        r2.put("ingested_at", null);
        r2.put("charge", new BigDecimal("-99.95"));
        df.addRow(r2);

        File temp = File.createTempFile("test_parquet_config_zstd", ".parquet");
        temp.delete();
        temp.deleteOnExit();

        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(Compression.ZSTD)
                .compressionLevel(3)
                .writerVersion(WriterVersion.PARQUET_2_0)
                .dictionaryEncoding(true)
                .pageSize(64 * 1024)
                .rowGroupSize(1024 * 1024)
                .emitArrowSchema(true)
                .stringAsLargeUtf8(true)
                .extraMetadata("cupoftea.contract", "rcm-v1")
                .build();

        df.write().option("configuration", conf).parquet(temp);

        try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(temp))) {
            ParquetMetadata meta = reader.getFooter();
            Map<String, String> kv = meta.getFileMetaData().getKeyValueMetaData();
            assertThat(kv).containsEntry("cupoftea.contract", "rcm-v1");
            assertThat(kv).containsKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);

            byte[] arrowIpc = Base64.getDecoder().decode(kv.get(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY));
            ByteBuffer bb = ByteBuffer.wrap(arrowIpc).order(ByteOrder.LITTLE_ENDIAN);
            assertThat(bb.getInt()).isEqualTo(-1); // IPC continuation marker
            assertThat(bb.getInt()).isEqualTo(arrowIpc.length - 8);

            for (BlockMetaData block : meta.getBlocks()) {
                for (ColumnChunkMetaData colChunk : block.getColumns()) {
                    assertThat(colChunk.getCodec()).isEqualTo(CompressionCodecName.ZSTD);
                }
            }
        }

        CupOfTea readBack = CupOfTea.read().parquet(temp);
        assertThat(readBack.size()).isEqualTo(2);
        assertThat(readBack.getRow(0).get("id")).isEqualTo(101L);
        assertThat(readBack.getRow(0).get("service_date")).isEqualTo(LocalDate.of(2026, 3, 15));
        assertThat(readBack.getRow(0).get("updated_at")).isEqualTo(LocalDateTime.of(2026, 3, 15, 14, 30, 45, 123_000_000));
        assertThat(readBack.getRow(0).get("ingested_at")).isEqualTo(Instant.parse("2026-03-15T14:30:45.123456Z"));
        assertThat((BigDecimal) readBack.getRow(0).get("charge")).isEqualByComparingTo("1234.56");

        assertThat(readBack.getRow(1).get("service_date")).isNull();
        assertThat(readBack.getRow(1).get("updated_at")).isNull();
        assertThat(readBack.getRow(1).get("ingested_at")).isNull();
        assertThat((BigDecimal) readBack.getRow(1).get("charge")).isEqualByComparingTo("-99.95");
    }

    @Test
    @DisplayName("Should support GZIP and UNCOMPRESSED codecs and default to SNAPPY without ARROW:schema")
    void testCompressionCodecsAndDefaults() throws Exception {
        CupOfTea df = new CupOfTea(Schema.of("x", Schema.INT));
        df.addRow(Map.of("x", 1));

        for (Compression codec : new Compression[]{Compression.SNAPPY, Compression.GZIP, Compression.UNCOMPRESSED}) {
            File f = File.createTempFile("test_codec_" + codec.name(), ".parquet");
            f.delete();
            f.deleteOnExit();

            df.write().parquet(f, ParquetWriteConfiguration.builder().compression(codec).build());
            try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(f))) {
                ParquetMetadata meta = reader.getFooter();
                assertThat(meta.getBlocks().get(0).getColumns().get(0).getCodec())
                        .isEqualTo(codec.toParquetCodec());
                assertThat(meta.getFileMetaData().getKeyValueMetaData())
                        .doesNotContainKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
            }
        }
    }
}
