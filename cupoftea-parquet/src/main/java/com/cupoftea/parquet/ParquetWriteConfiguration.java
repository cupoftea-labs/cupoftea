package com.cupoftea.parquet;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.apache.parquet.column.ParquetProperties;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;

import com.cupoftea.spi.WriteOptions;
import com.cupoftea.table.Schema;

/**
 * Configuration for Parquet writing (compression, writer version, page/row-group sizing,
 * logical type behavior, and Arrow schema footer metadata).
 * <p>
 * Defaults preserve backward compatibility with earlier CupOfTea releases:
 * <ul>
 *     <li>Compression: {@link Compression#SNAPPY}</li>
 *     <li>Writer version: {@link WriterVersion#PARQUET_1_0}</li>
 *     <li>Dictionary encoding: {@code true}</li>
 *     <li>Emit Arrow schema ({@code ARROW:schema}): {@code false}</li>
 *     <li>String as {@code large_utf8} in Arrow schema: {@code false}</li>
 * </ul>
 */
public final class ParquetWriteConfiguration {

    public enum Compression {
        UNCOMPRESSED(CompressionCodecName.UNCOMPRESSED),
        SNAPPY(CompressionCodecName.SNAPPY),
        GZIP(CompressionCodecName.GZIP),
        ZSTD(CompressionCodecName.ZSTD),
        LZ4(CompressionCodecName.LZ4),
        LZ4_RAW(CompressionCodecName.LZ4_RAW);

        private final CompressionCodecName codecName;

        Compression(CompressionCodecName codecName) {
            this.codecName = codecName;
        }

        public CompressionCodecName toParquetCodec() {
            return codecName;
        }
    }

    public enum WriterVersion {
        PARQUET_1_0(ParquetProperties.WriterVersion.PARQUET_1_0),
        PARQUET_2_0(ParquetProperties.WriterVersion.PARQUET_2_0);

        private final ParquetProperties.WriterVersion parquetVersion;

        WriterVersion(ParquetProperties.WriterVersion parquetVersion) {
            this.parquetVersion = parquetVersion;
        }

        public ParquetProperties.WriterVersion toParquetWriterVersion() {
            return parquetVersion;
        }
    }

    private final Compression compression;
    private final Integer compressionLevel;
    private final WriterVersion writerVersion;
    private final boolean dictionaryEncoding;
    private final int pageSize;
    private final int dictionaryPageSize;
    private final long rowGroupSize;
    private final boolean emitArrowSchema;
    private final boolean stringAsLargeUtf8;
    private final Map<String, String> extraMetadata;
    private final String createdBy;
    private final Schema schema;
    private final int decimalPrecision;
    private final int decimalScale;

