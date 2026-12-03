package com.cupoftea.io;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.cupoftea.CupOfTea;
import com.cupoftea.lazy.LazyCupOfTea;
import com.cupoftea.spi.FormatWriter;
import com.cupoftea.spi.StreamingFormatWriter;
import com.cupoftea.spi.WriteOptions;

/**
 * Fluent API for writing/sinking a {@link LazyCupOfTea} execution plan to output formats
 * without full in-memory materialization when a {@link StreamingFormatWriter} is available.
 */
public class LazyDataFrameWriter {

    private final LazyCupOfTea lazy;
    private final Map<String, Object> options = new HashMap<>();

    public LazyDataFrameWriter(LazyCupOfTea lazy) {
        if (lazy == null) {
            throw new IllegalArgumentException("LazyCupOfTea cannot be null");
        }
        this.lazy = lazy;
    }

    public LazyDataFrameWriter option(String key, Object value) {
        if (key != null) {
            this.options.put(key, value);
        }
        return this;
    }

    public LazyDataFrameWriter options(Map<String, Object> options) {
        if (options != null) {
            this.options.putAll(options);
        }
        return this;
    }

    private WriteOptions.Builder buildOptions() {
        return WriteOptions.builder().options(options);
    }

    /**
     * Executes the lazy plan and writes/streams the result using the registered writer for {@code format}.
     */
    public void write(String format, WriteOptions writeOptions) {
        Optional<StreamingFormatWriter> streamingOpt = FormatRegistry.getStreamingWriter(format);
        if (streamingOpt.isPresent() && lazy.canStreamSink()) {
            lazy.sinkTo(streamingOpt.get(), writeOptions);
            return;
        }

        CupOfTea materialized = lazy.collect();
        FormatWriter writer = FormatRegistry.requireWriter(format);
        writer.write(materialized.getDataFrame(), writeOptions);
    }

    // --- Parquet ---

    public void parquet(String path) {
        if (path != null && path.contains("://")) {
            write("parquet", buildOptions().path(path).build());
            return;
        }
        parquet(new File(path));
    }

    public void parquet(File file) {
        write("parquet", buildOptions().file(file).build());
    }

    public void parquet(File file, Object configuration) {
        write("parquet", buildOptions().file(file).option("configuration", configuration).build());
    }

    public void parquet(String path, Object configuration) {
        if (path != null && path.contains("://")) {
            write("parquet", buildOptions().path(path).option("configuration", configuration).build());
            return;
        }
        parquet(new File(path), configuration);
    }

    // --- CSV ---

    public void csv(String path) {
        csv(new File(path));
    }

    public void csv(File file) {
        write("csv", buildOptions().file(file).build());
    }

    // --- JSON ---

    public void json(String path) {
        json(new File(path));
    }

    public void json(File file) {
        write("json", buildOptions().file(file).build());
    }
}
