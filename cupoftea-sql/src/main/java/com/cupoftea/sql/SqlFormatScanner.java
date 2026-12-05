package com.cupoftea.sql;

import java.sql.Connection;
import java.sql.ResultSet;
import javax.sql.DataSource;

import com.cupoftea.exceptions.ImportException;
import com.cupoftea.lazy.LazySource;
import com.cupoftea.spi.FormatScanner;
import com.cupoftea.spi.ScanOptions;
import com.cupoftea.sql.configurations.SqlImporterConfiguration;

/**
 * {@link FormatScanner} provider for lazy JDBC/SQL scans.
 */
public class SqlFormatScanner implements FormatScanner {

    @Override
    public String format() {
        return "sql";
    }

    @Override
    public LazySource scan(ScanOptions options) {
        if (options == null) {
            throw new ImportException("ScanOptions cannot be null");
        }

        SqlImporterConfiguration config = resolveConfig(options);
        int batchSize = options.getBatchSize() > 0 ? options.getBatchSize() : 65_536;

        Object rsObj = options.getOption("resultSet");
        if (rsObj instanceof ResultSet rs) {
            return new SqlLazySource(rs, config, batchSize);
        }

        String query = (String) options.getOption("query");
        String table = (String) options.getOption("table");
        if ((query == null || query.trim().isEmpty()) && table != null && !table.trim().isEmpty()) {
            query = "SELECT * FROM " + table.trim();
        }

        Object connObj = options.getOption("connection");
        if (connObj instanceof Connection conn && query != null) {
            return new SqlLazySource(conn, query, config, batchSize);
        }

        Object dsObj = options.getOption("dataSource");
        if (dsObj instanceof DataSource ds && query != null) {
            return new SqlLazySource(ds, query, config, batchSize);
        }

        throw new ImportException(
                "Invalid ScanOptions for SQL format. Must provide 'resultSet', or 'connection'/'dataSource' with 'query' or 'table'.");
    }

    private static SqlImporterConfiguration resolveConfig(ScanOptions options) {
        Object cfgObj = options.getOption("configuration");
        Object sqlObj = options.getOption("sql");
        SqlImporterConfiguration config;
        if (cfgObj instanceof SqlImporterConfiguration cfg) {
            config = cfg;
        } else if (cfgObj instanceof SqlScanOptions opts) {
            config = opts.toImporterConfiguration();
        } else if (sqlObj instanceof SqlScanOptions opts) {
            config = opts.toImporterConfiguration();
        } else {
            config = new SqlImporterConfiguration();
        }

        if (config.getSchema() == null && options.getSchema() != null) {
            config.schema(options.getSchema());
        }
        Object fetchSizeObj = options.getOption("fetchSize");
        if (fetchSizeObj instanceof Number n && config.getFetchSize() == 0) {
            config.fetchSize(n.intValue());
        }
        Object maxRowsObj = options.getOption("maxRows");
        if (maxRowsObj instanceof Number n && config.getMaxRows() == 0) {
            config.maxRows(n.intValue());
        }
        Object timeoutObj = options.getOption("queryTimeout");
        if (timeoutObj instanceof Number n && config.getQueryTimeout() == 0) {
            config.queryTimeout(n.intValue());
        }
        return config;
    }
}
