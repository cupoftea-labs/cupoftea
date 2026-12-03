package com.cupoftea.parquet;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.io.OutputFile;
import org.apache.parquet.schema.MessageType;
import org.jetbrains.annotations.ApiStatus;

import com.cupoftea.exceptions.StreamingWriteException;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.ColumnarBatchConsumer;
import com.cupoftea.spi.ProgressListener;
import com.cupoftea.spi.WriteProgress;
import com.cupoftea.table.Column;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.ColumnVector;

/**
 * Columnar Parquet sink implementing {@link ColumnarBatchConsumer} that writes
 * {@link ColumnVector} batches directly to Parquet column pages via
 * {@link ParquetExporter#writeRowGroup} without per-row {@code Group} or {@code Row} allocations.
 *
 * <p>Honors {@link ParquetWriteConfiguration} (compression, writer version, logical types,
 * page/row-group sizing, {@code ARROW:schema} footer metadata, and explicit {@link Schema} projection).</p>
 */
@ApiStatus.Experimental
public final class ParquetColumnarBatchConsumer implements ColumnarBatchConsumer, Closeable {

    private final OutputFile outputFile;
    private final File localFile;
    private final ParquetWriteConfiguration config;
    private final ParquetProperties props;
    private final Configuration hadoopConf;
    private final CompressionCodecName codecName;
    private final ProgressListener progressListener;
    private final int progressIntervalBatches;
    private final boolean keepPartialOnFailure;

    private ParquetFileWriter fileWriter;
    private MessageType parquetSchema;
    private List<Column> expectedHeaders;
    private Map<String, int[]> decimalPrecisionScale;
    private long rowsWritten = 0L;
    private long batchesWritten = 0L;
    private boolean finished = false;
    private boolean closed = false;
    private boolean failed = false;

    private ParquetColumnarBatchConsumer(
            OutputFile outputFile,
            File localFile,
            ParquetWriteConfiguration config,
            ProgressListener progressListener,
            int progressIntervalBatches,
            boolean keepPartialOnFailure) {
        this.outputFile = Objects.requireNonNull(outputFile, "OutputFile cannot be null");
        this.localFile = localFile;
        this.config = config != null ? config : ParquetWriteConfiguration.defaults();
        this.props = ParquetExporter.buildParquetProperties(this.config);
        this.hadoopConf = ParquetExporter.buildHadoopConfiguration(this.config);
        this.codecName = this.config.getCompression().toParquetCodec();
        this.progressListener = progressListener;
        this.progressIntervalBatches = Math.max(1, progressIntervalBatches);
        this.keepPartialOnFailure = keepPartialOnFailure;
    }

    /**
     * Opens a columnar Parquet sink writing to {@code file} with default configuration.
     */
    public static ParquetColumnarBatchConsumer open(File file) {
        return open(file, ParquetWriteConfiguration.defaults());
    }

    /**
     * Opens a columnar Parquet sink writing to {@code file} with the given {@link ParquetWriteConfiguration}.
     */
    public static ParquetColumnarBatchConsumer open(File file, ParquetWriteConfiguration config) {
        return open(file, config, null, 1, false);
    }

    /**
     * Opens a columnar Parquet sink writing to {@code file} with configuration, progress listener,
     * and failure cleanup policy.
     */
    public static ParquetColumnarBatchConsumer open(
            File file,
            ParquetWriteConfiguration config,
            ProgressListener progressListener,
            int progressIntervalBatches,
            boolean keepPartialOnFailure) {
        Objects.requireNonNull(file, "Target file cannot be null");
        return new ParquetColumnarBatchConsumer(
                new LocalOutputFile(file.toPath()),
                file,
                config,
                progressListener,
                progressIntervalBatches,
                keepPartialOnFailure);
    }

    /**
     * Opens a columnar Parquet sink writing to any Parquet {@link OutputFile}
     * with the given {@link ParquetWriteConfiguration}.
     */
    public static ParquetColumnarBatchConsumer open(OutputFile outputFile, ParquetWriteConfiguration config) {
        return open(outputFile, config, null, 1, false);
    }

    /**
     * Opens a columnar Parquet sink writing to any Parquet {@link OutputFile}
     * with configuration, progress listener, and failure cleanup policy.
     */
    public static ParquetColumnarBatchConsumer open(
            OutputFile outputFile,
            ParquetWriteConfiguration config,
            ProgressListener progressListener,
            int progressIntervalBatches,
            boolean keepPartialOnFailure) {
        return new ParquetColumnarBatchConsumer(
                outputFile,
                null,
                config,
                progressListener,
                progressIntervalBatches,
                keepPartialOnFailure);
    }

    @Override
    public void accept(Schema schema, List<ColumnVector> columns, int rowCount) throws IOException {
        if (closed || finished || failed) {
            throw new IllegalStateException("ParquetColumnarBatchConsumer is already closed, finished, or failed");
        }
        if (rowCount <= 0) {
            return;
        }
        if (columns == null) {
            throw new IllegalArgumentException("Column vectors cannot be null when rowCount > 0");
        }

        try {
            List<Column> headers = fileWriter != null
                    ? expectedHeaders
                    : ParquetExporter.resolveEffectiveHeaders(schema, config);
            List<ColumnVector> aligned = ParquetExporter.alignVectors(schema, columns, headers);
            ensureOpen(headers, aligned);

            ParquetExporter.writeRowGroup(
                    expectedHeaders,
                    aligned,
                    0,
                    rowCount,
                    parquetSchema,
                    props,
                    hadoopConf,
                    codecName,
                    decimalPrecisionScale,
                    fileWriter
            );
            rowsWritten += rowCount;
            batchesWritten++;
            if (progressListener != null && batchesWritten % progressIntervalBatches == 0) {
                progressListener.onProgress(new WriteProgress(
                        rowsWritten, batchesWritten, estimateBytes(), 0, false));
            }
        } catch (IOException e) {
            throw handleFailure(e);
        } catch (RuntimeException | Error t) {
            cleanupAfterFailure(t);
            throw t;
        }
    }

