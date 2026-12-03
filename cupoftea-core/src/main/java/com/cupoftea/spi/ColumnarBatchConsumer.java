package com.cupoftea.spi;

import java.io.Closeable;
import java.io.Flushable;
import java.io.IOException;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;

import com.cupoftea.CupOfTea;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.ColumnVector;

/**
 * Experimental SPI for consuming a columnar batch of {@link ColumnVector}s directly
 * without materializing per-row {@link com.cupoftea.table.Row} or Parquet {@code Group} objects.
 *
 * <p>Prefer this columnar sink interface over {@code df.getRow(i)} for batch exports
 * and wide frames; {@code getRow} is intended for random access or small datasets.</p>
 */
@ApiStatus.Experimental
@FunctionalInterface
public interface ColumnarBatchConsumer {

    /**
     * Consumes a columnar batch.
     *
     * @param schema   the batch schema (column order matches {@code columns})
     * @param columns  the unboxed columnar vectors for the batch
     * @param rowCount number of rows in this batch
     * @throws IOException if an I/O error occurs while consuming the batch
     */
    void accept(Schema schema, List<ColumnVector> columns, int rowCount) throws IOException;

    /**
     * Adapts this {@link ColumnarBatchConsumer} into a {@link BatchSink} so it can be used
     * with streaming pipelines such as {@link com.cupoftea.lazy.LazyCupOfTea#sinkTo}.
     *
     * @return a {@link BatchSink} forwarding each batch's schema and vectors to this consumer
     */
    @ApiStatus.Experimental
    default BatchSink asBatchSink() {
        ColumnarBatchConsumer self = this;
        return new BatchSink() {
            @Override
            public void writeBatch(CupOfTea batch) throws IOException {
                if (batch == null || batch.size() == 0) {
                    return;
                }
                self.accept(batch.getSchema(), batch.getColumnVectors(), batch.size());
            }

            @Override
            public void finish() throws IOException {
                if (self instanceof Flushable flushable) {
                    flushable.flush();
                }
            }

            @Override
            public void close() throws IOException {
                if (self instanceof Closeable closeable) {
                    closeable.close();
                }
            }
        };
    }

    /**
     * Adapts a {@link ColumnarBatchConsumer} into a {@link BatchSink}.
     *
     * @param consumer the columnar consumer to wrap
     * @return a {@link BatchSink} delegating to {@code consumer}
     */
    @ApiStatus.Experimental
    static BatchSink toBatchSink(ColumnarBatchConsumer consumer) {
        Objects.requireNonNull(consumer, "ColumnarBatchConsumer cannot be null");
        return consumer.asBatchSink();
    }
}
