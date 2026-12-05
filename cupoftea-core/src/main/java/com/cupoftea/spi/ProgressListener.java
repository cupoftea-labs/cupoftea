package com.cupoftea.spi;

/**
 * Listener notified of incremental progress during streaming writes or multi-file concatenations.
 */
@FunctionalInterface
public interface ProgressListener {

    /**
     * Invoked when streaming write progress is reported.
     *
     * @param progress immutable snapshot of rows, batches, and estimated bytes written
     */
    void onProgress(WriteProgress progress);
}
