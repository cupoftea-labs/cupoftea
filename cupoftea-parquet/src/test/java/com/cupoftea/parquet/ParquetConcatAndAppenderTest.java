package com.cupoftea.parquet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.schema.LogicalTypeAnnotation;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.PrimitiveType.PrimitiveTypeName;
import org.apache.parquet.schema.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.SchemaMismatchException;
import com.cupoftea.table.vector.BooleanColumnVector;
import com.cupoftea.table.vector.DoubleColumnVector;
import com.cupoftea.table.vector.IntColumnVector;
import com.cupoftea.table.vector.LongColumnVector;
import com.cupoftea.table.vector.StringColumnVector;

class ParquetConcatAndAppenderTest {

    @TempDir
    Path tempDir;

    private static CupOfTea createTypedBatch(int startId, int count) {
        CupOfTea df = new CupOfTea();
        df.addColumn("id", Integer.class);
        df.addColumn("ts", Long.class);
        df.addColumn("score", Double.class);
        df.addColumn("active", Boolean.class);
        df.addColumn("label", String.class);

        IntColumnVector idVec = (IntColumnVector) df.getDataFrame().getColumnVector("id");
        LongColumnVector tsVec = (LongColumnVector) df.getDataFrame().getColumnVector("ts");
        DoubleColumnVector scoreVec = (DoubleColumnVector) df.getDataFrame().getColumnVector("score");
        BooleanColumnVector activeVec = (BooleanColumnVector) df.getDataFrame().getColumnVector("active");
        StringColumnVector labelVec = (StringColumnVector) df.getDataFrame().getColumnVector("label");

        for (int i = 0; i < count; i++) {
            int id = startId + i;
            idVec.appendInt(id);
            tsVec.appendLong(1_700_000_000_000L + id);
            if (id % 5 == 0) {
                scoreVec.appendNull();
            } else {
                scoreVec.appendDouble(id * 1.5);
            }
            activeVec.appendBoolean(id % 2 == 0);
            labelVec.appendString("row_" + id);
        }
        return df;
    }

    private Path writePart(String filename, CupOfTea df) {
        Path path = tempDir.resolve(filename);
        df.write().parquet(path.toFile());
        return path;
    }

    private Path writeEmptyPartWithSchema(String filename, MessageType schema) throws Exception {
        Path path = tempDir.resolve(filename);
        try (ParquetFileWriter writer = new ParquetFileWriter(
                new LocalOutputFile(path),
                schema,
                ParquetFileWriter.Mode.CREATE,
                ParquetWriter.DEFAULT_BLOCK_SIZE,
                ParquetWriter.MAX_PADDING_SIZE_DEFAULT)) {
            writer.start();
            writer.end(Collections.emptyMap());
        }
        return path;
    }

    private static MessageType readSchema(Path path) throws Exception {
        try (ParquetFileReader reader = ParquetFileReader.open(
                new NioChannelInputFile(path.toFile()),
                ParquetReadOptions.builder().build())) {
            return reader.getFileMetaData().getSchema();
        }
    }

    @Test
    @DisplayName("Should concat >=3 parts including an empty part via CupOfTea.parquet().concat()")
    void testConcatMultiplePartsIncludingEmpty() throws Exception {
        Path part1 = writePart("part1.parquet", createTypedBatch(0, 100));
        MessageType schema = readSchema(part1);
        Path emptyPart = writeEmptyPartWithSchema("part2_empty.parquet", schema);
        Path part3 = writePart("part3.parquet", createTypedBatch(100, 150));
        Path part4 = writePart("part4.parquet", createTypedBatch(250, 50));

        Path out = tempDir.resolve("annual.parquet");

        CupOfTea.parquet()
                .concat(List.of(part1, emptyPart, part3, part4))
                .option("configuration", new Object())
                .write(out);

        assertThat(out).exists();
        assertThat(readSchema(out).getFields()).isEqualTo(schema.getFields());

        CupOfTea result = CupOfTea.read().parquet(out.toFile());
        assertThat(result.size()).isEqualTo(300);
        assertThat(result.getColumnVector("id")).isInstanceOf(IntColumnVector.class);
        assertThat(result.getColumnVector("ts")).isInstanceOf(LongColumnVector.class);
        assertThat(result.getColumnVector("score")).isInstanceOf(DoubleColumnVector.class);
        assertThat(result.getColumnVector("active")).isInstanceOf(BooleanColumnVector.class);
        assertThat(result.getColumnVector("label")).isInstanceOf(StringColumnVector.class);

        assertThat(result.getRow(0).get("id")).isEqualTo(0);
        assertThat(result.getRow(0).get("label")).isEqualTo("row_0");
        assertThat(result.getRow(99).get("id")).isEqualTo(99);
        assertThat(result.getRow(100).get("id")).isEqualTo(100);
        assertThat(result.getRow(299).get("id")).isEqualTo(299);
        assertThat(result.getRow(299).get("label")).isEqualTo("row_299");
    }

