package com.cupoftea.sql;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;
import javax.sql.DataSource;

import com.cupoftea.exceptions.ImportException;
import com.cupoftea.lazy.LazySource;
import com.cupoftea.lazy.PartitionReader;
import com.cupoftea.lazy.ScanContext;
import com.cupoftea.sql.configurations.SqlImporterConfiguration;
import com.cupoftea.table.Column;
import com.cupoftea.table.Schema;

/**
 * Lazy JDBC/SQL {@link LazySource} that streams rows from a {@link ResultSet} or SQL query
 * in bounded batches without full in-memory materialization.
 */
public class SqlLazySource implements LazySource {

    private final Connection connection;
    private final DataSource dataSource;
    private final String query;
    private final SqlImporterConfiguration config;
    private final int defaultBatchSize;

    private ResultSet activeResultSet;
    private Statement activeStatement;
    private Connection activeOwnedConnection;
    private boolean resultSetHandedOut = false;
    private final boolean rawResultSetMode;

    private Schema schema;

    public SqlLazySource(ResultSet rs, SqlImporterConfiguration config, int defaultBatchSize) {
        if (rs == null) {
            throw new ImportException("ResultSet cannot be null");
        }
        this.connection = null;
        this.dataSource = null;
        this.query = null;
        this.config = config != null ? config : new SqlImporterConfiguration();
        this.defaultBatchSize = defaultBatchSize > 0 ? defaultBatchSize : 65_536;
        this.activeResultSet = rs;
        this.rawResultSetMode = true;
        this.schema = null;
    }

    public SqlLazySource(Connection connection, String query, SqlImporterConfiguration config, int defaultBatchSize) {
        if (connection == null) {
            throw new ImportException("Connection cannot be null");
        }
        if (query == null || query.trim().isEmpty()) {
            throw new ImportException("Query cannot be null or empty");
        }
        this.connection = connection;
        this.dataSource = null;
        this.query = query;
        this.config = config != null ? config : new SqlImporterConfiguration();
        this.defaultBatchSize = defaultBatchSize > 0 ? defaultBatchSize : 65_536;
        this.rawResultSetMode = false;
        this.schema = null;
    }

    public SqlLazySource(DataSource dataSource, String query, SqlImporterConfiguration config, int defaultBatchSize) {
        if (dataSource == null) {
            throw new ImportException("DataSource cannot be null");
        }
        if (query == null || query.trim().isEmpty()) {
            throw new ImportException("Query cannot be null or empty");
        }
        this.connection = null;
        this.dataSource = dataSource;
        this.query = query;
        this.config = config != null ? config : new SqlImporterConfiguration();
        this.defaultBatchSize = defaultBatchSize > 0 ? defaultBatchSize : 65_536;
        this.rawResultSetMode = false;
        this.schema = this.config.getSchema();
    }

    private synchronized void ensureOpenResultSet() {
        if (activeResultSet != null && !resultSetHandedOut) {
            return;
        }
        if (rawResultSetMode) {
            if (resultSetHandedOut) {
                throw new ImportException("ResultSet has already been consumed; re-scanning a raw ResultSet is not supported.");
            }
            return;
        }

        Connection conn = null;
        Connection ownedConn = null;
        Statement stmt = null;
        try {
            if (this.connection != null) {
                conn = this.connection;
            } else {
                ownedConn = this.dataSource.getConnection();
                conn = ownedConn;
            }

            stmt = conn.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            if (config.getFetchSize() != 0) {
                stmt.setFetchSize(config.getFetchSize());
            }
            if (config.getMaxRows() > 0) {
                stmt.setMaxRows(config.getMaxRows());
            }
            if (config.getQueryTimeout() > 0) {
                stmt.setQueryTimeout(config.getQueryTimeout());
            }

            ResultSet rs = stmt.executeQuery(query);
            this.activeOwnedConnection = ownedConn;
            this.activeStatement = stmt;
            this.activeResultSet = rs;
            this.resultSetHandedOut = false;

            SqlScanOptions scanOptions = SqlScanOptions.fromImporterConfiguration(config);
            this.schema = SqlTypeMapping.resolveSchema(rs.getMetaData(), config.getSchema(), scanOptions);
        } catch (SQLException e) {
            closeQuietly(stmt);
            closeQuietly(ownedConn);
            throw new ImportException("Failed to execute SQL query for lazy scan: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
        }
    }

    @Override
    public synchronized Schema getSchema() {
        if (schema == null) {
            ensureOpenResultSet();
            if (schema == null && activeResultSet != null) {
                try {
                    SqlScanOptions scanOptions = SqlScanOptions.fromImporterConfiguration(config);
                    schema = SqlTypeMapping.resolveSchema(activeResultSet.getMetaData(), config.getSchema(), scanOptions);
                } catch (SQLException e) {
                    throw new ImportException("Failed to read ResultSet metadata: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
                }
            }
        }
        return schema;
    }

    @Override
    public List<Column> getHeaders() {
        Schema s = getSchema();
        return s != null ? s.getColumns() : Collections.emptyList();
    }

    @Override
    public synchronized List<PartitionReader> getPartitions(ScanContext context) {
        ensureOpenResultSet();
        Schema resolvedSchema = getSchema();

        int batchSize = (context != null && context.getBatchSize() > 0)
                ? context.getBatchSize()
                : defaultBatchSize;
        List<String> projected = context != null ? context.getProjectedColumns() : null;

        ResultSet rs = this.activeResultSet;
        Statement stmt = this.activeStatement;
        Connection ownedConn = this.activeOwnedConnection;

        this.resultSetHandedOut = true;
        this.activeResultSet = null;
        this.activeStatement = null;
        this.activeOwnedConnection = null;

        return Collections.singletonList(
                new SqlPartitionReader(rs, stmt, ownedConn, resolvedSchema, projected, batchSize,
                        config.getMaxRows(), SqlScanOptions.fromImporterConfiguration(config))
        );
    }

    @Override
    public String describe() {
        if (rawResultSetMode) {
            return "SqlLazySource(ResultSet)";
        }
        String preview = query.length() > 80 ? query.substring(0, 80) + "..." : query;
        return "SqlLazySource(query=\"" + preview + "\")";
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception ignored) {
            }
        }
    }
}
