package com.cupoftea.parquet;

import java.io.File;
import java.io.IOException;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ExportException;
import com.cupoftea.exporters.ParquetExporter;
import com.cupoftea.spi.BatchSink;
import com.cupoftea.spi.StreamingFormatWriter;
import com.cupoftea.spi.WriteOptions;

/**
 * {@link StreamingFormatWriter} provider for chunked/streaming Parquet output.
 * Writes each incoming {@link CupOfTea} batch as a Parquet row group without
 * materializing the full dataset in memory, delegating to {@link ParquetColumnarBatchConsumer}
 * and honoring the same {@link ParquetWriteConfiguration}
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
        return new ParquetBatchSink(ParquetColumnarBatchConsumer.open(
                file,
                config,
                options.getProgressListener(),
                options.getProgressIntervalBatches(),
                options.isKeepPartialOnFailure()));
    }

    private static final class ParquetBatchSink implements BatchSink {

        private final ParquetColumnarBatchConsumer consumer;

        ParquetBatchSink(ParquetColumnarBatchConsumer consumer) {
            this.consumer = consumer;
        }

        @Override
        public void writeBatch(CupOfTea batch) throws IOException {
            if (batch == null || batch.size() == 0) {
                return;
            }
            batch.consumeColumnar(consumer);
        }

        @Override
        public void finish() throws IOException {
            consumer.finish();
        }

        @Override
        public void close() throws IOException {
            consumer.close();
        }
    }
}
