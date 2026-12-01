package com.cupoftea.parquet;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;

import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.io.LocalOutputFile;
import org.apache.parquet.schema.MessageType;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.StreamingFormatWriter;
import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Column;
import com.cupoftea.table.Schema;

/**
 * {@link StreamingFormatWriter} provider for chunked/streaming Parquet output.
 * Writes each incoming {@link CupOfTea} batch as a Parquet row group without
 * materializing the full dataset in memory.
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

        Object schemaObj = options.getOption("schema");
        Schema fallbackSchema = (schemaObj instanceof Schema s) ? s : null;
        return new ParquetBatchSink(file, fallbackSchema);
    }

    private static final class ParquetBatchSink implements BatchSink {

        private final File file;
        private final Schema fallbackSchema;
        private final ParquetProperties props = ParquetProperties.builder().build();

        private ParquetFileWriter fileWriter;
        private MessageType parquetSchema;
        private List<Column> expectedHeaders;
        private boolean finished = false;
        private boolean closed = false;

        ParquetBatchSink(File file, Schema fallbackSchema) {
            this.file = file;
            this.fallbackSchema = fallbackSchema;
        }

        private void ensureOpen(List<Column> headers) throws IOException {
            if (fileWriter != null) {
                return;
            }
            if (file.getParentFile() != null && !file.getParentFile().exists()) {
                file.getParentFile().mkdirs();
            }
            this.expectedHeaders = headers;
            this.parquetSchema = ParquetExporter.buildParquetSchema(headers);
            this.fileWriter = new ParquetFileWriter(
                    new LocalOutputFile(file.toPath()),
                    parquetSchema,
                    ParquetFileWriter.Mode.CREATE,
                    ParquetWriter.DEFAULT_BLOCK_SIZE,
                    ParquetWriter.MAX_PADDING_SIZE_DEFAULT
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

            List<Column> headers = batch.getHeaders();
            ensureOpen(headers);
            ParquetExporter.exportSingleRowGroup(
                    batch.getDataFrame(),
                    expectedHeaders,
                    parquetSchema,
                    props,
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
            if (fileWriter == null && fallbackSchema != null && fallbackSchema.size() > 0) {
                ensureOpen(fallbackSchema.getColumns());
            }
            if (fileWriter != null) {
                fileWriter.end(Collections.emptyMap());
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
                        fileWriter.end(Collections.emptyMap());
                    } catch (Exception ignored) {
                    }
                }
                fileWriter.close();
            }
        }
    }
}
