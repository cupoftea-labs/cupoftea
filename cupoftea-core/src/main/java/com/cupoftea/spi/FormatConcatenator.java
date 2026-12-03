package com.cupoftea.spi;

import java.io.File;
import java.util.List;

/**
 * Service Provider Interface (SPI) for concatenating multiple files of the same format
 * into a single output file without full in-memory materialization.
 * Discovered at runtime via {@link java.util.ServiceLoader}.
 */
public interface FormatConcatenator {

    /**
     * Unique format identifier handled by this concatenator (e.g., "parquet").
     * Matching is case-insensitive.
     *
     * @return lowercase format name
     */
    String format();

    /**
     * Concatenates the given input part files into the target output file.
     *
     * @param parts ordered list of input part files
     * @param target output file to create or overwrite
     * @param options optional format-specific write/concat options
     */
    void concat(List<File> parts, File target, WriteOptions options);
}
