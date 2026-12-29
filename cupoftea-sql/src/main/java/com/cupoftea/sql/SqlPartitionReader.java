package com.cupoftea.sql;

import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import com.cupoftea.CupOfTea;
import com.cupoftea.exceptions.ImportException;
import com.cupoftea.importers.SqlImporter;
import com.cupoftea.lazy.PartitionReader;
import com.cupoftea.table.Column;
import com.cupoftea.table.DataFrame;
import com.cupoftea.table.Schema;
import com.cupoftea.table.vector.ColumnVector;

/**
 * Streaming {@link PartitionReader} that reads rows from a JDBC {@link ResultSet}
 * in bounded batches without materializing the entire result set in memory.
 */
public class SqlPartitionReader implements PartitionReader {

    private final ResultSet rs;
    private final Statement stmt;
    private final Connection ownedConnection;
    private final List<Column> outputColumns;
    private final int[] jdbcColumnIndices;
    private final int batchSize;
    private final int maxRows;
    private final SqlScanOptions scanOptions;

    private int totalRowsRead = 0;
    private boolean exhausted = false;
    private boolean closed = false;

    public SqlPartitionReader(ResultSet rs, Statement stmt, Connection ownedConnection,
                              Schema sourceSchema, List<String> projectedColumns,
                              int batchSize, int maxRows) {
        this(rs, stmt, ownedConnection, sourceSchema, projectedColumns, batchSize, maxRows, SqlScanOptions.defaults());
    }

    public SqlPartitionReader(ResultSet rs, Statement stmt, Connection ownedConnection,
                              Schema sourceSchema, List<String> projectedColumns,
                              int batchSize, int maxRows, SqlScanOptions scanOptions) {
        this.scanOptions = scanOptions != null ? scanOptions : SqlScanOptions.defaults();
        if (rs == null) {
            throw new IllegalArgumentException("ResultSet cannot be null");
        }
        if (sourceSchema == null) {
            throw new IllegalArgumentException("Source schema cannot be null");
        }
        this.rs = rs;
        this.stmt = stmt;
        this.ownedConnection = ownedConnection;
        this.batchSize = batchSize > 0 ? batchSize : 65_536;
        this.maxRows = maxRows;

        List<Column> allCols = sourceSchema.getColumns();
        if (projectedColumns != null && !projectedColumns.isEmpty()) {
            this.outputColumns = new ArrayList<>(projectedColumns.size());
            this.jdbcColumnIndices = new int[projectedColumns.size()];
            for (int i = 0; i < projectedColumns.size(); i++) {
                String name = projectedColumns.get(i);
                int idx = findColumnIndex(allCols, name);
                if (idx < 0) {
                    throw new ImportException("Projected column '" + name + "' not found in SQL ResultSet");
                }
                this.outputColumns.add(allCols.get(idx));
                this.jdbcColumnIndices[i] = idx + 1;
            }
        } else {
            this.outputColumns = allCols;
            this.jdbcColumnIndices = new int[allCols.size()];
            for (int i = 0; i < allCols.size(); i++) {
                this.jdbcColumnIndices[i] = i + 1;
            }
        }
    }

    private static int findColumnIndex(List<Column> columns, String name) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).columnName().equals(name)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public CupOfTea nextBatch() throws IOException {
        if (closed || exhausted) {
            return null;
        }
        if (maxRows > 0 && totalRowsRead >= maxRows) {
            exhausted = true;
            return null;
        }

        try {
            List<ColumnVector> vectors = null;
            int batchRows = 0;
            int colCount = outputColumns.size();

            while (batchRows < batchSize && (maxRows <= 0 || totalRowsRead < maxRows)) {
                if (!rs.next()) {
                    exhausted = true;
                    break;
                }

                if (vectors == null) {
                    int initialCapacity = Math.min(batchSize, 1024);
                    vectors = new ArrayList<>(colCount);
                    for (Column col : outputColumns) {
                        vectors.add(ColumnVector.create(col, initialCapacity));
                    }
                }

                for (int i = 0; i < colCount; i++) {
                    Column col = outputColumns.get(i);
                    Object value = SqlTypeMapping.extractValue(
                            rs, jdbcColumnIndices[i], col.columnType(), scanOptions);
                    if (value == null) {
                        vectors.get(i).appendNull();
                    } else {
                        vectors.get(i).appendObject(value);
                    }
                }

                batchRows++;
                totalRowsRead++;
            }

            if (vectors == null) {
                return null;
            }
            return new CupOfTea(new DataFrame(vectors));
        } catch (SQLException e) {
            throw new IOException("Failed reading batch from JDBC ResultSet: " + SqlTypeMapping.sanitizeSqlErrorMessage(e.getMessage()), e);
        }
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        SQLException firstError = null;
        try {
            rs.close();
        } catch (SQLException e) {
            firstError = e;
        }
        if (stmt != null) {
            try {
                stmt.close();
            } catch (SQLException e) {
                if (firstError == null) {
                    firstError = e;
                }
            }
        }
        if (ownedConnection != null) {
            try {
                ownedConnection.close();
            } catch (SQLException e) {
                if (firstError == null) {
                    firstError = e;
                }
            }
        }
        if (firstError != null) {
            throw new IOException("Failed closing JDBC resources: " + SqlTypeMapping.sanitizeSqlErrorMessage(firstError.getMessage()), firstError);
        }
    }
}
