package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.example.data.Group;
import org.apache.parquet.example.data.simple.SimpleGroupFactory;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.example.ExampleParquetWriter;
import org.apache.parquet.hadoop.example.GroupWriteSupport;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.hadoop.metadata.ParquetMetadata;
import org.apache.parquet.io.LocalInputFile;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.schema.MessageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.parquet.ParquetWriteConfiguration.Compression;
import com.cupoftea.parquet.ParquetWriteConfiguration.WriterVersion;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataType;
import com.cupoftea.table.Row;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.ColumnVector;
import com.cupoftea.table.vector.DoubleColumnVector;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.ObjectColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

class ParquetColumnarExportTest {

    @TempDir
    Path tempDir;

    @Test
    void writesDateStringDoubleViaVectorPathWithoutSimpleGroup() throws IOException {
        File out = tempDir.resolve("vector_date_str_double.parquet").toFile();

        Schema schema = Schema.of(
                "trade_date", DataType.DATE,
                "ticker", DataType.STRING,
                "price", DataType.DOUBLE
        );

        ParquetWriteConfiguration config = ParquetWriteConfiguration.builder()
                .compression(Compression.ZSTD)
                .writerVersion(WriterVersion.PARQUET_2_0)
                .emitArrowSchema(true)
                .extraMetadata("source", "columnar-hook")
                .build();

        try (ParquetColumnarBatchConsumer sink = ParquetColumnarBatchConsumer.open(out, config)) {
            ObjectColumnVector d1 = new ObjectColumnVector("trade_date", LocalDate.class, 2, true);
            d1.appendObject(LocalDate.of(2026, 12, 1));
            d1.appendNull();
            StringColumnVector s1 = new StringColumnVector("ticker", 2, true);
            s1.appendString("TEA");
            s1.appendString("CUP");
            DoubleColumnVector p1 = new DoubleColumnVector("price", 2, true);
            p1.appendDouble(12.5);
            p1.appendDouble(99.25);
            sink.accept(schema, List.of(d1, s1, p1), 2);

            ObjectColumnVector d2 = new ObjectColumnVector("trade_date", LocalDate.class, 1, true);
            d2.appendObject(LocalDate.of(2026, 12, 2));
            StringColumnVector s2 = new StringColumnVector("ticker", 1, true);
            s2.appendNull();
            DoubleColumnVector p2 = new DoubleColumnVector("price", 1, true);
            p2.appendNull();
            sink.accept(schema, List.of(d2, s2, p2), 1);

            sink.finish();
        }

        CupOfTea loaded = CupOfTea.read().parquet(out);
        assertThat(loaded.size()).isEqualTo(3);
        assertThat(loaded.getColumnVector("trade_date").getObject(0)).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(loaded.getColumnVector("trade_date").isNull(1)).isTrue();
        assertThat(loaded.getColumnVector("trade_date").getObject(2)).isEqualTo(LocalDate.of(2026, 12, 2));

        assertThat(loaded.getColumnVector("ticker").getString(0)).isEqualTo("TEA");
        assertThat(loaded.getColumnVector("ticker").getString(1)).isEqualTo("CUP");
        assertThat(loaded.getColumnVector("ticker").isNull(2)).isTrue();

        assertThat(loaded.getColumnVector("price").getDouble(0)).isEqualTo(12.5);
        assertThat(loaded.getColumnVector("price").getDouble(1)).isEqualTo(99.25);
        assertThat(loaded.getColumnVector("price").isNull(2)).isTrue();

        try (ParquetFileReader reader = ParquetFileReader.open(new LocalInputFile(out.toPath()))) {
            ParquetMetadata meta = reader.getFooter();
            assertThat(meta.getBlocks()).hasSize(2);
            Map<String, String> kv = meta.getFileMetaData().getKeyValueMetaData();
            assertThat(kv).containsKey(ArrowSchemaMetadataWriter.ARROW_SCHEMA_KEY);
            assertThat(kv).containsEntry("source", "columnar-hook");
        }
    }

