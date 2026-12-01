package com.cupoftea.spi;

/**
 * Service Provider Interface (SPI) for streaming/chunked writing of tabular data formats.
 * Discovered at runtime via {@link java.util.ServiceLoader}.
 */
public interface StreamingFormatWriter {

    /**
     * Unique format identifier handled by this streaming writer (e.g., "parquet").
     * Matching is case-insensitive.
     *
     * @return lowercase format name
     */
    String format();

    /**
     * Opens a {@link BatchSink} configured with the given write options.
     *
     * @param options output options containing target file, path, optional schema, or configuration
     * @return open BatchSink
     */
    BatchSink open(WriteOptions options);
}
