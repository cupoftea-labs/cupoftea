package com.cupoftea.sql;

import java.util.Objects;

import com.cupoftea.sql.configurations.SqlImporterConfiguration;
import com.cupoftea.table.Schema;

/**
 * Dialect-aware options for scanning and importing JDBC {@link java.sql.ResultSet}s.
 *
 * <pre>{@code
 * SqlScanOptions opts = SqlScanOptions.builder()
 *     .dialect(SqlDialect.MYSQL)
 *     .mapTinyInt1ToBoolean(true)
 *     .build();
 *
 * LazyCupOfTea lazy = CupOfTea.scan()
 *     .batchSize(65_536)
 *     .option("sql", opts)
 *     .resultSet(rs);
 * }</pre>
 */
public final class SqlScanOptions {

    /**
     * How to handle MySQL-style zero dates ({@code 0000-00-00} / {@code 0000-00-00 00:00:00}).
     */
    public enum ZeroDateBehavior {
        /** Convert zero dates to {@code null} (default). */
        CONVERT_TO_NULL,
        /** Fail with {@link com.cupoftea.exceptions.ImportException} when a zero date is encountered. */
        EXCEPTION
    }

    private static final SqlScanOptions DEFAULTS = builder().build();

    private final SqlDialect dialect;
    private final Boolean mapTinyInt1ToBoolean;
    private final boolean mapUnsignedToWiderType;
    private final ZeroDateBehavior zeroDateBehavior;
    private final boolean inferNullability;
    private final Schema schema;
    private final int fetchSize;
    private final int maxRows;
    private final int queryTimeout;

    private SqlScanOptions(Builder builder) {
        this.dialect = builder.dialect != null ? builder.dialect : SqlDialect.GENERIC;
        this.mapTinyInt1ToBoolean = builder.mapTinyInt1ToBoolean;
        this.mapUnsignedToWiderType = builder.mapUnsignedToWiderType;
        this.zeroDateBehavior = builder.zeroDateBehavior != null ? builder.zeroDateBehavior : ZeroDateBehavior.CONVERT_TO_NULL;
        this.inferNullability = builder.inferNullability;
        this.schema = builder.schema;
        this.fetchSize = builder.fetchSize;
        this.maxRows = builder.maxRows;
        this.queryTimeout = builder.queryTimeout;
    }

    public static SqlScanOptions defaults() {
        return DEFAULTS;
    }

    public static Builder builder() {
        return new Builder();
    }

    public SqlDialect getDialect() {
        return dialect;
    }

    /**
     * Returns whether {@code TINYINT(1)} should be mapped to {@code BOOLEAN}.
     * Defaults to {@code true} when {@link #getDialect()} is {@link SqlDialect#MYSQL},
     * and {@code false} otherwise unless explicitly configured.
     */
    public boolean isMapTinyInt1ToBoolean() {
        if (mapTinyInt1ToBoolean != null) {
            return mapTinyInt1ToBoolean;
        }
        return dialect == SqlDialect.MYSQL;
    }

    public boolean isMapUnsignedToWiderType() {
        return mapUnsignedToWiderType;
    }

    public ZeroDateBehavior getZeroDateBehavior() {
        return zeroDateBehavior;
    }

    public boolean isInferNullability() {
        return inferNullability;
    }

    public Schema getSchema() {
        return schema;
    }

    public int getFetchSize() {
        return fetchSize;
    }

    public int getMaxRows() {
        return maxRows;
    }

    public int getQueryTimeout() {
        return queryTimeout;
    }

    public Builder toBuilder() {
        return new Builder()
                .dialect(dialect)
                .mapTinyInt1ToBooleanNullable(mapTinyInt1ToBoolean)
                .mapUnsignedToWiderType(mapUnsignedToWiderType)
                .zeroDateBehavior(zeroDateBehavior)
                .inferNullability(inferNullability)
                .schema(schema)
                .fetchSize(fetchSize)
                .maxRows(maxRows)
                .queryTimeout(queryTimeout);
    }

