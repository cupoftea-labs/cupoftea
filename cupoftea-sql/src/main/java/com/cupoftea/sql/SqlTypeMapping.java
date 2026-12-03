package com.cupoftea.sql;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.cupoftea.exceptions.ImportException;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataType;
import com.cupoftea.table.Schema;

/**
 * Dialect-aware mapping between JDBC {@link ResultSetMetaData} / {@link java.sql.Types}
 * and CupOfTea {@link Schema} / {@link DataType}.
 */
public final class SqlTypeMapping {

    private SqlTypeMapping() {
    }

    public static Schema fromResultSetMetaData(ResultSetMetaData metaData) throws SQLException {
        return fromResultSetMetaData(metaData, SqlScanOptions.defaults());
    }

    public static Schema fromResultSetMetaData(ResultSetMetaData metaData, SqlScanOptions options) throws SQLException {
        if (metaData == null) {
            throw new ImportException("ResultSetMetaData cannot be null");
        }
        SqlScanOptions opts = options != null ? options : SqlScanOptions.defaults();
        int columnCount = metaData.getColumnCount();
        Column[] columns = new Column[columnCount];
        for (int i = 1; i <= columnCount; i++) {
            columns[i - 1] = mapColumn(metaData, i, opts);
        }
        return Schema.of(columns);
    }

    /**
     * Resolves the effective {@link Schema} for a JDBC {@link ResultSetMetaData}.
     * When {@code explicitSchema} is provided, validates that every column exists in the
     * {@link ResultSetMetaData} and has a compatible JDBC type, failing with {@link ImportException}
     * on mismatch.
     */
    public static Schema resolveSchema(ResultSetMetaData metaData, Schema explicitSchema, SqlScanOptions options)
            throws SQLException {
        if (metaData == null) {
            throw new ImportException("ResultSetMetaData cannot be null");
        }
        SqlScanOptions opts = options != null ? options : SqlScanOptions.defaults();
        if (explicitSchema == null) {
            return fromResultSetMetaData(metaData, opts);
        }

        Map<String, ColumnInfo> byExactName = new LinkedHashMap<>();
        Map<String, ColumnInfo> byLowerName = new LinkedHashMap<>();
        List<String> availableNames = new ArrayList<>();
        int count = metaData.getColumnCount();
        for (int i = 1; i <= count; i++) {
            String name = resolveColumnName(metaData, i);
            Column mapped = mapColumn(metaData, i, opts);
            String typeName = safeGetColumnTypeName(metaData, i);
            ColumnInfo info = new ColumnInfo(i, name, typeName, DataType.fromJavaType(mapped.columnType()));
            byExactName.put(name, info);
            byLowerName.putIfAbsent(name.toLowerCase(Locale.ROOT), info);
            availableNames.add(name);
        }

        for (Column targetCol : explicitSchema.getColumns()) {
            ColumnInfo sourceInfo = findColumn(targetCol.columnName(), byExactName, byLowerName);
            if (sourceInfo == null) {
                throw new ImportException("Explicit schema column '" + targetCol.columnName()
                        + "' not found in JDBC ResultSetMetaData. Available columns: " + availableNames);
            }
            DataType targetType = DataType.fromJavaType(targetCol.columnType());
            if (!isCompatible(sourceInfo.inferredType, targetType)) {
                throw new ImportException("Incompatible schema override for column '" + targetCol.columnName()
                        + "': JDBC type " + sourceInfo.jdbcTypeName + " (inferred " + sourceInfo.inferredType
                        + ") cannot be coerced to " + targetType);
            }
        }
        return explicitSchema;
    }

