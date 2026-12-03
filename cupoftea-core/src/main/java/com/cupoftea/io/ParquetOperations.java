package com.cupoftea.io;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.cupoftea.exceptions.ExportException;
import com.cupoftea.spi.FormatConcatenator;
import com.cupoftea.spi.WriteOptions;

/**
 * Fluent entry point for Parquet-level operations such as concatenating multiple
 * Parquet part files with identical schemas without full in-memory materialization.
 *
 * <pre>{@code
 * CupOfTea.parquet()
 *     .concat(partPaths)
 *     .write(outFile);
 * }</pre>
 */
public final class ParquetOperations {

    public ParquetOperations() {
    }

    /**
     * Begins a Parquet concatenation pipeline over the given part file paths.
     *
     * @param partPaths ordered list of input Parquet part paths
     * @return fluent builder for configuring and writing the concatenated output
     */
    public ParquetConcatBuilder concat(List<Path> partPaths) {
        if (partPaths == null) {
            throw new ExportException("Input part paths cannot be null");
        }
        List<File> files = new ArrayList<>(partPaths.size());
        for (Path p : partPaths) {
            files.add(p != null ? p.toFile() : null);
        }
        return new ParquetConcatBuilder(files);
    }

    /**
     * Begins a Parquet concatenation pipeline over the given part file paths.
     *
     * @param partPaths ordered input Parquet part paths
     * @return fluent builder for configuring and writing the concatenated output
     */
    public ParquetConcatBuilder concat(Path... partPaths) {
        if (partPaths == null) {
            throw new ExportException("Input part paths cannot be null");
        }
        return concat(Arrays.asList(partPaths));
    }

    /**
     * Begins a Parquet concatenation pipeline over the given part {@link File}s.
     *
     * @param partFiles ordered list of input Parquet part files
     * @return fluent builder for configuring and writing the concatenated output
     */
    public ParquetConcatBuilder concatFiles(List<File> partFiles) {
        if (partFiles == null) {
            throw new ExportException("Input part files cannot be null");
        }
        return new ParquetConcatBuilder(new ArrayList<>(partFiles));
    }

    /**
     * Begins a Parquet concatenation pipeline over the given part {@link File}s.
     *
     * @param partFiles ordered input Parquet part files
     * @return fluent builder for configuring and writing the concatenated output
     */
    public ParquetConcatBuilder concatFiles(File... partFiles) {
        if (partFiles == null) {
            throw new ExportException("Input part files cannot be null");
        }
        return concatFiles(Arrays.asList(partFiles));
    }

    /**
     * Concatenates the given Parquet part paths directly into {@code out}.
     *
     * @param parts ordered list of input Parquet part paths
     * @param out target output Parquet path
     */
    public void concat(List<Path> parts, Path out) {
        concat(parts).write(out);
    }

    /**
     * Concatenates the given Parquet part paths into {@code out} with the given configuration object.
     *
     * @param parts ordered list of input Parquet part paths
     * @param out target output Parquet path
     * @param configuration optional configuration object passed as {@code "configuration"} option
     */
    public void concat(List<Path> parts, Path out, Object configuration) {
        ParquetConcatBuilder builder = concat(parts);
        if (configuration != null) {
            builder.option("configuration", configuration);
        }
        builder.write(out);
    }

    /**
     * Fluent builder for configuring and executing a Parquet file concatenation.
     */
    public static final class ParquetConcatBuilder {

        private final List<File> parts;
        private final Map<String, Object> options = new HashMap<>();

        private ParquetConcatBuilder(List<File> parts) {
            this.parts = Collections.unmodifiableList(parts);
        }

        public ParquetConcatBuilder option(String key, Object value) {
            if (key != null) {
                this.options.put(key, value);
            }
            return this;
        }

        public ParquetConcatBuilder options(Map<String, Object> options) {
            if (options != null) {
                this.options.putAll(options);
            }
            return this;
        }

        public void write(String outPath) {
            if (outPath == null || outPath.isBlank()) {
                throw new ExportException("Target output path cannot be null or blank");
            }
            write(new File(outPath));
        }

        public void write(Path out) {
            if (out == null) {
                throw new ExportException("Target output path cannot be null");
            }
            write(out.toFile());
        }

        public void write(File out) {
            if (out == null) {
                throw new ExportException("Target output file cannot be null");
            }
            FormatConcatenator concatenator = FormatRegistry.requireConcatenator("parquet");
            WriteOptions writeOptions = WriteOptions.builder()
                    .file(out)
                    .options(options)
                    .build();
            concatenator.concat(parts, out, writeOptions);
        }
    }
}