    private ParquetWriteConfiguration(Builder builder) {
        this.compression = builder.compression;
        this.compressionLevel = builder.compressionLevel;
        this.writerVersion = builder.writerVersion;
        this.dictionaryEncoding = builder.dictionaryEncoding;
        this.pageSize = builder.pageSize;
        this.dictionaryPageSize = builder.dictionaryPageSize;
        this.rowGroupSize = builder.rowGroupSize;
        this.emitArrowSchema = builder.emitArrowSchema;
        this.stringAsLargeUtf8 = builder.stringAsLargeUtf8;
        this.extraMetadata = Collections.unmodifiableMap(new LinkedHashMap<>(builder.extraMetadata));
        this.createdBy = builder.createdBy;
        this.schema = builder.schema;
        this.decimalPrecision = builder.decimalPrecision;
        this.decimalScale = builder.decimalScale;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ParquetWriteConfiguration defaults() {
        return new Builder().build();
    }

    /**
     * Resolves a {@link ParquetWriteConfiguration} from {@link WriteOptions}, honoring both
     * {@code "configuration"} and {@code "schema"} option keys.
     */
    public static ParquetWriteConfiguration fromWriteOptions(WriteOptions options) {
        if (options == null) {
            return defaults();
        }
        ParquetWriteConfiguration config = null;
        Object rawConfig = options.getOption("configuration");
        if (rawConfig instanceof ParquetWriteConfiguration pwc) {
            config = pwc;
        }
        Object rawSchema = options.getOption("schema");
        if (rawSchema instanceof Schema schema) {
            if (config == null) {
                config = builder().schema(schema).build();
            } else if (config.getSchema() == null) {
                config = config.toBuilder().schema(schema).build();
            }
        }
        return config != null ? config : defaults();
    }

    /**
     * Returns a {@link Builder} pre-populated with all settings from this configuration.
     */
    public Builder toBuilder() {
        Builder b = new Builder()
                .compression(compression)
                .compressionLevel(compressionLevel)
                .writerVersion(writerVersion)
                .dictionaryEncoding(dictionaryEncoding)
                .pageSize(pageSize)
                .dictionaryPageSize(dictionaryPageSize)
                .rowGroupSize(rowGroupSize)
                .emitArrowSchema(emitArrowSchema)
                .stringAsLargeUtf8(stringAsLargeUtf8)
                .extraMetadata(extraMetadata)
                .createdBy(createdBy)
                .schema(schema)
                .decimalPrecision(decimalPrecision);
        if (decimalScale >= 0) {
            b.decimalScale(decimalScale);
        }
        return b;
    }

    public Compression getCompression() {
        return compression;
    }

    public Integer getCompressionLevel() {
        return compressionLevel;
    }

    public WriterVersion getWriterVersion() {
        return writerVersion;
    }

    public boolean isDictionaryEncoding() {
        return dictionaryEncoding;
    }

    public int getPageSize() {
        return pageSize;
    }

    public int getDictionaryPageSize() {
        return dictionaryPageSize;
    }

    public long getRowGroupSize() {
        return rowGroupSize;
    }

    public boolean isEmitArrowSchema() {
        return emitArrowSchema;
    }

    public boolean isStringAsLargeUtf8() {
        return stringAsLargeUtf8;
    }

    public Map<String, String> getExtraMetadata() {
        return extraMetadata;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public Schema getSchema() {
        return schema;
    }

    public int getDecimalPrecision() {
        return decimalPrecision;
    }

    public int getDecimalScale() {
        return decimalScale;
    }

    public static final class Builder {
        private Compression compression = Compression.SNAPPY;
        private Integer compressionLevel;
        private WriterVersion writerVersion = WriterVersion.PARQUET_1_0;
        private boolean dictionaryEncoding = true;
        private int pageSize = ParquetProperties.DEFAULT_PAGE_SIZE;
        private int dictionaryPageSize = ParquetProperties.DEFAULT_DICTIONARY_PAGE_SIZE;
        private long rowGroupSize = ParquetWriter.DEFAULT_BLOCK_SIZE;
        private boolean emitArrowSchema = false;
        private boolean stringAsLargeUtf8 = false;
        private final Map<String, String> extraMetadata = new LinkedHashMap<>();
        private String createdBy;
        private Schema schema;
        private int decimalPrecision = 38;
        private int decimalScale = -1;

        private Builder() {
        }

        public Builder compression(Compression compression) {
            this.compression = Objects.requireNonNull(compression, "compression cannot be null");
            return this;
        }

        public Builder compressionLevel(Integer compressionLevel) {
            this.compressionLevel = compressionLevel;
            return this;
        }

        public Builder writerVersion(WriterVersion writerVersion) {
            this.writerVersion = Objects.requireNonNull(writerVersion, "writerVersion cannot be null");
            return this;
        }

        public Builder dictionaryEncoding(boolean dictionaryEncoding) {
            this.dictionaryEncoding = dictionaryEncoding;
            return this;
        }

        public Builder pageSize(int pageSize) {
            if (pageSize <= 0) {
                throw new IllegalArgumentException("pageSize must be positive: " + pageSize);
            }
            this.pageSize = pageSize;
            return this;
        }

        public Builder dictionaryPageSize(int dictionaryPageSize) {
            if (dictionaryPageSize <= 0) {
                throw new IllegalArgumentException("dictionaryPageSize must be positive: " + dictionaryPageSize);
            }
            this.dictionaryPageSize = dictionaryPageSize;
            return this;
        }

        public Builder rowGroupSize(long rowGroupSize) {
            if (rowGroupSize <= 0) {
                throw new IllegalArgumentException("rowGroupSize must be positive: " + rowGroupSize);
            }
            this.rowGroupSize = rowGroupSize;
            return this;
        }

        public Builder emitArrowSchema(boolean emitArrowSchema) {
            this.emitArrowSchema = emitArrowSchema;
            return this;
        }

        public Builder stringAsLargeUtf8(boolean stringAsLargeUtf8) {
            this.stringAsLargeUtf8 = stringAsLargeUtf8;
            return this;
        }

        public Builder extraMetadata(String key, String value) {
            Objects.requireNonNull(key, "metadata key cannot be null");
            Objects.requireNonNull(value, "metadata value cannot be null");
            this.extraMetadata.put(key, value);
            return this;
        }

        public Builder extraMetadata(Map<String, String> metadata) {
            if (metadata != null) {
                this.extraMetadata.putAll(metadata);
            }
            return this;
        }

        public Builder createdBy(String createdBy) {
            this.createdBy = createdBy;
            return this;
        }

        public Builder schema(Schema schema) {
            this.schema = schema;
            return this;
        }

        public Builder decimalPrecision(int precision) {
            if (precision <= 0 || precision > 38) {
                throw new IllegalArgumentException("decimalPrecision must be between 1 and 38: " + precision);
            }
            this.decimalPrecision = precision;
            return this;
        }

        public Builder decimalScale(int scale) {
            if (scale < 0) {
                throw new IllegalArgumentException("decimalScale must be >= 0: " + scale);
            }
            this.decimalScale = scale;
            return this;
        }

        public ParquetWriteConfiguration build() {
            return new ParquetWriteConfiguration(this);
        }
    }
}