    /**
     * Resolves 1-based JDBC column indices corresponding to each column in {@code targetSchema}.
     */
    public static int[] resolveColumnIndices(ResultSetMetaData metaData, Schema targetSchema) throws SQLException {
        int jdbcCount = metaData.getColumnCount();
        Map<String, Integer> byExactName = new LinkedHashMap<>();
        Map<String, Integer> byLowerName = new LinkedHashMap<>();
        for (int i = 1; i <= jdbcCount; i++) {
            String name = resolveColumnName(metaData, i);
            byExactName.put(name, i);
            byLowerName.putIfAbsent(name.toLowerCase(Locale.ROOT), i);
        }

        List<Column> cols = targetSchema.getColumns();
        int[] indices = new int[cols.size()];
        for (int i = 0; i < cols.size(); i++) {
            String name = cols.get(i).columnName();
            Integer idx = byExactName.get(name);
            if (idx == null) {
                idx = byLowerName.get(name.toLowerCase(Locale.ROOT));
            }
            if (idx == null) {
                throw new ImportException("Column '" + name + "' not found in JDBC ResultSetMetaData");
            }
            indices[i] = idx;
        }
        return indices;
    }

    public static Column mapColumn(ResultSetMetaData metaData, int columnIndex, SqlScanOptions options)
            throws SQLException {
        SqlScanOptions opts = options != null ? options : SqlScanOptions.defaults();
        String colName = resolveColumnName(metaData, columnIndex);
        int sqlType = metaData.getColumnType(columnIndex);
        String typeName = safeGetColumnTypeName(metaData, columnIndex);
        int precision = safeGetPrecision(metaData, columnIndex);
        int scale = safeGetScale(metaData, columnIndex);
        int displaySize = safeGetColumnDisplaySize(metaData, columnIndex);
        boolean signed = safeIsSigned(metaData, columnIndex, typeName);

        DataType dataType = mapSqlType(sqlType, typeName, precision, scale, displaySize, signed, opts);
        boolean nullable = !opts.isInferNullability()
                || metaData.isNullable(columnIndex) != ResultSetMetaData.columnNoNulls;
        return new Column(colName, dataType.getJavaType(), nullable);
    }

    public static DataType mapSqlType(int sqlType, String typeName, int precision, int scale,
                                      int displaySize, boolean signed, SqlScanOptions options) {
        SqlScanOptions opts = options != null ? options : SqlScanOptions.defaults();
        switch (sqlType) {
            case Types.BOOLEAN:
                return DataType.BOOLEAN;
            case Types.BIT:
                if (precision > 1) {
                    return precision <= 64 ? DataType.LONG : DataType.OBJECT;
                }
                return DataType.BOOLEAN;
            case Types.TINYINT:
                if (opts.isMapTinyInt1ToBoolean() && isTinyInt1(typeName, precision, displaySize)) {
                    return DataType.BOOLEAN;
                }
                return DataType.INT;
            case Types.SMALLINT:
                return DataType.INT;
            case Types.INTEGER:
                if (opts.isMapUnsignedToWiderType() && !signed) {
                    return DataType.LONG;
                }
                return DataType.INT;
            case Types.BIGINT:
                if (opts.isMapUnsignedToWiderType() && !signed) {
                    return DataType.DECIMAL;
                }
                return DataType.LONG;
            case Types.FLOAT:
            case Types.REAL:
                return DataType.FLOAT;
            case Types.DOUBLE:
                return DataType.DOUBLE;
            case Types.DECIMAL:
            case Types.NUMERIC:
                return DataType.DECIMAL;
            case Types.DATE:
                return DataType.DATE;
            case Types.TIMESTAMP:
                return DataType.DATETIME;
            case Types.TIMESTAMP_WITH_TIMEZONE:
                return DataType.INSTANT;
            case Types.TIME:
            case Types.TIME_WITH_TIMEZONE:
            case Types.CHAR:
            case Types.VARCHAR:
            case Types.LONGVARCHAR:
            case Types.NCHAR:
            case Types.NVARCHAR:
            case Types.LONGNVARCHAR:
            case Types.CLOB:
            case Types.NCLOB:
            case Types.SQLXML:
            case Types.ROWID:
                return DataType.STRING;
            case Types.OTHER:
                if (isTextualOtherType(typeName)) {
                    return DataType.STRING;
                }
                return DataType.OBJECT;
            default:
                return DataType.OBJECT;
        }
    }