    public SqlImporterConfiguration toImporterConfiguration() {
        return new SqlImporterConfiguration()
                .schema(schema)
                .fetchSize(fetchSize)
                .maxRows(maxRows)
                .queryTimeout(queryTimeout)
                .scanOptions(this);
    }

    public static SqlScanOptions fromImporterConfiguration(SqlImporterConfiguration config) {
        if (config == null) {
            return DEFAULTS;
        }
        SqlScanOptions base = config.getScanOptions() != null ? config.getScanOptions() : DEFAULTS;
        Builder b = base.toBuilder();
        if (config.getSchema() != null) {
            b.schema(config.getSchema());
        }
        if (config.getFetchSize() > 0) {
            b.fetchSize(config.getFetchSize());
        }
        if (config.getMaxRows() > 0) {
            b.maxRows(config.getMaxRows());
        }
        if (config.getQueryTimeout() > 0) {
            b.queryTimeout(config.getQueryTimeout());
        }
        return b.build();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SqlScanOptions that)) return false;
        return mapUnsignedToWiderType == that.mapUnsignedToWiderType
                && inferNullability == that.inferNullability
                && fetchSize == that.fetchSize
                && maxRows == that.maxRows
                && queryTimeout == that.queryTimeout
                && dialect == that.dialect
                && Objects.equals(mapTinyInt1ToBoolean, that.mapTinyInt1ToBoolean)
                && zeroDateBehavior == that.zeroDateBehavior
                && Objects.equals(schema, that.schema);
    }

    @Override
    public int hashCode() {
        return Objects.hash(dialect, mapTinyInt1ToBoolean, mapUnsignedToWiderType, zeroDateBehavior,
                inferNullability, schema, fetchSize, maxRows, queryTimeout);
    }

    public static final class Builder {
        private SqlDialect dialect = SqlDialect.GENERIC;
        private Boolean mapTinyInt1ToBoolean;
        private boolean mapUnsignedToWiderType = true;
        private ZeroDateBehavior zeroDateBehavior = ZeroDateBehavior.CONVERT_TO_NULL;
        private boolean inferNullability = true;
        private Schema schema;
        private int fetchSize = 0;
        private int maxRows = 0;
        private int queryTimeout = 0;

        private Builder() {
        }

        public Builder dialect(SqlDialect dialect) {
            this.dialect = dialect != null ? dialect : SqlDialect.GENERIC;
            return this;
        }

        public Builder mapTinyInt1ToBoolean(boolean mapTinyInt1ToBoolean) {
            this.mapTinyInt1ToBoolean = mapTinyInt1ToBoolean;
            return this;
        }

        private Builder mapTinyInt1ToBooleanNullable(Boolean mapTinyInt1ToBoolean) {
            this.mapTinyInt1ToBoolean = mapTinyInt1ToBoolean;
            return this;
        }

        public Builder mapUnsignedToWiderType(boolean mapUnsignedToWiderType) {
            this.mapUnsignedToWiderType = mapUnsignedToWiderType;
            return this;
        }

        public Builder zeroDateBehavior(ZeroDateBehavior zeroDateBehavior) {
            this.zeroDateBehavior = zeroDateBehavior;
            return this;
        }

        public Builder inferNullability(boolean inferNullability) {
            this.inferNullability = inferNullability;
            return this;
        }

        public Builder schema(Schema schema) {
            this.schema = schema;
            return this;
        }

        public Builder fetchSize(int fetchSize) {
            this.fetchSize = fetchSize;
            return this;
        }

        public Builder maxRows(int maxRows) {
            this.maxRows = maxRows;
            return this;
        }

        public Builder queryTimeout(int queryTimeout) {
            this.queryTimeout = queryTimeout;
            return this;
        }

        public SqlScanOptions build() {
            return new SqlScanOptions(this);
        }
    }
}
