package com.cupoftea.parquet;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.apache.parquet.ParquetReadOptions;
import org.apache.parquet.bytes.DirectByteBufferAllocator;
import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.ParquetFileReader;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.metadata.BlockMetaData;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.io.SeekableInputStream;
import org.apache.parquet.schema.GroupType;
import org.apache.parquet.schema.MessageType;
import org.apache.parquet.schema.PrimitiveType;
import org.apache.parquet.schema.Type;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exceptions.SchemaMismatchException;
import com.cupoftea.exporters.ParquetExporter;

/**
 * Streaming Parquet file appender that concatenates multiple Parquet part files (or in-memory
 * {@link CupOfTea} batches) into a single output Parquet file without full in-memory rewrite.
 *
 * <p><strong>Performance &amp; Memory Bound:</strong> For pre-typed Parquet part files with matching
 * schemas, {@link #appendParquetFile(File)} transfers raw compressed column chunks directly from each
 * part's {@link SeekableInputStream} into the output {@link ParquetFileWriter} via
 * {@link ParquetFileWriter#appendRowGroups(SeekableInputStream, List, boolean)}, avoiding cell-level
 * decompression, logical re-casting, and Java object boxing. Peak heap usage stays bounded by
 * {@code O(column-chunk copy buffer + single file footer metadata)}, independent of total row count
 * or the number of appended part files.</p>
 *
 * <pre>{@code
 * try (ParquetAppender appender = ParquetAppender.open(outputPath)) {
 *     for (Path part : partPaths) {
 *         appender.appendParquetFile(part);
 *     }
 * }
 * }</pre>
 */
public final class ParquetAppender implements AutoCloseable {

    private final File outputFile;
    private final long rowGroupSize;
    private final int maxPaddingSize;

    private MessageType schema;
    private ParquetFileWriter fileWriter;
    private boolean closed;
    private long totalRowsAppended;
    private int filesAppended;
    private int emptyFilesSkipped;

    private ParquetAppender(File outputFile, MessageType schema, long rowGroupSize, int maxPaddingSize) {
        if (outputFile == null) {
            throw new ExportException("Output file cannot be null");
        }
        this.outputFile = outputFile;
        this.schema = schema;
        this.rowGroupSize = rowGroupSize;
        this.maxPaddingSize = maxPaddingSize;
        if (schema != null) {
            initWriter(schema);
        }
    }

    /**
     * Opens a {@link ParquetAppender} targeting {@code output}, inferring the Parquet schema
     * from the first appended part file or batch.
     */
    public static ParquetAppender open(Path output) {
        if (output == null) {
            throw new ExportException("Output path cannot be null");
        }
        return open(output.toFile());
    }

    /**
     * Opens a {@link ParquetAppender} targeting {@code output}, inferring the Parquet schema
     * from the first appended part file or batch.
     */
    public static ParquetAppender open(File output) {
        return open(output, null);
    }

    /**
     * Opens a {@link ParquetAppender} targeting {@code output} with an explicit expected {@link MessageType} schema.
     */
    public static ParquetAppender open(Path output, MessageType schema) {
        if (output == null) {
            throw new ExportException("Output path cannot be null");
        }
        return open(output.toFile(), schema);
    }

    /**
     * Opens a {@link ParquetAppender} targeting {@code output} with an explicit expected {@link MessageType} schema.
     */
    public static ParquetAppender open(File output, MessageType schema) {
        return open(output, schema, ParquetWriter.DEFAULT_BLOCK_SIZE, ParquetWriter.MAX_PADDING_SIZE_DEFAULT);
    }

    /**
     * Opens a {@link ParquetAppender} with explicit schema and Parquet block/padding parameters.
     */
    public static ParquetAppender open(Path output, MessageType schema, long rowGroupSize, int maxPaddingSize) {
        if (output == null) {
            throw new ExportException("Output path cannot be null");
        }
        return open(output.toFile(), schema, rowGroupSize, maxPaddingSize);
    }

    /**
     * Opens a {@link ParquetAppender} with explicit schema and Parquet block/padding parameters.
     */
    public static ParquetAppender open(File output, MessageType schema, long rowGroupSize, int maxPaddingSize) {
        return new ParquetAppender(output, schema, rowGroupSize, maxPaddingSize);
    }

    /**
     * Appends all row groups from the given Parquet part file without decompressing or re-casting cells.
     * Empty part files (0 rows with a valid matching schema) are validated and cleanly skipped.
     *
     * @param part path to the input Parquet part file
     */
    public void appendParquetFile(Path part) {
        if (part == null) {
            throw new ExportException("Parquet part path cannot be null");
        }
        appendParquetFile(part.toFile());
    }

