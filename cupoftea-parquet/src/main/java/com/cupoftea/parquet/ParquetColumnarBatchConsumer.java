package com.cupoftea.parquet;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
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

import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.ColumnarBatchConsumer;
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

    private ParquetFileWriter fileWriter;
    private MessageType parquetSchema;
    private List<Column> expectedHeaders;
    private Map<String, int[]> decimalPrecisionScale;
    private boolean finished = false;
    private boolean closed = false;

    private ParquetColumnarBatchConsumer(OutputFile outputFile, File localFile, ParquetWriteConfiguration config) {
        this.outputFile = Objects.requireNonNull(outputFile, "OutputFile cannot be null");
        this.localFile = localFile;
        this.config = config != null ? config : ParquetWriteConfiguration.defaults();
        this.props = ParquetExporter.buildParquetProperties(this.config);
        this.hadoopConf = ParquetExporter.buildHadoopConfiguration(this.config);
        this.codecName = this.config.getCompression().toParquetCodec();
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
        Objects.requireNonNull(file, "Target file cannot be null");
        return new ParquetColumnarBatchConsumer(new LocalOutputFile(file.toPath()), file, config);
    }

    /**
     * Opens a columnar Parquet sink writing to any Parquet {@link OutputFile}
     * with the given {@link ParquetWriteConfiguration}.
     */
    public static ParquetColumnarBatchConsumer open(OutputFile outputFile, ParquetWriteConfiguration config) {
        return new ParquetColumnarBatchConsumer(outputFile, null, config);
    }

    @Override
    public void accept(Schema schema, List<ColumnVector> columns, int rowCount) throws IOException {
        if (closed || finished) {
            throw new IllegalStateException("ParquetColumnarBatchConsumer is already closed or finished");
        }
        if (rowCount <= 0) {
            return;
        }
        if (columns == null) {
            throw new IllegalArgumentException("Column vectors cannot be null when rowCount > 0");
        }

        List<Column> headers = ParquetExporter.resolveEffectiveHeaders(schema, config);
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
        if (finished || closed) {
            return;
        }
        finished = true;
        if (fileWriter == null && config.getSchema() != null && !config.getSchema().isEmpty()) {
            List<Column> configuredHeaders = config.getSchema().getColumns();
            ensureOpen(configuredHeaders, null);
        }
        if (fileWriter != null) {
            Map<String, String> footerMetadata = ParquetExporter.buildFooterMetadata(
                    expectedHeaders, decimalPrecisionScale, config);
            fileWriter.end(footerMetadata);
            fileWriter.close();
            closed = true;
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        if (fileWriter != null) {
            if (!finished) {
                try {
                    Map<String, String> footerMetadata = ParquetExporter.buildFooterMetadata(
                            expectedHeaders, decimalPrecisionScale, config);
                    fileWriter.end(footerMetadata);
                } catch (Exception ignored) {
                }
            }
            fileWriter.close();
        }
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
