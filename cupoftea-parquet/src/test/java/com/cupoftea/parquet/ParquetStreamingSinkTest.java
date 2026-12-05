package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.metadata.BlockMetaData;
import org.apache.parquet.hadoop.metadata.ColumnChunkMetaData;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.hadoop.metadata.ParquetMetadata;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.parquet.ParquetWriteConfiguration.Compression;
import com.cupoftea.parquet.ParquetWriteConfiguration.WriterVersion;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Aggregation;
import com.cupoftea.table.Schema;

class ParquetStreamingSinkTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("Streaming Parquet sink writes multi-batch lazy plan without full collect")
    void streamingParquetSinkRoundTrip() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "grp", String.class, "val", Double.class));
        for (int i = 1; i <= 300; i++) {
            input.addRow(Map.of("id", i, "grp", "G" + (i % 3), "val", i * 2.0));
        }

        File inFile = tempDir.resolve("input.parquet").toFile();
        File outFile = tempDir.resolve("output.parquet").toFile();
        input.write().parquet(inFile);

        CupOfTea.scan()
                .batchSize(75)
                .parquet(inFile)
                .filter("id", v -> ((Number) v).intValue() > 50)
                .select("id", "val")
                .write()
                .parquet(outFile);

        CupOfTea readBack = CupOfTea.read().parquet(outFile);
        assertThat(readBack.size()).isEqualTo(250);
        assertThat(readBack.getHeaders()).extracting(c -> c.columnName()).containsExactly("id", "val");
        assertThat(((Number) readBack.getRow(0).get("id")).intValue()).isEqualTo(51);
        assertThat(((Number) readBack.getRow(249).get("val")).doubleValue()).isEqualTo(600.0);
    }

    @Test
    @DisplayName("Lazy leftJoin + sinkParquet enriches detail rows with group totals in streaming fashion")
    void lazyLeftJoinAndSinkParquet() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "grp", String.class, "val", Double.class));
        for (int i = 1; i <= 120; i++) {
            input.addRow(Map.of("id", i, "grp", i % 2 == 0 ? "EVEN" : "ODD", "val", 10.0));
        }

        File detailFile = tempDir.resolve("detail.parquet").toFile();
        File enrichedFile = tempDir.resolve("enriched.parquet").toFile();
        input.write().parquet(detailFile);

        CupOfTea totals = CupOfTea.scan()
                .batchSize(40)
                .parquet(detailFile)
                .groupBy("grp")
                .agg(Aggregation.SUM.of("val"))
                .collect();

        CupOfTea.scan()
                .batchSize(40)
                .parquet(detailFile)
                .leftJoin(totals, "grp")
                .sinkParquet(enrichedFile);

        CupOfTea enriched = CupOfTea.read().parquet(enrichedFile);
        assertThat(enriched.size()).isEqualTo(120);
        assertThat(enriched.getHeaders()).extracting(c -> c.columnName())
                .containsExactly("id", "grp", "val", "valSum");
        assertThat(((Number) enriched.getRow(0).get("valSum")).doubleValue()).isEqualTo(600.0);
    }

    @Test
    @DisplayName("Streaming Parquet sink writes valid empty Parquet file when 0 rows match")
    void emptyResultSinkWithSchema() {
        CupOfTea input = new CupOfTea(Schema.of("id", Integer.class, "name", String.class));
        input.addRow(Map.of("id", 1, "name", "alpha"));

        File inFile = tempDir.resolve("in_empty.parquet").toFile();
        File outFile = tempDir.resolve("out_empty.parquet").toFile();
        input.write().parquet(inFile);

        CupOfTea.scan()
                .parquet(inFile)
                .filter("id", v -> ((Number) v).intValue() > 999)
                .sinkParquet(outFile);

        assertThat(outFile).exists();
        CupOfTea readBack = CupOfTea.read().parquet(outFile);
        assertThat(readBack.size()).isEqualTo(0);
        assertThat(readBack.getHeaders()).extracting(c -> c.columnName()).containsExactly("id", "name");
    }

    @Test
    @DisplayName("Streaming sink and eager write produce identical Parquet schema, ZSTD codec, and ARROW:schema metadata")
    void streamingAndEagerParityWithTemporalDecimalZstdAndArrowSchema() throws Exception {
        Schema schema = Schema.of(
                "id", Schema.LONG,
                "name", Schema.STRING,
                "active", Schema.BOOLEAN,
                "service_date", Schema.DATE,
                "updated_at", Schema.DATETIME,
                "ingested_at", Schema.INSTANT,
                "charge", Schema.DECIMAL
        );

        CupOfTea input = new CupOfTea(schema);
        for (int i = 1; i <= 6; i++) {
            Map<String, Object> row = new HashMap<>();
            row.put("id", (long) i);
            row.put("name", i % 2 == 0 ? null : "claim-" + i);
            row.put("active", i % 2 == 1);
            row.put("service_date", i % 3 == 0 ? null : LocalDate.of(2026, 3, i));
            row.put("updated_at", LocalDateTime.of(2026, 3, i, 10, 15, 30, 123_000_000));
            row.put("ingested_at", Instant.parse("2026-03-0" + i + "T10:15:30.123456Z"));
            row.put("charge", new BigDecimal(i + "00.25"));
            input.addRow(row);
        }

        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(Compression.ZSTD)
                .compressionLevel(3)
                .writerVersion(WriterVersion.PARQUET_2_0)
                .emitArrowSchema(true)
                .stringAsLargeUtf8(true)
                .decimalScale(2)
                .extraMetadata("pipeline.contract", "rcm-v1")
                .build();

        File sourceFile = tempDir.resolve("source_parity.parquet").toFile();
        File eagerFile = tempDir.resolve("eager_parity.parquet").toFile();
        File streamingFile = tempDir.resolve("streaming_parity.parquet").toFile();
        File sinkParquetFile = tempDir.resolve("sink_parquet_parity.parquet").toFile();
        File sinkToFile = tempDir.resolve("sink_to_parity.parquet").toFile();

        input.write().parquet(sourceFile, conf);
        input.write().parquet(eagerFile, conf);

        CupOfTea.scan()
                .batchSize(2)
                .parquet(sourceFile)
                .write()
                .parquet(streamingFile, conf);

        CupOfTea.scan()
                .batchSize(2)
                .parquet(sourceFile)
                .sinkParquet(sinkParquetFile, conf);

        CupOfTea.scan()
                .batchSize(2)
                .parquet(sourceFile)
                .sinkTo(new ParquetStreamingWriter(),
                        WriteOptions.builder().file(sinkToFile).option("configuration", conf).build());

        try (ParquetFileReader eagerReader = ParquetFileReader.open(new NioChannelInputFile(eagerFile));
             ParquetFileReader streamReader = ParquetFileReader.open(new NioChannelInputFile(streamingFile));
             ParquetFileReader sinkParquetReader = ParquetFileReader.open(new NioChannelInputFile(sinkParquetFile));
             ParquetFileReader sinkToReader = ParquetFileReader.open(new NioChannelInputFile(sinkToFile))) {

            ParquetMetadata eagerMeta = eagerReader.getFooter();
            MessageType eagerSchema = eagerMeta.getFileMetaData().getSchema();
            String eagerArrowSchema = eagerMeta.getFileMetaData().getKeyValueMetaData()
                    .get(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
            assertThat(eagerArrowSchema).isNotBlank();

            for (ParquetFileReader r : new ParquetFileReader[]{streamReader, sinkParquetReader, sinkToReader}) {
                ParquetMetadata meta = r.getFooter();
                assertThat(meta.getFileMetaData().getSchema()).isEqualTo(eagerSchema);
                assertThat(meta.getFileMetaData().getKeyValueMetaData().get(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY))
                        .isEqualTo(eagerArrowSchema);
                assertThat(meta.getFileMetaData().getKeyValueMetaData().get("pipeline.contract"))
                        .isEqualTo("rcm-v1");

                // 6 rows at batchSize=2 -> 3 row groups, all compressed with ZSTD
                assertThat(meta.getBlocks()).hasSize(3);
                for (BlockMetaData block : meta.getBlocks()) {
                    for (ColumnChunkMetaData col : block.getColumns()) {
                        assertThat(col.getCodec()).isEqualTo(CompressionCodecName.ZSTD);
                    }
                }
            }
        }

        CupOfTea roundTrip = CupOfTea.read().parquet(streamingFile);
        assertThat(roundTrip.size()).isEqualTo(6);
        assertThat(roundTrip.getRow(0).get("service_date")).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(roundTrip.getRow(0).get("updated_at")).isEqualTo(LocalDateTime.of(2026, 3, 1, 10, 15, 30, 123_000_000));
        assertThat(roundTrip.getRow(0).get("ingested_at")).isEqualTo(Instant.parse("2026-03-01T10:15:30.123456Z"));
        assertThat((BigDecimal) roundTrip.getRow(0).get("charge")).isEqualByComparingTo("100.25");
    }

    @Test
    @DisplayName("Streaming sink defaults remain backward-compatible (SNAPPY, no ARROW:schema) while preserving logical types")
    void streamingDefaultsBackwardCompatible() throws Exception {
        CupOfTea input = new CupOfTea(Schema.of("id", Schema.INT, "dt", Schema.DATE));
        input.addRow(Map.of("id", 1, "dt", LocalDate.of(2026, 1, 10)));

        File src = tempDir.resolve("default_src.parquet").toFile();
        File dst = tempDir.resolve("default_dst.parquet").toFile();
        input.write().parquet(src);

        CupOfTea.scan()
                .parquet(src)
                .sinkParquet(dst);

        try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(dst))) {
            ParquetMetadata meta = reader.getFooter();
            assertThat(meta.getFileMetaData().getSchema().getType("dt").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.dateType());
            assertThat(meta.getBlocks().get(0).getColumns().get(0).getCodec())
                    .isEqualTo(CompressionCodecName.SNAPPY);
            assertThat(meta.getFileMetaData().getKeyValueMetaData())
                    .doesNotContainKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
        }
    }

    @Test
    @DisplayName("Empty streaming sink with ParquetWriteConfiguration emits schema, ARROW:schema, and extraMetadata")
    void emptyStreamingSinkWithConfiguration() throws Exception {
        CupOfTea input = new CupOfTea(Schema.of("id", Schema.INT, "dt", Schema.DATE));
        input.addRow(Map.of("id", 1, "dt", LocalDate.of(2026, 1, 10)));

        File src = tempDir.resolve("empty_cfg_src.parquet").toFile();
        File dst = tempDir.resolve("empty_cfg_dst.parquet").toFile();
        input.write().parquet(src);

        ParquetWriteConfiguration conf = ParquetWriteConfiguration.builder()
                .compression(Compression.ZSTD)
                .emitArrowSchema(true)
                .extraMetadata("empty.ok", "true")
                .build();

        CupOfTea.scan()
                .parquet(src)
                .filter("id", v -> ((Number) v).intValue() > 999)
                .sinkParquet(dst, conf);

        try (ParquetFileReader reader = ParquetFileReader.open(new NioChannelInputFile(dst))) {
            ParquetMetadata meta = reader.getFooter();
            assertThat(meta.getFileMetaData().getSchema().getType("dt").asPrimitiveType().getLogicalTypeAnnotation())
                    .isEqualTo(LogicalTypeAnnotation.dateType());
            assertThat(meta.getFileMetaData().getKeyValueMetaData())
                    .containsKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY)
                    .containsEntry("empty.ok", "true");
        }
    }
}