    @Test
    @DisplayName("Should handle empty part first and all-empty parts cleanly")
    void testEmptyPartFirstAndAllEmpty() throws Exception {
        Path sample = writePart("sample.parquet", createTypedBatch(0, 10));
        MessageType schema = readSchema(sample);

        Path empty1 = writeEmptyPartWithSchema("empty1.parquet", schema);
        Path empty2 = writeEmptyPartWithSchema("empty2.parquet", schema);
        Path nonEmpty = writePart("non_empty.parquet", createTypedBatch(10, 25));

        Path outMixed = tempDir.resolve("mixed.parquet");
        try (ParquetAppender appender = ParquetAppender.open(outMixed)) {
            appender.appendParquetFile(empty1);
            appender.appendParquetFile(nonEmpty);
            assertThat(appender.getEmptyFilesSkipped()).isEqualTo(1);
            assertThat(appender.getFilesAppended()).isEqualTo(2);
            assertThat(appender.getTotalRowsAppended()).isEqualTo(25);
        }
        CupOfTea mixedDf = CupOfTea.read().parquet(outMixed.toFile());
        assertThat(mixedDf.size()).isEqualTo(25);

        Path outAllEmpty = tempDir.resolve("all_empty.parquet");
        CupOfTea.parquet().concat(empty1, empty2).write(outAllEmpty);
        assertThat(outAllEmpty).exists();
        assertThat(readSchema(outAllEmpty).getFields()).isEqualTo(schema.getFields());
        CupOfTea emptyDf = CupOfTea.read().parquet(outAllEmpty.toFile());
        assertThat(emptyDf.size()).isEqualTo(0);
    }

    @Test
    @DisplayName("Should support ParquetAppender with appendParquetFile and appendBatch")
    void testParquetAppenderWithFilesAndBatches() {
        Path part1 = writePart("p1.parquet", createTypedBatch(0, 50));
        CupOfTea batch2 = createTypedBatch(50, 75);
        Path part3 = writePart("p3.parquet", createTypedBatch(125, 25));
        Path out = tempDir.resolve("appended.parquet");

        try (ParquetAppender appender = ParquetAppender.open(out)) {
            appender.appendParquetFile(part1);
            appender.appendBatch(batch2);
            appender.appendParquetFile(part3);
            assertThat(appender.getTotalRowsAppended()).isEqualTo(150);
        }

        CupOfTea result = CupOfTea.read().parquet(out.toFile());
        assertThat(result.size()).isEqualTo(150);
        assertThat(result.getRow(0).get("id")).isEqualTo(0);
        assertThat(result.getRow(50).get("id")).isEqualTo(50);
        assertThat(result.getRow(149).get("id")).isEqualTo(149);
    }

    @Test
    @DisplayName("Should fail fast with SchemaMismatchException naming file and field on column name/order mismatch")
    void testSchemaMismatchColumnName() {
        Path part1 = writePart("base.parquet", createTypedBatch(0, 10));

        CupOfTea diffName = new CupOfTea();
        diffName.addColumn("id", Integer.class);
        diffName.addColumn("timestamp_renamed", Long.class);
        diffName.addColumn("score", Double.class);
        diffName.addColumn("active", Boolean.class);
        diffName.addColumn("label", String.class);
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1);
        row.put("timestamp_renamed", 10L);
        row.put("score", 1.0);
        row.put("active", true);
        row.put("label", "x");
        diffName.addRow(row);
        Path badPart = writePart("bad_name.parquet", diffName);

        Path out = tempDir.resolve("fail_name.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet().concat(part1, badPart).write(out))
                .isInstanceOf(SchemaMismatchException.class)
                .hasMessageContaining("bad_name.parquet")
                .hasMessageContaining("ts");
    }