    @Test
    void customParquetFileWriterCanReuseVectorRowGroupEncoderWithConfig() throws IOException {
        File out = tempDir.resolve("custom_writer_reuse.parquet").toFile();

        Schema schema = Schema.of(
                "dt", DataType.DATE,
                "name", DataType.STRING,
                "score", DataType.DOUBLE
        );
        ObjectColumnVector dt = new ObjectColumnVector("dt", LocalDate.class, 2, false);
        dt.appendObject(LocalDate.of(2026, 5, 10));
        dt.appendObject(LocalDate.of(2026, 5, 11));
        StringColumnVector name = new StringColumnVector("name", 2, false);
        name.appendString("alice");
        name.appendString("bob");
        DoubleColumnVector score = new DoubleColumnVector("score", 2, false);
        score.appendDouble(95.0);
        score.appendDouble(88.5);

        ParquetWriteConfiguration config = ParquetWriteConfiguration.builder()
                .compression(Compression.SNAPPY)
                .schema(Schema.of("name", DataType.STRING, "score", DataType.DOUBLE))
                .build();

        List<Column> headers = ParquetExporter.resolveEffectiveHeaders(schema, config);
        List<ColumnVector> aligned = ParquetExporter.alignVectors(schema, List.of(dt, name, score), headers);
        MessageType parquetSchema = ParquetExporter.buildParquetSchemaFromVectors(headers, aligned, Map.of());

        try (ParquetFileWriter fw = new ParquetFileWriter(
                new LocalOutputFile(out.toPath()),
                parquetSchema,
                ParquetFileWriter.Mode.CREATE,
                config.getRowGroupSize(),
                ParquetWriter.MAX_PADDING_SIZE_DEFAULT,
                null,
                ParquetExporter.buildParquetProperties(config))) {
            fw.start();
            ParquetExporter.writeRowGroup(schema, List.of(dt, name, score), 2, parquetSchema, config, fw);
            fw.end(ParquetExporter.buildFooterMetadata(headers, Map.of(), config));
        }

        CupOfTea loaded = CupOfTea.read().parquet(out);
        assertThat(loaded.getColumnNames()).containsExactly("name", "score");
        assertThat(loaded.getColumnVector("name").getString(0)).isEqualTo("alice");
        assertThat(loaded.getColumnVector("score").getDouble(1)).isEqualTo(88.5);
    }

    @Test
    void dataframeConsumeColumnarAndBatchSinkWorkEndToEnd() throws IOException {
        File out = tempDir.resolve("consume_columnar.parquet").toFile();
        File outSink = tempDir.resolve("consume_batch_sink.parquet").toFile();

        IntColumnVector id = new IntColumnVector("id", 3, false);
        id.appendInt(1);
        id.appendInt(2);
        id.appendInt(3);
        StringColumnVector tag = new StringColumnVector("tag", 3, false);
        tag.appendString("x");
        tag.appendString("y");
        tag.appendString("z");

        CupOfTea df = CupOfTea.fromVectors(List.of(id, tag));

        try (ParquetColumnarBatchConsumer consumer = ParquetColumnarBatchConsumer.open(out)) {
            df.consumeColumnar(consumer);
            consumer.finish();
        }
        try (BatchSink sink = ParquetColumnarBatchConsumer.open(outSink).asBatchSink()) {
            sink.writeBatch(df);
            sink.writeBatch(df);
            sink.finish();
        }

        assertThat(CupOfTea.read().parquet(out).size()).isEqualTo(3);
        assertThat(CupOfTea.read().parquet(outSink).size()).isEqualTo(6);
    }