    @Override
    public BatchSink asBatchSink() {
        return new BatchSink() {
            @Override
            public void writeBatch(com.cupoftea.CupOfTea batch) throws IOException {
                if (batch == null || batch.size() == 0) {
                    return;
                }
                batch.consumeColumnar(ParquetColumnarBatchConsumer.this);
            }

            @Override
            public void finish() throws IOException {
                ParquetColumnarBatchConsumer.this.finish();
            }

            @Override
            public void close() throws IOException {
                ParquetColumnarBatchConsumer.this.close();
            }
        };
    }

    /**
     * Finalizes the Parquet file footer (including {@code ARROW:schema} and extra metadata)
     * and closes the underlying writer.
     */
    public void finish() throws IOException {
        if (finished || closed || failed) {
            return;
        }
        try {
            if (fileWriter == null && config.getSchema() != null && !config.getSchema().isEmpty()) {
                List<Column> configuredHeaders = config.getSchema().getColumns();
                ensureOpen(configuredHeaders, null);
            }
            if (fileWriter != null) {
                Map<String, String> footerMetadata = ParquetExporter.buildFooterMetadata(
                        expectedHeaders, decimalPrecisionScale, config);
                fileWriter.end(footerMetadata);
                fileWriter.close();
                fileWriter = null;
                closed = true;
            }
            finished = true;
            if (progressListener != null) {
                progressListener.onProgress(new WriteProgress(
                        rowsWritten, batchesWritten, estimateBytes(), 0, true));
            }
        } catch (IOException e) {
            throw handleFailure(e);
        } catch (RuntimeException | Error t) {
            cleanupAfterFailure(t);
            throw t;
        }
    }

    /**
     * Closes this sink idempotently. If {@link #finish()} was not completed successfully,
     * the underlying writer is closed without writing a Parquet footer and the incomplete local
     * file is deleted unless {@code keepPartialOnFailure} is {@code true}.
     */
    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        if (!finished) {
            cleanupIncompleteOutput(null);
            return;
        }
        if (fileWriter != null) {
            try {
                fileWriter.close();
            } finally {
                fileWriter = null;
            }
        }
    }

    /**
     * Returns the number of rows written and flushed to row groups so far.
     */
    public long getRowsWritten() {
        return rowsWritten;
    }

    /**
     * Returns the number of non-empty batches written so far.
     */
    public long getBatchesWritten() {
        return batchesWritten;
    }

    private IOException handleFailure(IOException cause) {
        cleanupAfterFailure(cause);
        if (cause instanceof StreamingWriteException swe) {
            return swe;
        }
        return new StreamingWriteException(
                "Streaming Parquet write failed after " + rowsWritten + " rows (" + batchesWritten + " batches): " + cause.getMessage(),
                cause,
                rowsWritten,
                batchesWritten);
    }

    private void cleanupAfterFailure(Throwable primary) {
        failed = true;
        closed = true;
        cleanupIncompleteOutput(primary);
    }

    private void cleanupIncompleteOutput(Throwable primary) {
        if (fileWriter != null) {
            try {
                fileWriter.close();
            } catch (Exception closeEx) {
                if (primary != null) {
                    primary.addSuppressed(closeEx);
                }
            } finally {
                fileWriter = null;
            }
        }
        if (!keepPartialOnFailure && localFile != null) {
            try {
                Files.deleteIfExists(localFile.toPath());
            } catch (IOException deleteEx) {
                if (primary != null) {
                    primary.addSuppressed(deleteEx);
                }
            }
        }
    }

    private long estimateBytes() {
        if (localFile != null && localFile.exists()) {
            return localFile.length();
        }
        if (fileWriter != null) {
            try {
                return fileWriter.getPos();
            } catch (IOException ignored) {
                return -1L;
            }
        }
        return -1L;
    }

    private void ensureOpen(List<Column> headers, List<ColumnVector> vectors) throws IOException {
        if (fileWriter != null) {
            return;
        }
        if (localFile != null && localFile.getParentFile() != null && !localFile.getParentFile().exists()) {
            localFile.getParentFile().mkdirs();
        }
        this.expectedHeaders = headers;
        this.decimalPrecisionScale = ParquetExporter.resolveDecimalPrecisionScale(headers, vectors, config);
        this.parquetSchema = ParquetExporter.buildParquetSchemaFromVectors(expectedHeaders, vectors, decimalPrecisionScale);
        this.fileWriter = new ParquetFileWriter(
                outputFile,
                parquetSchema,
                ParquetFileWriter.Mode.CREATE,
                config.getRowGroupSize(),
                ParquetWriter.MAX_PADDING_SIZE_DEFAULT,
                null,
                props
        );
        this.fileWriter.start();
    }
}
