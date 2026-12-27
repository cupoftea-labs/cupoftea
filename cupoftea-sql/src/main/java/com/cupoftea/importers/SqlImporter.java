package com.cupoftea.importers;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.importers.interfaces.ISqlImporter;
import com.cupoftea.sql.SqlScanOptions;
import com.cupoftea.sql.SqlTypeMapping;
import com.cupoftea.sql.configurations.SqlImporterConfiguration;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.ColumnVector;

public class SqlImporter implements ISqlImporter {

    private final CupOfTea target;

    public SqlImporter(CupOfTea target) {
        this.target = target;
    }

    @Override
    public void importFromResultSet(ResultSet rs) {
        importFromResultSet(rs, new SqlImporterConfiguration());
    }

    @Override
    public void importFromResultSet(ResultSet rs, SqlImporterConfiguration config) {
        if (rs == null) {
            throw new ImportException("ResultSet cannot be null");
        }
        if (config == null) {
            config = new SqlImporterConfiguration();
        }

        try {
            ResultSetMetaData metaData = rs.getMetaData();
            SqlScanOptions scanOptions = SqlScanOptions.fromImporterConfiguration(config);
            Schema schema = SqlTypeMapping.resolveSchema(metaData, scanOptions.getSchema(), scanOptions);
            int[] columnIndices = SqlTypeMapping.resolveColumnIndices(metaData, schema);

            int columnCount = schema.size();
            List<ColumnVector> vectors = new ArrayList<>(columnCount);
            List<Column> columns = schema.getColumns();
            for (Column col : columns) {
                vectors.add(ColumnVector.create(col, 16));
            }

            int rowCount = 0;
            int maxRows = scanOptions.getMaxRows();

            while (rs.next()) {
                if (maxRows > 0 && rowCount >= maxRows) {
                    break;
                }
                for (int i = 0; i < columnCount; i++) {
                    Column col = columns.get(i);
                    Object value = SqlTypeMapping.extractValue(rs, columnIndices[i], col.columnType(), scanOptions);
                    if (value == null) {
                        vectors.get(i).appendNull();
                    } else {
                        vectors.get(i).appendObject(value);
                    }
                }
                rowCount++;
            }

            DataFrame df = new DataFrame(vectors);
            if (target != null) {
                target.setDataFrame(df);
            }
        } catch (SQLException e) {
            throw new ImportException("Failed to import data from ResultSet: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
        }
    }

    @Override
    public void importFromQuery(Connection conn, String query) {
        importFromQuery(conn, query, new SqlImporterConfiguration());
    }

    @Override
    public void importFromQuery(Connection conn, String query, SqlImporterConfiguration config) {
        if (conn == null) {
            throw new ImportException("Connection cannot be null");
        }
        if (query == null || query.trim().isEmpty()) {
            throw new ImportException("Query cannot be null or empty");
        }
        if (config == null) {
            config = new SqlImporterConfiguration();
        }

        try (Statement stmt = conn.createStatement()) {
            if (config.getFetchSize() > 0) {
                stmt.setFetchSize(config.getFetchSize());
            }
            if (config.getMaxRows() > 0) {
                stmt.setMaxRows(config.getMaxRows());
            }
            if (config.getQueryTimeout() > 0) {
                stmt.setQueryTimeout(config.getQueryTimeout());
            }

            try (ResultSet rs = stmt.executeQuery(query)) {
                importFromResultSet(rs, config);
            }
        } catch (SQLException e) {
            throw new ImportException("Failed to execute SQL query: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
        }
    }

    @Override
    public void importFromQuery(DataSource dataSource, String query) {
        importFromQuery(dataSource, query, new SqlImporterConfiguration());
    }

    @Override
    public void importFromQuery(DataSource dataSource, String query, SqlImporterConfiguration config) {
        if (dataSource == null) {
            throw new ImportException("DataSource cannot be null");
        }
        try (Connection conn = dataSource.getConnection()) {
            importFromQuery(conn, query, config);
        } catch (SQLException e) {
            throw new ImportException("Failed to get connection from DataSource: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
        }
    }

    @Override
    public void importFromTable(Connection conn, String tableName) {
        importFromTable(conn, tableName, new SqlImporterConfiguration());
    }

    @Override
    public void importFromTable(Connection conn, String tableName, SqlImporterConfiguration config) {
        String safeTable = validateTableName(tableName);
        String query = "SELECT * FROM " + safeTable;
        importFromQuery(conn, query, config);
    }

    @Override
    public void importFromTable(DataSource dataSource, String tableName) {
        importFromTable(dataSource, tableName, new SqlImporterConfiguration());
    }

    @Override
    public void importFromTable(DataSource dataSource, String tableName, SqlImporterConfiguration config) {
        String safeTable = validateTableName(tableName);
        String query = "SELECT * FROM " + safeTable;
        importFromQuery(dataSource, query, config);
    }

    private static String validateTableName(String tableName) {
        try {
            return SqlTypeMapping.validateTableIdentifier(tableName);
        } catch (IllegalArgumentException e) {
            throw new ImportException(e.getMessage(), e);
        }
    }
}