    @Test
    void wideSyntheticFrameVectorPathOutperformsRowWiseSimpleGroup() throws IOException {
        int numCols = 99; // 33 DATE + 33 STRING + 33 DOUBLE
        int numRows = 20_000;

        List<Column> cols = new ArrayList<>(numCols);
        List<ColumnVector> vectors = new ArrayList<>(numCols);
        LocalDate baseDate = LocalDate.of(2026, 1, 1);

        for (int c = 0; c < numCols; c++) {
            int kind = c % 3;
            String colName = "col_" + c;
            if (kind == 0) {
                cols.add(new Column(colName, LocalDate.class, false));
                ObjectColumnVector vec = new ObjectColumnVector(colName, LocalDate.class, numRows, false);
                for (int r = 0; r < numRows; r++) {
                    vec.appendObject(baseDate.plusDays(r % 365));
                }
                vectors.add(vec);
            } else if (kind == 1) {
                cols.add(new Column(colName, String.class, false));
                StringColumnVector vec = new StringColumnVector(colName, numRows, false);
                for (int r = 0; r < numRows; r++) {
                    vec.appendString("val_" + (r % 100));
                }
                vectors.add(vec);
            } else {
                cols.add(new Column(colName, Double.class, false));
                DoubleColumnVector vec = new DoubleColumnVector(colName, numRows, false);
                for (int r = 0; r < numRows; r++) {
                    vec.appendDouble(r * 0.25 + c);
                }
                vectors.add(vec);
            }
        }

        CupOfTea df = CupOfTea.fromVectors(vectors);
        Schema schema = new Schema(cols);

        // Warmup JIT briefly
        File warmupVec = tempDir.resolve("warmup_vec.parquet").toFile();
        try (ParquetColumnarBatchConsumer consumer = ParquetColumnarBatchConsumer.open(warmupVec)) {
            consumer.accept(schema, vectors, 1_000);
            consumer.finish();
        }

        // 1. Vector path
        File vecOut = tempDir.resolve("wide_vector.parquet").toFile();
        long t0 = System.nanoTime();
        try (ParquetColumnarBatchConsumer consumer = ParquetColumnarBatchConsumer.open(vecOut)) {
            df.consumeColumnar(consumer);
            consumer.finish();
        }
        long vectorMs = (System.nanoTime() - t0) / 1_000_000L;

        // 2. Row-wise SimpleGroup path (the anti-pattern issue #338 replaces)
        File groupOut = tempDir.resolve("wide_simplegroup.parquet").toFile();
        MessageType pqSchema = ParquetExporter.buildParquetSchemaFromVectors(cols, vectors, Map.of());
        Configuration hadoopConf = new Configuration();
        GroupWriteSupport.setSchema(pqSchema, hadoopConf);
        SimpleGroupFactory groupFactory = new SimpleGroupFactory(pqSchema);

        long t1 = System.nanoTime();
        try (ParquetWriter<Group> writer = ExampleParquetWriter.builder(new LocalOutputFile(groupOut.toPath()))
                .withConf(hadoopConf)
                .withCompressionCodec(CompressionCodecName.SNAPPY)
                .build()) {
            for (int r = 0; r < numRows; r++) {
                Row row = df.getRow(r);
                Group g = groupFactory.newGroup();
                for (int c = 0; c < numCols; c++) {
                    String name = cols.get(c).columnName();
                    Object val = row.get(name);
                    int kind = c % 3;
                    if (kind == 0) {
                        g.add(name, (int) ((LocalDate) val).toEpochDay());
                    } else if (kind == 1) {
                        g.add(name, (String) val);
                    } else {
                        g.add(name, ((Double) val).doubleValue());
                    }
                }
                writer.write(g);
            }
        }
        long simpleGroupMs = (System.nanoTime() - t1) / 1_000_000L;

        System.out.printf("[Issue #338 Wide Benchmark] %d cols x %d rows | vector=%d ms | SimpleGroup=%d ms | speedup=%.2fx%n",
                numCols, numRows, vectorMs, simpleGroupMs, (double) simpleGroupMs / Math.max(1L, vectorMs));

        assertThat(vecOut.length()).isGreaterThan(0L);
        assertThat(groupOut.length()).isGreaterThan(0L);
        assertThat(vectorMs).isLessThan(simpleGroupMs);
    }
}
