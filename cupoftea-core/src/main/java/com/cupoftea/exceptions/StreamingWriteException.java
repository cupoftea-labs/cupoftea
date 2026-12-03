package com.cupoftea.exceptions;

import java.io.IOException;

/**
 * {@link IOException} subclass thrown when a streaming write or multi-file concatenation fails,
 * carrying partial-commit diagnostics ({@code rowsCommitted}, {@code batchesCommitted}, and
 * {@code partIndex}) so callers can decide between retry and poison-pill handling.
 */
public class StreamingWriteException extends IOException {

    private final long rowsCommitted;
    private final long batchesCommitted;
    private final int partIndex;

    public StreamingWriteException(String message, Throwable cause,
                                   long rowsCommitted, long batchesCommitted, int partIndex) {
        super(message, cause);
        this.rowsCommitted = rowsCommitted;
        this.batchesCommitted = batchesCommitted;
        this.partIndex = partIndex;
    }

    public StreamingWriteException(String message, Throwable cause,
                                   long rowsCommitted, long batchesCommitted) {
        this(message, cause, rowsCommitted, batchesCommitted, -1);
    }

    /**
     * Number of rows successfully committed prior to the failure.
     */
    public long getRowsCommitted() {
        return rowsCommitted;
    }

    /**
     * Number of batches successfully committed prior to the failure.
     */
    public long getBatchesCommitted() {
        return batchesCommitted;
    }

    /**
     * Zero-based part index for multi-file concatenation, or {@code -1} for single-stream sinks.
     */
    public int getPartIndex() {
        return partIndex;
    }
}