    /**
     * Appends all row groups from the given Parquet part file without decompressing or re-casting cells.
     * Empty part files (0 rows with a valid matching schema) are validated and cleanly skipped.
     *
     * @param part input Parquet part file
     */
    public void appendParquetFile(File part) {
        ensureOpen();
        if (part == null) {
            throw new ExportException("Parquet part file cannot be null");
        }
        if (!part.exists() || !part.isFile()) {
            throw new ExportException("Parquet part file does not exist: " + part.getPath());
        }
        if (isSameFile(part, outputFile)) {
            throw new ExportException("Output Parquet file cannot be the same as input part file: " + part.getPath());
        }

        NioChannelInputFile inputFile = new NioChannelInputFile(part);
        ParquetReadOptions readOptions = ParquetReadOptions.builder()
                .withAllocator(DirectByteBufferAllocator.getInstance())
                .build();

        try (ParquetFileReader reader = ParquetFileReader.open(inputFile, readOptions)) {
            MessageType partSchema = reader.getFileMetaData().getSchema();
            if (this.schema == null) {
                initWriter(partSchema);
            } else {
                validateSchemaCompatibility(this.schema, partSchema, part);
            }

            List<BlockMetaData> allBlocks = reader.getFooter().getBlocks();
            List<BlockMetaData> nonEmptyBlocks = new ArrayList<>(allBlocks.size());
            long partRows = 0L;
            for (BlockMetaData block : allBlocks) {
                if (block.getRowCount() > 0) {
                    nonEmptyBlocks.add(block);
                    partRows += block.getRowCount();
                }
            }

            if (nonEmptyBlocks.isEmpty()) {
                emptyFilesSkipped++;
                filesAppended++;
                return;
            }

            try (SeekableInputStream stream = inputFile.newStream()) {
                fileWriter.appendRowGroups(stream, nonEmptyBlocks, false);
            }
            totalRowsAppended += partRows;
            filesAppended++;
        } catch (SchemaMismatchException | ExportException e) {
            throw e;
        } catch (IOException e) {
            throw new ExportException("Failed to append Parquet part file: " + part.getPath(), e);
        }
    }

    /**
     * Appends an in-memory {@link CupOfTea} DataFrame batch as one or more row groups.
     *
     * @param batch DataFrame batch whose schema must match the appender's schema
     */
    public void appendBatch(CupOfTea batch) {
        ensureOpen();
        if (batch == null) {
            throw new ExportException("Batch cannot be null");
        }
        MessageType batchSchema = ParquetExporter.buildSchema(batch.getHeaders());
        if (this.schema == null) {
            initWriter(batchSchema);
        } else {
            validateSchemaCompatibility(this.schema, batchSchema, new File("<in-memory-batch>"));
        }

        int rowCount = batch.size();
        if (rowCount == 0) {
            emptyFilesSkipped++;
            return;
        }

        try {
            ParquetProperties props = ParquetProperties.builder().build();
            ParquetExporter.writeRowGroups(batch.getDataFrame(), batch.getHeaders(), this.schema, props, fileWriter);
            totalRowsAppended += rowCount;
        } catch (IOException e) {
            throw new ExportException("Failed to append DataFrame batch to Parquet file: " + outputFile.getPath(), e);
        }
    }

    public MessageType getSchema() {
        return schema;
    }

    public long getTotalRowsAppended() {
        return totalRowsAppended;
    }

    public int getFilesAppended() {
        return filesAppended;
    }

    public int getEmptyFilesSkipped() {
        return emptyFilesSkipped;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (fileWriter != null) {
            try {
                fileWriter.end(Collections.emptyMap());
            } catch (IOException e) {
                throw new ExportException("Failed to finalize Parquet file: " + outputFile.getPath(), e);
            } finally {
                try {
                    fileWriter.close();
                } catch (IOException ignored) {
                }
                fileWriter = null;
            }
        }
    }

    /**
     * Aborts the append operation without writing a Parquet footer, closing the underlying writer
     * and deleting the incomplete output file unless {@code keepPartialOnFailure} is {@code true}.
     * Idempotent with {@link #close()}.
     */
    public void abort(boolean keepPartialOnFailure) {
        if (closed) {
            return;
        }
        closed = true;
        if (fileWriter != null) {
            try {
                fileWriter.close();
            } catch (IOException ignored) {
            } finally {
                fileWriter = null;
            }
        }
        if (!keepPartialOnFailure) {
            try {
                Files.deleteIfExists(outputFile.toPath());
            } catch (IOException ignored) {
            }
        }
    }

    private void initWriter(MessageType targetSchema) {
        try {
            File parent = outputFile.getAbsoluteFile().getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            this.schema = targetSchema;
            this.fileWriter = new ParquetFileWriter(
                    new LocalOutputFile(outputFile.toPath()),
                    targetSchema,
                    ParquetFileWriter.Mode.OVERWRITE,
                    rowGroupSize,
                    maxPaddingSize
            );
            this.fileWriter.start();
        } catch (IOException e) {
            throw new ExportException("Failed to open Parquet output file for append: " + outputFile.getPath(), e);
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new ExportException("ParquetAppender is already closed for file: " + outputFile.getPath());
        }
    }

