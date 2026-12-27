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
import java.util.Set;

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
        String colName = formatColumnIdentifier(column.columnName());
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

    private static final Set<String> RESERVED_SQL_KEYWORDS = Set.of(
            "ALL", "ALTER", "AND", "AS", "BY", "CASE", "CHECK", "CONSTRAINT", "CREATE",
            "DEFAULT", "DELETE", "DISTINCT", "DROP", "ELSE", "END", "FALSE", "FOREIGN",
            "FROM", "GROUP", "HAVING", "IN", "INDEX", "INSERT", "INTO", "IS", "JOIN",
            "KEY", "LIMIT", "NOT", "NULL", "OFFSET", "ON", "OR", "ORDER", "PRIMARY",
            "SELECT", "SET", "TABLE", "THEN", "TRUE", "UNION", "UPDATE", "USER",
            "VALUE", "VALUES", "WHEN", "WHERE"
    );

    /**
     * Safely formats a SQL column identifier for use in DDL/DML statements.
     * Simple unquoted, non-reserved identifiers (Unicode letters, digits, {@code _}, {@code $})
     * are returned as-is to preserve database case-folding semantics; any identifier containing
     * whitespace, special characters, punctuation, or reserved SQL keywords is wrapped in ANSI
     * double quotes with internal quotes escaped so it cannot break out of the identifier token
     * or cause syntax errors.
     *
     * @param columnName raw column name
     * @return safe SQL column identifier
     * @throws IllegalArgumentException if {@code columnName} is null, blank, or contains a NUL byte
     */
    public static String formatColumnIdentifier(String columnName) {
        if (columnName == null || columnName.trim().isEmpty()) {
            throw new IllegalArgumentException("Column name cannot be null or empty");
        }
        if (columnName.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Unsafe SQL column identifier: contains NUL character");
        }
        if (isSimpleUnquotedColumnIdentifier(columnName)
                && !RESERVED_SQL_KEYWORDS.contains(columnName.toUpperCase(Locale.ROOT))) {
            return columnName;
        }
        return "\"" + escapeIdentifier(columnName) + "\"";
    }

    private static boolean isSimpleUnquotedColumnIdentifier(String name) {
        if (name.isEmpty()) {
            return false;
        }
        char first = name.charAt(0);
        if (!Character.isLetter(first) && first != '_') {
            return false;
        }
        for (int i = 1; i < name.length(); i++) {
            char c = name.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '$') {
                return false;
            }
        }
        return true;
    }

    /**
     * Validates a SQL table identifier (optionally schema- or catalog-qualified, e.g.
     * {@code users}, {@code public.users}, {@code tabela_ção}, {@code #temp},
     * {@code "my_table"}, {@code `my_table`}, or {@code [dbo].[my_table]}) to prevent SQL injection
     * when table names are interpolated into DDL/DML statements.
     *
     * @param tableName raw table name supplied by caller
     * @return trimmed validated table identifier
     * @throws IllegalArgumentException if {@code tableName} is blank or contains unsafe characters
     */
    public static String validateTableIdentifier(String tableName) {
        if (tableName == null || tableName.trim().isEmpty()) {
            throw new IllegalArgumentException("Table name cannot be null or empty");
        }
        String trimmed = tableName.trim();
        int len = trimmed.length();
        int i = 0;
        while (i < len) {
            char c = trimmed.charAt(i);
            if (c == '"' || c == '`') {
                i = consumeDelimitedSegment(trimmed, i, c, c);
            } else if (c == '[') {
                i = consumeDelimitedSegment(trimmed, i, '[', ']');
            } else if (isValidUnquotedTableStart(c)) {
                i++;
                while (i < len && isValidUnquotedTablePart(trimmed.charAt(i))) {
                    i++;
                }
            } else {
                throw new IllegalArgumentException("Unsafe SQL table identifier: " + trimmed);
            }

            if (i < len) {
                if (trimmed.charAt(i) != '.') {
                    throw new IllegalArgumentException("Unsafe SQL table identifier: " + trimmed);
                }
                i++;
                if (i >= len) {
                    throw new IllegalArgumentException("Unsafe SQL table identifier: trailing dot in " + trimmed);
                }
            }
        }
        return trimmed;
    }

    private static int consumeDelimitedSegment(String s, int startIdx, char openDelim, char closeDelim) {
        int len = s.length();
        int i = startIdx + 1;
        int contentStart = i;
        boolean closed = false;
        while (i < len) {
            char qc = s.charAt(i);
            if (qc == '\0' || qc == ';' || qc == '\r' || qc == '\n') {
                throw new IllegalArgumentException("Unsafe SQL table identifier: contains forbidden character");
            }
            if ((qc == '-' && i + 1 < len && s.charAt(i + 1) == '-')
                    || (qc == '/' && i + 1 < len && s.charAt(i + 1) == '*')) {
                throw new IllegalArgumentException("Unsafe SQL table identifier: contains SQL comment sequence");
            }
            if (qc == closeDelim) {
                if (i + 1 < len && s.charAt(i + 1) == closeDelim) {
                    i += 2;
                    continue;
                }
                closed = true;
                i++;
                break;
            }
            i++;
        }
        if (!closed || i - 1 == contentStart) {
            throw new IllegalArgumentException("Invalid quoted SQL table identifier: " + s);
        }
        return i;
    }

    /**
     * Removes outer SQL identifier delimiters ({@code "..."}, {@code `...`}, or {@code [...]})
     * and unescapes doubled closing delimiters for use with JDBC {@code DatabaseMetaData} lookups.
     */
    public static String unquoteIdentifierSegment(String segment) {
        if (segment == null || segment.length() < 2) {
            return segment;
        }
        char first = segment.charAt(0);
        char last = segment.charAt(segment.length() - 1);
        if ((first == '"' && last == '"') || (first == '`' && last == '`')) {
            String inner = segment.substring(1, segment.length() - 1);
            String delim = String.valueOf(first);
            return inner.replace(delim + delim, delim);
        }
        if (first == '[' && last == ']') {
            return segment.substring(1, segment.length() - 1).replace("]]", "]");
        }
        return segment;
    }

    private static boolean isValidUnquotedTableStart(char c) {
        return Character.isLetter(c) || c == '_' || c == '#';
    }

    private static boolean isValidUnquotedTablePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    /**
     * Redacts potential credentials or connection secrets (such as {@code password=...},
     * {@code pwd=...}, {@code secret=...}, {@code token=...}, or {@code ://user:pass@})
     * from JDBC exception messages before propagating them in CupOfTea exceptions.
     */
    public static String sanitizeSqlErrorMessage(String message) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        String sanitized = message.replaceAll("(?i)(://[^\\s/@:]+:)[^\\s/@]+@", "$1***@");
        sanitized = sanitized.replaceAll("(?i)(password|passwd|pwd|secret|token)(\\s*[=:]\\s*)([^;&,\\s\"']+)", "$1$2***");
        return sanitized;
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
