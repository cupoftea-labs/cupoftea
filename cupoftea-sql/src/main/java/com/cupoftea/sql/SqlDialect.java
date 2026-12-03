package com.cupoftea.sql;

import java.util.Locale;

/**
 * Supported SQL dialects for JDBC {@link java.sql.ResultSetMetaData} to CupOfTea
 * {@link com.cupoftea.table.Schema} mapping.
 */
public enum SqlDialect {

    /**
     * Standard ANSI/JDBC mapping without vendor-specific overrides.
     */
    GENERIC,

    /**
     * MySQL 8+ dialect: treats {@code TINYINT(1)} as {@code BOOLEAN} by default,
     * widens unsigned integer columns to prevent signed overflow, and supports
     * configurable zero-date handling.
     */
    MYSQL,

    /**
     * H2 database dialect.
     */
    H2,

    /**
     * PostgreSQL dialect (handles {@code uuid}, {@code json}/{@code jsonb}, and standard PG types).
     */
    POSTGRES;

    /**
     * Infers a {@link SqlDialect} from a JDBC {@code DatabaseMetaData.getDatabaseProductName()} string.
     *
     * @param productName database product name, may be null
     * @return matching dialect, or {@link #GENERIC} if unrecognized
     */
    public static SqlDialect fromProductName(String productName) {
        if (productName == null || productName.isBlank()) {
            return GENERIC;
        }
        String lower = productName.toLowerCase(Locale.ROOT);
        if (lower.contains("mysql") || lower.contains("mariadb")) {
            return MYSQL;
        }
        if (lower.contains("h2")) {
            return H2;
        }
        if (lower.contains("postgres")) {
            return POSTGRES;
        }
        return GENERIC;
    }
}
