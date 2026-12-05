package com.cupoftea.spi;

import java.io.File;
import java.net.URI;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Options passed to {@link FormatWriter} when exporting tabular data.
 */
public class WriteOptions {

    public static final String OPTION_PROGRESS = "progress";
    public static final String OPTION_PROGRESS_INTERVAL_BATCHES = "progressIntervalBatches";
    public static final String OPTION_KEEP_PARTIAL_ON_FAILURE = "keepPartialOnFailure";

    private final File file;
    private final String path;
    private final URI uri;
    private final Map<String, Object> options;

    private WriteOptions(Builder builder) {
        this.file = builder.file;
        this.path = builder.path != null ? builder.path : (builder.file != null ? builder.file.getPath() : null);
        this.uri = builder.uri != null ? builder.uri : (this.path != null && this.path.contains("://") ? tryParseUri(this.path) : null);
        this.options = Collections.unmodifiableMap(new HashMap<>(builder.options));
    }

    private static URI tryParseUri(String p) {
        try {
            return URI.create(p);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public File getFile() {
        return file;
    }

    public String getPath() {
        return path;
    }

    public URI getUri() {
        return uri;
    }

    public Map<String, Object> getOptions() {
        return options;
    }

    public Object getOption(String key) {
        return options.get(key);
    }

    @SuppressWarnings("unchecked")
    public <T> T getOption(String key, T defaultValue) {
        Object val = options.get(key);
        if (val == null) {
            return defaultValue;
        }
        return (T) val;
    }

    /**
     * Returns the configured {@link ProgressListener} from {@code "progress"}, or {@code null} if unset.
     */
    public ProgressListener getProgressListener() {
        Object val = options.get(OPTION_PROGRESS);
        if (val == null) {
            return null;
        }
        if (val instanceof ProgressListener listener) {
            return listener;
        }
        throw new IllegalArgumentException(
                "Option '" + OPTION_PROGRESS + "' must be a ProgressListener, got: " + val.getClass().getName());
    }

    /**
     * Returns the configured batch reporting interval from {@code "progressIntervalBatches"} (default {@code 1}).
     */
    public int getProgressIntervalBatches() {
        Object val = options.get(OPTION_PROGRESS_INTERVAL_BATCHES);
        if (val == null) {
            return 1;
        }
        int parsed;
        if (val instanceof Number num) {
            parsed = num.intValue();
        } else if (val instanceof String s) {
            parsed = Integer.parseInt(s.trim());
        } else {
            throw new IllegalArgumentException(
                    "Option '" + OPTION_PROGRESS_INTERVAL_BATCHES + "' must be an integer, got: " + val.getClass().getName());
        }
        if (parsed < 1) {
            throw new IllegalArgumentException(
                    "Option '" + OPTION_PROGRESS_INTERVAL_BATCHES + "' must be >= 1, got: " + parsed);
        }
        return parsed;
    }

    /**
     * Returns whether incomplete/partial output files should be retained on write failure
     * ({@code "keepPartialOnFailure"}, default {@code false}).
     */
    public boolean isKeepPartialOnFailure() {
        Object val = options.get(OPTION_KEEP_PARTIAL_ON_FAILURE);
        if (val == null) {
            return false;
        }
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s) {
            return Boolean.parseBoolean(s.trim());
        }
        throw new IllegalArgumentException(
                "Option '" + OPTION_KEEP_PARTIAL_ON_FAILURE + "' must be a boolean, got: " + val.getClass().getName());
    }

    public static class Builder {
        private File file;
        private String path;
        private URI uri;
        private final Map<String, Object> options = new HashMap<>();

        public Builder file(File file) {
            this.file = file;
            return this;
        }

        public Builder path(String path) {
            this.path = path;
            return this;
        }

        public Builder uri(URI uri) {
            this.uri = uri;
            return this;
        }

        public Builder option(String key, Object value) {
            this.options.put(key, value);
            return this;
        }

        public Builder options(Map<String, Object> options) {
            if (options != null) {
                this.options.putAll(options);
            }
            return this;
        }

        public Builder progress(ProgressListener listener) {
            this.options.put(OPTION_PROGRESS, listener);
            return this;
        }

        public Builder progressIntervalBatches(int intervalBatches) {
            this.options.put(OPTION_PROGRESS_INTERVAL_BATCHES, intervalBatches);
            return this;
        }

        public Builder keepPartialOnFailure(boolean keepPartialOnFailure) {
            this.options.put(OPTION_KEEP_PARTIAL_ON_FAILURE, keepPartialOnFailure);
            return this;
        }

        public WriteOptions build() {
            return new WriteOptions(this);
        }
    }
}
