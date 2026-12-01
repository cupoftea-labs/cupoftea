package com.cupoftea.spi;

import java.io.Closeable;
import java.io.IOException;

import com.cupoftea.CupOfTea;

/**
 * Streaming sink that accepts sequential {@link CupOfTea} batches and writes them
 * out-of-core without requiring full dataset materialization.
 */
public interface BatchSink extends Closeable {

    /**
     * Appends a batch of rows to the sink.
     *
     * @param batch DataFrame batch to write
     * @throws IOException if an I/O error occurs while writing
     */
    void writeBatch(CupOfTea batch) throws IOException;

    /**
     * Finalizes the output (e.g., writes file footers and flushes buffers).
     *
     * @throws IOException if an I/O error occurs while finalizing
     */
    void finish() throws IOException;
}