    private static boolean isSameFile(File a, File b) {
        try {
            return a.getCanonicalFile().equals(b.getCanonicalFile());
        } catch (IOException e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    /**
     * Validates that {@code actual} has identical fields (count, names, order, types, logical types,
     * and nullability/repetition) as {@code expected}, failing fast with an explicit
     * {@link SchemaMismatchException} naming both the file and the offending field.
     */
    static void validateSchemaCompatibility(MessageType expected, MessageType actual, File partFile) {
        String fileName = partFile.getPath();
        int expectedCount = expected.getFieldCount();
        int actualCount = actual.getFieldCount();
        int minCount = Math.min(expectedCount, actualCount);

        for (int i = 0; i < minCount; i++) {
            Type expectedField = expected.getType(i);
            Type actualField = actual.getType(i);
            validateFieldType(expectedField, actualField, fileName, i, expectedField.getName());
        }

        if (expectedCount != actualCount) {
            if (actualCount < expectedCount) {
                String missingField = expected.getType(actualCount).getName();
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + missingField +
                        "': expected " + expectedCount + " columns, but found " + actualCount);
            } else {
                String extraField = actual.getType(expectedCount).getName();
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + extraField +
                        "': expected " + expectedCount + " columns, but found " + actualCount);
            }
        }
    }

    private static void validateFieldType(Type expected, Type actual, String fileName, int index, String fieldPath) {
        if (!expected.getName().equals(actual.getName())) {
            throw new SchemaMismatchException(
                    "Schema mismatch in file '" + fileName + "' at column index " + index +
                    " (field '" + fieldPath + "'): expected '" + expected.getName() +
                    "' but found '" + actual.getName() + "'");
        }

        if (expected.getRepetition() != actual.getRepetition()) {
            throw new SchemaMismatchException(
                    "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                    "': expected repetition/nullability " + expected.getRepetition() +
                    " but found " + actual.getRepetition());
        }

        if (expected.isPrimitive() != actual.isPrimitive()) {
            throw new SchemaMismatchException(
                    "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                    "': expected " + (expected.isPrimitive() ? "primitive" : "group") +
                    " type but found " + (actual.isPrimitive() ? "primitive" : "group"));
        }

        if (expected.isPrimitive()) {
            PrimitiveType expPrim = expected.asPrimitiveType();
            PrimitiveType actPrim = actual.asPrimitiveType();
            if (expPrim.getPrimitiveTypeName() != actPrim.getPrimitiveTypeName()) {
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                        "': expected physical type " + expPrim.getPrimitiveTypeName() +
                        " but found " + actPrim.getPrimitiveTypeName());
            }
            if (!Objects.equals(expPrim.getLogicalTypeAnnotation(), actPrim.getLogicalTypeAnnotation())) {
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                        "': expected logical type " + expPrim.getLogicalTypeAnnotation() +
                        " but found " + actPrim.getLogicalTypeAnnotation());
            }
            if (expPrim.getPrimitiveTypeName() == PrimitiveType.PrimitiveTypeName.FIXED_LEN_BYTE_ARRAY
                    && expPrim.getTypeLength() != actPrim.getTypeLength()) {
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                        "': expected fixed length " + expPrim.getTypeLength() +
                        " but found " + actPrim.getTypeLength());
            }
        } else {
            GroupType expGroup = expected.asGroupType();
            GroupType actGroup = actual.asGroupType();
            if (!Objects.equals(expGroup.getLogicalTypeAnnotation(), actGroup.getLogicalTypeAnnotation())) {
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + fieldPath +
                        "': expected logical type " + expGroup.getLogicalTypeAnnotation() +
                        " but found " + actGroup.getLogicalTypeAnnotation());
            }
            int expCount = expGroup.getFieldCount();
            int actCount = actGroup.getFieldCount();
            int minCount = Math.min(expCount, actCount);
            for (int i = 0; i < minCount; i++) {
                Type expChild = expGroup.getType(i);
                Type actChild = actGroup.getType(i);
                validateFieldType(expChild, actChild, fileName, i, fieldPath + "." + expChild.getName());
            }
            if (expCount != actCount) {
                String diffChild = expCount > actCount
                        ? expGroup.getType(actCount).getName()
                        : actGroup.getType(expCount).getName();
                throw new SchemaMismatchException(
                        "Schema mismatch in file '" + fileName + "' for field '" + fieldPath + "." + diffChild +
                        "': expected " + expCount + " nested fields, but found " + actCount);
            }
        }
    }
}
