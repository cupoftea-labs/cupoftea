package com.cupoftea.spi;

/**
 * Snapshot of streaming write progress delivered to a {@link ProgressListener}.
 *
 * @param rowsWritten    cumulative number of rows written so far
 * @param batchesWritten cumulative number of batches written so far
 * @param bytesEstimate  estimated bytes written to the target so far, or {@code -1} if unavailable
 * @param filesWritten   cumulative number of part files processed (for multi-file concat; {@code 0} for single-file sinks)
 * @param finished       {@code true} when this notification marks finalization ({@code finish()} / {@code close()})
 */
public record WriteProgress(
        long rowsWritten,
        long batchesWritten,
        long bytesEstimate,
        int filesWritten,
        boolean finished) {

    /**
     * Convenience constructor for single-file streaming writes.
     */
    public WriteProgress(long rowsWritten, long batchesWritten, long bytesEstimate) {
        this(rowsWritten, batchesWritten, bytesEstimate, 0, false);
    }
}