    public static Class<?> mapSqlTypeToJavaClass(int sqlType) {
        return mapSqlType(sqlType, null, 0, 0, 0, true, SqlScanOptions.defaults()).getJavaType();
    }

    private static boolean isTinyInt1(String typeName, int precision, int displaySize) {
        if (precision == 1 || displaySize == 1) {
            return true;
        }
        if (typeName == null) {
            return false;
        }
        String upper = typeName.trim().toUpperCase(Locale.ROOT);
        return upper.equals("TINYINT(1)") || upper.equals("BOOL") || upper.equals("BOOLEAN");
    }

    private static boolean isTextualOtherType(String typeName) {
        if (typeName == null) {
            return false;
        }
        String lower = typeName.trim().toLowerCase(Locale.ROOT);
        return lower.equals("uuid") || lower.equals("json") || lower.equals("jsonb")
                || lower.equals("inet") || lower.equals("cidr") || lower.equals("citext");
    }

    private static boolean isCompatible(DataType source, DataType target) {
        if (source == target || target == DataType.OBJECT || target == DataType.STRING) {
            return true;
        }
        if (isNumeric(source) && isNumeric(target)) {
            return true;
        }
        if (isTemporal(source) && isTemporal(target)) {
            return true;
        }
        if ((source == DataType.BOOLEAN && (target == DataType.INT || target == DataType.LONG))
                || ((source == DataType.INT || source == DataType.LONG) && target == DataType.BOOLEAN)) {
            return true;
        }
        return false;
    }

    private static boolean isNumeric(DataType type) {
        return type == DataType.INT || type == DataType.LONG || type == DataType.FLOAT
                || type == DataType.DOUBLE || type == DataType.DECIMAL;
    }

    private static boolean isTemporal(DataType type) {
        return type == DataType.DATE || type == DataType.DATETIME || type == DataType.INSTANT;
    }

    private static ColumnInfo findColumn(String name, Map<String, ColumnInfo> exact, Map<String, ColumnInfo> lower) {
        ColumnInfo info = exact.get(name);
        if (info == null) {
            info = lower.get(name.toLowerCase(Locale.ROOT));
        }
        return info;
    }

    private static String resolveColumnName(ResultSetMetaData metaData, int i) throws SQLException {
        String colName = metaData.getColumnLabel(i);
        if (colName == null || colName.isEmpty()) {
            colName = metaData.getColumnName(i);
        }
        return colName;
    }

    private static String safeGetColumnTypeName(ResultSetMetaData metaData, int i) {
        try {
            return metaData.getColumnTypeName(i);
        } catch (SQLException e) {
            return "";
        }
    }

    private static int safeGetPrecision(ResultSetMetaData metaData, int i) {
        try {
            return metaData.getPrecision(i);
        } catch (SQLException e) {
            return 0;
        }
    }

    private static int safeGetScale(ResultSetMetaData metaData, int i) {
        try {
            return metaData.getScale(i);
        } catch (SQLException e) {
            return 0;
        }
    }

    private static int safeGetColumnDisplaySize(ResultSetMetaData metaData, int i) {
        try {
            return metaData.getColumnDisplaySize(i);
        } catch (SQLException e) {
            return 0;
        }
    }

    private static boolean safeIsSigned(ResultSetMetaData metaData, int i, String typeName) {
        if (typeName != null && typeName.toUpperCase(Locale.ROOT).contains("UNSIGNED")) {
            return false;
        }
        try {
            return metaData.isSigned(i);
        } catch (SQLException e) {
            return true;
        }
    }

    public static String toSqlColumnDefinition(Column column) {
        String colName = escapeIdentifier(column.columnName());
        String sqlType = toSqlType(column.columnType());
        String nullable = column.nullable() ? "" : " NOT NULL";
        return colName + " " + sqlType + nullable;
    }