    @Test
    @DisplayName("Should fail fast with SchemaMismatchException naming file and field on type mismatch")
    void testSchemaMismatchColumnType() {
        Path part1 = writePart("base.parquet", createTypedBatch(0, 10));

        CupOfTea diffType = new CupOfTea();
        diffType.addColumn("id", Long.class); // INT64 instead of INT32
        diffType.addColumn("ts", Long.class);
        diffType.addColumn("score", Double.class);
        diffType.addColumn("active", Boolean.class);
        diffType.addColumn("label", String.class);
        Map<String, Object> row = new HashMap<>();
        row.put("id", 1L);
        row.put("ts", 10L);
        row.put("score", 1.0);
        row.put("active", true);
        row.put("label", "x");
        diffType.addRow(row);
        Path badPart = writePart("bad_type.parquet", diffType);

        Path out = tempDir.resolve("fail_type.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet().concat(part1, badPart).write(out))
                .isInstanceOf(SchemaMismatchException.class)
                .hasMessageContaining("bad_type.parquet")
                .hasMessageContaining("id");
    }

    @Test
    @DisplayName("Should fail fast with SchemaMismatchException on nullability (REQUIRED vs OPTIONAL) mismatch")
    void testSchemaMismatchNullability() throws Exception {
        MessageType optionalSchema = Types.buildMessage()
                .optional(PrimitiveTypeName.INT32).named("id")
                .optional(PrimitiveTypeName.BINARY).as(LogicalTypeAnnotation.stringType()).named("label")
                .named("DataFrame");

        MessageType requiredSchema = Types.buildMessage()
                .required(PrimitiveTypeName.INT32).named("id")
                .optional(PrimitiveTypeName.BINARY).as(LogicalTypeAnnotation.stringType()).named("label")
                .named("DataFrame");

        Path part1 = writeEmptyPartWithSchema("opt.parquet", optionalSchema);
        Path badPart = writeEmptyPartWithSchema("req_nullability.parquet", requiredSchema);
        Path out = tempDir.resolve("fail_nullability.parquet");

        assertThatThrownBy(() -> CupOfTea.parquet().concat(part1, badPart).write(out))
                .isInstanceOf(SchemaMismatchException.class)
                .hasMessageContaining("req_nullability.parquet")
                .hasMessageContaining("id");
    }

    @Test
    @DisplayName("Should fail fast with SchemaMismatchException on extra or missing columns")
    void testSchemaMismatchExtraColumn() {
        Path part1 = writePart("base.parquet", createTypedBatch(0, 5));

        CupOfTea extraCol = createTypedBatch(5, 5);
        extraCol.addColumn("extra_col", String.class);
        Path badPart = writePart("extra_col.parquet", extraCol);

        Path out = tempDir.resolve("fail_extra.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet().concat(part1, badPart).write(out))
                .isInstanceOf(SchemaMismatchException.class)
                .hasMessageContaining("extra_col.parquet")
                .hasMessageContaining("extra_col");
    }

    @Test
    @DisplayName("Should fail fast on invalid inputs (empty list, missing part, output equals input)")
    void testInvalidInputs() {
        Path out = tempDir.resolve("out.parquet");

        assertThatThrownBy(() -> CupOfTea.parquet().concat(Collections.emptyList()).write(out))
                .isInstanceOf(ExportException.class);

        Path missing = tempDir.resolve("does_not_exist.parquet");
        assertThatThrownBy(() -> CupOfTea.parquet().concat(missing).write(out))
                .isInstanceOf(ExportException.class)
                .hasMessageContaining("does_not_exist.parquet");

        Path part1 = writePart("same.parquet", createTypedBatch(0, 5));
        assertThatThrownBy(() -> CupOfTea.parquet().concat(part1).write(part1))
                .isInstanceOf(ExportException.class)
                .hasMessageContaining("same.parquet");
    }

    @Test
    @DisplayName("Should stream-concat 10 parts (100,000 rows) with bounded memory")
    void testLargeMultiPartStreamingConcat() {
        int numParts = 10;
        int rowsPerPart = 10_000;
        List<Path> parts = new java.util.ArrayList<>(numParts);
        for (int i = 0; i < numParts; i++) {
            parts.add(writePart("shard_" + i + ".parquet", createTypedBatch(i * rowsPerPart, rowsPerPart)));
        }

        Path out = tempDir.resolve("annual_100k.parquet");
        CupOfTea.parquet().concat(parts, out);

        CupOfTea result = CupOfTea.scan().parquet(out.toFile()).select("id", "label").collect();
        assertThat(result.size()).isEqualTo(numParts * rowsPerPart);
        assertThat(result.getRow(0).get("id")).isEqualTo(0);
        assertThat(result.getRow(numParts * rowsPerPart - 1).get("id")).isEqualTo(numParts * rowsPerPart - 1);
    }
}
