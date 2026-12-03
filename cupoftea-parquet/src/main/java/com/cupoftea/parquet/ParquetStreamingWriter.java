package com.cupoftea.parquet;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.apache.hadoop.conf.Configuration;
import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.schema.MessageType;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.StreamingFormatWriter;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Column;
import com.cupoftea.table.interfaces.IDataFrame;

/**
 * {@link StreamingFormatWriter} provider for chunked/streaming Parquet output.
 * Writes each incoming {@link CupOfTea} batch as a Parquet row group without
 * materializing the full dataset in memory, honoring the same {@link ParquetWriteConfiguration}
 * (logical types, compression codec, writer version, page/row-group sizing, and
 * {@code ARROW:schema} footer metadata) as eager {@link ParquetExporter}.
 */
public class ParquetStreamingWriter implements StreamingFormatWriter {

    @Override
    public String format() {
        return "parquet";
    }

    @Override
    public BatchSink open(WriteOptions options) {
        if (options == null) {
            throw new ExportException("WriteOptions cannot be null");
        }
        File file = options.getFile();
        if (file == null && options.getPath() != null) {
            file = new File(options.getPath());
        }
        if (file == null) {
            throw new ExportException("Target file or path must be provided");
        }

        ParquetWriteConfiguration config = ParquetWriteConfiguration.fromWriteOptions(options);
        return new ParquetBatchSink(file, config);
    }

    private static final class ParquetBatchSink implements BatchSink {

        private final File file;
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

        ParquetBatchSink(File file, ParquetWriteConfiguration config) {
            this.file = file;
            this.config = config != null ? config : ParquetWriteConfiguration.defaults();
            this.props = ParquetExporter.buildParquetProperties(this.config);
            this.hadoopConf = ParquetExporter.buildHadoopConfiguration(this.config);
            this.codecName = this.config.getCompression().toParquetCodec();
        }

        private void ensureOpen(IDataFrame sampleDf) throws IOException {
            if (fileWriter != null) {
                return;
            }
            if (file.getParentFile() != null && !file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            this.expectedHeaders = ParquetExporter.resolveEffectiveHeaders(sampleDf, config);
            this.decimalPrecisionScale = ParquetExporter.resolveDecimalPrecisionScale(sampleDf, expectedHeaders, config);
            this.parquetSchema = ParquetExporter.buildParquetSchema(expectedHeaders, sampleDf, decimalPrecisionScale);
            this.fileWriter = new ParquetFileWriter(
                    new LocalOutputFile(file.toPath()),
                    parquetSchema,
                    ParquetFileWriter.Mode.CREATE,
                    config.getRowGroupSize(),
                    ParquetWriter.MAX_PADDING_SIZE_DEFAULT,
                    null,
                    props
            );
            this.fileWriter.start();
        }

        @Override
        public void writeBatch(CupOfTea batch) throws IOException {
            if (closed || finished) {
                throw new IllegalStateException("ParquetBatchSink is already closed or finished");
            }
            if (batch == null || batch.size() == 0) {
                return;
            }

            IDataFrame df = batch.getDataFrame();
            ensureOpen(df);
            ParquetExporter.exportSingleRowGroup(
                    df,
                    expectedHeaders,
                    parquetSchema,
                    props,
                    hadoopConf,
                    codecName,
                    decimalPrecisionScale,
                    0,
                    batch.size(),
                    fileWriter
            );
        }

        @Override
        public void finish() throws IOException {
            if (finished || closed) {
                return;
            }
            finished = true;
            if (fileWriter == null && config.getSchema() != null && !config.getSchema().isEmpty()) {
                ensureOpen(null);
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
    }
}