    public static String toSqlType(Class<?> javaType) {
        if (javaType == null) {
            return "VARCHAR(255)";
        }
        if (javaType == Integer.class || javaType == int.class) {
            return "INTEGER";
        }
        if (javaType == Long.class || javaType == long.class) {
            return "BIGINT";
        }
        if (javaType == Double.class || javaType == double.class) {
            return "DOUBLE PRECISION";
        }
        if (javaType == Float.class || javaType == float.class) {
            return "REAL";
        }
        if (javaType == Boolean.class || javaType == boolean.class) {
            return "BOOLEAN";
        }
        if (javaType == BigDecimal.class) {
            return "DECIMAL(38, 10)";
        }
        if (javaType == LocalDate.class) {
            return "DATE";
        }
        if (javaType == LocalDateTime.class || javaType == Instant.class || javaType == Date.class) {
            return "TIMESTAMP";
        }
        return "VARCHAR(255)";
    }

    public static String escapeIdentifier(String identifier) {
        if (identifier == null) {
            return "";
        }
        return identifier.replace("\"", "\"\"");
    }

    /**
     * Extracts a typed value from a JDBC {@link ResultSet} for the target CupOfTea column type,
     * preserving temporal types without {@code toString()} conversion and applying zero-date policy.
     */
    public static Object extractValue(ResultSet rs, int columnIndex, Class<?> targetType, SqlScanOptions options)
            throws SQLException {
        SqlScanOptions opts = options != null ? options : SqlScanOptions.defaults();
        if (targetType == Integer.class || targetType == int.class) {
            int val = rs.getInt(columnIndex);
            return rs.wasNull() ? null : val;
        }
        if (targetType == Long.class || targetType == long.class) {
            long val = rs.getLong(columnIndex);
            return rs.wasNull() ? null : val;
        }
        if (targetType == Double.class || targetType == double.class) {
            double val = rs.getDouble(columnIndex);
            return rs.wasNull() ? null : val;
        }
        if (targetType == Float.class || targetType == float.class) {
            float val = rs.getFloat(columnIndex);
            return rs.wasNull() ? null : val;
        }
        if (targetType == Boolean.class || targetType == boolean.class) {
            boolean val = rs.getBoolean(columnIndex);
            return rs.wasNull() ? null : val;
        }
        if (targetType == String.class) {
            return rs.getString(columnIndex);
        }
        if (targetType == BigDecimal.class) {
            return rs.getBigDecimal(columnIndex);
        }
        if (targetType == LocalDate.class) {
            try {
                java.sql.Date d = rs.getDate(columnIndex);
                return (d != null && !rs.wasNull()) ? d.toLocalDate() : null;
            } catch (SQLException e) {
                return handleZeroDateException(e, opts);
            }
        }
        if (targetType == LocalDateTime.class) {
            try {
                Timestamp ts = rs.getTimestamp(columnIndex);
                return (ts != null && !rs.wasNull()) ? ts.toLocalDateTime() : null;
            } catch (SQLException e) {
                return handleZeroDateException(e, opts);
            }
        }
        if (targetType == Instant.class) {
            try {
                Timestamp ts = rs.getTimestamp(columnIndex);
                return (ts != null && !rs.wasNull()) ? ts.toInstant() : null;
            } catch (SQLException e) {
                return handleZeroDateException(e, opts);
            }
        }

        Object raw = rs.getObject(columnIndex);
        return (raw == null || rs.wasNull()) ? null : raw;
    }

    private static Object handleZeroDateException(SQLException e, SqlScanOptions opts) throws SQLException {
        if (isZeroDateException(e)) {
            if (opts.getZeroDateBehavior() == SqlScanOptions.ZeroDateBehavior.CONVERT_TO_NULL) {
                return null;
            }
            throw new ImportException("Zero date value encountered in JDBC ResultSet: " + e.getMessage(), e);
        }
        throw e;
    }

    private static boolean isZeroDateException(SQLException e) {
        String msg = e.getMessage();
        if (msg == null) {
            return false;
        }
        String lower = msg.toLowerCase(Locale.ROOT);
        return lower.contains("zero date") || lower.contains("0000-00-00");
    }

    private record ColumnInfo(int index, String name, String jdbcTypeName, DataType inferredType) {
    }
}
